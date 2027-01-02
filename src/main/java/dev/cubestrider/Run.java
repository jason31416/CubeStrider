package dev.cubestrider;

import org.bukkit.*;
import dev.cubestrider.Chart.Note;
import org.bukkit.entity.Player;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static dev.cubestrider.Chart.*;

final class Run {
    final Player player;
    final Lane lane;
    final Location home;
    private final Attempt attempt;
    private final List<Note> notes;
    private final Consumer<Attempt.Score> save;
    private final Guide guide;
    private final AudioMix audio;
    final TimingMeter timing;
    final Lang lang;
    final Autoplay demo;
    private int generation;
    int generation() { return generation; }
    boolean finished() { return finishedAt!=-1; }

    private int lastContact=-1;
    private int glideLanding=-1;
    private boolean autoDeploy;
    private long previousMove=-1;
    private Location edgeTakeoff;
    private int audioIndex=-1;
    private long finishedAt=-1;
    private boolean teleportFailed;
    private final Set<String> sounds=new HashSet<>();

    Run(Player p,Lane lane,Lang lang,AudioMix audio,Consumer<Attempt.Score> save) {
        this(p,lane,lang,audio,save,null);
    }
    Run(Player p,Lane lane,Lang lang,AudioMix audio,Consumer<Attempt.Score> save,org.bukkit.plugin.Plugin autoplay) {
        this.lang=lang;
        this.audio=audio;
        player=p;
        home=p.getLocation();
        this.lane=lane;
        this.save=save;
        timing=new TimingMeter(p,lang,lane.song);
        notes=lane.song.chart().notes();
        attempt=new Attempt(notes);
        guide=new Guide(lane,p);
        demo=autoplay==null?null:new Autoplay(this,autoplay);
        if(demo!=null) timing.demo();
    }

    int elapsed(long now) { return attempt.elapsed(now); }
    Attempt.Score score() { return attempt.score(); }
    int maxPoints() { return attempt.maxPoints(); }
    boolean started() { return attempt.running(); }
    int nextMusic() {
        var tracks=lane.song.chart().tracks();
        return audioIndex+1<tracks.size()?tracks.get(audioIndex+1).ms():-1;
    }

    Location runnerLocation() { return demo==null?player.getLocation():demo.feet(); }
    org.bukkit.entity.Entity camera() { return demo==null?player:demo.camera(); }
    void stop() {
        try { stopMedia(); } finally { if(demo!=null) demo.close(); }
    }
    void stopMedia() {
        for(Watch w:lane.viewers) w.stopSounds();
        lane.lights.clear();
        lane.actions.clear(player);
        timing.hide();
        for(String sound:sounds) player.stopSound(sound,SoundCategory.RECORDS);
        sounds.clear();
        audioIndex=-1;
    }

    int checkpoint() { return notes.indexOf(attempt.start()); }
    boolean retry(boolean restart) {
        if(demo!=null) return demo.seek(restart?0:checkpoint(),CubeStrider.now());
        return retry(restart,false);
    }
    private boolean retry(boolean restart,boolean fell) {
        stop();
        player.getInventory().setHeldItemSlot(4);
        attempt.reset(restart,fell);
        lane.seek(attempt.start().ms(),attempt);
        if(!spawn()) return false;
        lane.remind(player,attempt.next());
        return true;
    }

    // Lane.prepare has already restored the start blocks across multiple ticks.
    boolean enter() {
        if(demo!=null) return demo.seek(0,CubeStrider.now());
        attempt.reset(true);
        return spawn();
    }

