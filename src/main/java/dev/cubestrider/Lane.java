package dev.cubestrider;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.*;
import dev.cubestrider.Chart.Note;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import java.util.*;
import static dev.cubestrider.Chart.*;

final class Lane {
    final Song song;
    final int index;
    private final World world;
    private final int z;
    Location demoEye;
    final Timeline timeline;
    final List<Watch> viewers=new ArrayList<>();
    private final org.bukkit.util.BoundingBox bounds;
    final StageLights lights;
    private final List<ParticlePath.Emitter> emitters=new ArrayList<>();
    final PlayerActions actions;
    private final Map<Pos,BlockData> current = new HashMap<>();
    final Map<Integer,GlideRing> rings=new HashMap<>();
    private final Map<Integer,List<Event>> previews=new HashMap<>();
    private final Set<Event> revealed=new HashSet<>();
    private final Iterator<Map.Entry<Pos,BlockData>> building;
    private record Change(Pos pos, BlockData state) {}
    private final Deque<Change> changes=new ArrayDeque<>();
    private boolean restoringStart;

    Lane(World world, int index, Song song) {
        this(world,index,song,PlayerActions::setPlaceOn);
    }

    Lane(World world,int index,Song song,java.util.function.BiConsumer<org.bukkit.inventory.ItemStack,Set<Material>> setPlaceOn) {
        actions=new PlayerActions(this,setPlaceOn);
        this.world = world;
        this.index = index;
        this.song = song;
        timeline=new Timeline(song.chart());
        lights=new StageLights(this);
        z = STRIDE*index;
        bounds=org.bukkit.util.BoundingBox.of(song.chart().notes().isEmpty()?surface(0,0,0):spawn(song.chart().notes().getFirst()),1,1,1);
        var notes=song.chart().notes();
        for(int i=0;i<notes.size();i++) {
            Note note=notes.get(i);
            Location center=spawn(note);
            bounds.union(center);
            if(!note.ring()) continue;
            double[] normal=note.condition().normal();
            var direction=normal==null ? center.toVector().subtract(spawn(notes.get(i-1)).toVector())
                    : new org.bukkit.util.Vector(normal[0],normal[1],normal[2]);
            rings.put(i,new GlideRing(center,note.radius(),direction));
        }
        bounds.expand(32,24,32);
        building = song.scene().entrySet().iterator();
        for(var n:song.chart().notes()) if(n.condition()!=null && n.condition().type().endsWith("_block"))
            current.put(Pos.at(n.condition().pos()),null);
        // null means the state of this coordinate on disk has not been checked yet.
        for (Event e : song.chart().events()) {
            if(e.block()!=null) current.put(Pos.at(e.pos()),null);
            if(e.preview()!=null) previews.computeIfAbsent(e.preview(),k->new ArrayList<>()).add(e);
        }
    }

    // Short turns let the scheduler rotate lanes even during a large initial build.
    static final int BATCH_SIZE=32;
    boolean prepare(long deadline) {
        for(int i=0;i<BATCH_SIZE;i++) {
            if(System.nanoTime()-deadline>=0) return false;
            if(building.hasNext()) {
                var entry=building.next();
                set(entry.getKey(),entry.getValue());
                continue;
            }
            if(!restoringStart) {
                planSeek(0,null);
                restoringStart=true;
            }
            if(changes.isEmpty()) return true;
            applyChange();
        }
        return restoringStart && changes.isEmpty();
    }

    void release() {
        emitters.clear();
        timeline.seek(0);
        revealed.clear();
        changes.clear();
        restoringStart=false;
    }

    boolean allowsView(Location loc) {
        return loc.getWorld()==world
                && loc.getY()>world.getMinHeight() && loc.getY()<world.getMaxHeight()
                && bounds.contains(loc.getX(),loc.getY(),loc.getZ());
    }

    void particle(Player runner,Particle type,double x,double y,double z,int count,double dx,double dy,double dz,double speed,Object data) {
        runner.spawnParticle(type,x,y,z,count,dx,dy,dz,speed,data);
        for(int i=0;i<viewers.size();i++) viewers.get(i).player.spawnParticle(type,x,y,z,count,dx,dy,dz,speed,data);
    }

