package dev.cubestrider;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class Recommendations {
    private static final List<String> ACTIONS=List.of("add","remove","edit","move","list","clear");
    private final Path file;
    private Map<String,String> entries;

    private Recommendations(Path file,LinkedHashMap<String,String> entries) {
        this.file=file;
        this.entries=Collections.unmodifiableMap(entries);
    }

    Map<String,String> entries() { return entries; }

    static Recommendations load(Path data) throws IOException {
        Path file=data.resolve("recommendations.yml");
        var yaml=new YamlConfiguration();
        try { yaml.load(file.toFile()); }
        catch(InvalidConfigurationException e) { throw new IOException("Invalid recommendations.yml",e); }
        var rows=yaml.getList("recommendations");
        if(rows==null) throw new IOException("Expected a recommendations list");
        var entries=new LinkedHashMap<String,String>();
        for(Object row:rows) {
            if(!(row instanceof Map<?,?> fields) || !(fields.get("id") instanceof String id)
                    || !id.matches("[a-z0-9_-]{1,64}"))
                throw new IOException("Invalid recommendation at position "+(entries.size()+1));
            Object description=fields.get("description");
            if(description!=null && !(description instanceof String))
                throw new IOException("Expected a description string for "+id);
            if(entries.putIfAbsent(id,Objects.toString(description,""))!=null)
                throw new IOException("Duplicate recommendation: "+id);
        }
        return new Recommendations(file,entries);
    }

    void warnMissing(Set<String> installed,Logger logger) {
        for(String id:entries.keySet())
            if(!installed.contains(id)) logger.warning("Recommended song is unavailable: "+id);
    }

    private void save(LinkedHashMap<String,String> next) throws IOException {
        var rows=new ArrayList<Map<String,String>>();
        next.forEach((id,description)->{
            var row=new LinkedHashMap<String,String>();
            row.put("id",id);
            if(!description.isBlank()) row.put("description",description);
            rows.add(row);
        });
        var yaml=new YamlConfiguration();
        yaml.set("recommendations",rows);
        Path temp=Files.createTempFile(file.getParent(),"recommendations-", ".tmp");
        try {
            Files.writeString(temp,yaml.saveToString());
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            entries=Collections.unmodifiableMap(next);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void command(CommandSender sender,Lang lang,Set<String> installed,String[] args) throws IOException {
        String action=args.length>1?args[1].toLowerCase(Locale.ROOT):"list";
        boolean valid=switch(action) {
            case "list","clear" -> args.length<=2;
            case "add","edit" -> args.length>=3;
            case "remove" -> args.length==3;
            case "move" -> args.length==4;
            default -> false;
        };
        if(!valid) {
            sender.sendMessage(lang.text("recommend.usage"));
            return;
        }
        if(action.equals("list")) {
            sender.sendMessage(lang.text("recommend.list","count",entries.size()));
            int position=0;
            for(var entry:entries.entrySet()) {
                String id=entry.getKey();
                sender.sendMessage(lang.text("recommend.row","position",++position,"id",id,
                        "status",installed.contains(id)?"":lang.text("recommend.missing"),
                        "description",entry.getValue()));
            }
            return;
        }
        if(action.equals("clear")) {
            save(new LinkedHashMap<>());
            sender.sendMessage(lang.text("recommend.clear"));
            return;
        }
        String id=args[2];
        if(action.equals("add")) {
            if(!installed.contains(id)) {
                sender.sendMessage(lang.text("recommend.unknown","id",id));
                return;
            }
            if(entries.containsKey(id)) {
                sender.sendMessage(lang.text("recommend.duplicate","id",id));
                return;
            }
        } else if(!entries.containsKey(id)) {
            sender.sendMessage(lang.text("recommend.absent","id",id));
            return;
        }

        var next=new LinkedHashMap<>(entries);
        switch(action) {
            case "add","edit" -> next.put(id,String.join(" ",Arrays.copyOfRange(args,3,args.length)).strip());
            case "remove" -> next.remove(id);
            case "move" -> {
                int position;
                try { position=Integer.parseInt(args[3]); }
                catch(NumberFormatException e) { position=0; }
                if(position<1 || position>entries.size()) {
                    sender.sendMessage(lang.text("recommend.position","count",entries.size()));
                    return;
                }
                var order=new ArrayList<>(entries.keySet());
                order.remove(id);
                order.add(position-1,id);
                next.clear();
                for(String key:order) next.put(key,entries.get(key));
            }
        }
        save(next);
        sender.sendMessage(lang.text("recommend."+action,"id",id));
    }

    List<String> complete(Set<String> installed,String[] args) {
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        if(args.length==2) return ACTIONS.stream().filter(s->s.startsWith(prefix)).toList();
        if(args.length!=3) return List.of();
        return switch(args[1].toLowerCase(Locale.ROOT)) {
            case "add" -> installed.stream().filter(id->id.startsWith(prefix) && !entries.containsKey(id)).toList();
            case "remove","edit","move" -> entries.keySet().stream().filter(id->id.startsWith(prefix)).toList();
            default -> List.of();
        };
    }
}
