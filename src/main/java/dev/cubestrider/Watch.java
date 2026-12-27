package dev.cubestrider;

import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import static dev.cubestrider.Lang.*;

/** A viewer borrows the runner's timeline and never owns a lane or an attempt. */
final class Watch {
    final Run run;
    final Player player;
    final Location home;
    final Lang lang;
    private final AudioMix mix;
    private final boolean flight,flying,collidable,silent,relative;
    private final float speed;
    private final long timeOffset;
    private final WeatherType weather;
    private final BossBar bar=BossBar.bossBar(Component.empty(),0,BossBar.Color.BLUE,BossBar.Overlay.PROGRESS);
    private final Set<String> music=new HashSet<>(),effects=new HashSet<>();
    private int level=1,lastSecond=-1,lastPoints=-1,lastMaximum=-1;
    private static final float[] SPEEDS={.055f,.1f,.19f};
    private boolean attached,detachPending,synced,resyncFlight;
    private int attachDelay;
    private void followWhenReady() { attachDelay=5; }
    boolean returning,hideOthers;
    private long noticeUntil;
    private Component notice;

    Watch(Player p,Run run,Lang l,AudioMix mix) {
        player=p;
        this.run=run;
        lang=l;
        this.mix=mix;
        home=p.getLocation();
        flight=p.getAllowFlight();
        flying=p.isFlying();
        speed=p.getFlySpeed();
        collidable=p.isCollidable();
        silent=p.isSilent();
        relative=p.isPlayerTimeRelative();
        timeOffset=p.getPlayerTimeOffset();
        weather=p.getPlayerWeather();
    }

    boolean enter() {
        // EntityBoundSoundInstance rejects a silent source, including the local player.
        // The runner already hides this viewer via hidePlayer.
        player.setSilent(false);
        player.setCollidable(false);
        if(!nearby()) return false;
        // Resend abilities once after the client has switched worlds.
        resyncFlight=true;
        run.lane.viewers.add(this);
        player.showBossBar(bar);
        player.sendMessage(lang.text("watch.join","player",run.player.getName(),"song",lang.title(run.lane.song),
                "leave",lang.button("leave","leave")));
        if(!run.started()) run.player.sendMessage(lang.text("watch.ready","player",player.getName()));
        return true;
    }