    // Distant world-space curves can extend beyond the normal particle clipping distance.
    void pathParticle(Player runner,Particle type,double x,double y,double z,double dx,double dy,double dz,double speed,Object data) {
        runner.spawnParticle(type,x,y,z,0,dx,dy,dz,speed,data,true);
        for(Watch viewer:viewers) viewer.player.spawnParticle(type,x,y,z,0,dx,dy,dz,speed,data,true);
    }

    Location surface(double x,double y,double localZ) {
        return new Location(world,x+.5,FLOOR+y+1,z+localZ+.5);
    }

    Location spawn(Note note) {
        int[] p=note.pos();
        Location result=surface(p[0],p[1],p[2]);
        result.setYaw(note.yaw());
        result.setPitch(note.pitch()==null?23:note.pitch());
        return result;
    }

    boolean on(Note n, Location loc) {
        return world==loc.getWorld() && n.contains(loc.getX()-.5, loc.getY()-FLOOR-1,loc.getZ()-z-.5);
    }

    // Paper exposes collision boxes in block-local coordinates. Only the target's
    // top face can support a landing, even when a neighbouring block is solid.
    boolean supports(Note note,BoundingBox feet,double y) {
        int[] p=note.pos();
        int blockX=p[0],blockY=FLOOR+p[1],blockZ=z+p[2];
        double epsilon=1e-7;
        if(Math.abs(y-(blockY+1))>epsilon) return false;
        var block=world.getBlockAt(blockX,blockY,blockZ);
        for(var box:block.getCollisionShape().getBoundingBoxes()) {
            if(Math.abs(box.getMaxY()-1)>epsilon) continue;
            if(feet.getMaxX()-blockX>box.getMinX()+epsilon && feet.getMinX()-blockX<box.getMaxX()-epsilon
                    && feet.getMaxZ()-blockZ>box.getMinZ()+epsilon && feet.getMinZ()-blockZ<box.getMaxZ()-epsilon)
                return true;
        }
        return false;
    }

    private void set(Pos p,BlockData data) {
        var block=world.getBlockAt(p.x(),FLOOR+p.y(),z+p.z());
        if (data==null) {
            if(!block.getType().isAir()) block.setType(Material.AIR,false);
        }
        else if (!block.getBlockData().equals(data)) block.setBlockData(data,false);
    }

    // Seek by folding the block timeline, skipping expired particles and intermediate writes.
    void seek(int ms) {
        seek(ms,null);
    }

    void seek(int ms,Attempt attempt) {
        planSeek(ms,attempt);
        while(!changes.isEmpty()) applyChange();
    }

    private void planSeek(int ms,Attempt attempt) {
        emitters.clear();
        changes.clear();
        timeline.seek(ms);
        lights.clear();
        revealed.clear();
        var target=new HashMap<Pos,BlockData>();
        int noteIndex=1;
        for(Event e:song.chart().events()) {
            if(e.ms()>ms) break;
            if(e.block()==null || (attempt!=null && !attempt.shouldRestore(e))) continue;
            noteIndex=restoreInteractions(target,noteIndex,e.ms(),attempt);
            if(e.trigger()==null || e.ms()<ms || !e.signal().equals("jump"))
                target.put(Pos.at(e.pos()),song.states().get(e.block()));
        }
        restoreInteractions(target,noteIndex,ms,attempt);
        current.forEach((p,state)->{
            var next=target.get(p);
            if(state==null || state!=next) changes.addLast(new Change(p,next));
        });
        target.forEach((p,state)->{ if(!current.containsKey(p)) changes.addLast(new Change(p,state)); });
    }

    private int restoreInteractions(Map<Pos,BlockData> target,int index,int ms,Attempt attempt) {
        var notes=song.chart().notes();
        while(index<notes.size() && notes.get(index).ms()<ms) {
            var n=notes.get(index++);
            var q=n.condition();
            if(n.optional() || q==null) continue;
            if(n.independent() && attempt!=null && !attempt.activated(index-1)) continue;
            if(q.type().equals("place_block")) target.put(Pos.at(q.pos()),song.states().get(q.block()));
            if(q.type().equals("break_block")) target.put(Pos.at(q.pos()),Material.AIR.createBlockData());
        }
        return index;
    }

    private void applyChange() {
        Change change=changes.getFirst();
        Pos p=change.pos();
        BlockData state=change.state();
        set(p,state==null?song.scene().get(p):state);
        if(state==null) current.remove(p);
        else current.put(p,state);
        changes.removeFirst();
    }

