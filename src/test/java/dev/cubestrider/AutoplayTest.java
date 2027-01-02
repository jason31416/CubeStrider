package dev.cubestrider;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.*;
import org.mockbukkit.mockbukkit.world.WorldMock;
import static org.junit.jupiter.api.Assertions.*;

class AutoplayTest {
    @TempDir Path root;
    ServerMock server;
    WorldMock world;
    final Set<String> tickets=new HashSet<>();
    WatchTest.Viewer player;
    Lang lang;
    @BeforeEach void setup() throws Exception {
        server=MockBukkit.mock(new ChartServerMock() {
            @Override public File getWorldContainer() { return root.toFile(); }
        });
        server.addSimpleWorld("lobby");
        world=new WorldMock(Material.AIR,-64,320,64) {
            @Override public boolean addPluginChunkTicket(int x,int z,org.bukkit.plugin.Plugin plugin) {
                return tickets.add(x+","+z);
            }
            @Override public boolean removePluginChunkTicket(int x,int z,org.bukkit.plugin.Plugin plugin) {
                return tickets.remove(x+","+z);
            }
        };
        world.setName("sky"); server.addWorld(world);
        player=new WatchTest.Viewer(server,"Demo");
        lang=Lang.load(root,"en_US");
    }
    @AfterEach void teardown() { MockBukkit.unmock(); }
    private Run demo(Path chart) throws Exception {
        var lane=new Lane(world,1,Chart.load(chart));
        while(!lane.prepare(System.nanoTime()+50000000)) {}
        var run=new Run(player,lane,lang,new AudioMix(),s->fail("Saved autoplay score"),MockBukkit.createMockPlugin());
        assertTrue(run.enter());
        return run;
    }
    @Test void playbackViewsAndSeek() throws Exception {
        var r=demo(Fixture.create(root.resolve("song")));
        long now=CubeStrider.now()+1000;
        for(int i=0;i<6;i++) assertTrue(r.tick(now+i*50));
        assertSame(r.camera(),player.getSpectatorTarget());
        assertEquals(1,player.played.size());
        assertTrue(r.demo.feet().getY()>Chart.FLOOR+1);
        assertTrue(r.tick(now+1320));
        assertEquals(2,r.score().perfect());
        assertTrue(r.demo.select(Autoplay.View.CHASE));
        for(int i=0;i<6;i++) assertTrue(r.tick(now+1350+i*50));
        assertNotSame(r.camera(),player.getSpectatorTarget());
        player.setSpectatorTarget(null);
        assertTrue(r.tick(now+1700));
        assertEquals(Autoplay.View.FREE,r.demo.view());
        assertTrue(player.isFlying());
        var free=player.getLocation();
        assertTrue(r.demo.seek(3,now+1800));
        assertEquals(free,player.getLocation());
        assertEquals(1950,r.elapsed(now+1800));
        assertTrue(r.tick(now+3000));
        assertEquals(2,player.played.size());
        assertEquals(1,player.stopped.size());
        assertTrue(r.tick(now+3600));
        assertTrue(r.finished());
        assertEquals(1000000,r.score().points());
        assertFalse(r.tick(now+5000));
        assertTrue(tickets.contains("1,128"));
        assertTrue(tickets.size()<=2);
        r.stop(); r.demo.restore();
        assertTrue(tickets.isEmpty());
        assertNull(r.lane.demoEye);
        assertFalse(r.camera().isValid());
        assertFalse(r.demo.actor().isValid());
    }
    @Test @SuppressWarnings("unchecked") void startFromMenuAndReturnToLobby() throws Exception {
        var config=new org.bukkit.configuration.file.YamlConfiguration();
        config.set("pack-port",0);
        config.set("pack-bind","127.0.0.1");
        var plugin=MockBukkit.loadWithConfig(CubeStrider.class,config);
        var songs=CubeStrider.class.getDeclaredField("songs");
        songs.setAccessible(true);
        ((Map<String,Chart.Song>)songs.get(plugin)).put("fixture",Chart.load(Fixture.create(root.resolve("fixture"))));
        var arena=CubeStrider.class.getDeclaredField("world");
        arena.setAccessible(true);
        arena.set(plugin,world);
        var home=player.getLocation();
        player.setGameMode(GameMode.ADVENTURE);
        player.setOnGround(true);
        assertTrue(player.performCommand("cs"));
        player.simulateInventoryClick(player.getOpenInventory(),org.bukkit.event.inventory.ClickType.SHIFT_LEFT,22);
        server.getScheduler().performOneTick();
        assertEquals(1,player.packs.size());
        assertTrue(plugin.liveRuns().isEmpty());
        plugin.pack(new org.bukkit.event.player.PlayerResourcePackStatusEvent(player,player.packs.getFirst(),
                org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED));
        server.getScheduler().performTicks(9);
        var r=plugin.liveRuns().getFirst();
        assertNotNull(r.demo);
        assertSame(r.camera(),player.getSpectatorTarget());
        assertTrue(player.performCommand("cs seek"));
        assertNotNull(CheckpointMenu.current(player));
        player.simulateInventoryClick(player.getOpenInventory(),org.bukkit.event.inventory.ClickType.LEFT,1);
        server.getScheduler().performOneTick();
        assertEquals(3,r.checkpoint());
        assertTrue(player.performCommand("cs view free"));
        assertTrue(player.isFlying());
        assertEquals(Material.CLOCK,player.getInventory().getItem(6).getType());
        assertTrue(player.performCommand("cs leave"));
        assertTrue(plugin.liveRuns().isEmpty());
        assertTrue(tickets.isEmpty());
        assertEquals(home.getWorld(),player.getWorld());
        assertEquals(GameMode.ADVENTURE,player.getGameMode());
        assertFalse(player.getAllowFlight());
        assertFalse(player.getInventory().contains(Material.CLOCK));
    }
    @Test void watchersKeepTheirOwnCameraAcrossSeek() throws Exception {
        var r=demo(Fixture.create(root.resolve("song")));
        var one=new Watch(new WatchTest.Viewer(server,"Following"),r,lang,new AudioMix());
        var two=new Watch(new WatchTest.Viewer(server,"Free"),r,lang,new AudioMix());
        assertTrue(one.enter()); assertTrue(two.enter());
        one.attach();
        assertSame(r.camera(),one.player.getSpectatorTarget());
        var free=two.player.getLocation();
        long now=CubeStrider.now()+1000;
        assertTrue(r.tick(now));
        assertTrue(r.demo.seek(3,now+100));
        for(int i=1;i<=22;i++) {
            long tick=now+100+i*50;
            assertTrue(r.tick(tick));
            assertTrue(one.tick(tick)); assertTrue(two.tick(tick));
        }
        assertSame(r.camera(),one.player.getSpectatorTarget());
        assertEquals(free,two.player.getLocation());
        assertEquals(player.played,((WatchTest.Viewer)one.player).played);
        assertEquals(player.played,((WatchTest.Viewer)two.player).played);
        one.release(); two.release(); r.stop();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"ordered","free","required"})
    void handActionsCrossedInOneTickAndRewound(String mode) throws Exception {
        Path folder=Fixture.create(root.resolve("hands"));
        var file=folder.resolve("chart.json");
        Files.writeString(file,Files.readString(file)
                .replace("\"notes\":[", """
                    "events":[{"ms":0,"pos":[3,0,0],"block":"glass"},
                              {"ms":50,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":1}},
                              {"ms":400,"pos":[0,2,3],"space":"player","count":1}],
                    "notes":[""")
                .replace("{\"ms\":650,", """
                    {"ms":250,"landing":250,"pos":[1,0,0],"radius":3,
                     "condition":{"type":"break_block","pos":[3,0,0],"block":"glass"}},
                    {"ms":350,"landing":350,"pos":[2,0,0],"radius":3,
                     "condition":{"type":"place_block","pos":[4,0,0],"block":"stone"}},
                    {"ms":650,""")
                .replace("\"condition\":{","\"condition\":{\"mode\":\""+mode+"\","));
        var r=demo(folder);
        var glass=r.lane.surface(3,-1,0).getBlock();
        var placed=r.lane.surface(4,-1,0).getBlock();
        long now=CubeStrider.now()+1000;
        assertTrue(r.tick(now));
        assertTrue(r.tick(now+100));
        assertEquals(Material.STONE,r.lane.actions.demoItem());
        assertTrue(r.tick(now+410));
        assertEquals(Material.AIR,glass.getType());
        assertEquals(Material.STONE,placed.getType());
        assertEquals(Material.AIR,r.lane.actions.demoItem());
        assertEquals(2,r.score().perfect());
        assertEquals(0,r.demo.feet().add(0,1.62,0).distance(r.camera().getLocation()),.001);
        assertTrue(r.demo.seek(0,now+500));
        assertEquals(Material.GLASS,glass.getType());
        assertEquals(Material.AIR,placed.getType());
        r.stop();
    }
    @Test void pathFollowsPadsAndTurnsEarly() throws Exception {
        Path folder=Fixture.create(root.resolve("corner"));
        var file=folder.resolve("chart.json");
        Files.writeString(file,Files.readString(file).replace("[8,0,0]","[4,0,4]"));
        var lane=new Lane(world,3,Chart.load(folder));
        var curve=new PlaybackPath(lane);
        assertEquals(-90,curve.pose(0).getYaw());
        assertTrue(curve.pose(500).getYaw()>-45);
        for(var n:lane.song.chart().notes()) {
            assertEquals(0,lane.spawn(n).distance(curve.pose(n.ms())),.0001);
        }
    }
}