    boolean contains(Location pos) { return run.lane.allowsView(pos); }
    private Location viewpoint() {
        Location base=run.runnerLocation();
        double yaw=Math.toRadians(base.getYaw());
        for(int i=0;i<8;i++) {
            double angle=yaw+i*Math.PI/4;
            Location loc=base.clone().add(2.25*Math.sin(angle),1.1,-2.25*Math.cos(angle));
            if(contains(loc) && loc.getBlock().getType().isAir() && loc.clone().add(0,1,0).getBlock().getType().isAir()
                    && loc.clone().add(0,1.8,0).getBlock().getType().isAir())
                return loc.setDirection(base.toVector().subtract(loc.toVector()));
        }
        return base;
    }
    boolean nearby() {
        return contains(run.runnerLocation()) && player.teleport(viewpoint()) && !returning && freeFlight();
    }
    boolean freeFlight() {
        attachDelay=0;
        if(run.demo!=null) run.demo.visibility(player,false);
        attached=detachPending=false;
        if(player.getGameMode()==GameMode.SPECTATOR) player.setSpectatorTarget(null);
        if(player.getGameMode()!=GameMode.SURVIVAL) player.setGameMode(GameMode.SURVIVAL);
        if(player.getGameMode()!=GameMode.SURVIVAL) return false;
        enableFlight();
        player.setVelocity(new Vector());
        return true;
    }
    private void enableFlight() {
        player.setAllowFlight(true);
        player.setFlying(true);
        player.setFlySpeed(SPEEDS[level]);
        player.setFallDistance(0);
    }
    void attach() {
        if(returning || attached || !contains(run.runnerLocation())) return;
        if(!contains(player.getLocation()) || player.getLocation().distanceSquared(run.runnerLocation())>32*32) {
            if(nearby()) followWhenReady();
            return;
        }
        attachDelay=0;
        player.closeInventory();
        player.setGameMode(GameMode.SPECTATOR);
        if(player.getGameMode()!=GameMode.SPECTATOR) return;
        resyncFlight=false;
        attached=true;
        if(run.demo!=null) run.demo.visibility(player,true);
        player.setSpectatorTarget(run.camera());
        if(player.getSpectatorTarget()!=run.camera()) detachPending=true;
        else player.sendMessage(lang.text("watch.attached"));
    }
    void beforeSeek() {
        if(!attached) return;
        if(freeFlight()) followWhenReady();
    }
    // Paper fires the stop event inside setCamera. Wait for the camera change to finish.
    void detach() { if(attached && !returning) detachPending=true; }
    boolean allowsCamera(org.bukkit.entity.Entity target) { return attached && target==run.camera(); }
    void speed(long now) {
        level=(level+1)%SPEEDS.length;
        player.setFlySpeed(SPEEDS[level]);
        notify("watch.speed"+level,now);
    }
    void notify(String key,long now) {
        notice=lang.text(key);
        noticeUntil=now+1100;
    }
    void music(String key) {
        synced=true;
        if(mix.music<=0) return;
        music.add(key);
        player.playSound(player,key,SoundCategory.RECORDS,mix.music/100f,1f);
    }
    void sound(Location center,String key,float volume,float pitch) {
        effects.add(key);
        player.playSound(center,key,SoundCategory.BLOCKS,volume,pitch);
    }
    void stopSounds() {
        for(String key:music) player.stopSound(key,SoundCategory.RECORDS);
        for(String key:effects) player.stopSound(key,SoundCategory.BLOCKS);
        music.clear();
        effects.clear();
        synced=false;
    }
    void finish() {
        if(run.demo!=null) {
            player.sendMessage(lang.text("auto.finished","song",lang.title(run.lane.song)));
            return;
        }
        var s=run.score();
        var grade=lang.grade(s);
        player.showTitle(Title.title(lang.text("watch.finished","player",run.player.getName()),
                lang.text("result.subtitle","grade",grade,"points",number(s.points()))));
        player.sendMessage(Component.empty());
        player.sendMessage(lang.text("result.title","song",lang.title(run.lane.song),"grade",grade,"badge",lang.badge(s)));
        player.sendMessage(lang.text("watch.stats","time",time(length(run.lane.song)),"length",time(length(run.lane.song)),"points",number(s.points())));
        player.sendMessage(lang.text("result.judgments","perfect",s.perfect(),"early",s.early(),"late",s.late(),"miss",s.miss()));
        player.sendMessage(lang.text("result.details","combo",s.maxCombo(),"deaths",s.deaths(),"retries",s.retries()));
    }
    boolean tick(long now) {
        if(returning || !player.isOnline()) return false;
        Player runner=run.player;
        if(attachDelay>0 && --attachDelay==0) attach();
        // Detach at the current camera position. Runner movement and rewinds never move a free viewer.
        if(detachPending || (attached ? player.getGameMode()!=GameMode.SPECTATOR || player.getSpectatorTarget()!=run.camera()
                                     : player.getGameMode()!=GameMode.SURVIVAL)) {
            if(!freeFlight()) return false;
        } else if(resyncFlight && !attached) {
            enableFlight();
        }
        resyncFlight=false;
        if(player.getPlayerTimeOffset()!=runner.getPlayerTimeOffset() || player.isPlayerTimeRelative()!=runner.isPlayerTimeRelative())
            player.setPlayerTime(runner.getPlayerTimeOffset(),runner.isPlayerTimeRelative());
        if(player.getPlayerWeather()!=runner.getPlayerWeather()) {
            if(runner.getPlayerWeather()==null) player.resetPlayerWeather();
            else player.setPlayerWeather(runner.getPlayerWeather());
        }
        int length=length(run.lane.song),ms=Math.clamp(run.elapsed(now),0,length);
        int points=run.score().points();
        int maximum=run.maxPoints();
        bar.progress(ms/(float)length);
        if(lastSecond!=ms/1000 || lastPoints!=points || maximum!=lastMaximum) {
            lastPoints=points;
            lastMaximum=maximum;
            lastSecond=ms/1000;
            bar.name(lang.text(run.demo==null?"watch.progress":"auto.progress","player",runner.getName(),"song",lang.title(run.lane.song),
                    "time",time(ms),"length",time(length),"points",number(points),"maximum",number(maximum)));
        }
        Component line=run.timing.judgment();
        if(now<noticeUntil) line=notice;
        else if(!run.started()) line=lang.text(run.demo==null?"watch.waiting":"auto.ready");
        else if(!synced && mix.music>0 && !run.finished()) {
            int next=run.nextMusic();
            line=lang.text(next<0?"watch.last":"watch.sync","seconds",Math.max(1,(next-ms+999)/1000))
                    .append(Component.space()).append(line);
        }
        player.sendActionBar(line);
        return true;
    }
    void release() {
        returning=true;
        if(run.demo!=null) run.demo.visibility(player,false);
        run.lane.viewers.remove(this);
        stopSounds();
        player.hideBossBar(bar);
        player.sendActionBar(Component.empty());
        if(player.getGameMode()==GameMode.SPECTATOR) {
            player.setSpectatorTarget(null);
            player.setGameMode(GameMode.SURVIVAL);
        }
        player.setFallDistance(0);
    }
    void restore() {
        player.setVelocity(new Vector());
        player.setFlySpeed(speed);
        player.setAllowFlight(flight);
        if(flight) player.setFlying(flying);
        player.setCollidable(collidable);
        player.setSilent(silent);
        player.setPlayerTime(timeOffset,relative);
        if(weather==null) player.resetPlayerWeather(); else player.setPlayerWeather(weather);
    }
}
