package dev.cubestrider;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.zip.*;

/** Read a folder or a ZIP with at most one enclosing folder. */
final class ChartSource {
    private static final long MAX_BYTES=256L<<20;
    private static final int MAX_JSON=32<<20;

    // Startup can still serve valid charts. Reload publishes a complete snapshot or nothing.
    static List<Chart.Prepared> scan(Path data,String only,Map<String,Chart.Song> current,Logger startup) throws IOException {
        Path root=Files.createDirectories(data.resolve("charts"));
        var result=new TreeMap<String,Chart.Prepared>();
        var seen=new HashMap<String,Path>();
        try(var stream=Files.list(root)) {
            for(Path path:stream.sorted().toList()) {
                String name=path.getFileName().toString();
                if(name.startsWith(".") || name.equals("__MACOSX") || Files.isSymbolicLink(path)) continue;
                if(!Files.isDirectory(path) && !name.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                try {
                    var chart=read(path,data.resolve("pack-cache"),only,current);
                    if(chart==null) continue;
                    var conflict=seen.putIfAbsent(chart.id(),path);
                    if(conflict!=null) {
                        result.remove(chart.id());
                        throw new IOException("Duplicate chart ID "+chart.id()+" in "+conflict.getFileName()+" and "+name);
                    }
                    result.put(chart.id(),chart);
                } catch(Exception e) {
                    String message=name+" - "+e.getMessage();
                    if(startup==null) throw new IOException(message,e);
                    startup.warning("Skipping chart: "+message);
                }
            }
        }
        if(only!=null && result.isEmpty()) throw new IOException("Missing song "+only);
        return List.copyOf(result.values());
    }

    static Chart.Prepared read(Path path,Path cache,String only,Map<String,Chart.Song> current) throws IOException {
        boolean folder=Files.isDirectory(path);
        String name=path.getFileName().toString();
        String fallback=folder?name:name.replaceFirst("(?i)[.]zip$","");
        boolean selected=false;
        try(ZipFile zip=folder?null:new ZipFile(path.toFile())) {
            String prefix=folder?"":prefix(zip);
            byte[] json;
            try(var in=folder?Files.newInputStream(path.resolve("chart.json"),LinkOption.NOFOLLOW_LINKS)
                    :zip.getInputStream(zip.getEntry(prefix+"chart.json"))) {
                json=in.readNBytes(MAX_JSON+1);
                if(json.length>MAX_JSON) throw new IOException("Chart JSON exceeds 32 MiB");
            }
            if(!folder) {
                var entry=zip.getEntry(prefix+"chart.json");
                var crc=new CRC32();
                crc.update(json);
                if(json.length!=entry.getSize() || crc.getValue()!=entry.getCrc()) throw new IOException("Corrupt chart.json");
            }
            Chart chart=ChartFormat.parse(json);
            String id=Objects.requireNonNullElse(chart.meta().id(),fallback);
            if(only!=null && !only.equals(id)) return null;
            selected=true;
            if(!id.matches("[a-z0-9_-]{1,64}")) throw new IOException("Invalid song ID");
            if(folder) return Chart.prepare(path,cache,current.get(id),id,json,chart);
            Path dir=Files.createTempDirectory("cubestrider-");
            try {
                extract(zip,prefix,dir);
                return Chart.prepare(dir,cache,current.get(id),id,json,chart);
            } finally {
                try(var files=Files.walk(dir)) {
                    for(Path f:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
                }
            }
        } catch(IOException | RuntimeException e) {
            // A targeted reload can proceed when a different descriptor is incomplete.
            if(only!=null && !selected && !only.equals(fallback)) return null;
            throw e;
        }
    }

    private static String prefix(ZipFile zip) throws IOException {
        if(zip.size()>4096) throw new IOException("Too many ZIP entries");
        var seen=new HashSet<String>();
        String prefix=null;
        long remaining=MAX_BYTES;
        for(var entry:Collections.list(zip.entries())) {
            String name=entry.getName();
            if(name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":") || name.contains("//")
                    || name.contains("\0") || name.length()>1024 || !seen.add(name)) throw new IOException("Invalid ZIP entry: "+name);
            for(String part:name.split("/")) if(part.equals(".") || part.equals("..")) throw new IOException("Invalid ZIP path: "+name);
            if(entry.getSize()<0 || (remaining-=entry.getSize())<0) throw new IOException("ZIP exceeds 256 MiB");
            if(name.startsWith("__MACOSX/")) continue;
            if(name.matches("([^/]+/)?chart[.]json")) {
                if(prefix!=null) throw new IOException("Ambiguous chart.json");
                prefix=name.substring(0,name.lastIndexOf('/')+1);
            }
        }
        if(prefix==null) throw new IOException("Missing chart.json");
        return prefix;
    }

    private static void extract(ZipFile zip,String prefix,Path dir) throws IOException {
        byte[] buffer=new byte[32768];
        for(var entry:Collections.list(zip.entries())) {
            if(entry.isDirectory() || !entry.getName().startsWith(prefix)) continue;
            String name=entry.getName().substring(prefix.length());
            if(name.equals("chart.json") || name.startsWith("__MACOSX/") || name.startsWith(".") || name.contains("/.")) continue;
            Path file=dir.resolve(name).normalize();
            if(!file.startsWith(dir)) throw new IOException("Invalid ZIP path");
            Files.createDirectories(file.getParent());
            var crc=new CRC32();
            long left=entry.getSize();
            try(var in=zip.getInputStream(entry);var out=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)) {
                for(int n;(n=in.read(buffer))!=-1;) {
                    if((left-=n)<0) throw new IOException("Oversized ZIP entry: "+name);
                    crc.update(buffer,0,n);
                    out.write(buffer,0,n);
                }
            }
            if(left!=0 || crc.getValue()!=entry.getCrc()) throw new IOException("Corrupt ZIP entry: "+name);
        }
    }
}
