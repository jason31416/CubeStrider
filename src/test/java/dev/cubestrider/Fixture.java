package dev.cubestrider;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

final class Fixture {
    static Path create(Path dir) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("chart.json"),"""
            {"formatVersion":2,"meta":{"id":"fixture","title":"Test Song","icon":"diamond","difficulty":"Easy","mapper":"Tester"},
             "notes":[{"ms":0,"pos":[0,0,0],"radius":0.8,"audio":"0.ogg"},
                      {"ms":650,"landing":600,"pos":[4,0,0],"radius":0.8},
                      {"ms":1300,"landing":1250,"pos":[8,0,0],"radius":0.8},
                      {"ms":1950,"landing":1900,"pos":[12,0,0],"radius":0.8,"audio":"1950.ogg"},
                      {"ms":2550,"landing":2550,"pos":[16,0,0],"radius":0.8}]}
            """);
        // Header stubs exercise packaging without including any music.
        for(String name:new String[]{"0.ogg","1950.ogg"}) Files.writeString(dir.resolve(name),"OggS"+name.repeat(8));
        return dir;
    }
    static void zip(Path dir,Path file,String prefix) throws IOException {
        try(var out=new ZipOutputStream(Files.newOutputStream(file));var paths=Files.list(dir)) {
            for(Path path:paths.toList()) {
                out.putNextEntry(new ZipEntry(prefix+path.getFileName()));
                Files.copy(path,out);
                out.closeEntry();
            }
        }
    }
}