    void resetDemo(int index) {
        attempt.demoSeek(index);
        lane.actions.restore(player,lane.song.chart(),attempt.start().ms(),false);
        guide.rewind(attempt.start().ms());
        timing.reset(attempt);
        lastContact=index;
        generation++;
        finishedAt=-1;
    }
    void startDemo(long now) {
        attempt.demoStart(now);
        startMusic(attempt.start());
    }
    int nextTarget() { return attempt.next(); }
    boolean pendingDemo(int index) {
        return index==attempt.next() || attempt.available(index);
    }
    void demoContact(int index,long now) {
        Note n=notes.get(index);
        if(n.independent()) activate(index,now);
        else if(n.landing()!=null) target(index,now);
        else {
            attempt.demoTakeoff(index);
            guide.hit(n,now);
            timing.judge(Attempt.Result.PERFECT,0,0);
            if(index==notes.size()-1) finish(now);
        }
    }
    boolean drawDemo(long now,int ms) {
        syncMusic(ms);
        lane.advance(ms,player);
        timing.show(now,ms,attempt.score().points(),attempt.maxPoints());
        if(finished()) {
            guide.animate(now);
            return ms<lane.song.chart().duration() || now-finishedAt<1000;
        }
        lane.preview(attempt.next(),ms);
        guide.draw(ms,true,now,attempt.next());
        guide.interactions(attempt,ms);
        return true;
    }
    private boolean spawn() {
        clearEdgeTakeoff();
        teleportFailed=!player.teleport(lane.spawn(attempt.start()));
        if(teleportFailed) return false;
        player.setVelocity(new Vector());
        player.setFallDistance(0);
        lane.actions.restore(player,lane.song.chart(),attempt.start().ms(),attempt);
        lastContact=attempt.next();
        prepareGlide(lastContact);
        generation++;
        timing.reset(attempt);
        guide.rewind(attempt.start().ms());
        finishedAt=-1;
        return true;
    }

    void jump(Location from,long now) {
        if(demo!=null || teleportFailed || finishedAt!=-1) return;
        boolean wasRunning=attempt.running();
        boolean scoresLandings=notes.getLast().landing()!=null;
        if(wasRunning) {
            // Paper's jump event can still reference a move from before the last small descent.
            Location takeoff=scoresLandings?player.getLocation():from;
            boolean fromEdge=edgeTakeoff!=null && edgeTakeoff.getWorld()==takeoff.getWorld()
                    && edgeTakeoff.distanceSquared(takeoff)<1e-12;
            clearEdgeTakeoff();
            if(!fromEdge) land(takeoff,now);
            if(attempt.running() && lastContact>=0 && !notes.get(lastContact).ring() && (fromEdge || lane.on(notes.get(lastContact),takeoff)))
                lane.jump(lastContact,attempt.elapsed(now),player);
        }
        if(finishedAt!=-1 || (wasRunning && scoresLandings)) return;
        for(int i=attempt.next();i<notes.size()-1;i++) {
            Note n=notes.get(i);
            if(lane.on(n,from)) {
                int before=attempt.score().miss();
                var result=attempt.jump(i,now);
                if(!attempt.running()) return;
                startMusic(n);
                lane.jump(i,attempt.elapsed(now),player);
                if(result!=Attempt.Result.IGNORED) feedback(n,result,now,n.ms(),before);
                return;
            }
            if(n.checkpoint()) break;
        }
    }

    private void startMusic(Note checkpoint) {
        if(!checkpoint.checkpoint() || audioIndex>=0) return;
        player.clearTitle();
        timing.started();
        var tracks=lane.song.chart().tracks();
        while(audioIndex+1<tracks.size() && tracks.get(audioIndex+1).ms()<checkpoint.ms()) audioIndex++;
        syncMusic(checkpoint.ms());
    }

    private void play(Track track) {
        String sound=Pack.musicKey(lane.song.id(),track);
        sounds.add(sound);
        if(audio.music>0) player.playSound(player,sound,SoundCategory.RECORDS,audio.music/100f,1f);
        for(Watch w:lane.viewers) w.music(sound);
    }

    /** Called for non-teleport movement; rotation-only packets have identical coordinates. */
    void moved(Location from,Location to,long now) {
        if(demo!=null || teleportFailed || finishedAt!=-1 || from.getWorld()!=to.getWorld()) return;
        double dx=to.getX()-from.getX(),dy=to.getY()-from.getY(),dz=to.getZ()-from.getZ();
        if(dx==0 && dy==0 && dz==0) return;
        clearEdgeTakeoff();
        if(!attempt.running() && dx*dx+dy*dy+dz*dz>1e-8 && attempt.startOnMovement(now)) startMusic(attempt.start());
        if(glideLanding>=0 && attempt.running()) {
            if(player.isGliding()) {
                autoDeploy=false;
                crossRings(from,to,now);
            }
            previousMove=now;
        }
        if(dy<0 && player.isOnGround()) ground(to,now);
    }

    private void clearEdgeTakeoff() {
        edgeTakeoff=null;
    }

    void teleported() {
        clearEdgeTakeoff();
        previousMove=-1;
    }

