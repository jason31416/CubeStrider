package dev.cubestrider;

import net.kyori.adventure.nbt.BinaryTagIO;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import java.io.*;
import java.nio.file.*;
import java.util.*;

record Chart(Meta meta, double bpm, int[] offset, List<Note> notes, List<Event> events,
             List<Waypoint> guide, List<Decoration> displays, int duration, int formatVersion,
             Environment environment, String scoreVersion, List<Track> tracks) {
    record Meta(String id, String title, String artist, String mapper, String difficulty,
                String version, String icon, String hint) {}
    Chart(String title,String artist,double bpm,int[] offset,List<Note> notes,List<Event> events,
          List<Waypoint> guide,List<Decoration> displays) {
        this(new Meta(null,title,artist,null,null,null,null,null),bpm,offset,notes,events,guide,displays,0,0,null,null,null);
    }
    Chart {
        notes=List.copyOf(notes);
        events=events==null?List.of():events.stream().sorted(Comparator.comparingInt(Event::ms)).toList();
        if(tracks==null) tracks=notes.stream().filter(n->n.audio()!=null).map(n->new Track(n.ms(),n.audio())).toList();
        else tracks=List.copyOf(tracks);
        guide = guide == null ? List.of() : List.copyOf(guide);
        displays = displays == null ? List.of() : displays.stream().sorted(Comparator.comparingInt(Decoration::ms)).toList();
    }
    record Waypoint(int ms, int[] pos, boolean jump, double velocity, boolean stop,
                    String section, String kind, boolean optional) {
        Waypoint(int ms,int[] pos,boolean jump,double velocity) {
            this(ms,pos,jump,velocity,false,null,null,false);
        }
    }
    // Insert authored ring centers even for charts with a sparse or omitted guide.
    List<Waypoint> routeGuide() {
        if(notes.stream().noneMatch(Note::ring)) return guide;
        var path=new TreeMap<Integer,Waypoint>();
        for(Waypoint point:guide) path.put(point.ms(),point);
        for(int i=0;i<notes.size();i++) {
            Note n=notes.get(i);
            if(n.condition()!=null && !n.ring()) continue;
            boolean launch=i+1<notes.size() && notes.get(i+1).ring();
            boolean landing=i>0 && notes.get(i-1).ring();
            if(guide.isEmpty() || landing || launch) {
                if(n.landing()!=null && n.landing()<n.ms())
                    path.putIfAbsent(n.landing(),new Waypoint(n.landing(),n.pos(),false,0));
                path.putIfAbsent(n.ms(),new Waypoint(n.ms(),n.pos(),i+1<notes.size(),0));
            }
            if(launch || n.ring()) {
                Waypoint old=path.get(n.ms());
                path.put(n.ms(),new Waypoint(n.ms(),n.pos(),false,0,old!=null && old.stop(),
                        old==null?null:old.section(),"glide",n.optional()));
            }
        }
        return List.copyOf(path.values());
    }
    record Environment(Integer time,String weather,int duration,String easing) {
        Environment(Integer time,String weather) { this(time,weather,0,null); }
    }
    static float ease(float t,String easing) {
        return switch(easing==null?"linear":easing) {
            case "smooth" -> t*t*(3-2*t);
            case "outCubic" -> 1-(1-t)*(1-t)*(1-t);
            case "inOutSine" -> (float)((1-Math.cos(t*Math.PI))/2);
            case "step" -> t<1?0:1;
            default -> t;
        };
    }
    record Track(int ms,String audio) {}
    record Frame(int t,float[] translate,float[] rotation,float[] scale,String easing) {}
    interface Cue {
        int ms();
        Integer trigger();
        String on();
        default String signal() { return on()==null?"contact":on(); }
        default int anchor(List<Note> notes) {
            Note note=notes.get(trigger());
            return signal().equals("jump")?note.ms():note.landing();
        }
    }
    record Decoration(int ms,int duration,int[] pos,String block,float[] scale,float rise,float angle,float yaw,
                      Integer trigger,float[] shift,float[] slide,int delay,int travel,String on,List<Frame> keyframes) implements Cue {}
    static final int FLOOR = 96, STRIDE = 2048;
    record Pos(int x, int y, int z) {
        static Pos at(int[] p) {
            if (p == null || p.length != 3 || Math.abs((long)p[0]) > 4096 || p[1] < -150 || p[1] > 210 || Math.abs((long)p[2]) > 500)
                throw new IllegalArgumentException("Position out of bounds " + Arrays.toString(p));
            return new Pos(p[0],p[1],p[2]);
        }
    }
    record Condition(String type,int[] pos,int[] to,String block,String mode,double[] normal,String deploy) {
        Condition(String type,int[] pos,int[] to,String block,String mode) {
            this(type,pos,to,block,mode,null,null);
        }
        Condition {
            // Gson omits null fields. Keep the original gameplay key for ordered charts.
            if("ordered".equals(mode)) mode=null;
        }
    }
    record Note(int ms, int[] pos, double radius, String audio, float yaw,Integer landing,int grace,boolean optional,
                Condition condition,@com.google.gson.annotations.SerializedName("checkpoint") Boolean savePoint,Float pitch) {
        Note(int ms,int[] pos,double radius,String audio,float yaw,Integer landing,int grace,boolean optional) {
            this(ms,pos,radius,audio,yaw,landing,grace,optional,null,null,null);
        }
        Note(int ms,int[] pos,double radius,String audio,float yaw,Integer landing) { this(ms,pos,radius,audio,yaw,landing,0,false); }
        Note(int ms,int[] pos,double radius,String audio,float yaw) { this(ms,pos,radius,audio,yaw,null); }
        double bottom() { return ring() ? pos[1]-radius : pos[1]; }
        boolean ring() { return condition!=null && "ring".equals(condition.type()); }
        boolean independent() { return condition!=null && !ring() && condition.mode()!=null; }
        boolean blocksRoute() {
            if(condition!=null && condition.mode()!=null) return "required".equals(condition.mode());
            return ring() || !optional;
        }
        boolean checkpoint() { return savePoint!=null?savePoint:audio!=null; }
        int earlyWindow(int window) { return Math.max(window,grace); }
        int lateWindow(int window,int limit) { return optional?earlyWindow(window):Math.min(earlyWindow(window),limit); }
        boolean contains(double x, double y, double z) {
            return Math.abs(y-pos[1]) < .02 && Math.abs(x-pos[0]) <= radius && Math.abs(z-pos[2]) <= radius;
        }
    }
    record Event(int ms, int[] pos, String block, int rgb, int count, Integer trigger, Integer preview,
                 String on,String particle,String shape,String space,double speed,double spread,
                 String sound,Float volume,Float pitch,Environment environment,Action action,String message,
                 ParticlePath path) implements Cue {
        Event(int ms,int[] pos,String block,int rgb,int count,Integer trigger,Integer preview,
              String on,String particle,String shape,String space,double speed,double spread,
              String sound,Float volume,Float pitch,Environment environment,Action action,String message) {
            this(ms,pos,block,rgb,count,trigger,preview,on,particle,shape,space,speed,spread,
                    sound,volume,pitch,environment,action,message,null);
        }
        boolean relative() { return "player".equals(space); }
    }
    record Action(String type,String effect,int ticks,int amplifier,double[] vector,String item,int amount) {}
    record Song(String id, Chart chart, Map<Pos,BlockData> scene, Map<String,BlockData> states, Pack pack, String revision,
                String mapKey,String scoreKey) {
        Song(String id,Chart chart,Map<Pos,BlockData> scene,Map<String,BlockData> states,Pack pack,String revision) {
            this(id,chart,scene,states,pack,revision,revision,revision);
        }
    }

    // Only the palette needs Bukkit. Read, validate, decompress and build
    // the audio ZIP off-thread, then resolve block states on the server thread.
    record Prepared(String id,Chart chart,Map<Pos,String> scene,Set<String> blocks,Pack pack,String revision,String mapKey,String scoreKey) {
        Song resolve(Song current) {
            if(current!=null && current.revision().equals(revision)) {
                if(current.pack().path().equals(pack.path())) return current;
                return new Song(id,current.chart(),current.scene(),current.states(),pack,revision,mapKey,scoreKey);
            }
            Map<String,BlockData> states=new HashMap<>();
            for(String key:blocks) states.put(key,state(key));
            for(Event e:chart.events()) {
                if(e.particle()!=null) SceneEffects.particle(e);
                if(e.action()!=null && PlayerActions.isStock(e.action())) PlayerActions.material(e.action().item());
            }
            for(Note n:chart.notes()) if(n.condition()!=null && n.condition().block()!=null) {
                var material=org.bukkit.Material.matchMaterial(n.condition().block());
                if(material==null || !material.isBlock() || material.isAir()) throw new IllegalArgumentException("Invalid interaction block");
                if(n.condition().type().equals("place_block")) PlayerActions.material(n.condition().block());
                states.putIfAbsent(n.condition().block(),material.createBlockData());
            }
            Map<Pos,BlockData> world=new LinkedHashMap<>();
            if(current!=null && current.mapKey().equals(mapKey))
                return new Song(id,chart,current.scene(),states,pack,revision,mapKey,scoreKey);
            scene.forEach((pos,key)->world.put(pos,states.get(key)));
            return new Song(id,chart,world,states,pack,revision,mapKey,scoreKey);
        }
    }

    static Song load(Path dir) throws IOException { return read(dir).resolve(null); }

    static Prepared read(Path dir) throws IOException { return read(dir,null); }

    static Prepared read(Path dir,Path cache) throws IOException { return ChartSource.read(dir,cache,null,Map.of()); }

    static Prepared prepare(Path dir,Path cache,Song previous,String id,byte[] json,Chart c) throws IOException {
        ChartFormat.validate(c);
        if (c.meta.title == null || c.meta.title.isBlank() || c.notes.size()<2 || c.notes.getFirst().ms != 0 || !c.notes.getFirst().checkpoint()
                || c.notes.getLast().checkpoint()) throw new IOException("Start track and finish required");
        int last = -1;
        for (Note n : c.notes) {
            Pos.at(n.pos);
            if(n.optional && (n.checkpoint() || n==c.notes.getLast() || n.landing==null)) throw new IOException("Invalid optional target @"+n.ms);
            if(last>=0 && (n.landing!=null)!=(c.notes.getLast().landing!=null)) throw new IOException("Missing landing time @"+n.ms);
            if(n.landing!=null && (n.landing<=last || n.landing>n.ms)) throw new IOException("Landing time out of range @"+n.ms);
            if (n.ms <= last || n.radius<=0 || n.radius>32 || (n.audio!=null && !n.audio.matches("[a-zA-Z0-9_-]+[.]ogg")))
                throw new IOException("Invalid note @"+n.ms);
            last = n.ms;
        }
        last=-1;
        for (Waypoint point : c.guide) {
            Pos.at(point.pos);
            if (point.ms<=last) throw new IOException("Guide times must increase @"+point.ms);
            last=point.ms;
        }
        if (!c.guide.isEmpty() && c.guide.getLast().jump) throw new IOException("Guide ends without a landing");
        Set<String> blocks = new HashSet<>();
        for(Decoration d:c.displays) {
            Pos.at(d.pos);
            if(d.duration<=0 || (d.keyframes==null && (d.scale==null || d.scale.length!=3))) throw new IOException("Invalid display @"+d.ms);
            if((d.slide!=null && d.slide.length!=3) || (d.shift!=null && d.shift.length!=3)
                    || d.delay<0 || d.travel<0) throw new IOException("Invalid triggered animation @"+d.ms);
            blocks.add(d.block);
        }
        for (Event e : c.events) {
            Pos.at(e.pos);
            if(e.preview!=null && (e.preview<0 || e.preview>=c.notes.size() || e.trigger!=null || e.block==null))
                throw new IOException("Invalid preview target @"+e.ms);
            if (e.block != null) blocks.add(e.block);
        }
        Path map=dir.resolve("map.schem");
        var crc=new java.util.zip.CRC32();
        crc.update(json);
        if(Files.isSymbolicLink(map)) throw new IOException("Invalid map path");
        byte[] data=Files.exists(map)?Files.readAllBytes(map):null;
        if(data!=null) crc.update(data);
        String revision=id+"-"+crc.getValue();
        var keys=ChartFormat.keys(id,c,data,revision);
        // Reuse the immutable static scene. No Bukkit objects are dereferenced on the I/O thread.
        var scene=data==null || previous!=null && previous.mapKey().equals(keys.map())
                ?Map.<Pos,String>of():c.readScene(data,blocks);
        return new Prepared(id,c,scene,blocks,Pack.build(dir,c,id,cache),revision,keys.map(),keys.score());
    }

    private static BlockData state(String key) {
        return Bukkit.createBlockData(key.contains(":") ? key : "minecraft:"+key);
    }

    private static boolean isAir(String key) {
        if(key==null) return false;
        return switch(key) {
            case "minecraft:air","minecraft:cave_air","minecraft:void_air","air","cave_air","void_air" -> true;
            default -> false;
        };
    }

    private Map<Pos,String> readScene(byte[] file,Set<String> blocks) throws IOException {
        Map<Pos,String> scene = new LinkedHashMap<>();
        Pos origin = Pos.at(offset);
        var root = BinaryTagIO.reader(128L<<20).read(new ByteArrayInputStream(file),BinaryTagIO.Compression.GZIP);
        if (root.getInt("Version")!=2) throw new IOException("Expected Sponge schematic v2");
        int w=root.getShort("Width"), h=root.getShort("Height"), l=root.getShort("Length");
        byte[] data = root.getByteArray("BlockData");
        if (w<=0 || l<=0 || h<=0 || (long)w*h*l>data.length) throw new IOException("Invalid map dimensions");
        var palette = root.getCompound("Palette");
        Map<Integer,String> types = new HashMap<>();
        for (String key : palette.keySet()) {
            blocks.add(key);
            types.put(palette.getInt(key),key);
        }
        boolean zeroAir=isAir(types.get(0));
        int index=0;
        for (int y=0;y<h;y++) for(int z=0;z<l;z++) for(int x=0;x<w;x++) {
            if(zeroAir && index<data.length && data[index]==0) {index++;continue;}
            int value=0,shift=0,b;
            do {
                if (index >= data.length || shift>=28) throw new IOException("Corrupt BlockData");
                b=data[index++]&255;
                value |= (b&127)<<shift;
                shift+=7;
            } while (b>=128);
            var block = types.get(value);
            if (block==null) throw new IOException("Missing palette entry "+value);
            if (!isAir(block)) scene.put(Pos.at(new int[]{origin.x+x,origin.y+y,origin.z+z}),block);
        }
        if (index!=data.length) throw new IOException("Trailing BlockData");
        return scene;
    }
}
