package dev.cubestrider;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import java.util.zip.ZipFile;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class FormatTest {
    static final String SAMPLE="""
        {"formatVersion":2,"title":"test","bpm":120,
         "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"checkpoint":true},
                  {"ms":700,"landing":600,"pos":[4,0,0],"radius":1,"grace":400},
                  {"ms":1300,"landing":1300,"pos":[8,0,0],"radius":1}],
         "tracks":[{"ms":0,"audio":"theme.ogg"},{"ms":1100,"audio":"theme.ogg"}],
         "events":[{"ms":630,"pos":[4,0,0],"trigger":1,"block":"air"},
                   {"ms":600,"pos":[0,0,0],"trigger":1,"on":"hit","sound":"bell.ogg"},
                   {"ms":700,"pos":[0,0,0],"trigger":1,"on":"jump","action":{"type":"effect","effect":"speed","ticks":4,"amplifier":1}}],
         "displays":[{"ms":610,"trigger":1,"pos":[4,0,0],"duration":200,"block":"stone","keyframes":[
              {"t":0,"translate":[0,0,0],"rotation":[0,0,0],"scale":[1,1,1]},
              {"t":200,"translate":[0,4,0],"rotation":[0,0,0],"scale":[1,1,1],"easing":"outCubic"}]}]}
        """;
    static Chart parse(String s) throws IOException {
        var c=ChartFormat.parse(s.getBytes(StandardCharsets.UTF_8));
        ChartFormat.validate(c);
        return c;
    }
    @Test void cosmeticEditsKeepScores() throws Exception {
        var keys=ChartFormat.keys("demo",parse(SAMPLE),null,"v1");
        var cosmetic=ChartFormat.keys("demo",parse(SAMPLE.replace("bell.ogg","pop.ogg").replace("outCubic","smooth")),null,"v2");
        assertEquals(keys,cosmetic);
        var retimed=ChartFormat.keys("demo",parse(SAMPLE.replace("1300","1500")),null,"v3");
        assertEquals(keys.map(),retimed.map());
        assertNotEquals(keys.score(),retimed.score());
    }
    @Test void commonClockAndKeyframes() throws Exception {
        var c=parse(SAMPLE);
        var t=new Timeline(c);
        var output=new ArrayList<Integer>();
        t.signal(1,"contact",100);
        t.signal(1,"contact",120);
        t.advance(150,(e,due)->output.add(due));
        assertEquals(List.of(110,130),output);
        t.signal(1,"hit",600);
        t.signal(1,"jump",720);
        t.advance(720,(e,due)->output.add(due));
        assertEquals(List.of(110,130,600,720),output);
        var display=c.displays().getFirst();
        assertEquals(3.0f,StageLights.pose(display,100).m31(),.001);
        t.seek(0);
        assertEquals(-1,t.elapsed(display,800));
        assertThrows(IOException.class,()->parse(SAMPLE.replace("outCubic","bad")));
        assertThrows(IOException.class,()->parse(SAMPLE.replace("formatVersion\":2","formatVersion\":99")));
    }
    @Test void particleMorphAndSeek() throws Exception {
        String event="""
            {"ms":100,"pos":[0,0,0],"particle":"minecraft:dust","count":4,
             "path":{"duration":500,"points":[[0,0,0],[4,0,0]],"to":[[0,0,0],[4,4,0]],
                     "shift":[0,0,4],"scale":2,"spin":[0,0,180]}},
            """;
        String json=SAMPLE.replace("\"events\":[","\"events\":["+event);
        var chart=parse(json);
        var path=chart.events().getFirst().path();
        var mid=path.sample(.5,.5);
        assertEquals(-1.5,mid.getX(),1e-6);
        assertEquals(3,mid.getY(),1e-6);
        assertEquals(2,mid.getZ(),1e-6);
        var timeline=new Timeline(chart);
        var output=new ArrayList<Integer>();
        timeline.seek(350);
        timeline.advance(350,(cue,due)->output.add(due));
        timeline.advance(370,(cue,due)->output.add(due));
        assertEquals(List.of(100),output);
        timeline.seek(600);
        timeline.advance(600,(cue,due)->output.add(due));
        assertEquals(List.of(100),output);
        assertThrows(IOException.class,()->parse(json.replace("[4,4,0]","[4,4]")));
        assertThrows(IOException.class,()->parse(json.replace("[4,4,0]","[513,4,0]")));
        assertThrows(IOException.class,()->parse(json.replace("\"scale\":2","\"interval\":1")));
    }
    @Test void diskCacheAndAudioNames(@TempDir Path temp) throws Exception {
        var dir=Files.createDirectory(temp.resolve("demo"));
        var cache=temp.resolve("cache");
        Path ogg=Fixture.create(temp.resolve("source")).resolve("0.ogg");
        Files.copy(ogg,dir.resolve("theme.ogg"));
        Files.copy(ogg,dir.resolve("bell.ogg"));
        Files.createDirectories(dir.resolve("assets/demo"));
        Files.writeString(dir.resolve("assets/demo/file.json"),"{}");
        Files.writeString(dir.resolve("chart.json"),SAMPLE);
        var p=Chart.read(dir,cache).pack();
        assertNull(p.bytes());
        assertEquals(p.file(),Chart.read(dir,cache).pack().file());
        try(var z=new ZipFile(p.file().toFile())) {
            assertNotNull(z.getEntry("assets/demo/file.json"));
            assertNotNull(z.getEntry("assets/cubestrider/sounds/demo/bell.ogg"));
            assertNotNull(z.getEntry("assets/cubestrider/sounds/demo/theme.ogg"));
        }
    }
    @Test void legacyAirSoundOnlyInV1() throws Exception {
        assertEquals(3,parse(SAMPLE).events().size());
        assertEquals(4,parse(SAMPLE.replace("formatVersion\":2","formatVersion\":1")).events().size());
    }
}