    // A quick runner can be several beats ahead on optional pads. Reveal
    // the whole footprint once and consume its scheduled write later.
    void preview(int next,int ms) {
        for(int i=next;i<=next+1;i++) {
            for(Event e:previews.getOrDefault(i,List.of())) {
                if(e.ms()<=ms || !revealed.add(e)) continue;
                Pos p=Pos.at(e.pos());
                BlockData data=song.states().get(e.block());
                change(p,data);
            }
        }
    }

    boolean visible(Event event,int ms) {
        return event.ms()<=ms || revealed.contains(event);
    }

    void jump(int index,int ms,Player player) {
        timeline.signal(index,"jump",ms,e->actions.apply(this,player,e));
    }

    void trigger(int index,int ms) { timeline.signal(index,"contact",ms); }

    void change(Pos pos,BlockData data) {
        set(pos,data);
        recordPlacement(pos,data);
    }

    // Vanilla already wrote this block. Track it for retries without overwriting its orientation.
    void recordPlacement(Pos pos,BlockData data) {
        current.put(pos,data);
        actions.blockChanged(pos);
    }

    Set<Material> supportMaterials(Pos dest) {
        var allowed=EnumSet.noneOf(Material.class);
        for(var face:List.of(BlockFace.DOWN,BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST,BlockFace.UP)) {
            var pos=new Pos(dest.x()+face.getModX(),dest.y()+face.getModY(),dest.z()+face.getModZ());
            var data=current.getOrDefault(pos,song.scene().get(pos));
            if(data!=null && !data.getMaterial().isAir()) allowed.add(data.getMaterial());
        }
        return allowed;
    }

    boolean at(org.bukkit.block.Block block,int[] pos) {
        return block.getWorld()==world && block.getX()==pos[0] && block.getY()==FLOOR+pos[1] && block.getZ()==z+pos[2];
    }

    boolean inside(Location loc,Condition q) {
        if(loc.getWorld()!=world) return false;
        int[] p={loc.getBlockX(),loc.getBlockY()-FLOOR,loc.getBlockZ()-z};
        for(int i=0;i<3;i++) if(p[i]<Math.min(q.pos()[i],q.to()[i]) || p[i]>Math.max(q.pos()[i],q.to()[i])) return false;
        return true;
    }

    private static final MiniMessage CHAT=MiniMessage.builder().tags(TagResolver.resolver(
            StandardTags.color(),StandardTags.decorations(),StandardTags.reset())).build();

    // On retry the clock resumes at departure, after the checkpoint's contact.
    // Only replay its immediate instructions, never other triggers or earlier cues.
    void remind(Player player,int checkpoint) {
        for(Event e:song.chart().events()) {
            if(e.message()!=null && e.trigger()!=null && e.trigger()==checkpoint && e.signal().equals("contact")
                    && e.ms()==e.anchor(song.chart().notes())) player.sendMessage(CHAT.deserialize(e.message()));
        }
    }

    private int budget;
    void advance(int ms,Player player) {
        budget=160;
        lights.advance(ms);
        timeline.advance(ms,(cue,due)-> {
            if(cue instanceof Decoration d) { lights.spawn(d,ms); return; }
            Event e=(Event)cue;
            if(revealed.remove(e)) return;
            if(e.block()!=null) change(Pos.at(e.pos()),song.states().get(e.block()));
            else if(e.environment()!=null) actions.environment(player,e.environment(),due);
            else if(e.action()!=null) {
                if(demoEye==null || PlayerActions.isStock(e.action())) actions.apply(this,player,e);
            }
            else if(e.message()!=null) player.sendMessage(CHAT.deserialize(e.message()));
            else if(e.path()!=null) {
                if((long)due+e.path().duration()>ms)
                    emitters.add(new ParticlePath.Emitter(this,player,e,due));
            }
            else if(ms-due<150) {
                if(e.sound()!=null) actions.sound(this,player,e);
                else if(budget>=e.count()) {
                    budget-=e.count();
                    SceneEffects.burst(this,player,e);
                }
            }
        });
        if(!emitters.isEmpty()) {
            Location eye=demoEye==null?player.getEyeLocation():demoEye;
            for(var it=emitters.iterator();it.hasNext();) {
                var emitter=it.next();
                if(emitter.expired(ms)) it.remove();
                else if(budget>0) budget-=emitter.draw(this,player,eye,ms,budget);
            }
        }
        actions.updateTime(player,ms);
    }
}
