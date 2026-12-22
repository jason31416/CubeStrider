package dev.cubestrider;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.*;

record Pack(byte[] bytes, byte[] hash, String path, Path file) {
    Pack(byte[] bytes,byte[] hash,String path) { this(bytes,hash,path,null); }
    static String key(String id, int ms) { return "cubestrider:"+id+"/t"+ms; }
    static String key(String id, String file) { return "cubestrider:"+id+"/"+file.substring(0,file.length()-4); }

    static Pack build(Path dir,Chart c,String id,Path cache) throws IOException {
        // Include content, not timestamps: a song editor can replace an OGG in place.
        var sources=new TreeSet<String>();
        var effects=new TreeSet<String>();
        for(var t:c.tracks()) sources.add(t.audio());
        for(var e:c.events()) if(e.sound()!=null && e.sound().endsWith(".ogg")) effects.add(e.sound());
        sources.addAll(effects);
        for(String name:sources) if(!Files.isRegularFile(dir.resolve(name),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing or invalid audio file "+name);
        var assets=new TreeMap<String,Path>();
        Path root=dir.resolve("assets");
        if(Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)) try(var walk=Files.walk(root)) {
            for(Path f:walk.filter(f->Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS)).toList()) {
                String key=dir.relativize(f).toString().replace(File.separatorChar,'/');
                if(key.contains("/.")) continue;
                if(!key.matches("assets/[a-z0-9_.-]+/[a-z0-9_./-]+") || key.equals("assets/cubestrider/sounds.json") || key.startsWith("assets/cubestrider/sounds/"))
                    throw new IOException("Invalid or reserved asset path "+key);
                assets.put(key,f);
            }
        }
        Path file=null;
        if(cache!=null) {
            var digest=digest("SHA-256");
            var meta=new Gson().toJson(List.of("v2",id,c.meta().title(),c.tracks(),effects,assets.keySet()));
            digest.update(meta.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for(String name:sources) digest.update(fileHash(dir.resolve(name),"SHA-256"));
            for(Path f:assets.values()) digest.update(fileHash(f,"SHA-256"));
            Files.createDirectories(cache);
            file=cache.resolve(id+"-"+HexFormat.of().formatHex(digest.digest())+".zip");
            if(Files.isRegularFile(file)) return cached(id,file);
        }
        var buffer = new ByteArrayOutputStream();
        var sounds = new LinkedHashMap<String,Object>();
        try (var zip = new ZipOutputStream(buffer)) {
            add(zip,"pack.mcmeta",new Gson().toJson(Map.of("pack",Map.of("pack_format",64,"description",c.meta().title()))).getBytes());
            Set<String> added=new HashSet<>();
            for(var track:c.tracks()) addAudio(zip,sounds,added,dir,id,track.audio(),musicKey(id,track));
            for(var e:c.events()) if(e.sound()!=null && e.sound().endsWith(".ogg"))
                addAudio(zip,sounds,added,dir,id,e.sound(),key(id,e.sound()));
            for(var asset:assets.entrySet()) add(zip,asset.getKey(),Files.readAllBytes(asset.getValue()));
            add(zip,"assets/cubestrider/sounds.json",new Gson().toJson(sounds).getBytes());
        }
        byte[] bytes=buffer.toByteArray();
        if(file!=null) {
            Path temp=Files.createTempFile(cache,"pack-",".tmp");
            try {
                Files.write(temp,bytes);
                Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
            return cached(id,file);
        }
        byte[] hash=digest("SHA-1").digest(bytes);
        return new Pack(bytes,hash,"/"+id+"-"+HexFormat.of().formatHex(hash)+".zip");
    }
    private static Pack cached(String id,Path file) throws IOException {
        byte[] hash=fileHash(file,"SHA-1");
        return new Pack(null,hash,"/"+id+"-"+HexFormat.of().formatHex(hash)+".zip",file);
    }
    private static MessageDigest digest(String algorithm) {
        try { return MessageDigest.getInstance(algorithm); }
        catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static byte[] fileHash(Path path,String algorithm) throws IOException {
        var hash=digest(algorithm);
        try(var in=new DigestInputStream(Files.newInputStream(path),hash)) { in.transferTo(OutputStream.nullOutputStream()); }
        return hash.digest();
    }

    static String musicKey(String id, Chart.Track track) {
        return track.audio().equals(track.ms()+".ogg")?key(id,track.ms()):key(id,track.audio());
    }

    private static void addAudio(ZipOutputStream zip,Map<String,Object> sounds,Set<String> added,Path dir,String id,String file,String soundKey) throws IOException {
        String name=id+"/"+file.substring(0,file.length()-4);
        String event=soundKey.substring(soundKey.indexOf(':')+1);
        var definition=Map.of("sounds",List.of(Map.of("name","cubestrider:"+name,"stream",true)));
        var previous=sounds.putIfAbsent(event,definition);
        if(previous!=null && !previous.equals(definition)) throw new IOException("Duplicate sound ID "+event);
        if(!added.add(file)) return;
        byte[] audio=Files.readAllBytes(dir.resolve(file));
        if(audio.length<35 || audio[0]!='O' || audio[1]!='g' || audio[2]!='g' || audio[3]!='S')
            throw new IOException("Invalid Ogg file "+file);
        add(zip,"assets/cubestrider/sounds/"+name+".ogg",audio);
    }

    private static void add(ZipOutputStream zip, String path, byte[] data) throws IOException {
        var entry=new ZipEntry(path);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    record Downloads(HttpServer server, ExecutorService workers, AtomicReference<Map<String,Pack>> packs) implements AutoCloseable {
        void publish(Collection<Chart.Song> songs) {
            Map<String,Pack> next=new HashMap<>();
            for(var song:songs) next.put(song.pack().path(),song.pack());
            packs.set(Map.copyOf(next));
        }
        @Override public void close() {
            try { server.stop(0); }
            finally { workers.shutdownNow(); }
        }
    }

    static Downloads serve(String bind, int port, Collection<Chart.Song> songs) throws IOException {
        var server=HttpServer.create();
        var packs=new AtomicReference<Map<String,Pack>>();
        server.createContext("/", exchange -> {
            try (exchange) {
                Pack pack=packs.get().get(exchange.getRequestURI().getPath());
                if(pack==null) { exchange.sendResponseHeaders(404,-1); return; }
                exchange.getResponseHeaders().set("Content-Type","application/zip");
                if(pack.file!=null) {
                    exchange.sendResponseHeaders(200,Files.size(pack.file));
                    Files.copy(pack.file,exchange.getResponseBody());
                } else {
                    exchange.sendResponseHeaders(200,pack.bytes.length);
                    exchange.getResponseBody().write(pack.bytes);
                }
            }
        });
        var workers=Executors.newFixedThreadPool(4,
                Thread.ofPlatform().daemon().name("CubeStrider-pack-",1).factory());
        var downloads=new Downloads(server,workers,packs);
        downloads.publish(songs);
        try {
            server.setExecutor(workers);
            server.bind(new InetSocketAddress(bind,port),0);
            server.start();
            return downloads;
        } catch(IOException | RuntimeException failure) {
            downloads.close();
            throw failure;
        }
    }
}