    private void prepareGlide(int pad) {
        if(demo!=null || lane.rings.isEmpty()) return;
        previousMove=-1;
        int first=pad+1;
        boolean launch=first<notes.size() && notes.get(first).ring();
        lane.actions.wings(player,launch);
        autoDeploy=launch && "auto".equals(notes.get(first).condition().deploy());
        glideLanding=-1;
        if(launch) {
            glideLanding=first;
            while(notes.get(glideLanding).ring()) glideLanding++;
        }
    }

    private void crossRings(Location from,Location to,long now) {
        long start=previousMove<0 ? now : previousMove;
        double last=-1;
        for(int i=attempt.next();i<glideLanding;i++) {
            double fraction=lane.rings.get(i).crossing(from,to);
            if(fraction>=0 && fraction>last) {
                target(i,start+Math.round((now-start)*fraction));
                last=fraction;
            } else if(notes.get(i).blocksRoute()) break;
        }
    }

    void ground(Location to,long now) {
        if(demo!=null || finishedAt!=-1 || !attempt.running() || notes.getLast().landing()==null) return;
        int at=attempt.elapsed(now);
        int i=touchedPad(to,at,null);
        if(i>=0) {
            target(i,now);
            return;
        }
        // Minecraft resolves Y before X/Z. During PlayerMoveEvent Paper restores
        // the pre-move position, while getFrom() may be an older event sample.
        var contact=player.getLocation();
        if(contact.getWorld()!=to.getWorld() || contact.getY()<=to.getY()) return;
        contact.setY(to.getY());
        i=touchedPad(contact,at,player.getBoundingBox());
        if(i<0) return;
        target(i,now);
        edgeTakeoff=to.clone();
    }

    private void land(Location loc,long now) {
        if(notes.getLast().landing()==null) {
            for(int i=attempt.next();i<notes.size();i++) {
                Note pad=notes.get(i);
                if(pad.checkpoint()) {
                    if(lane.on(pad,loc) && attempt.reach(i)) { guide.touch(pad); saved(now); }
                    return;
                }
                if(i==notes.size()-1 && lane.on(pad,loc)) { attempt.skipTo(i); finish(now); }
            }
            return;
        }
        int at=attempt.elapsed(now);
        int i=touchedPad(loc,at,null);
        if(i<0) return;
        target(i,now);
    }

    private void target(int i,long now) {
        int at=attempt.elapsed(now);
        Note n=notes.get(i);
        int before=attempt.score().miss();
        attempt.expire(at);
        var result=attempt.land(i,now);
        if(result==Attempt.Result.IGNORED) return;
        lane.trigger(i,at);
        clearEdgeTakeoff();
        lastContact=i;
        if(n.condition()==null) prepareGlide(i);
        if(result!=Attempt.Result.MISS) lane.timeline.signal(i,"hit",at);
        feedback(n,result,now,n.landing(),before);
        if(n.checkpoint()) saved(now);
        if(i==notes.size()-1) finish(now);
    }

    private void activate(int i,long now) {
        int at=attempt.elapsed(now);
        int before=attempt.score().miss();
        attempt.expire(at);
        var result=attempt.activate(i,now);
        lane.trigger(i,at);
        if(result==Attempt.Result.IGNORED) {
            // A late contact can open the route even after its score expired.
            if(attempt.score().miss()>before) timing.judge(Attempt.Result.MISS,Attempt.LIMIT_MS,0);
            return;
        }
        if(result!=Attempt.Result.MISS) lane.timeline.signal(i,"hit",at);
        Note n=notes.get(i);
        feedback(n,result,now,n.landing(),before);
    }

    private void saved(long now) {
        generation++;
        timing.checkpoint(now,attempt.start().ms(),attempt.score().points(),attempt.maxPoints());
    }

    private void feedback(Note n,Attempt.Result result,long now,int due,int before) {
        if(result!=Attempt.Result.MISS) guide.hit(n,now);
        else { guide.resolve(n); guide.touch(n); }
        int skipped=attempt.score().miss()-before;
        if(n.optional()) {
            if(skipped>0) timing.judge(Attempt.Result.MISS,0,0);
            return;
        }
        timing.judge(result,attempt.elapsed(now)-due,skipped);
    }

