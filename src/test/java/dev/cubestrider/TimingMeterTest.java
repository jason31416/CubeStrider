package dev.cubestrider;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import static org.junit.jupiter.api.Assertions.*;

class TimingMeterTest {
    @Test void timingColorsMirrorAroundGreen() {
        assertEquals(0xff3e58,TimingMeter.colorAt(0).value());
        assertEquals(0x55ee8b,TimingMeter.colorAt(15).value());
        for(int i=0;i<15;i++) assertEquals(TimingMeter.colorAt(i),TimingMeter.colorAt(30-i));
        assertTrue(TimingMeter.colorAt(7).green()>200 && TimingMeter.colorAt(7).red()>240);
    }
    @Test void languageOverridesAndLiteralPlaceholders(@TempDir Path data) throws Exception {
        var dir=Files.createDirectories(data.resolve("lang"));
        Files.writeString(dir.resolve("test.yml"),"menu:\n  song: '<gold>Music <song>'\n");
        var l=Lang.load(data,"test");
        var plain=PlainTextComponentSerializer.plainText();
        assertEquals("Music <red>title",plain.serialize(l.text("menu.song","song","<red>title")));
        assertEquals("PERFECT",plain.serialize(l.text("meter.perfect-gold")));
        assertEquals("PERFECT",plain.serialize(l.text("meter.perfect-blue")));
        assertNotEquals(plain.serialize(l.text("run.ready")),plain.serialize(Lang.load(data,"zh_CN").text("run.ready")));
        assertThrows(java.io.IOException.class,()->Lang.load(data,"../other"));
        Files.writeString(dir.resolve("test.yml"),"menu: [bad");
        assertThrows(java.io.IOException.class,()->Lang.load(data,"test"));
    }
}
