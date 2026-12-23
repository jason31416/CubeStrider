package dev.cubestrider;

import java.io.File;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.*;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import static org.junit.jupiter.api.Assertions.*;

class WatchTest {
    @TempDir Path root;
    ServerMock server;
    Run run;
    Lane lane;
    Lang lang;
    Viewer runner,observer;
    static class Viewer extends PlayerMock {
        final List<String> played=new ArrayList<>(),stopped=new ArrayList<>();
        int dots;
        Viewer(ServerMock s,String name) { super(s,name); s.addPlayer(this); }
        final List<UUID> packs=new ArrayList<>();
        @Override public void sendResourcePacks(net.kyori.adventure.resource.ResourcePackRequest request) {
            packs.add(request.packs().getFirst().id());
        }
        @Override public void playSound(Entity e,String key,SoundCategory c,float v,float pitch) {
            if(!e.isSilent()) played.add(key); // Match the client's entity-bound sound check.
        }
        @Override public void stopSound(String key,SoundCategory c) { stopped.add(key); }
        @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int count,double dx,double dy,double dz,double speed,T data) { dots++; }
    }
    @BeforeEach void setup() throws Exception {
        server=MockBukkit.mock(new ChartServerMock() {
            @Override public File getWorldContainer() { return root.toFile(); }
        });
        server.addSimpleWorld("lobby");
        var world=new WorldMock(Material.AIR,-64,320,64);
        world.setName("track");
        server.addWorld(world);
        lang=Lang.load(root,"zh_CN");
        lane=new Lane(world,2,Chart.load(Fixture.create(root.resolve("fixture"))));
        runner=new Viewer(server,"Runner");
        observer=new Viewer(server,"Viewer");
        run=new Run(runner,lane,lang,new AudioMix(),s->{});
        assertTrue(run.enter());
    }
    @AfterEach void teardown() { MockBukkit.unmock(); }
    @Test void courseBoundsIncludeLaneOffsetAndWorld() {
        Location base=runner.getLocation();
        assertTrue(lane.allowsView(base.clone().add(12,10,-10)));
        assertFalse(lane.allowsView(base.clone().add(0,0,40)));
        assertFalse(lane.allowsView(base.clone().add(0,30,0)));
        assertFalse(lane.allowsView(base.clone().add(0,0,-Chart.STRIDE)));
        assertFalse(lane.allowsView(observer.getLocation()));
    }
    @Test void distantCameraStaysPutAcrossRetry() throws Exception {
        var folder=Fixture.create(root.resolve("longcourse"));
        var json=folder.resolve("chart.json");
        java.nio.file.Files.writeString(json,java.nio.file.Files.readString(json).replace("[16,0,0]","[260,0,0]"));
        var longLane=new Lane(runner.getWorld(),3,Chart.load(folder));
        var r=new Run(runner,longLane,lang,new AudioMix(),s->{});
        assertTrue(r.enter());
        var w=new Watch(observer,r,lang,new AudioMix());
        assertTrue(w.enter());
        var camera=runner.getLocation().add(210,10,0);
        assertTrue(w.contains(camera));
        assertTrue(observer.teleport(camera));
        r.jump(runner.getLocation(),0);
        assertTrue(w.tick(100));
        assertEquals(camera,observer.getLocation());
        assertTrue(r.retry(false));
        assertTrue(w.tick(150));
        assertEquals(camera,observer.getLocation());
        assertTrue(w.nearby());
        assertTrue(observer.getLocation().distance(runner.getLocation())<3);
        w.release();
        w.restore();
    }
    @Test void flightIsGrantedAfterWorldChangeAndResyncedOnce() {
        var viewer=new Viewer(server,"Travel") {
            @Override public boolean teleport(Location destination) {
                World from=getWorld();
                if(!super.teleport(destination)) return false;
                if(from!=getWorld()) setAllowFlight(false);
                return true;
            }
        };
        var w=new Watch(viewer,run,lang,new AudioMix());
        assertTrue(w.enter());
        assertSame(runner.getWorld(),viewer.getWorld());
        assertTrue(viewer.getAllowFlight());
        assertTrue(viewer.isFlying());
        var position=viewer.getLocation();
        viewer.setFlying(false); // A late ability update during the world transition.
        assertTrue(w.tick(50));
        assertTrue(viewer.isFlying());
        assertEquals(position,viewer.getLocation());
        viewer.setFlying(false); // After entry the viewer can choose to walk.
        assertTrue(w.tick(100));
        assertFalse(viewer.isFlying());
        assertTrue(viewer.getAllowFlight());
        w.release();
        w.restore();
        assertFalse(viewer.getAllowFlight());
    }
    @Test void watchMenuKeepsRunIdentity() {
        var m=new WatchMenu(lang);
        m.refresh(List.of(run),lang,0);
        assertSame(run,m.at(10));
        assertEquals(Material.PLAYER_HEAD,m.getInventory().getItem(10).getType());
        m.refresh(List.of(),lang,100);
        assertNull(m.at(10));
        assertEquals(Material.BARRIER,m.getInventory().getItem(22).getType());
    }
    @SuppressWarnings("unchecked") private CubeStrider withLiveRun() throws Exception {
        var config=new org.bukkit.configuration.file.YamlConfiguration();
        config.set("pack-port",0);
        config.set("pack-bind","127.0.0.1");
        var plugin=MockBukkit.loadWithConfig(CubeStrider.class,config);
        // Inject the already prepared fixture instead of waiting for a client pack response.
        var runs=CubeStrider.class.getDeclaredField("runs");
        runs.setAccessible(true);
        ((Map<UUID,Run>)runs.get(plugin)).put(runner.getUniqueId(),run);
        return plugin;
    }
    @Test void packAcknowledgmentDefaultViewAndAudio() throws Exception {
        var plugin=withLiveRun();
        observer.setSilent(true);
        plugin.requestWatch(observer,run);
        assertEquals(1,observer.packs.size());
        var key=observer.packs.getFirst();
        plugin.pack(new PlayerResourcePackStatusEvent(observer,key,PlayerResourcePackStatusEvent.Status.DOWNLOADED));
        assertTrue(lane.viewers.isEmpty());
        plugin.pack(new PlayerResourcePackStatusEvent(observer,key,PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED));
        var w=lane.viewers.getFirst();
        for(int i=0;i<10;i++) assertTrue(w.tick(i*50));
        assertEquals(GameMode.SURVIVAL,observer.getGameMode());
        assertTrue(observer.isFlying());
        var delta=observer.getLocation().toVector().subtract(runner.getLocation().toVector());
        assertTrue(delta.dot(runner.getLocation().getDirection())<0);
        assertFalse(observer.isSilent());
        run.jump(runner.getLocation(),500);
        assertEquals(1,observer.played.size());
        assertEquals(runner.played,observer.played);
        plugin.onCommand(observer,plugin.getCommand("cs"),"cs",new String[]{"leave"});
        assertTrue(observer.isSilent());
        plugin.requestWatch(observer,run);
        assertEquals(1,observer.packs.size());
        assertEquals(1,lane.viewers.size());
        run.tick(2450);
        assertEquals(2,observer.played.size());
        plugin.onCommand(observer,plugin.getCommand("cs"),"cs",new String[]{"leave"});
        plugin.pack(new PlayerResourcePackStatusEvent(observer,key,PlayerResourcePackStatusEvent.Status.DISCARDED));
        plugin.requestWatch(observer,run);
        assertEquals(2,observer.packs.size());
        assertTrue(lane.viewers.isEmpty());
        plugin.pack(new PlayerResourcePackStatusEvent(observer,observer.packs.getLast(),PlayerResourcePackStatusEvent.Status.DECLINED));
        assertTrue(lane.viewers.isEmpty());
    }
    @Test void clickDetachConfineAndLeave() throws Exception {
        var plugin=withLiveRun();
        var field=CubeStrider.class.getDeclaredField("watches");
        field.setAccessible(true);
        var sessions=(Watches)field.get(plugin);
        var home=observer.getLocation();
        observer.setGameMode(GameMode.ADVENTURE);
        var inv=observer.getInventory();
        assertTrue(inv.contains(Material.SPYGLASS));
        sessions.enter(observer,run,new AudioMix());
        assertTrue(sessions.has(observer));
        assertFalse(runner.canSee(observer));
        assertTrue(observer.canSee(runner));
        assertTrue(observer.isFlying());
        assertTrue(inv.contains(Material.FEATHER));
        var here=observer.getLocation();
        var move=new PlayerMoveEvent(observer,here,here.clone().add(0,0,100));
        server.getPluginManager().callEvent(move);
        assertTrue(move.isCancelled());
        var tp=new PlayerTeleportEvent(observer,here,home,PlayerTeleportEvent.TeleportCause.SPECTATE);
        server.getPluginManager().callEvent(tp);
        assertTrue(tp.isCancelled());
        var click=new PlayerInteractEntityEvent(observer,runner,EquipmentSlot.HAND);
        server.getPluginManager().callEvent(click);
        assertTrue(click.isCancelled());
        assertSame(runner,observer.getSpectatorTarget());
        server.getPluginManager().callEvent(new com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent(observer,runner));
        sessions.tick(500);
        assertTrue(observer.isFlying());
        assertEquals(GameMode.SURVIVAL,observer.getGameMode());
        var attack=new io.papermc.paper.event.player.PrePlayerAttackEntityEvent(observer,runner,true);
        server.getPluginManager().callEvent(attack);
        assertTrue(attack.isCancelled());
        assertSame(runner,observer.getSpectatorTarget());
        sessions.end(run);
        assertFalse(sessions.has(observer));
        assertTrue(lane.viewers.isEmpty());
        assertTrue(runner.canSee(observer));
        assertEquals(home.getWorld(),observer.getWorld());
        assertEquals(GameMode.ADVENTURE,observer.getGameMode());
        assertFalse(observer.getAllowFlight());
        assertTrue(inv.contains(Material.SPYGLASS));
        assertFalse(inv.contains(Material.FEATHER));
    }
    @Test void lateJoinRetryAndCamera() {
        run.jump(runner.getLocation(),0);
        run.tick(500);
        assertEquals(1,runner.played.size());
        var w=new Watch(observer,run,lang,new AudioMix());
        assertTrue(w.enter());
        assertTrue(w.tick(500));
        assertEquals(0,observer.played.size());
        assertTrue(observer.isFlying());
        assertFalse(observer.isCollidable());
        assertFalse(observer.isSilent());
        w.attach();
        assertSame(runner,observer.getSpectatorTarget());
        assertTrue(w.allowsCamera(runner));
        assertFalse(w.allowsCamera(observer));
        var detachedAt=observer.getLocation();
        w.detach();
        assertTrue(w.tick(550));
        assertEquals(detachedAt,observer.getLocation());
        assertEquals(GameMode.SURVIVAL,observer.getGameMode());
        assertTrue(observer.isFlying());
        run.tick(1950);
        assertEquals(List.of(runner.played.getLast()),observer.played);
        lane.particle(runner,Particle.CLOUD,0,0,0,1,0,0,0,0,null);
        assertTrue(observer.dots>0);
        Location camera=runner.getLocation().add(30,-20,0);
        camera.setYaw(123);
        camera.setPitch(17);
        observer.teleport(camera);
        assertTrue(w.contains(camera));
        assertTrue(w.tick(1960));
        assertEquals(camera,observer.getLocation());
        run.retry(true);
        assertEquals(observer.played,observer.stopped);
        assertTrue(w.tick(2000));
        assertEquals(camera,observer.getLocation());
        run.jump(runner.getLocation(),2000);
        assertEquals(runner.played.getFirst(),observer.played.getLast());
        w.release();
        w.restore();
        assertFalse(observer.isFlying());
        assertTrue(lane.viewers.isEmpty());
        int count=observer.dots;
        lane.particle(runner,Particle.CLOUD,0,0,0,1,0,0,0,0,null);
        assertEquals(count,observer.dots);
    }
}