    // A pad can be reused later in the route. Contact belongs to the unresolved
    // occurrence whose scheduled time is closest to the current song position.
    private int touchedPad(Location loc,int at,BoundingBox feet) {
        int candidate=-1;
        long distance=Long.MAX_VALUE;
        int limit=glideLanding>=0 ? glideLanding : attempt.segmentEnd();
        for(int i=attempt.next();i<=limit;i++) {
            Note n=notes.get(i);
            if(n.condition()!=null) {
                if(n.blocksRoute() && !attempt.activated(i)) break;
                continue;
            }
            if(!lane.on(n,loc)) continue;
            // Repeated ground packets at A must not consume the return to A in A → B → A.
            if(lastContact>=0 && lastContact<i && java.util.Arrays.equals(n.pos(),notes.get(lastContact).pos())) continue;
            if(feet!=null && !lane.supports(n,feet,loc.getY())) continue;
            long gap=Math.abs((long)n.landing()-at);
            if(gap<distance) {
                candidate=i;
                distance=gap;
            }
        }
        return candidate;
    }

    private void finish(long now) {
        finishedAt=now;
        if(demo==null) save.accept(attempt.score());
        else player.sendMessage(lang.text("auto.finished","song",lang.title(lane.song)));
        for(Watch w:lane.viewers) w.finish();
    }

    boolean tick(long now) {
        if(demo!=null) return demo.tick(now);
        if(teleportFailed) return false;
        Location pos=player.getLocation();
        int ms=attempt.elapsed(now);
        if(finishedAt!=-1) {
            timing.show(now,ms,attempt.score().points(),attempt.maxPoints());
            lane.advance(ms,player);
            lane.actions.syncStock(player,lane.song.chart(),attempt.next());
            guide.animate(now);
            return lane.song.chart().duration()>0 ? ms<lane.song.chart().duration() : now-finishedAt<2200;
        }
        // Time and non-target surfaces never reset. Only falling below the local
        // anchor + next-two-required-pads height window is a fall.
        if(pos.getY()-FLOOR-1.0<attempt.fallLimit()) return retry(false,true);
        if(attempt.running()) {
            if(autoDeploy && !player.isOnGround() && player.getVelocity().getY()<0) {
                if(!player.isGliding()) player.setGliding(true);
                if(player.isGliding()) autoDeploy=false;
            }
            if(attempt.expire(ms)>0) timing.judge(Attempt.Result.MISS,Attempt.LIMIT_MS,0);
            syncMusic(ms);
            lane.advance(ms,player);
            pos=player.getLocation();
            if(attempt.next()<notes.size()) {
                var q=notes.get(attempt.next()).condition();
                if(q!=null && q.type().equals("enter") && lane.inside(pos,q)) target(attempt.next(),now);
            }
            if(attempt.running() && finishedAt==-1 && player.isOnGround()) land(pos,now);
            if(teleportFailed) return false;
        }
        timing.show(now,ms,attempt.score().points(),attempt.maxPoints());
        if(finishedAt==-1) {
            int next=notes.getLast().landing()==null ? -1 : Math.max(lastContact+1,attempt.next());
            if(next>0) lane.preview(next,attempt.elapsed(now));
            guide.draw(attempt.elapsed(now),attempt.running(),now,next);
            if(attempt.running()) guide.interactions(attempt,ms);
        }
        lane.actions.syncStock(player,lane.song.chart(),stockTarget(ms));
        return true;
    }

    private void syncMusic(int ms) {
        var tracks=lane.song.chart().tracks();
        while(audioIndex+1<tracks.size() && tracks.get(audioIndex+1).ms()<=ms) play(tracks.get(++audioIndex));
    }

    private int stockTarget(int ms) {
        int best=attempt.next();
        int first=attempt.nextInteraction(0);
        if(!attempt.running() || best>=notes.size() || first<0 || !lane.actions.hasStock()) return best;
        var eye=player.getEyeLocation();
        var direction=eye.getDirection();
        // An ordered placement may compete with a nearby free placement.
        double alignment=placementAlignment(notes.get(best),eye,direction);
        for(int i=first;i>=0;i=attempt.nextInteraction(i+1)) {
            if(!attempt.available(i)) continue;
            Note n=notes.get(i);
            double dot=placementAlignment(n,eye,direction);
            if(dot==Double.NEGATIVE_INFINITY) continue;
            if(dot>alignment || (dot==alignment && Math.abs((long)n.landing()-ms)<Math.abs((long)notes.get(best).landing()-ms))) {
                best=i;
                alignment=dot;
            }
        }
        return best;
    }

    private double placementAlignment(Note n,Location eye,Vector direction) {
        Condition q=n.condition();
        if(q==null || !q.type().equals("place_block") || !playerNear(n) || !lane.actions.hasStock(q.block()))
            return Double.NEGATIVE_INFINITY;
        int[] p=q.pos();
        var offset=lane.surface(p[0],p[1],p[2]).subtract(eye).subtract(0,.5,0).toVector();
        if(offset.lengthSquared()<1e-8) return Double.NEGATIVE_INFINITY;
        return offset.normalize().dot(direction);
    }

