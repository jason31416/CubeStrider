package dev.cubestrider;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import static dev.cubestrider.Chart.Song;
import static dev.cubestrider.Attempt.Score;

final class Lang {
    private static final MiniMessage MM=MiniMessage.miniMessage();
    private final Map<String,String> lines;
    private Lang(Map<String,String> lines) { this.lines=Map.copyOf(lines); }

    static Lang load(Path data,String name) throws IOException {
        if(!name.matches("[a-zA-Z0-9_-]+")) throw new IOException("Invalid language name");
        var lines=new HashMap<String,String>();
        for(String id:new LinkedHashSet<>(List.of("en_US",name))) {
            String file="lang/"+id+".yml";
            try(var input=Lang.class.getResourceAsStream("/"+file)) {
                if(input!=null) read(lines,new InputStreamReader(input,StandardCharsets.UTF_8));
                else if(!Files.isRegularFile(data.resolve(file))) throw new FileNotFoundException(file);
            }
        }
        Path custom=data.resolve("lang/"+name+".yml");
        if(Files.isRegularFile(custom)) try(var in=Files.newBufferedReader(custom)) { read(lines,in); }
        return new Lang(lines);
    }
    private static void read(Map<String,String> lines,Reader reader) throws IOException {
        var yaml=new YamlConfiguration();
        try { yaml.load(reader); }
        catch(InvalidConfigurationException e) { throw new IOException("Invalid language YAML",e); }
        for(String k:yaml.getKeys(true)) {
            if(yaml.isConfigurationSection(k)) continue;
            if(!yaml.isString(k)) throw new IOException("Expected text at "+k);
            String line=yaml.getString(k);
            MM.deserialize(line);
            lines.put(k,line);
        }
    }
    Component text(String key,Object... args) {
        var tags=TagResolver.builder();
        for(int i=0;i<args.length;i+=2) {
            String tag=(String)args[i];
            Object value=args[i+1];
            tags.resolver(value instanceof Component c?Placeholder.component(tag,c):Placeholder.unparsed(tag,String.valueOf(value)));
        }
        return MM.deserialize(lines.getOrDefault(key,key),tags.build());
    }
    Component button(String key,String command) {
        return text("button."+key).clickEvent(ClickEvent.runCommand("/cs"+(command.isEmpty()?"":" "+command)));
    }
    Component message(String key) {
        return text(key,"select",button("select",""),"leave",button("leave","leave"));
    }
    Component title(Song song) { return Component.text(song.chart().meta().title()); }
    Component artist(Song song) {
        var artist=song.chart().meta().artist();
        return artist==null?text("menu.unknown"):Component.text(artist);
    }
    Component grade(Score s) { return text("rank."+s.grade()); }
    Component badge(Score s) { return text("result."+s.badge()); }
    static String number(int n) { return String.format(Locale.ROOT,"%,d",n); }
    static String time(int ms) { return String.format(Locale.ROOT,"%d:%02d",ms/60000,ms/1000%60); }
    static int length(Song s) { return Math.max(s.chart().duration(),s.chart().notes().getLast().ms()); }
}
