package dev.cubestrider;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ChartSourceTest {
    @TempDir Path temp;

    @Test void foldersAndArchivesShareIdCacheAndScoreKey() throws Exception {
        var dir=Fixture.create(temp.resolve("Folder Name"));
        var cache=temp.resolve("pack-cache");
        var folder=Chart.read(dir,cache);
        Path zip=temp.resolve("Release v1.ZIP");
        Fixture.zip(dir,zip,"");
        var packed=Chart.read(zip,cache);
        assertEquals("fixture",packed.id());
        assertEquals(folder.revision(),packed.revision());
        assertEquals(folder.pack().file(),packed.pack().file());
        Files.delete(zip);
        assertTrue(Files.isRegularFile(packed.pack().file()));
        var json=dir.resolve("chart.json");
        Files.writeString(json,Files.readString(json).replace("Test Song","<red>Title"));
        Fixture.zip(dir,zip,"wrapped/");
        var edited=Chart.read(zip,cache);
        assertEquals("<red>Title",edited.chart().meta().title());
        assertEquals(folder.scoreKey(),edited.scoreKey());
        assertEquals(folder.mapKey(),edited.mapKey());
        assertNotEquals(folder.revision(),edited.revision());
    }

    @Test void interactionModePreservesOrderedScoreKeys() throws Exception {
        var folder=Fixture.create(temp.resolve("modes"));
        var file=folder.resolve("chart.json");
        var old=Files.readString(file).replace("\"ms\":650", """
                "condition":{"type":"break_block","pos":[3,0,0],"block":"glass"},"ms":650""");
        Files.writeString(file,old);
        assertEquals("fixture-play-3467993320",Chart.read(folder).scoreKey());
        var keys=new HashSet<String>();
        for(String mode:List.of("ordered","free","required","typo")) {
            Files.writeString(file,old.replace("\"glass\"","\"glass\",\"mode\":\""+mode+"\""));
            if(mode.equals("typo")) {
                assertThrows(IOException.class,()->Chart.read(folder));
                continue;
            }
            var key=Chart.read(folder).scoreKey();
            assertTrue(keys.add(key));
            if(mode.equals("ordered")) assertEquals("fixture-play-3467993320",key);
        }
    }

    @Test void duplicateIdsNeverWinByDirectoryOrder() throws Exception {
        var root=temp.resolve("charts");
        var dir=Fixture.create(root.resolve("folder"));
        Fixture.zip(dir,root.resolve("a.zip"),"");
        var other=Fixture.create(root.resolve("other")).resolve("chart.json");
        Files.writeString(other,Files.readString(other).replace("fixture","other"));
        assertThrows(IOException.class,()->ChartSource.scan(temp,"fixture",Map.of(),null));
        var catalog=ChartSource.scan(temp,null,Map.of(),Logger.getAnonymousLogger());
        assertEquals(List.of("other"),catalog.stream().map(Chart.Prepared::id).toList());
    }

    @Test void rejectsInvalidPathsAndMultipleCharts() throws Exception {
        var source=Fixture.create(temp.resolve("source"));
        var zip=temp.resolve("bad.zip");
        for(String name:List.of("../escaped","/absolute","C:/drive","dir\\file","dir/./file","dir/chart.json")) {
            try(var out=new ZipOutputStream(Files.newOutputStream(zip))) {
                out.putNextEntry(new ZipEntry("chart.json"));
                Files.copy(source.resolve("chart.json"),out);
                out.putNextEntry(new ZipEntry(name));
            }
            var failure=assertThrows(IOException.class,()->Chart.read(zip));
            assertTrue(failure.getMessage().contains("ZIP") || failure.getMessage().contains("Ambiguous"));
        }
    }
}
