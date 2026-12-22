package dev.cubestrider;

import java.io.IOException;
import com.google.gson.*;

/** Normalize the v1 file format before parsing. */
final class LegacyCharts {
    static void upgrade(JsonObject root) throws IOException {
        var events=root.getAsJsonArray("events");
        if(events==null) { events=new JsonArray(); root.add("events",events); }
        int i=0;
        for(var value:root.getAsJsonArray("notes")) {
            var n=value.getAsJsonObject();
            if(n.has("liftTicks") && n.get("liftTicks").getAsInt()!=0) {
                int ticks=n.get("liftTicks").getAsInt();
                if(ticks<0 || ticks>60 || n.has("audio") || !n.has("landing") || i==root.getAsJsonArray("notes").size()-1
                        || n.has("optional") && n.get("optional").getAsBoolean()) throw new IOException("Invalid levitation launch @"+i);
                var e=new JsonObject();
                e.add("ms",n.get("ms"));
                e.add("pos",n.get("pos"));
                e.addProperty("trigger",i);
                e.addProperty("on","jump");
                var action=new JsonObject();
                action.addProperty("type","effect");
                action.addProperty("effect","levitation");
                action.add("ticks",n.get("liftTicks"));
                action.addProperty("amplifier",5);
                e.add("action",action);
                events.add(e);
            }
            i++;
        }
        var sounds=new JsonArray();
        for(var entry:events) {
            var e=entry.getAsJsonObject();
            if(e.has("firework") && e.get("firework").getAsBoolean()) {
                e.remove("firework");
                e.addProperty("space","player");
                e.addProperty("particle","minecraft:firework");
                e.addProperty("shape","sphere");
                e.addProperty("speed",.27);
            }
            if(e.has("trigger") && e.has("block") && "air".equals(e.get("block").getAsString())) {
                var sound=e.deepCopy();
                sound.remove("block");
                sound.addProperty("sound","minecraft:block.glass.break");
                sound.addProperty("volume",.23);
                sound.addProperty("pitch",1.42);
                sounds.add(sound);
            }
        }
        events.addAll(sounds);
    }
}
