package dev.cubestrider;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.*;
import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;
import org.mockbukkit.mockbukkit.block.BlockMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class PluginTest {
    static Lang lang;
    static ServerMock server;
    static Chart.Song song;
    @TempDir static Path worlds;
    @BeforeAll static void start() throws Exception {
        server=MockBukkit.mock(new ChartServerMock() {
            @Override public File getWorldContainer() { return worlds.toFile(); }
        });
        var lobby=new org.mockbukkit.mockbukkit.world.WorldMock(Material.STONE,-64,320,64);
        lobby.setName("lobby");
        server.addWorld(lobby);
        lang=Lang.load(worlds,"en_US");
        song=Chart.load(Fixture.create(worlds.resolve("fixture")));
    }
    @AfterAll static void stop() { MockBukkit.unmock(); }
    @Test void finishShowsTitleAndSeparatedChatCard(@TempDir Path temp) throws Exception {
        var player=new PlayerMock(server,"Finisher") {
            net.kyori.adventure.title.Title title;
            @Override public void showTitle(net.kyori.adventure.title.Title t) { title=t; }
        };
        try(var scores=new Scores(temp.resolve("records.sqlite"))) {
            var results=new Results(scores,server.getLogger());
            var plain=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
            var score=new Attempt.Score(1000000,123,0,0,0,123,0,0);
            results.finish(player,lang,song,score);
            assertEquals("ALL PERFECT",plain.serialize(player.title.title()));
            assertEquals("SS   1,000,000",plain.serialize(player.title.subtitle()));
            assertEquals("",player.nextMessage());
            assertTrue(player.nextMessage().contains("Test Song"));
            assertEquals(score,scores.best(song.scoreKey(),player.getUniqueId()));
        }
    }
    @Test void recommendationsStartOnSeparatePages(@TempDir Path temp) throws Exception {
        var catalog=new TreeMap<String,Chart.Song>();
        var picks=new LinkedHashMap<String,String>();
        picks.put("unavailable","");
        for(int i=0;i<24;i++) {
            String id="song"+i;
            catalog.put(id,new Chart.Song(id,song.chart(),Map.of(),Map.of(),song.pack(),id));
            if(i>=2) picks.put(id,"Pick "+i);
        }
        try(var scores=new Scores(temp.resolve("records.sqlite"))) {
            var user=UUID.randomUUID();
            var first=new SongMenu(catalog,picks,0,user,scores,lang);
            assertEquals("song2",first.song(10));
            assertEquals("song22",first.song(34));
            assertEquals(2,first.navigate(4));
            var second=new SongMenu(catalog,picks,first.navigate(44),user,scores,lang);
            assertEquals("song23",second.song(22));
            assertEquals(1,java.util.stream.IntStream.range(0,45).filter(i->second.song(i)!=null).count());
            var last=new SongMenu(catalog,picks,second.navigate(44),user,scores,lang);
            assertEquals("song0",last.song(21));
            assertEquals("song1",last.song(23));
            assertEquals(0,last.navigate(4));
            assertEquals(-1,last.navigate(44));
        }
    }
    @Test void loadPluginAndReloadCharts() throws Exception {
        var config=new org.bukkit.configuration.file.YamlConfiguration();
        config.set("language","en_US");
        config.set("pack-bind","127.0.0.1");
        config.set("pack-port",0);
        var plugin=MockBukkit.loadWithConfig(CubeStrider.class,config);
        assertTrue(plugin.isEnabled());
        assertNotNull(server.getWorld("cubestrider_sky"));
        var command=Objects.requireNonNull(plugin.getCommand("cs"));
        var user=server.addPlayer("Tester");
        String[] reload={"reload"};
        assertFalse(plugin.onTabComplete(user,command,"cs",new String[]{"rel"}).contains("reload"));
        while(user.nextMessage()!=null) {}
        assertTrue(plugin.onCommand(user,command,"cs",reload));
        assertTrue(user.nextMessage().contains("Missing reload permission"));
        plugin.onCommand(user,command,"cs",new String[]{"recommend","clear"});
        assertTrue(user.nextMessage().contains("Missing recommendation permission"));
        user.setOp(true);
        assertTrue(plugin.onTabComplete(user,command,"cs",new String[]{"rel"}).contains("reload"));
        assertTrue(plugin.onCommand(user,command,"cs",new String[0]));
        var menu=assertInstanceOf(SongMenu.class,user.getOpenInventory().getTopInventory().getHolder());
        assertNull(menu.song(22));
        assertEquals(Material.BARRIER,menu.getInventory().getItem(22).getType());
        user.closeInventory();
        for(String action:List.of("list","play","top")) {
            plugin.onCommand(user,command,"cs",new String[]{action});
            assertTrue(user.nextMessage().contains("No songs installed"));
        }
        var data=plugin.getDataFolder().toPath();
        var zip=data.resolve("charts/release-1.zip");
        Fixture.zip(worlds.resolve("fixture"),zip,"wrapped/");
        // loadWithConfig retains the supplied object. Edit only the on-disk copy.
        config=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new StringReader(config.saveToString()));
        config.set("default-song","fixture");
        config.save(data.resolve("config.yml").toFile());
        java.util.function.BiConsumer<String[],String> refresh=(args,expected)->{
            assertTrue(plugin.onCommand(user,command,"cs",args));
            assertTrue(user.nextMessage().contains("Loading configuration"));
            long deadline=System.nanoTime()+10_000_000_000L;
            while(System.nanoTime()<deadline) {
                server.getScheduler().performOneTick();
                String result=user.nextMessage();
                if(result!=null) { assertTrue(result.contains(expected),result); return; }
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
            }
            fail("Timed out waiting for /cs reload");
        };
        refresh.accept(reload,"Reloaded");
        assertEquals("fixture",plugin.getConfig().getString("default-song"));
        String[] play={"play",""};
        assertTrue(plugin.onTabComplete(user,command,"cs",play).contains("fixture"));
        plugin.onCommand(user,command,"cs",new String[]{"recommend","add","fixture","Start","here"});
        assertTrue(user.nextMessage().contains("Recommended fixture"));
        assertEquals(Map.of("fixture","Start here"),Recommendations.load(data).entries());
        assertTrue(plugin.onTabComplete(user,command,"cs",new String[]{"recommend","add",""}).isEmpty());
        plugin.onCommand(user,command,"cs",new String[0]);
        menu=SongMenu.current(user);
        assertEquals(Material.NETHER_STAR,menu.getInventory().getItem(4).getType());
        assertEquals(-1,menu.navigate(4));
        assertEquals("fixture",menu.song(22));
        assertEquals(Material.DIAMOND,menu.getInventory().getItem(22).getType());
        assertTrue(menu.getInventory().getItem(22).getItemMeta().hasLore());
        var click=user.simulateInventoryClick(user.getOpenInventory(),org.bukkit.event.inventory.ClickType.RIGHT,22);
        assertTrue(click.isCancelled());
        server.getScheduler().performOneTick();
        assertEquals("",user.nextMessage());
        assertTrue(user.nextMessage().contains("Top 10"));
        while(user.nextMessage()!=null) {}
        var dir=Fixture.create(data.resolve("charts/duplicate"));
        refresh.accept(reload,"Reload failed");
        Files.writeString(dir.resolve("chart.json"),"{");
        assertTrue(plugin.onTabComplete(user,command,"cs",new String[]{"reload",""}).contains("fixture"));
        // An unrelated invalid chart must not block a targeted reload.
        refresh.accept(new String[]{"reload","fixture"},"Reloaded");
        config.set("default-song","");
        config.save(data.resolve("config.yml").toFile());
        refresh.accept(reload,"Reload failed");
        assertEquals("fixture",plugin.getConfig().getString("default-song"));
        assertTrue(plugin.onTabComplete(user,command,"cs",play).contains("fixture"));
        Files.move(dir,data.resolve("removed"));
        Files.delete(zip);
        refresh.accept(reload,"Reloaded");
        assertEquals("",plugin.getConfig().getString("default-song"));
        assertFalse(plugin.onTabComplete(user,command,"cs",play).contains("fixture"));
        try(var busy=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
            config.set("pack-port",busy.getLocalPort());
            config.save(data.resolve("config.yml").toFile());
            refresh.accept(reload,"Reload failed");
            assertEquals(0,plugin.getConfig().getInt("pack-port"));
        }
    }
    @Test void controlsRequireReleaseAndRestoreSlots() {
        var plugin=MockBukkit.createMockPlugin();
        var commands=new ArrayList<String>();
        var p=new PlayerMock(server,"Controls") {
            @Override public boolean performCommand(String command) { return commands.add(command); }
        };
        server.addPlayer(p);
        var inv=p.getInventory();
        p.setGameMode(org.bukkit.GameMode.SURVIVAL);
        inv.setItem(1,new org.bukkit.inventory.ItemStack(Material.STONE,8));
        inv.setItem(15,new org.bukkit.inventory.ItemStack(Material.DIRT));
        inv.setItemInOffHand(new org.bukkit.inventory.ItemStack(Material.SHIELD));
        inv.setItem(0,new org.bukkit.inventory.ItemStack(Material.APPLE,3));
        inv.setItem(8,new org.bukkit.inventory.ItemStack(Material.DIAMOND));
        inv.setHeldItemSlot(6);
        var runs=new HashMap<UUID,Run>();
        // The server fixture may already have handed this player its lobby compass.
        inv.setItem(4,null);
        // MockBukkit has no ItemComponentTypesBridge. Supply release events ourselves.
        var controls=new Controls(plugin,runs,item->{});
        controls.lobby(p,lang,false);
        inv.setHeldItemSlot(4);
        java.util.function.Supplier<org.bukkit.event.player.PlayerInteractEvent> press=()->
            new org.bukkit.event.player.PlayerInteractEvent(p,org.bukkit.event.block.Action.RIGHT_CLICK_AIR,
                inv.getItemInMainHand(),null,org.bukkit.block.BlockFace.SELF,org.bukkit.inventory.EquipmentSlot.HAND);
        controls.interact(press.get(),0);
        assertEquals(List.of("cs"),commands);
        inv.setHeldItemSlot(6);
        var lane=new Lane(server.getWorld("lobby"),10,song);
        runs.put(p.getUniqueId(),new Run(p,lane,lang,new AudioMix(),score->{}));
        controls.enter(p,lang);
        assertEquals(org.bukkit.GameMode.ADVENTURE,p.getGameMode());
        assertFalse(inv.contains(Material.STONE));
        assertFalse(inv.contains(Material.DIRT));
        assertTrue(inv.getItemInOffHand().getType().isAir());
        assertEquals(4,inv.getHeldItemSlot());
        assertEquals(Material.ECHO_SHARD,inv.getItem(0).getType());
        assertEquals(Material.ORANGE_DYE,inv.getItem(1).getType());
        assertEquals(Material.RED_DYE,inv.getItem(8).getType());
        inv.setHeldItemSlot(0);
        controls.interact(press.get(),100);
        controls.interact(press.get(),300);
        assertEquals(1,commands.size());
        controls.release(new io.papermc.paper.event.player.PlayerStopUsingItemEvent(p,inv.getItemInMainHand(),3));
        controls.interact(press.get(),500);
        assertEquals(List.of("cs","cs retry"),commands);
        inv.setHeldItemSlot(1);
        controls.interact(press.get(),510);
        controls.release(new io.papermc.paper.event.player.PlayerStopUsingItemEvent(p,inv.getItemInMainHand(),1));
        controls.interact(press.get(),515);
        assertEquals(List.of("cs","cs retry","cs restart"),commands);
        inv.setHeldItemSlot(8);
        controls.interact(press.get(),520);
        controls.release(new io.papermc.paper.event.player.PlayerStopUsingItemEvent(p,inv.getItemInMainHand(),1));
        controls.held(new org.bukkit.event.player.PlayerItemHeldEvent(p,8,7));
        controls.interact(press.get(),600);
        assertEquals(3,commands.size());
        controls.release(new io.papermc.paper.event.player.PlayerStopUsingItemEvent(p,inv.getItemInMainHand(),2));
        controls.interact(press.get(),2200);
        assertEquals(3,commands.size());
        controls.release(new io.papermc.paper.event.player.PlayerStopUsingItemEvent(p,inv.getItemInMainHand(),2));
        controls.interact(press.get(),2400);
        assertEquals("cs leave",commands.getLast());
        controls.restore(p);
        assertEquals(org.bukkit.GameMode.SURVIVAL,p.getGameMode());
        assertEquals(8,inv.getItem(1).getAmount());
        assertEquals(Material.DIRT,inv.getItem(15).getType());
        assertEquals(Material.SHIELD,inv.getItemInOffHand().getType());
        assertEquals(6,inv.getHeldItemSlot());
        assertEquals(3,inv.getItem(0).getAmount());
        assertEquals(Material.DIAMOND,inv.getItem(8).getType());
    }
    @Test void replacePackOnSamePort(@TempDir Path dir) throws Exception {
        Path source=worlds.resolve("fixture");
        Path copy=Files.createDirectory(dir.resolve("fixture"));
        try(var files=Files.list(source)) {
            for(Path file:files.toList()) Files.copy(file,copy.resolve(file.getFileName()));
        }
        assertSame(song,Chart.read(copy).resolve(song));
        var fromDisk=Chart.read(copy,dir.resolve("cache")).resolve(null);
        try(var server=Pack.serve("127.0.0.1",0,List.of(fromDisk))) {
            var url="http://127.0.0.1:"+server.server().getAddress().getPort()+fromDisk.pack().path();
            try(var in=URI.create(url).toURL().openStream()) { assertArrayEquals(song.pack().bytes(),in.readAllBytes()); }
        }
        var notes=song.chart().notes().stream().filter(Chart.Note::checkpoint).toList();
        Files.copy(source.resolve(notes.getLast().audio()),copy.resolve(notes.getFirst().audio()),StandardCopyOption.REPLACE_EXISTING);
        var changed=Chart.read(copy).resolve(song);
        assertNotEquals(song.pack().path(),changed.pack().path());
        assertSame(song.scene(),changed.scene());
        try(var http=Pack.serve("127.0.0.1",0,List.of(song))) {
            String url="http://127.0.0.1:"+http.server().getAddress().getPort();
            http.publish(List.of(changed));
            try(var in=URI.create(url+changed.pack().path()).toURL().openStream()) {
                assertArrayEquals(changed.pack().bytes(),in.readAllBytes());
            }
            assertThrows(FileNotFoundException.class,()->URI.create(url+song.pack().path()).toURL().openStream());
        }
    }
    @Test void actualPack() throws Exception {
        var s=Pack.serve("127.0.0.1",0,List.of(song));
        try(s; var stream=URI.create("http://127.0.0.1:"+s.server().getAddress().getPort()+song.pack().path()).toURL().openStream()) {
            var bytes=stream.readAllBytes();
            assertArrayEquals(song.pack().bytes(),bytes);
            var zip=new ZipInputStream(new ByteArrayInputStream(bytes));
            var entries=new HashSet<String>();
            for(ZipEntry e;(e=zip.getNextEntry())!=null;) {
                entries.add(e.getName());
                if(e.getName().endsWith("sounds.json")) {
                    var sounds=com.google.gson.JsonParser.parseString(new String(zip.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                    for(var track:song.chart().tracks()) {
                        var id=Pack.musicKey(song.id(),track).split(":")[1];
                        var file=sounds.getAsJsonObject(id).getAsJsonArray("sounds").get(0).getAsJsonObject().get("name").getAsString();
                        assertEquals(Pack.key(song.id(),track.audio()),file);
                    }
                }
            }
            assertTrue(entries.contains("assets/cubestrider/sounds.json"));
            assertEquals(2+song.chart().notes().stream().filter(Chart.Note::checkpoint).count(),entries.size());
            for(var n:song.chart().notes()) if(n.checkpoint()) assertTrue(entries.contains("assets/cubestrider/sounds/fixture/"+n.audio().replace(".ogg","")+".ogg"));
        }
        assertTrue(s.workers().isShutdown());
    }
    @Test void staleArenaIsMovedIntactAndCurrentArenaIsReused(@TempDir Path temp) throws Exception {
        Path arena=Files.createDirectory(temp.resolve("cubestrider_sky"));
        Files.writeString(arena.resolve("level.dat"),"legacy");
        Path backup=CubeStrider.archiveStaleArena(arena);
        assertEquals("legacy",Files.readString(backup.resolve("level.dat")));
        assertFalse(Files.exists(arena));
        Files.createDirectory(arena);
        Path registry=arena.resolve("cubestrider-lanes.txt");
        Files.write(registry,List.of(song.mapKey()));
        assertNull(CubeStrider.archiveStaleArena(arena));
        Files.writeString(registry,"");
        assertNull(CubeStrider.archiveStaleArena(arena));
    }
    @Test void placementSupportsFollowLiveBlocks() {
        var chart=new com.google.gson.Gson().fromJson("""
            {"notes":[{"ms":0,"pos":[0,0,0]},
                      {"ms":600,"landing":600,"pos":[0,0,0],"condition":{"type":"place_block","pos":[1,1,0],"block":"stone"}},
                      {"ms":900,"landing":900,"pos":[0,0,0],"condition":{"type":"interact","pos":[1,1,1],"block":"gold_block"}}],
             "events":[{"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":1}},
                       {"ms":600,"pos":[1,0,0],"block":"white_concrete"},
                       {"ms":600,"pos":[1,0,0],"block":"air","trigger":1}]}
            """,Chart.class);
        var scene=Map.of(new Chart.Pos(1,1,1),Material.GOLD_BLOCK.createBlockData());
        var states=Map.of("white_concrete",Material.WHITE_CONCRETE.createBlockData(),"air",Material.AIR.createBlockData());
        var testSong=new Chart.Song("test",chart,scene,states,song.pack(),"test");
        var supports=new ArrayList<Set<Material>>();
        var lane=new Lane(server.getWorld("lobby"),21,testSong,(item,allowed)->supports.add(allowed));
        var player=server.addPlayer();
        lane.seek(0);
        lane.advance(0,player);
        lane.actions.syncStock(player,chart,1);
        assertEquals(Set.of(Material.GOLD_BLOCK),supports.getLast());
        lane.advance(650,player);
        lane.actions.syncStock(player,chart,1);
        assertEquals(Set.of(Material.GOLD_BLOCK,Material.WHITE_CONCRETE),supports.getLast());
        lane.trigger(1,650);
        lane.advance(650,player);
        lane.actions.syncStock(player,chart,1);
        assertEquals(Set.of(Material.GOLD_BLOCK),supports.getLast());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"glass","stone"})
    void aimingSelectsFreeOrOrderedMaterialBeforePlacement(String freeMaterial,@TempDir Path dir) throws Exception {
        var chart=Fixture.create(dir.resolve("aim"));
        Files.writeString(chart.resolve("chart.json"),"""
            {"title":"Aim","formatVersion":2,
             "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"audio":"0.ogg"},
                      {"ms":500,"landing":500,"pos":[0,0,0],"radius":2,
                       "condition":{"type":"place_block","pos":[1,0,0],"block":"stone"}},
                      {"ms":800,"landing":800,"pos":[0,0,0],"radius":2,
                       "condition":{"type":"place_block","mode":"free","pos":[-1,0,0],"block":"%s"}},
                      {"ms":1300,"landing":1300,"pos":[3,0,0],"radius":0.8}],
             "events":[{"ms":0,"pos":[0,0,0],"block":"gold_block"},
                       {"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":1}},
                       {"ms":0,"pos":[-1,-1,0],"block":"diamond_block"},
                       {"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"%s","amount":1}}]}
            """.formatted(freeMaterial,freeMaterial));
        var supports=new ArrayList<Set<Material>>();
        var lane=new Lane(server.getWorld("lobby"),36,Chart.load(chart),(item,allowed)->supports.add(allowed));
        while(!lane.prepare(System.nanoTime()+5_000_000L)) {}
        var p=new WatchTest.Viewer(server,"Aim");
        p.setGameMode(org.bukkit.GameMode.ADVENTURE);
        var run=new Run(p,lane,lang,new AudioMix(),s->{});
        assertTrue(run.enter());
        run.jump(p.getLocation(),0);
        var base=lane.surface(0,-1,0).getBlock();
        var pose=p.getLocation();
        pose.setYaw(-90);
        p.teleport(pose);
        run.tick(100);
        assertEquals(Material.STONE,p.getInventory().getItemInMainHand().getType());
        assertEquals(Set.of(Material.GOLD_BLOCK),supports.getLast());
        assertTrue(run.interact(base,org.bukkit.block.BlockFace.EAST,false,100));
        pose.setYaw(90);
        p.teleport(pose);
        run.tick(200);
        assertEquals(Material.matchMaterial(freeMaterial),p.getInventory().getItemInMainHand().getType());
        assertEquals(Set.of(Material.GOLD_BLOCK,Material.DIAMOND_BLOCK),supports.getLast());
        assertTrue(run.interact(base,org.bukkit.block.BlockFace.WEST,false,200));
        assertEquals(1,run.nextTarget());
        run.stop();
    }

    @Test void repeatedGlassUsesItsRevealAndSkippedPlacementKeepsStock(@TempDir Path dir) throws Exception {
        var chart=Fixture.create(dir.resolve("repeated"));
        Files.writeString(chart.resolve("chart.json"),"""
            {"title":"Reveals","formatVersion":2,
             "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"audio":"0.ogg"},
                      {"ms":300,"landing":300,"pos":[0,0,0],"radius":2,
                       "condition":{"type":"break_block","mode":"free","pos":[1,1,0],"block":"glass"}},
                      {"ms":1800,"landing":1800,"pos":[0,0,0],"radius":2,
                       "condition":{"type":"break_block","mode":"free","pos":[1,1,0],"block":"glass"}},
                      {"ms":1850,"landing":1850,"pos":[0,0,0],"radius":2,
                       "condition":{"type":"place_block","mode":"free","pos":[1,0,0],"block":"stone"}},
                      {"ms":1950,"landing":1950,"pos":[2,0,0],"radius":0.8,"audio":"1950.ogg"},
                      {"ms":2500,"landing":2500,"pos":[5,0,0],"radius":0.8}],
             "events":[{"ms":0,"pos":[1,1,0],"block":"glass"},
                       {"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":1}},
                       {"ms":1500,"pos":[1,1,0],"block":"glass"},
                       {"ms":1850,"pos":[1,2,0],"trigger":3,"block":"gold_block"}]}
            """);
        var lane=new Lane(server.getWorld("lobby"),35,Chart.load(chart),(item,allowed)->assertEquals(Set.of(Material.GLASS),allowed));
        while(!lane.prepare(System.nanoTime()+5_000_000L)) {}
        var p=new WatchTest.Viewer(server,"Clicker");
        var run=new Run(p,lane,lang,new AudioMix(),s->{});
        assertTrue(run.enter());
        run.jump(p.getLocation(),0);
        var glass=lane.surface(1,0,0).getBlock();
        run.tick(1400);
        run.interact(glass,org.bukkit.block.BlockFace.UP,true,1400);
        assertTrue(glass.getType().isAir());
        assertEquals(0,run.score().perfect());
        assertEquals(1,run.score().miss());
        run.tick(1800);
        assertEquals(Material.GLASS,glass.getType());
        run.interact(glass,org.bukkit.block.BlockFace.UP,true,1800);
        assertTrue(glass.getType().isAir());
        assertEquals(1,run.score().perfect());
        run.ground(lane.surface(2,0,0),1950);
        assertEquals(2,run.score().miss());
        assertTrue(run.retry(false));
        assertTrue(glass.getType().isAir());
        assertTrue(lane.surface(1,-1,0).getBlock().getType().isAir());
        assertTrue(lane.surface(1,1,0).getBlock().getType().isAir());
        var item=p.getInventory().getItemInMainHand();
        assertEquals(Material.STONE,item.getType());
        assertEquals(1,item.getAmount());
        run.stop();
    }

    @Test void lateBreakStillOpensGateAndRetainsCheckpointOutcome(@TempDir Path dir) throws Exception {
        var chart=Fixture.create(dir.resolve("free"));
        Files.writeString(chart.resolve("chart.json"),"""
            {"title":"Glass","formatVersion":2,
             "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"audio":"0.ogg"},
                      {"ms":500,"landing":500,"pos":[0,0,0],"radius":3,
                       "condition":{"type":"break_block","mode":"free","pos":[1,1,0],"block":"glass"}},
                      {"ms":850,"landing":850,"pos":[2,0,0],"radius":0.8},
                      {"ms":1700,"landing":1700,"pos":[2,0,0],"radius":2,
                       "condition":{"type":"interact","mode":"free","pos":[2,0,0]}},
                      {"ms":1950,"landing":1950,"pos":[3,0,0],"radius":0.8,"audio":"1950.ogg"},
                      {"ms":2500,"landing":2500,"pos":[5,0,0],"radius":0.8}],
             "events":[{"ms":0,"pos":[1,1,0],"block":"glass"},
                       {"ms":0,"pos":[2,0,0],"block":"stone"},
                       {"ms":500,"pos":[3,0,0],"trigger":1,"block":"gold_block"},
                       {"ms":500,"pos":[3,1,0],"trigger":1,"on":"hit","block":"diamond_block"},
                       {"ms":1700,"pos":[2,1,0],"trigger":3,"block":"emerald_block"}]}
            """);
        var lane=new Lane(server.getWorld("lobby"),31,Chart.load(chart));
        while(!lane.prepare(System.nanoTime()+5_000_000L)) {}
        var p=new WatchTest.Viewer(server,"Breaker");
        var run=new Run(p,lane,lang,new AudioMix(),s->{});
        assertTrue(run.enter());
        var glass=lane.surface(1,0,0).getBlock();
        var gate=lane.surface(3,-1,0).getBlock();
        var face=org.bukkit.block.BlockFace.UP;
        run.jump(p.getLocation(),0);
        p.teleport(lane.surface(2,0,0));
        run.ground(p.getLocation(),850);
        assertEquals(1,run.score().perfect());
        assertEquals(0,run.score().miss());
        run.tick(1501);
        assertEquals(1,run.score().miss());
        assertEquals(Material.GLASS,glass.getType());
        assertTrue(gate.getType().isAir());
        run.interact(glass,face,true,1550);
        run.tick(1550);
        assertTrue(glass.getType().isAir());
        assertEquals(Material.GOLD_BLOCK,gate.getType());
        assertTrue(gate.getRelative(face).getType().isAir());
        assertEquals(1,run.score().miss());
        p.teleport(lane.surface(3,0,0));
        run.ground(p.getLocation(),1950);
        assertEquals(4,run.checkpoint());
        assertEquals(2,run.score().miss());
        assertTrue(run.retry(false));
        assertTrue(glass.getType().isAir());
        assertEquals(Material.GOLD_BLOCK,gate.getType());
        assertTrue(gate.getRelative(face).getType().isAir());
        assertTrue(lane.surface(2,0,0).getBlock().getType().isAir());
        assertTrue(run.retry(true));
        assertEquals(Material.GLASS,glass.getType());
        run.jump(p.getLocation(),3000);
        run.interact(lane.surface(2,-1,0).getBlock(),face,false,3200);
        run.tick(3200);
        assertEquals(Material.EMERALD_BLOCK,lane.surface(2,0,0).getBlock().getType());
        assertEquals(1,run.score().miss());
        run.interact(glass,face,true,3500);
        run.tick(3500);
        assertEquals(Material.DIAMOND_BLOCK,gate.getRelative(face).getType());
        assertEquals(1,run.score().perfect());
        run.stop();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"ordered","free","required"})
    void interactionStockAndRetry(String mode,@TempDir Path dir) throws Exception {
        Path demo=Files.createDirectory(dir.resolve("demo"));
        Files.copy(worlds.resolve("fixture/0.ogg"),demo.resolve("theme.ogg"));
        Files.writeString(demo.resolve("chart.json"),"""
            {"title":"build","formatVersion":2,"bpm":100,
             "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"audio":"theme.ogg"},
                      {"ms":500,"landing":500,"pos":[0,0,0],"radius":1,"condition":{"type":"place_block","pos":[1,0,0],"block":"stone","mode":"%s"}},
                      {"ms":1000,"landing":1000,"pos":[0,0,0],"radius":1,"condition":{"type":"break_block","pos":[1,0,0],"block":"stone"}},
                      {"ms":1600,"landing":1600,"pos":[3,0,0],"radius":1,"condition":{"type":"enter","pos":[3,1,0],"to":[3,2,0]}}],
             "events":[{"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":1}},
                       {"ms":400,"pos":[0,0,0],"block":"gold_block","preview":%d}]}
            """.formatted(mode,mode.equals("free")?2:1));
        var song=Chart.load(demo);
        var supports=new ArrayList<Set<Material>>();
        var lane=new Lane(server.getWorld("lobby"),32+List.of("ordered","free","required").indexOf(mode),song,(item,allowed)->supports.add(allowed));
        while(!lane.prepare(System.nanoTime()+5_000_000L)) {}
        var p=new PlayerMock(server,"Builder"+mode) {
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int count,double dx,double dy,double dz,double speed,T data) {}
        };
        server.addPlayer(p);
        p.setGameMode(org.bukkit.GameMode.ADVENTURE);
        var score=new AtomicInteger(-1);
        var run=new Run(p,lane,lang,new AudioMix(),s->score.set(s.points()));
        assertTrue(run.enter());
        var origin=lane.spawn(song.chart().notes().getFirst());
        var base=origin.clone().subtract(0,1,0).getBlock();
        var east=org.bukkit.block.BlockFace.EAST;
        var placed=base.getRelative(east);
        for(int t:List.of(0,2000)) {
            assertTrue(placed.getType().isAir());
            supports.clear();
            run.jump(origin,t);
            run.tick(t+50);
            assertEquals(Material.GOLD_BLOCK,base.getType());
            assertEquals(List.of(Set.of(Material.GOLD_BLOCK)),supports);
            var inv=p.getInventory();
            assertEquals(2,inv.getHeldItemSlot());
            var hand=inv.getItemInMainHand();
            assertEquals(Material.STONE,hand.getType());
            assertEquals(1,hand.getAmount());
            assertTrue(PlayerActions.isBuildingItem(hand));
            assertFalse(run.interact(base,org.bukkit.block.BlockFace.NORTH,false,t+500));
            inv.setHeldItemSlot(4);
            assertFalse(run.interact(base,east,false,t+500));
            inv.setHeldItemSlot(2);
            inv.setItem(2,new org.bukkit.inventory.ItemStack(Material.STONE));
            assertFalse(run.interact(base,east,false,t+500));
            inv.setItem(2,hand);
            assertTrue(run.interact(base,east,false,t+500));
            assertTrue(placed.getType().isAir());
            var before=placed.getState();
            placed.setType(Material.STONE);
            var event=new org.bukkit.event.block.BlockPlaceEvent(placed,before,base,hand,p,true,org.bukkit.inventory.EquipmentSlot.HAND);
            assertTrue(run.canPlace(event));
            event.setCancelled(true);
            run.placed(event,t+500);
            assertTrue(run.canPlace(event));
            event.setCancelled(false);
            run.placed(event,t+500);
            assertFalse(run.canPlace(event));
            run.tick(t+550);
            assertTrue(inv.getItemInMainHand().getType().isAir());
            assertEquals(Material.STONE,placed.getType());
            if(t==0) assertTrue(run.retry(true));
        }
        run.interact(placed,east,true,3000);
        assertTrue(placed.getType().isAir());
        p.teleport(origin.clone().add(3,0,0));
        run.tick(3600);
        assertEquals(1000000,score.get());
        run.stop();
    }
    @Test void successivePlacementsRestoreCheckpointStock(@TempDir Path dir) throws Exception {
        Path demo=Files.createDirectory(dir.resolve("bridge"));
        Files.copy(worlds.resolve("fixture/0.ogg"),demo.resolve("theme.ogg"));
        Files.writeString(demo.resolve("chart.json"),"""
            {"title":"bridge","formatVersion":2,"bpm":100,
             "notes":[{"ms":0,"pos":[0,0,0],"radius":1,"audio":"theme.ogg"},
                      {"ms":500,"landing":500,"pos":[0,0,0],"radius":2,"condition":{"type":"place_block","pos":[1,0,0],"block":"stone"}},
                      {"ms":1000,"landing":900,"pos":[1,0,0],"radius":0.8,"audio":"theme.ogg"},
                      {"ms":1500,"landing":1500,"pos":[1,0,0],"radius":2,"condition":{"type":"place_block","pos":[2,0,0],"block":"stone"}},
                      {"ms":1800,"landing":1800,"pos":[1,0,0],"radius":2,"condition":{"type":"place_block","pos":[3,0,0],"block":"stone"}},
                      {"ms":2200,"landing":2200,"pos":[3,0,0],"radius":0.8}],
             "events":[{"ms":0,"pos":[0,0,0],"block":"gold_block"},
                       {"ms":0,"pos":[0,0,0],"action":{"type":"give","item":"stone","amount":4}},
                       {"ms":100,"pos":[0,0,0],"action":{"type":"take","item":"stone","amount":1}}]}
            """);
        var song=Chart.load(demo);
        var supports=new ArrayList<Set<Material>>();
        var lane=new Lane(server.getWorld("lobby"),20,song,(item,allowed)->supports.add(allowed));
        while(!lane.prepare(System.nanoTime()+5_000_000L)) {}
        var p=new PlayerMock(server,"Bridge") {
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int count,double dx,double dy,double dz,double speed,T data) {}
        };
        server.addPlayer(p);
        p.setGameMode(org.bukkit.GameMode.ADVENTURE);
        var run=new Run(p,lane,lang,new AudioMix(),s->{});
        assertTrue(run.enter());
        var inv=p.getInventory();
        var base=p.getLocation().subtract(0,1,0).getBlock();
        var east=org.bukkit.block.BlockFace.EAST;
        java.util.function.BiConsumer<Integer,Integer> build=(offset,time)->{
            var against=base.getRelative(east,offset);
            var dest=against.getRelative(east);
            var hand=inv.getItemInMainHand();
            assertEquals(3-offset,hand.getAmount());
            assertEquals(Set.of(against.getType()),supports.getLast());
            assertTrue(run.interact(against,east,false,time));
            var before=dest.getState();
            dest.setType(Material.STONE);
            run.placed(new org.bukkit.event.block.BlockPlaceEvent(dest,before,against,hand,p,true,org.bukkit.inventory.EquipmentSlot.HAND),time);
            // Simulate vanilla decrement, then let the next server tick reconcile the slot.
            hand.setAmount(hand.getAmount()-1);
            inv.setItem(2,hand.getAmount()==0?null:hand);
            run.tick(time+50);
            if(offset<2) assertEquals(2-offset,inv.getItemInMainHand().getAmount());
        };
        run.jump(p.getLocation(),0);
        run.tick(50);
        assertEquals(4,inv.getItemInMainHand().getAmount());
        run.tick(100);
        build.accept(0,500);
        var checkpoint=lane.spawn(song.chart().notes().get(2));
        p.teleport(checkpoint);
        run.ground(checkpoint,900);
        build.accept(1,1500);
        assertTrue(run.retry(false));
        assertEquals(Material.STONE,base.getRelative(east).getType());
        assertTrue(base.getRelative(east,2).getType().isAir());
        assertEquals(2,inv.getHeldItemSlot());
        assertEquals(2,inv.getItemInMainHand().getAmount());
        run.jump(checkpoint,2000);
        build.accept(1,2500);
        build.accept(2,2800);
        assertTrue(inv.getItemInMainHand().getType().isAir());
        run.stop();
    }
    @Test void actionBarKeepsUpdatingWithActualTiming() {
        var player=new PlayerMock(server,"Meter") {
            net.kyori.adventure.text.Component bar;
            @Override public void sendActionBar(net.kyori.adventure.text.Component component) { bar=component; }
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int n,double dx,double dy,double dz,double speed,T data) {}
            String text() {
                return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(bar);
            }
        };
        server.addPlayer(player);
        var notes=song.chart().notes();
        var lane=new Lane(server.getWorld("lobby"),7,song);
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        assertTrue(run.retry(true));

        long early=500000;
        run.jump(lane.spawn(notes.getFirst()),early);
        player.teleport(lane.spawn(notes.get(1)));
        player.setOnGround(true);
        assertTrue(run.tick(early+notes.get(1).landing()-120));
        assertTrue(run.tick(early+notes.get(1).landing()-119));
        assertTrue(player.text().contains("PERFECT"),player.text());
        assertEquals("-".repeat(13)+"▬"+"-".repeat(17)+"   PERFECT",player.text());
        assertTrue(run.retry(false));
        assertEquals("Move or jump to start",player.text());
        assertTrue(run.retry(true));
        long late=600000;
        run.jump(lane.spawn(notes.getFirst()),late);
        player.teleport(lane.spawn(notes.get(1)));
        player.setOnGround(true);
        assertTrue(run.tick(late+notes.get(1).landing()+600));
        assertTrue(run.tick(late+notes.get(1).landing()+601));
        assertTrue(player.text().contains("LATE"),player.text());

        assertTrue(run.retry(true));
        long missed=700000;
        run.jump(lane.spawn(notes.getFirst()),missed);
        player.setOnGround(false);
        assertTrue(run.tick(missed+notes.get(1).landing()+1001));
        assertFalse(player.text().contains("MISS"),"time in the air never resets");
        assertEquals(lane.spawn(notes.getFirst()),player.getLocation());
        player.teleport(lane.spawn(notes.get(1)));
        player.setOnGround(true);
        assertTrue(run.tick(missed+notes.get(1).landing()+1002));
        assertTrue(run.tick(missed+notes.get(1).landing()+1003));
        assertTrue(player.text().contains("MISS"),player.text());
        assertEquals(lane.spawn(notes.get(1)),player.getLocation());
        run.stop();
    }
    @Test void quickJumpFromPadEdgeUsesActualPositionForLanding() {
        var player=new PlayerMock(server,"EdgeJump") {
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
        };
        server.addPlayer(player);
        var notes=song.chart().notes();
        var lane=new Lane(server.getWorld("lobby"),14,song);
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        assertTrue(run.enter());
        long origin=750000;
        run.jump(player.getLocation(),origin);

        var pad=notes.get(1);
        var edge=lane.spawn(pad).add(.78,0,0);
        var previousMove=edge.clone().add(.03,.04,0);
        assertTrue(lane.on(pad,edge));
        assertFalse(lane.on(pad,previousMove));
        player.teleport(edge);

        long takeoff=origin+pad.landing()+50;
        run.jump(previousMove,takeoff);
        assertEquals(1,run.score().perfect(),"the takeoff callback should recover the unsampled landing");
        run.ground(edge,takeoff);
        var next=notes.get(2);
        run.ground(lane.spawn(next),origin+next.landing());
        assertEquals(2,run.score().perfect());
        assertEquals(0,run.score().miss());
        run.stop();
    }
    @Test void edgeLandingUsesFootprintBeforeHorizontalMotion() {
        // MockBukkit does not implement Block.getCollisionShape().
        var world=new WorldMock(Material.AIR,-64,320,64) {
            final BlockMock pad=new BlockMock(Material.STONE,new Location(this,4,Chart.FLOOR,0)) {
                @Override public VoxelShape getCollisionShape() {
                    return new VoxelShape() {
                        @Override public Collection<BoundingBox> getBoundingBoxes() {
                            return getType().isAir()?List.of():List.of(new BoundingBox(0,0,0,1,1,1));
                        }
                        @Override public boolean overlaps(BoundingBox box) {
                            return getBoundingBoxes().stream().anyMatch(box::overlaps);
                        }
                    };
                }
            };
            @Override public BlockMock getBlockAt(int x,int y,int z) {
                return x==4 && y==Chart.FLOOR && z==0?pad:super.getBlockAt(x,y,z);
            }
        };
        world.setName("edge");
        server.addWorld(world);
        var player=new PlayerMock(server,"EdgeLanding") {
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
        };
        server.addPlayer(player);
        var pad=new Chart.Note(650,new int[]{4,0,0},.9,null,0f,600);
        var notes=List.of(song.chart().notes().getFirst(),pad,song.chart().notes().get(2));
        var jump=new Chart.Event(650,pad.pos(),null,0,0,1,null,"jump",null,null,null,0,0,
                null,null,null,null,null,null);
        var chart=new Chart("Edge","Test",100,new int[3],notes,List.of(jump),List.of(),List.of());
        var lane=new Lane(world,0,new Chart.Song("edge",chart,Map.of(),Map.of(),song.pack(),"edge"));
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        assertTrue(run.enter());
        run.jump(player.getLocation(),0);
        var surface=lane.spawn(pad);
        var before=surface.clone().add(.77,.12,0);
        var after=surface.clone().add(1.08,0,0);
        assertFalse(lane.on(pad,after));
        player.setLocation(before);
        player.setOnGround(false);
        run.moved(before,after,400);
        assertEquals(1,run.nextTarget(),"airborne pass");
        player.setOnGround(true);
        run.moved(before,after.clone().add(0,.1,0),450);
        assertEquals(1,run.nextTarget(),"different surface height");
        world.getBlockAt(5,Chart.FLOOR,0).setType(Material.STONE);
        player.setLocation(surface.clone().add(.81,.12,0));
        run.moved(before,after,500);
        assertEquals(1,run.nextTarget(),"only the neighbouring block supports the player");
        player.setLocation(before);
        world.pad.setType(Material.AIR);
        run.moved(before,after,550);
        assertEquals(1,run.nextTarget(),"target block has disappeared");

        world.getBlockAt(5,Chart.FLOOR,0).setType(Material.AIR);
        world.pad.setType(Material.STONE);
        run.moved(before.clone().add(.05,0,0),after,600);
        assertEquals(1,run.score().perfect(),"credit at landing even with stale event coordinates");
        player.setLocation(after);
        run.tick(625);
        run.jump(after,650);
        assertEquals(0,lane.timeline.elapsed(jump,650),"the edge pad triggers its jump action");
        assertEquals(2,run.nextTarget());
        run.ground(lane.spawn(notes.get(2)),1250);
        assertEquals(2,run.score().perfect());
        assertEquals(0,run.score().miss());
        run.stop();
    }
    @Test void bossBarShowsCurrentScoreAndAvailableMaximum() {
        var player=new PlayerMock(server,"ScoreMeter") {
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
        };
        server.addPlayer(player);
        var notes=song.chart().notes();
        var lane=new Lane(server.getWorld("lobby"),15,song);
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        var plain=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        assertTrue(run.retry(true));
        assertTrue(plain.serialize(player.getBossBars().iterator().next().name()).endsWith("   0 / 0"));

        long origin=900000;
        run.jump(lane.spawn(notes.getFirst()),origin);
        player.teleport(lane.spawn(notes.get(1)));
        player.setOnGround(true);
        assertTrue(run.tick(origin+notes.get(1).landing()+101));
        assertTrue(plain.serialize(player.getBossBars().iterator().next().name()).endsWith("   249,969 / 250,000"));

        player.teleport(lane.spawn(notes.get(3)));
        assertTrue(run.tick(origin+notes.get(3).landing()));
        assertEquals(1,run.score().miss());
        assertTrue(plain.serialize(player.getBossBars().iterator().next().name()).endsWith("   499,969 / 750,000"));
        run.stop();
        assertTrue(player.getBossBars().isEmpty());
    }

    @Test void mixChangesApplyToHitsImmediatelyAndMusicOnRetry() {
        var player=new PlayerMock(server,"Audio") {
            final List<String> played=new ArrayList<>();
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {
                played.add(sound+" "+category+" "+volume);
            }
            @Override public void stopSound(String sound, SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int n,double dx,double dy,double dz,double speed,T data) {}
        };
        server.addPlayer(player);
        var lane=new Lane(server.getWorld("lobby"),13,song);
        var mix=new AudioMix();
        var run=new Run(player,lane,lang,mix,score->{});
        var notes=song.chart().notes();
        assertTrue(run.retry(true));
        run.jump(lane.spawn(notes.getFirst()),0);
        mix.music=45;
        run.ground(lane.spawn(notes.get(1)),notes.get(1).landing());
        run.ground(lane.spawn(notes.get(2)),notes.get(2).landing());
        assertTrue(run.retry(true));
        run.jump(lane.spawn(notes.getFirst()),5000);
        assertEquals(List.of(Pack.key(song.id(),0)+" RECORDS 0.68",Pack.key(song.id(),0)+" RECORDS 0.45"),player.played);
    }
    @Test void walkingMovementStartsClockAndMusicButTurningDoesNot() {
        var player=new PlayerMock(server,"Walker") {
            final List<String> played=new ArrayList<>();
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {
                played.add(sound);
            }
            @Override public void stopSound(String sound,SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int n,double dx,double dy,double dz,double speed,T data) {}
        };
        server.addPlayer(player);
        var notes=song.chart().notes();
        var lane=new Lane(server.getWorld("lobby"),9,song);
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        assertTrue(run.retry(true));
        assertTrue(player.played.isEmpty(),"retry waits for movement");
        Location start=lane.spawn(notes.getFirst());
        Location turned=start.clone();
        turned.setYaw(turned.getYaw()+35);
        long origin=900000;
        run.moved(start,turned,origin);
        assertTrue(player.played.isEmpty(),"turning the camera does not start the music");
        Location step=start.clone().add(.2,0,0);
        run.moved(start,step,origin);
        assertEquals(List.of(Pack.musicKey(song.id(),song.chart().tracks().getFirst())),player.played);
        Location first=lane.spawn(notes.get(1));
        player.teleport(first);
        player.setOnGround(true);
        assertTrue(run.tick(origin+notes.get(1).landing()));
        assertEquals(List.of(Pack.musicKey(song.id(),song.chart().tracks().getFirst())),player.played);
        run.stop();
    }
    @Test void onlyFallingResets() {
        var player=new PlayerMock(server,"Continuous") {
            net.kyori.adventure.text.Component bar;
            @Override public void sendActionBar(net.kyori.adventure.text.Component component) { bar=component; }
            @Override public void playSound(Entity source,String sound,SoundCategory category,float volume,float pitch) {}
            @Override public void stopSound(String sound,SoundCategory category) {}
            @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int n,double dx,double dy,double dz,double speed,T data) {}
            String text() {
                return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(bar);
            }
        };
        server.addPlayer(player);
        var notes=song.chart().notes();
        var lane=new Lane(server.getWorld("lobby"),8,song);
        var run=new Run(player,lane,lang,new AudioMix(),score->{});
        assertTrue(run.retry(true));
        Location start=lane.spawn(notes.getFirst());
        long origin=800000;
        run.jump(start,origin);
        player.setOnGround(false);

        Location skippedTo=lane.spawn(notes.get(2));
        player.teleport(skippedTo);
        player.setOnGround(true);
        int secondLanding=notes.get(2).landing();
        assertTrue(run.tick(origin+secondLanding));
        assertTrue(run.tick(origin+secondLanding+1));
        assertEquals(skippedTo,player.getLocation(),"missing pad 1 still allows scoring pad 2");
        assertTrue(player.text().contains("PERFECT"),player.text());
        assertTrue(player.text().contains("MISS"),player.text());

        Location offTargetGround=skippedTo.clone().add(-50,0,0);
        player.teleport(offTargetGround);
        player.setOnGround(true);
        assertTrue(run.tick(origin+secondLanding+2));
        assertEquals(offTargetGround,player.getLocation(),
                "standing on a solid surface above the local fall threshold is safe");

        player.teleport(skippedTo.clone().subtract(0,100,0));
        player.setOnGround(false);
        assertTrue(run.tick(origin+secondLanding+3));
        assertEquals(start,player.getLocation(),"falling off the route returns to the checkpoint");
        assertEquals("Move or jump to start",player.text());

        long stalledOrigin=900000;
        assertTrue(run.retry(true));
        run.jump(start,stalledOrigin);
        player.setOnGround(false);
        Location hovering=start.clone().add(0,8,0);
        player.teleport(hovering);
        int firstDue=notes.stream().skip(1).filter(n->!n.optional()).findFirst().orElseThrow().landing();
        assertTrue(run.tick(stalledOrigin+firstDue+2000-1));
        assertEquals(hovering,player.getLocation(),"not stalled one millisecond before two seconds");
        assertTrue(run.tick(stalledOrigin+firstDue+2000));
        assertEquals(hovering,player.getLocation(),"waiting no longer forces a retry");
        run.stop();
    }
}