    // Repeated switches use the nearest beat. A new glass reveal separates two breaks.
    private boolean preferBreak(Block block,int earlier,int later,int ms) {
        int from=notes.get(earlier).landing();
        int to=notes.get(later).landing();
        for(Event event:lane.song.chart().events()) {
            if(event.ms()>to) break;
            if(event.ms()<=from || event.trigger()!=null || event.block()==null) continue;
            if(lane.at(block,event.pos()) && lane.song.states().get(event.block()).getMaterial()==block.getType())
                return lane.visible(event,ms);
        }
        return Math.abs((long)to-ms)<Math.abs((long)from-ms);
    }

    private int interaction(Block clicked,Block dest,boolean left,ItemStack hand,int ms) {
        if(demo!=null || !attempt.running() || finishedAt!=-1) return -1;
        int next=attempt.next();
        if(next<notes.size() && !notes.get(next).independent() && matches(notes.get(next),clicked,dest,left,hand))
            return next;
        int best=-1;
        for(int i=attempt.nextInteraction(0);i>=0;i=attempt.nextInteraction(i+1)) {
            Note n=notes.get(i);
            if(!matches(n,clicked,dest,left,hand)) continue;
            if(best<0) best=i;
            else if(left) {
                if(preferBreak(clicked,best,i,ms)) best=i;
            } else if(Math.abs((long)n.landing()-ms)<Math.abs((long)notes.get(best).landing()-ms)) best=i;
        }
        return best>=0 && attempt.available(best) ? best : -1;
    }

    private boolean matches(Note n,Block clicked,Block dest,boolean left,ItemStack hand) {
        Condition q=n.condition();
        if(q==null || n.ring() || q.type().equals("enter") || left!=q.type().equals("break_block")) return false;
        if(q.type().equals("place_block"))
            return dest!=null && lane.at(dest,q.pos()) && playerNear(n) && holding(q,hand);
        return clicked!=null && lane.at(clicked,q.pos()) && playerNear(n)
                && (q.block()==null || lane.song.states().get(q.block()).getMaterial()==clicked.getType());
    }

    // Only a legal placement gets vanilla item use. Other interactions remain chart edits.
    boolean interact(Block clicked,BlockFace face,boolean left,long now) {
        if(clicked.getType().isAir()) return false;
        Block dest=left?null:clicked.getRelative(face);
        if(dest!=null && !dest.getType().isAir()) dest=null;
        int i=interaction(clicked,dest,left,player.getInventory().getItemInMainHand(),attempt.elapsed(now));
        if(i<0) return false;
        Note n=notes.get(i);
        Condition q=n.condition();
        if(q.type().equals("place_block")) return true;
        if(left) lane.change(Pos.at(q.pos()),Material.AIR.createBlockData());
        if(n.independent()) activate(i,now);
        else target(i,now);
        return false;
    }

    private boolean holding(Condition q,ItemStack item) {
        return lane.actions.holding(player,item,lane.song.states().get(q.block()).getMaterial());
    }

    private int placement(BlockPlaceEvent e,long now) {
        if(e.getPlayer()!=player || e.getHand()!=EquipmentSlot.HAND || e instanceof BlockMultiPlaceEvent
                || !e.canBuild() || !e.getBlockReplacedState().getType().isAir()
                || e.getBlockPlaced().getType()!=e.getItemInHand().getType()) return -1;
        return interaction(null,e.getBlockPlaced(),false,e.getItemInHand(),attempt.elapsed(now));
    }

    boolean canPlace(BlockPlaceEvent e) {
        return placement(e,CubeStrider.now())>=0;
    }

    void placed(BlockPlaceEvent e,long now) {
        if(e.isCancelled()) return;
        int i=placement(e,now);
        if(i<0) return;
        Note n=notes.get(i);
        Condition q=n.condition();
        lane.actions.consume(q.block());
        lane.recordPlacement(Pos.at(q.pos()),e.getBlockPlaced().getBlockData());
        if(n.independent()) activate(i,now);
        else target(i,now);
    }

    private boolean playerNear(Note n) {
        return lane.spawn(n).distanceSquared(player.getLocation())<=n.radius()*n.radius();
    }
}
