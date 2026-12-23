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
    private int generation;
    int generation() { return generation; }
    boolean finished() { return finishedAt!=-1; }

    private int lastContact=-1;
    private int audioIndex=-1;
    private long finishedAt=-1;
    private boolean teleportFailed;
    private final Set<String> sounds=new HashSet<>();

    Run(Player p,Lane lane,Lang lang,AudioMix audio,Consumer<Attempt.Score> save) {
        this.audio=audio;
        player=p;
        home=p.getLocation();
        this.lane=lane;
        this.save=save;
        timing=new TimingMeter(p,lang,lane.song);
        notes=lane.song.chart().notes();
        attempt=new Attempt(notes);
        guide=new Guide(lane,p);
    }

    int elapsed(long now) { return attempt.elapsed(now); }
    Attempt.Score score() { return attempt.score(); }
    boolean started() { return attempt.running(); }
    int nextMusic() {
        var tracks=lane.song.chart().tracks();
        return audioIndex+1<tracks.size()?tracks.get(audioIndex+1).ms():-1;
    }

    void stop() {
        for(Watch w:lane.viewers) w.stopSounds();
        lane.lights.clear();
        lane.actions.clear(player);
        timing.hide();
        for(String sound:sounds) player.stopSound(sound,SoundCategory.RECORDS);
        sounds.clear();
        audioIndex=-1;
    }

    boolean retry(boolean restart) {
        return retry(restart,false);
    }
    private boolean retry(boolean restart,boolean fell) {
        stop();
        player.getInventory().setHeldItemSlot(4);
        attempt.reset(restart,fell);
        lane.seek(attempt.start().ms());
        if(!spawn()) return false;
        lane.remind(player,attempt.next());
        return true;
    }

    // Lane.prepare has already restored the start blocks across multiple ticks.
    boolean enter() {
        attempt.reset(true);
        return spawn();
    }

    private boolean spawn() {
        teleportFailed=!player.teleport(lane.spawn(attempt.start()));
        if(teleportFailed) return false;
        player.setVelocity(new Vector());
        player.setFallDistance(0);
        lane.actions.restore(player,lane.song.chart(),attempt.start().ms());
        lastContact=attempt.next();
        generation++;
        timing.reset(attempt);
        guide.rewind(attempt.start().ms());
        finishedAt=-1;
        return true;
    }

    void jump(Location from,long now) {
        if(teleportFailed || finishedAt!=-1) return;
        boolean wasRunning=attempt.running();
        if(wasRunning) {
            land(from,now);
            if(attempt.running() && lastContact>=0 && lane.on(notes.get(lastContact),from))
                lane.jump(lastContact,attempt.elapsed(now),player);
        }
        if(finishedAt!=-1 || (wasRunning && notes.getLast().landing()!=null)) return;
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
        if(teleportFailed || finishedAt!=-1 || attempt.running() || from.getWorld()!=to.getWorld()) return;
        double dx=to.getX()-from.getX(),dy=to.getY()-from.getY(),dz=to.getZ()-from.getZ();
        if(dx*dx+dy*dy+dz*dz<=1e-8) return;
        if(attempt.startOnMovement(now)) startMusic(attempt.start());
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
        int i=touchedPad(loc,at);
        if(i<0) return;
        target(i,now);
    }

    private void target(int i,long now) {
        int at=attempt.elapsed(now);
        Note n=notes.get(i);
        lane.trigger(i,at);
        int before=attempt.score().miss();
        var result=attempt.land(i,now);
        if(result==Attempt.Result.IGNORED) return;
        lastContact=i;
        if(result!=Attempt.Result.MISS) lane.timeline.signal(i,"hit",at);
        feedback(n,result,now,n.landing(),before);
        if(n.checkpoint()) saved(now);
        if(i==notes.size()-1) finish(now);
    }

    private void saved(long now) {
        generation++;
        timing.checkpoint(now,attempt.start().ms(),attempt.score().points());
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
    private int touchedPad(Location loc,int at) {
        int candidate=-1;
        long distance=Long.MAX_VALUE;
        for(int i=attempt.next();i<notes.size();i++) {
            Note n=notes.get(i);
            if(n.condition()!=null) {
                if(!n.optional()) break;
                continue;
            }
            if(!lane.on(n,loc)) continue;
            // Repeated ground packets at A must not consume the return to A in A → B → A.
            if(lastContact>=0 && lastContact<i && java.util.Arrays.equals(n.pos(),notes.get(lastContact).pos())) continue;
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
        save.accept(attempt.score());
        for(Watch w:lane.viewers) w.finish();
    }

    boolean tick(long now) {
        if(teleportFailed) return false;
        Location pos=player.getLocation();
        int ms=attempt.elapsed(now);
        if(finishedAt!=-1) {
            timing.show(now,ms,attempt.score().points());
            lane.advance(ms,player);
            lane.actions.syncStock(player,lane.song.chart(),attempt.next());
            guide.animate(now);
            return lane.song.chart().duration()>0 ? ms<lane.song.chart().duration() : now-finishedAt<2200;
        }
        // Time and non-target surfaces never reset. Only falling below the local
        // anchor + next-two-required-pads height window is a fall.
        if(pos.getY()-FLOOR-1.0<attempt.fallLimit()) return retry(false,true);
        if(attempt.running()) {
            syncMusic(ms);
            lane.advance(ms,player);
            lane.actions.syncStock(player,lane.song.chart(),attempt.next());
            pos=player.getLocation();
            if(attempt.next()<notes.size()) {
                var q=notes.get(attempt.next()).condition();
                if(q!=null && q.type().equals("enter") && lane.inside(pos,q)) target(attempt.next(),now);
            }
            if(attempt.running() && finishedAt==-1 && player.isOnGround()) land(pos,now);
            if(teleportFailed) return false;
        }
        timing.show(now,ms,attempt.score().points());
        if(finishedAt==-1) {
            int next=notes.getLast().landing()==null ? -1 : Math.max(lastContact+1,attempt.next());
            if(next>0) lane.preview(next,attempt.elapsed(now));
            guide.draw(attempt.elapsed(now),attempt.running(),now,next);
        }
        return true;
    }

    private void syncMusic(int ms) {
        var tracks=lane.song.chart().tracks();
        while(audioIndex+1<tracks.size() && tracks.get(audioIndex+1).ms()<=ms) play(tracks.get(++audioIndex));
    }

    private Condition interaction() {
        int i=attempt.next();
        if(!attempt.running() || finishedAt!=-1 || i>=notes.size()) return null;
        Note n=notes.get(i);
        return n.condition()!=null && playerNear(n) ? n.condition() : null;
    }

    // Only a legal placement gets vanilla item use. Other interactions remain chart edits.
    boolean interact(Block clicked,BlockFace face,boolean left,long now) {
        Condition q=interaction();
        if(q==null || q.type().equals("enter") || left!=q.type().equals("break_block")) return false;
        if(q.type().equals("place_block")) {
            Block dest=clicked.getRelative(face);
            return dest.getType().isAir() && lane.at(dest,q.pos()) && holding(q,player.getInventory().getItemInMainHand());
        }
        if(!lane.at(clicked,q.pos())) return false;
        if(q.block()!=null && lane.song.states().get(q.block()).getMaterial()!=clicked.getType()) return false;
        if(left) lane.change(Pos.at(q.pos()),Material.AIR.createBlockData());
        target(attempt.next(),now);
        return false;
    }

    private boolean holding(Condition q,ItemStack item) {
        return lane.actions.holding(player,item,lane.song.states().get(q.block()).getMaterial());
    }

    boolean canPlace(BlockPlaceEvent e) {
        Condition q=interaction();
        return q!=null && q.type().equals("place_block") && e.getPlayer()==player
                && e.getHand()==EquipmentSlot.HAND && !(e instanceof BlockMultiPlaceEvent)
                && e.canBuild() && e.getBlockReplacedState().getType().isAir()
                && lane.at(e.getBlockPlaced(),q.pos()) && holding(q,e.getItemInHand())
                && e.getBlockPlaced().getType()==e.getItemInHand().getType();
    }

    void placed(BlockPlaceEvent e,long now) {
        if(e.isCancelled() || !canPlace(e)) return;
        int i=attempt.next();
        Condition q=notes.get(i).condition();
        lane.actions.consume(q.block());
        lane.recordPlacement(Pos.at(q.pos()),e.getBlockPlaced().getBlockData());
        target(i,now);
    }

    private boolean playerNear(Note n) {
        return lane.spawn(n).distanceSquared(player.getLocation())<=n.radius()*n.radius();
    }

    void ground(Location to,long now) {
        if(finishedAt==-1 && attempt.running() && notes.getLast().landing()!=null) land(to,now);
    }
}
