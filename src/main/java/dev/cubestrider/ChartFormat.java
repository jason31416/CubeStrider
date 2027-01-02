package dev.cubestrider;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;
import static dev.cubestrider.Chart.*;

/** File compatibility and cross-track checks, outside the tick loop. */
final class ChartFormat {
    private static final Gson JSON=new Gson();
    private static final Set<String> EASING=Set.of("linear","smooth","outCubic","inOutSine","step");
    static Chart parse(byte[] bytes) throws IOException {
        var root=JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject();
        int version=root.has("formatVersion")?root.get("formatVersion").getAsInt():1;
        if(version<1 || version>2) throw new IOException("Unsupported chart version "+version);
        if(version==1) LegacyCharts.upgrade(root);
        else {
            if(root.has("events")) for(var e:root.getAsJsonArray("events")) if(e.getAsJsonObject().has("firework"))
                throw new IOException("Use particle for v2 fireworks");
            for(var n:root.getAsJsonArray("notes")) if(n.getAsJsonObject().has("liftTicks"))
                throw new IOException("Use an effect action for v2 levitation");
        }
        if(!root.has("meta")) {
            var meta=new JsonObject();
            for(String key:List.of("id","title","artist","mapper","difficulty","version","icon","hint"))
                if(root.has(key)) meta.add(key,root.remove(key));
            root.add("meta",meta);
        }
        return JSON.fromJson(root,Chart.class);
    }

    record Keys(String map,String score) {}
    static Keys keys(String id,Chart c,byte[] map,String revision) {
        // Dynamic sites must also match: a removed site could otherwise leave a stale block.
        var sites=new TreeSet<String>();
        var gameplay=new ArrayList<Object>();
        for(Note n:c.notes()) {
            gameplay.add(Arrays.asList(n.ms(),n.pos(),n.landing(),n.radius(),n.grace(),n.optional(),n.checkpoint(),n.condition()));
            if(n.condition()!=null && n.condition().type().endsWith("_block")) sites.add(Arrays.toString(n.condition().pos()));
        }
        for(Event e:c.events()) {
            if(e.block()!=null) sites.add(Arrays.toString(e.pos()));
            if(e.block()!=null || e.action()!=null) gameplay.add(Arrays.asList(e.ms(),e.pos(),e.block(),e.trigger(),e.preview(),e.on(),e.action()));
        }
        var crc=new CRC32();
        if(map!=null) crc.update(map);
        crc.update(JSON.toJson(Arrays.asList(c.offset(),sites)).getBytes(StandardCharsets.UTF_8));
        String layout=id+"-map-"+crc.getValue();
        crc.update(JSON.toJson(gameplay).getBytes(StandardCharsets.UTF_8));
        String score=id+"-play-"+crc.getValue();
        if(c.scoreVersion()!=null) score=id+"-"+c.scoreVersion();
        else if(c.formatVersion()<2) score=c.guide().isEmpty()?id:revision;
        return new Keys(layout,score);
    }

    static void validate(Chart c) throws IOException {
        if(c.scoreVersion()!=null && !c.scoreVersion().matches("[a-zA-Z0-9_]{1,64}")) throw new IOException("Invalid scoreVersion");
        environment(c.environment());
        int last=-1;
        var starts=new HashSet<Integer>();
        for(var track:c.tracks()) {
            if(track.ms()<=last || !track.audio().matches("[a-z0-9_-]+[.]ogg")) throw new IOException("Invalid track @"+track.ms());
            starts.add(last=track.ms());
        }
        var notes=c.notes();
        for(int i=0;i<notes.size();i++) {
            Note n=notes.get(i);
            if(n.checkpoint() && !starts.contains(n.ms())) throw new IOException("Missing track for checkpoint @"+n.ms());
            if(n.condition()!=null) {
                Condition q=n.condition();
                if(n.landing()==null || n.checkpoint() || !Set.of("enter","interact","place_block","break_block","ring").contains(q.type()))
                    throw new IOException("Invalid target @"+n.ms());
                if(q.mode()!=null && (!Set.of("free","required").contains(q.mode()) || q.type().equals("enter")
                        || n==notes.getLast()))
                    throw new IOException("Invalid interaction mode "+q.mode()+" @"+n.ms());
                if(n.ring()) {
                    if(i==0 || i+1==notes.size() || n.landing()!=n.ms() || q.block()!=null)
                        throw new IOException("Ring must be an intermediate crossing @"+n.ms());
                    Note prev=notes.get(i-1), next=notes.get(i+1);
                    if((prev.condition()!=null && !prev.ring()) || (next.condition()!=null && !next.ring()))
                        throw new IOException("A glide needs a launch and landing pad @"+n.ms());
                    if(q.deploy()!=null && (prev.ring() || !Set.of("manual","auto").contains(q.deploy())))
                        throw new IOException("Set manual or auto deploy on the first ring @"+n.ms());
                    Pos.at(n.pos());
                    double[] normal=q.normal();
                    if(normal==null && Arrays.equals(prev.pos(),n.pos()))
                        throw new IOException("Cannot infer ring direction @"+n.ms());
                    if(normal!=null && (normal.length!=3 || Arrays.stream(normal).allMatch(v->v==0)
                            || !Double.isFinite(Math.hypot(Math.hypot(normal[0],normal[1]),normal[2]))))
                        throw new IOException("Invalid ring normal @"+n.ms());
                } else Pos.at(q.pos());
                if(q.type().equals("enter")) Pos.at(q.to());
                if(q.type().equals("place_block") && q.block()==null) throw new IOException("Missing placement material");
            }
        }
        for(var d:c.displays()) {
            cue(c,d);
            if(d.keyframes()==null) continue;
            last=-1;
            for(Frame frame:d.keyframes()) {
                if(frame.t()<=last || (last<0 && frame.t()!=0) || !triple(frame.translate()) || !triple(frame.rotation()) || !triple(frame.scale()) ||
                        (frame.easing()!=null && !EASING.contains(frame.easing()))) throw new IOException("Invalid keyframe @"+d.ms());
                last=frame.t();
            }
            if(last!=d.duration()) throw new IOException("Final keyframe must match display duration @"+d.ms());
        }
        for(Event e:c.events()) {
            cue(c,e);
            int types=(e.block()!=null?1:0)+(e.sound()!=null?1:0)+(e.environment()!=null?1:0)+(e.action()!=null?1:0)+(e.message()!=null?1:0);
            if(e.message()!=null && (e.message().isBlank() || e.message().length()>512 || e.space()!=null))
                throw new IOException("Invalid chat message @"+e.ms());
            if(types>1 || types==1 && (e.particle()!=null || e.count()!=0)) throw new IOException("Conflicting event types @"+e.ms());
            if(e.path()!=null) e.path().validate(e);
            if(e.space()!=null && (!Set.of("map","player","note","route").contains(e.space()) || e.block()!=null || e.action()!=null || e.environment()!=null ||
                    (Set.of("note","route").contains(e.space()) && e.trigger()==null))) throw new IOException("Invalid coordinate space @"+e.ms());
            if(types==0 && (e.count()<1 || e.count()>128 || (e.rgb()&0xff000000)!=0 || !Double.isFinite(e.speed()) || e.speed()<0 || e.speed()>5 ||
                    !Double.isFinite(e.spread()) || e.spread()<0 || e.spread()>64 || e.shape()!=null && !Set.of("sphere","ring","point","cloud","line").contains(e.shape())))
                throw new IOException("Invalid particle @"+e.ms());
            if(e.sound()!=null && (!e.sound().matches("[a-z0-9_.:-]+") || e.sound().endsWith(".ogg") && !e.sound().matches("[a-z0-9_-]+[.]ogg") ||
                    e.volume()!=null && !(e.volume()>=0 && e.volume()<=4) || e.pitch()!=null && !(e.pitch()>0 && e.pitch()<=2))) throw new IOException("Invalid sound @"+e.ms());
            environment(e.environment());
            if(e.action()!=null) PlayerActions.validate(e.action());
        }
    }
    private static boolean triple(float[] v) {
        return v!=null && v.length==3 && Float.isFinite(v[0]) && Float.isFinite(v[1]) && Float.isFinite(v[2]);
    }
    private static void environment(Environment e) throws IOException {
        if(e==null) return;
        if(e.time()!=null && (e.time()<0 || e.time()>=24000) || e.weather()!=null && !Set.of("clear","rain").contains(e.weather()))
            throw new IOException("Invalid time or weather");
        if(e.duration()<0 || e.time()==null && (e.duration()>0 || e.easing()!=null)
                || e.easing()!=null && !EASING.contains(e.easing()))
            throw new IOException("Invalid environment time transition");
    }
    private static void cue(Chart c,Cue cue) throws IOException {
        Integer i=cue.trigger();
        if(i==null) {
            if(cue.on()!=null) throw new IOException("Missing trigger @"+cue.ms());
            return;
        }
        if(i<0 || i>=c.notes().size() || !Set.of("jump","contact","hit").contains(cue.signal()) ||
                !cue.signal().equals("jump") && c.notes().get(i).landing()==null || cue instanceof Event && cue.ms()<cue.anchor(c.notes()))
            throw new IOException("Invalid trigger @"+cue.ms());
    }
}
