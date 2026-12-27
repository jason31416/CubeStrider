package dev.cubestrider;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.*;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static dev.cubestrider.Chart.Song;

public class CubeStrider extends JavaPlugin implements Listener {
    private static final String RELOAD_PERMISSION="cubestrider.reload";
    private static final String RECOMMEND_PERMISSION="cubestrider.recommend";
    private record Request(Player player, Song song, UUID pack, long deadline, Run target,boolean demo) {}
    private record Loaded(Player player, String path, UUID pack) {}
    private record Preparation(Lane lane,boolean demo) {}
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID,AudioMix> mixes=new HashMap<>();
    private final Map<UUID, Request> loading = new HashMap<>();
    private final Map<UUID, Loaded> loaded = new HashMap<>();
    private static final long BUILD_NANOS=5_000_000L;
    private static final int BUILD_BLOCKS=3200;
    private final LinkedHashMap<UUID,Preparation> preparing=new LinkedHashMap<>();
    // A cancelled return teleport keeps the lane reserved until leave succeeds.
    private final Set<UUID> returning=new HashSet<>();
    private final Map<String, Song> songs = new TreeMap<>();
    private Recommendations recommendations;
    private final List<Lane> idle = new ArrayList<>();
    private World world;
    private Path registry;
    private final List<String> slots=new ArrayList<>();
    private final Set<Integer> allocated=new HashSet<>();
    private Lang lang,english;
    private Controls controls;
    private Watches watches;
    private Results results;
    private boolean shuttingDown;
    Lang language(CommandSender sender) { return sender instanceof Player?lang:english; }
    private void tell(CommandSender sender,String key) { sender.sendMessage(language(sender).message(key)); }
    private Scores scores;
    private Pack.Downloads downloads;
    private String url,defaultSong;
    private boolean reloading;

    private void applySettings(FileConfiguration config) {
        defaultSong=config.getString("default-song","");
        url=config.getString("pack-url","http://127.0.0.1:8127").replaceAll("/+$","");
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        Path data=getDataFolder().toPath();
        try {
            for(String file:List.of("lang/en_US.yml","lang/zh_CN.yml","recommendations.yml"))
                if(!Files.exists(data.resolve(file))) saveResource(file,false);
            english=Lang.load(data,"en_US");
            lang=Lang.load(data,getConfig().getString("language","zh_CN"));
            for(var chart:ChartSource.scan(data,null,Map.of(),getLogger())) {
                try { songs.put(chart.id(),chart.resolve(null)); }
                catch(RuntimeException e) { getLogger().log(Level.WARNING,"Failed to load "+chart.id(),e); }
            }
            try {
                recommendations=Recommendations.load(data);
                recommendations.warnMissing(songs.keySet(),getLogger());
            } catch(IOException e) {
                getLogger().log(Level.WARNING,"Fix recommendations.yml and run /cs reload to enable recommendations",e);
            }
            Path arena=getServer().getWorldContainer().toPath().resolve("cubestrider_sky");
            registry=arena.resolve("cubestrider-lanes.txt");
            if(getServer().getWorld("cubestrider_sky")==null) {
                Path backup=archiveStaleArena(arena);
                if(backup!=null) getLogger().info("Archived old arena at "+backup);
            } else if(!Files.isRegularFile(registry)) {
                throw new IOException("Arena still in use. Restart the server.");
            }
            if(Files.exists(registry)) slots.addAll(Files.readAllLines(registry));
            else {
                Files.createDirectories(arena);
                Files.createFile(registry);
            }
            scores=new Scores(data.resolve("records.sqlite"));
            results=new Results(scores,getLogger());
            downloads=Pack.serve(getConfig().getString("pack-bind","0.0.0.0"),getConfig().getInt("pack-port",8127),songs.values());
            applySettings(getConfig());
        } catch(Exception e) { throw new IllegalStateException("Failed to enable CubeStrider",e); }
        world=Objects.requireNonNull(new WorldCreator("cubestrider_sky")
                .generator(new ChunkGenerator() {
                    @Override public Location getFixedSpawnLocation(World w,Random random) {
                        return new Location(w,.5,Chart.FLOOR+1,.5);
                    }
                }).generateStructures(false).createWorld());
        // Distant sections can unload before a runner reaches them.
        world.setAutoSave(true);
        world.setGameRule(GameRule.DO_MOB_SPAWNING,false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE,false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE,false);
        world.setStorm(false);
        world.setTime(12720);
        controls=new Controls(this,runs);
        watches=new Watches(this,controls);
        controls.watches(watches);
        getServer().getPluginManager().registerEvents(watches,this);
        getServer().getPluginManager().registerEvents(controls,this);
        getServer().getPluginManager().registerEvents(this,this);
        for(Player p:getServer().getOnlinePlayers()) if(inLobby(p)) controls.lobby(p,lang,false);
        getServer().getScheduler().runTaskTimer(this,this::tick,1,1);
        getLogger().info("Loaded "+songs.keySet()+" pack URL "+url);
    }

    private void reloadSongs(CommandSender sender,String only) {
        Path data=getDataFolder().toPath();
        var scheduler=getServer().getScheduler();
        tell(sender,"reload.start");
        reloading=true;
        var snapshot=Map.copyOf(songs);
        scheduler.runTaskAsynchronously(this,()->{
            var config=new YamlConfiguration();
            Lang nextLang,nextEnglish;
            Recommendations nextRecommendations;
            List<Chart.Prepared> charts;
            try {
                config.load(data.resolve("config.yml").toFile());
                nextLang=Lang.load(data,config.getString("language","zh_CN"));
                nextEnglish=Lang.load(data,"en_US");
                nextRecommendations=Recommendations.load(data);
                if(config.contains("pack-port") && !config.isInt("pack-port")) throw new IOException("pack-port must be an integer");
                var address=java.net.URI.create(config.getString("pack-url","http://127.0.0.1:8127"));
                if(address.getHost()==null || !("http".equalsIgnoreCase(address.getScheme()) || "https".equalsIgnoreCase(address.getScheme())))
                    throw new IOException("Invalid pack-url");
                charts=ChartSource.scan(data,only,snapshot,null);
            } catch(Exception e) {
                if(isEnabled()) scheduler.runTask(this,()->reloadFailed(sender,e));
                return;
            }
            if(isEnabled()) scheduler.runTask(this,()->{
                try { install(config,charts,only); }
                catch(Exception e) { reloadFailed(sender,e); return; }
                reloading=false;
                lang=nextLang;
                english=nextEnglish;
                recommendations=nextRecommendations;
                recommendations.warnMissing(songs.keySet(),getLogger());
                for(Player p:getServer().getOnlinePlayers()) {
                    if(SongMenu.current(p)!=null || WatchMenu.current(p)!=null) p.closeInventory();
                    if(inLobby(p)) controls.lobby(p,lang,false);
                }
                sender.sendMessage(language(sender).text("reload.done","count",songs.size()));
            });
        });
    }

    private void reloadFailed(CommandSender sender,Exception e) {
        reloading=false;
        getLogger().log(Level.WARNING,"Reload failed",e);
        tell(sender,"reload.failed");
    }

    private void install(YamlConfiguration config,List<Chart.Prepared> charts,String only) throws IOException {
        var next=new TreeMap<String,Song>();
        if(only!=null) next.putAll(songs);
        for(var chart:charts) {
            try { next.put(chart.id(),chart.resolve(songs.get(chart.id()))); }
            catch(RuntimeException e) { throw new IOException(chart.id()+" - "+e.getMessage(),e); }
        }
        // Bind a replacement before touching the working listener. Normal
        // reloads just publish a new immutable path table on the same port.
        String bind=config.getString("pack-bind","0.0.0.0");
        int port=config.getInt("pack-port",8127);
        boolean rebind=!bind.equals(getConfig().getString("pack-bind","0.0.0.0")) || port!=getConfig().getInt("pack-port",8127);
        var published=new ArrayList<>(next.values());
        for(var run:runs.values()) published.add(run.lane.song);
        Pack.Downloads replacement=rebind?Pack.serve(bind,port,published):downloads;
        if(!rebind) downloads.publish(published);
        else {
            downloads.close();
            downloads=replacement;
        }
        for(String key:List.of("default-song","pack-bind","pack-port","pack-url","language"))
            getConfig().set(key,config.get(key));
        applySettings(config);
        songs.clear();
        songs.putAll(next);
        idle.removeIf(lane->{
            if(songs.get(lane.song.id())==lane.song) return false;
            allocated.remove(lane.index);
            return true;
        });
        // A live run owns its original Song until leave(). Only stale
        // requests still waiting on a download or a lane must be cancelled.
        for(var request:List.copyOf(loading.values())) {
            if(rebind || request.target==null && songs.get(request.song.id())!=request.song) cancelStale(request.player);
        }
        for(var id:List.copyOf(preparing.keySet())) {
            Preparation pending=preparing.get(id);
            if(pending!=null && songs.get(pending.lane.song.id())!=pending.lane.song) cancelStale(loaded.get(id).player);
        }
    }

    private void cancelStale(Player player) {
        try {
            cancel(player.getUniqueId());
            tell(player,"reload.stale");
        } catch(RuntimeException e) { getLogger().log(Level.WARNING,"Failed to cancel stale request",e); }
    }

    private void tick() {
        // A teleport may synchronously fire events that remove another run.
        for(Run run:List.copyOf(runs.values())) {
            UUID id=run.player.getUniqueId();
            if(runs.get(id)!=run || returning.contains(id)) continue;
            try {
                if(!run.player.isOnline()) leave(run,false);
                else if(!run.tick(now())) leave(run,true);
            } catch(RuntimeException failure) {
                getLogger().log(Level.SEVERE,"Run tick failed "+id,failure);
                leave(run,true);
            }
        }
        long time=now();
        for(Request q:List.copyOf(loading.values())) {
            if(time<q.deadline || !loading.remove(q.player.getUniqueId(),q)) continue;
            if(q.player.isOnline()) {
                q.player.removeResourcePack(q.pack);
                tell(q.player,"pack.timeout");
            }
        }
        watches.tick(time);
        prepareLanes();
    }

    private void prepareLanes() {
        long deadline=System.nanoTime()+BUILD_NANOS;
        for(int left=BUILD_BLOCKS;left>0 && !preparing.isEmpty();left-=Lane.BATCH_SIZE) {
            if(System.nanoTime()-deadline>=0) break;
            var entry=preparing.firstEntry();
            UUID id=entry.getKey();
            Preparation pending=entry.getValue();
            Lane lane=pending.lane;
            Loaded request=loaded.get(id);
            if(request==null || !request.path.equals(lane.song.pack().path()) || !request.player.isOnline()) {
                cancel(id);
                continue;
            }
            // Move to the tail before touching the world, even if a chunk load overruns.
            preparing.putLast(id,pending);
            try {
                if(!lane.prepare(deadline)) continue;
            } catch(RuntimeException failure) {
                getLogger().log(Level.SEVERE,"Lane preparation failed "+id,failure);
                // Rebuild from the beginning next time if a block write failed.
                if(preparing.remove(id,pending)) allocated.remove(lane.index);
                tell(request.player,"error.course");
                continue;
            }
            if(System.nanoTime()-deadline>=0) break;
            if(preparing.get(id)!=pending || loaded.get(id)!=request) continue;
            enter(request.player,pending);
            break; // At most one player initialization and teleport per tick.
        }
    }

    private void enter(Player p,Preparation pending) {
        UUID id=p.getUniqueId();
        Lane lane=pending.lane;
        boolean demo=pending.demo;
        try {
            if(!p.isOnline() || !canPlay(p)) return;
            Run run=new Run(p,lane,lang,mixes.computeIfAbsent(id,k->new AudioMix()),
                    score->results.finish(p,lang,lane.song,score),demo?this:null);
            // Keep the reservation visible during synchronous teleport callbacks.
            if(!preparing.remove(id,pending)) return;
            runs.put(id,run);
            if(demo) controls.demo(p,lang);
            if(!run.enter()) {
                leave(run,p.getWorld()==world);
                tell(p,"error.course");
                return;
            }
            if(runs.get(id)!=run) return;
            if(demo) {
                p.sendMessage(lang.text("auto.intro","song",lang.title(lane.song),
                        "first",lang.button("first","view first"),"chase",lang.button("chase","view chase"),
                        "free",lang.button("free","view free"),"seek",lang.button("seek","seek"),
                        "retry",lang.button("retry","retry"),"leave",lang.button("leave","leave")));
                return;
            }
            controls.enter(p,lang);
            var song=lane.song;
            p.showTitle(net.kyori.adventure.title.Title.title(lang.text("run.title","song",lang.title(song)),
                    lang.text("run.ready"),net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO,
                    java.time.Duration.ofMillis(750),java.time.Duration.ofMillis(250))));
            p.sendMessage(Component.empty());
            p.sendMessage(lang.text("run.intro","song",lang.title(song),"volume",lang.button("volume","volume")));
            if(!song.chart().guide().isEmpty()) tell(p,"run.guide");
            String hint=song.chart().meta().hint();
            if(hint!=null && !hint.isBlank()) p.sendMessage(lang.text("run.hint","hint",hint));
        } catch(RuntimeException failure) {
            getLogger().log(Level.SEVERE,"Lane entry failed "+id,failure);
            Run run=runs.get(id);
            if(run!=null && run.lane==lane) leave(run,p.getWorld()==world);
            tell(p,"error.course");
        } finally {
            if(preparing.remove(id,pending)) release(lane);
        }
    }

    @Override public void onDisable() {
        shuttingDown=true;
        if(downloads!=null) downloads.close();
        for(UUID id:List.copyOf(loading.keySet())) cancel(id);
        for(UUID id:List.copyOf(preparing.keySet())) cancel(id);
        if(watches!=null) watches.shutdown();
        for(Run run:List.copyOf(runs.values())) leave(run,true);
        if(controls!=null) for(Player p:getServer().getOnlinePlayers()) {
            if(SongMenu.current(p)!=null || WatchMenu.current(p)!=null) p.closeInventory();
            controls.restore(p);
        }
        if(scores!=null) try { scores.close(); } catch(SQLException e) { getLogger().warning(e.toString()); }
    }
    static long now() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    private boolean canPlay(Player p) {
        if(p.isInsideVehicle() || p.isFlying() || p.isGliding() || p.isDead() || p.getGameMode()==GameMode.SPECTATOR || !p.isOnGround()) {
            tell(p,"error.ground");
            return false;
        }
        return true;
    }

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args) {
        String action=args.length==0?"select":args[0].toLowerCase(Locale.ROOT);
        Lang l=language(sender);
        if(action.equals("recommend")) {
            if(!sender.hasPermission(RECOMMEND_PERMISSION)) tell(sender,"recommend.denied");
            else if(reloading) tell(sender,"reload.busy");
            else if(recommendations==null) tell(sender,"recommend.invalid");
            else try {
                recommendations.command(sender,l,songs.keySet(),args);
            } catch(IOException e) {
                getLogger().log(Level.WARNING,"Failed to save recommendations",e);
                tell(sender,"recommend.failed");
            }
            return true;
        }
        if(action.equals("reload")) {
            if(!sender.hasPermission(RELOAD_PERMISSION)) tell(sender,"reload.denied");
            else if(args.length>2) tell(sender,"reload.usage");
            else if(reloading) tell(sender,"reload.busy");
            else reloadSongs(sender,args.length==2?args[1]:null);
            return true;
        }
        if(songs.isEmpty() && Set.of("play","auto","top","list").contains(action)) {
            tell(sender,"menu.empty");
            return true;
        }
        if(action.equals("list")) {
            if(sender instanceof Player p) p.sendMessage(Component.empty());
            songs.forEach((id,s)->sender.sendMessage(l.text("command.list","id",id,"song",l.title(s),"artist",l.artist(s))));
            return true;
        }
        Song song=null;
        if(action.equals("play") || action.equals("auto") || action.equals("top")) {
            song=args.length==2?songs.get(args[1]):songs.getOrDefault(defaultSong,songs.values().iterator().next());
            if(args.length>2 || song==null) { tell(sender,"error.song"); return true; }
            if(action.equals("top")) { results.top(sender,l,song); return true; }
        }
        if(!(sender instanceof Player p)) { tell(sender,"error.player"); return true; }
        UUID id=p.getUniqueId();
        Run run=runs.get(id);
        if(action.equals("play") || action.equals("auto") || action.equals("select") || action.equals("page")) {
            if(run!=null && run.finished() && !returning.contains(id)) {
                if(action.equals("play") && run.demo==null && run.lane.song==song) {
                    if(!run.retry(true)) leave(run,true);
                    return true;
                }
                leave(run,true);
                run=runs.get(id);
            }
            if(run!=null || watches.has(p) || loading.containsKey(id) || preparing.containsKey(id)) {
                tell(p,"error.busy"); return true;
            }
        }
        switch(action) {
            case "select","page" -> {
                try {
                    int page=args.length==2?Integer.parseInt(args[1]):0;
                    var featured=recommendations==null?Map.<String,String>of():recommendations.entries();
                    p.openInventory(new SongMenu(songs,featured,page,id,scores,lang).getInventory());
                } catch(SQLException e) { getLogger().warning(e.toString()); tell(p,"error.query"); }
                catch(NumberFormatException e) { tell(p,"command.usage"); }
            }
            case "watch" -> {
                if(run!=null || loading.containsKey(id) || preparing.containsKey(id)) tell(p,"error.busy");
                else if(args.length==1) watches.menu(p);
                else if(args.length==2) {
                    var target=getServer().getPlayerExact(args[1]);
                    requestWatch(p,target==null?null:runs.get(target.getUniqueId()));
                } else tell(p,"command.usage");
            }
            case "volume" -> audioCommand(p,args);
            case "play","auto" -> {
                if(!canPlay(p)) return true;
                requestPack(p,song,null,action.equals("auto"));
            }
            case "view","seek" -> {
                if(run==null || run.demo==null || returning.contains(id)) { tell(p,"auto.idle"); break; }
                if(action.equals("seek") && args.length==1) {
                    p.openInventory(new CheckpointMenu(run,0).getInventory());
                    break;
                }
                if(args.length!=2) { tell(p,"auto.usage"); break; }
                Autoplay.View view=null;
                int index=-1;
                try {
                    if(action.equals("view")) view=Autoplay.View.valueOf(args[1].toUpperCase(Locale.ROOT));
                    else index=run.demo.checkpoints.get(Integer.parseInt(args[1])-1);
                } catch(IllegalArgumentException | IndexOutOfBoundsException ex) { tell(p,"auto.usage"); break; }
                controlDemo(run,view,index);
            }
            case "leave" -> {
                boolean active=run!=null || loading.containsKey(id) || preparing.containsKey(id) || watches.has(p);
                if(!watches.leave(p,true)) return true;
                cancel(id);
                if(run!=null) leave(run,true);
                if(!runs.containsKey(id)) tell(p,active?"run.left":"error.idle");
            }
            case "retry","restart" -> {
                if(run==null || run.finished() && run.demo==null) tell(p,"error.idle");
                else if(returning.contains(id)) tell(p,"error.return");
                else if(run.demo!=null) controlDemo(run,null,action.equals("restart")?0:run.checkpoint());
                else if(!run.retry(action.equals("restart"))) leave(run,true);
            }
            default -> tell(p,"command.usage");
        }
        return true;
    }

    private void controlDemo(Run run,Autoplay.View view,int index) {
        try {
            if(view==null?run.demo.seek(index,now()):run.demo.select(view)) return;
        } catch(RuntimeException failure) {
            getLogger().log(Level.WARNING,"Autoplay control failed "+run.player.getUniqueId(),failure);
        }
        tell(run.player,"error.course");
        leave(run,true);
    }
    boolean live(Run target) {
        return target!=null && !target.finished() && target.player.isOnline() && activeRun(target.player)==target;
    }
    List<Run> liveRuns() {
        return runs.values().stream().filter(this::live).sorted(Comparator.comparing(r->r.player.getName())).toList();
    }
    void requestWatch(Player p,Run target) {
        UUID id=p.getUniqueId();
        if(runs.containsKey(id) || loading.containsKey(id) || preparing.containsKey(id)) { tell(p,"error.busy"); return; }
        if(!live(target) || target.player==p) { tell(p,"watch.gone"); return; }
        if(watches.selectCurrent(p,target)) return;
        if(!watches.leave(p,true)) return;
        if(!inLobby(p) || p.isInsideVehicle() || p.isDead() || p.getGameMode()==GameMode.SPECTATOR) {
            tell(p,"error.ground"); return;
        }
        requestPack(p,target.lane.song,target,false);
    }
    private void ready(Player p,Song song,Run target,boolean demo) {
        if(target==null) prepare(p,song,demo);
        else watches.enter(p,target,mixes.computeIfAbsent(p.getUniqueId(),id->new AudioMix()));
    }
    private void requestPack(Player p,Song song,Run target,boolean demo) {
        UUID id=p.getUniqueId();
        Loaded old=loaded.get(id);
        if(old!=null && old.player==p && old.path.equals(song.pack().path())) ready(p,song,target,demo);
        else {
            if(old!=null) { loaded.remove(id); p.removeResourcePack(old.pack); }
            UUID pack=UUID.randomUUID();
            loading.put(id,new Request(p,song,pack,now()+90000,target,demo));
            tell(p,"pack.offer");
            try {
                var info=ResourcePackInfo.resourcePackInfo(pack,java.net.URI.create(url+song.pack().path()),
                        HexFormat.of().formatHex(song.pack().hash()));
                p.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(info).replace(false)
                        .required(false).prompt(lang.text("pack.prompt","song",lang.title(song))).build());
            } catch(RuntimeException failure) {
                loading.remove(id);
                getLogger().log(Level.WARNING,"Pack request failed "+id,failure);
                tell(p,"pack.failed");
            }
        }
    }

    private void audioCommand(Player p,String[] args) {
        AudioMix mix=mixes.computeIfAbsent(p.getUniqueId(),k->new AudioMix());
        if(args.length==3 && args[1].equalsIgnoreCase("music")) {
            try {
                int value=Integer.parseInt(args[2]);
                if(value>=0 && value<=100) {
                    mix.music=value;
                    p.sendMessage(lang.text("command.changed","value",value));
                    return;
                }
            } catch(NumberFormatException ignored) {}
        }
        p.sendMessage(lang.text("command.volume","value",mix.music));
    }

    // Removed charts retain their slots. A different layout always gets its own slot.
    static Path archiveStaleArena(Path arena) throws IOException {
        if(!Files.exists(arena) || Files.isRegularFile(arena.resolve("cubestrider-lanes.txt"))) return null;
        return Files.move(arena,arena.resolveSibling(arena.getFileName()+"-backup-"+System.currentTimeMillis()));
    }

    private void prepare(Player p,Song song,boolean demo) {
        Lane lane=idle.stream().filter(l->l.song==song).findFirst().orElse(null);
        if(lane==null) {
            // A saved region belongs to the same chart even if songs are selected in a different order after reboot.
            int i=0;
            while(i<slots.size() && (allocated.contains(i) || !slots.get(i).equals(song.mapKey()))) i++;
            if(i==slots.size()) {
                try {
                    Files.createDirectories(registry.getParent());
                    Files.write(registry,List.of(song.mapKey()),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                } catch(IOException e) {
                    getLogger().warning(e.toString());
                    tell(p,"error.course");
                    return;
                }
                slots.add(song.mapKey());
            }
            allocated.add(i);
            lane=new Lane(world,i,song);
        }
        idle.remove(lane);
        preparing.put(p.getUniqueId(),new Preparation(lane,demo));
        p.sendActionBar(lang.text("run.loading"));
    }

    @EventHandler public void pack(PlayerResourcePackStatusEvent e) {
        Player p=e.getPlayer();
        UUID id=p.getUniqueId();
        Request q=loading.get(id);
        if(q==null || q.player!=p || !q.pack.equals(e.getID())) {
            // A previously loaded pack can be discarded after the request completed.
            Loaded old=loaded.get(id);
            if(old!=null && old.player==p && old.pack.equals(e.getID())) {
                switch(e.getStatus()) {
                    case DISCARDED,FAILED_RELOAD,FAILED_DOWNLOAD,INVALID_URL,DECLINED -> loaded.remove(id);
                    default -> { }
                }
            }
            return;
        }
        switch(e.getStatus()) {
            case ACCEPTED,DOWNLOADED -> { return; }
            case SUCCESSFULLY_LOADED -> {
                loading.remove(id);
                if(!p.isOnline()) return;
                loaded.put(id,new Loaded(p,q.song.pack().path(),q.pack));
                ready(p,q.song,q.target,q.demo);
            }
            default -> {
                loading.remove(id);
                tell(p,"pack.failed");
            }
        }
    }

    @Override public List<String> onTabComplete(CommandSender sender,Command cmd,String label,String[] args) {
        if(args.length>=2 && args[0].equalsIgnoreCase("recommend")) {
            if(!sender.hasPermission(RECOMMEND_PERMISSION) || recommendations==null) return List.of();
            return recommendations.complete(songs.keySet(),args);
        }
        if(args.length==2 && args[0].equals("reload") && sender.hasPermission(RELOAD_PERMISSION)) return List.copyOf(songs.keySet());
        if(args.length==2 && args[0].equals("view")) return List.of("first","chase","free");
        if(args.length==2 && (args[0].equals("play") || args[0].equals("auto") || args[0].equals("top"))) return List.copyOf(songs.keySet());
        if(args.length==2 && args[0].equalsIgnoreCase("watch")) return liveRuns().stream().map(r->r.player.getName())
                .filter(name->name.regionMatches(true,0,args[1],0,args[1].length())).toList();
        if(args.length==2 && args[0].equalsIgnoreCase("volume")) return List.of("music");
        return args.length==1?List.of("play","auto","view","seek","list","top","watch","retry","restart","leave","volume","recommend","reload").stream()
                .filter(s->!s.equals("recommend") || sender.hasPermission(RECOMMEND_PERMISSION))
                .filter(s->!s.equals("reload") || sender.hasPermission(RELOAD_PERMISSION))
                .filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList():List.of();
    }
    private void cancel(UUID id) {
        Request q=loading.remove(id);
        Preparation pending=preparing.remove(id);
        if(pending!=null) release(pending.lane);
        if(q!=null && q.player.isOnline()) q.player.removeResourcePack(q.pack);
    }
    private void release(Lane lane) {
        lane.release();
        if(songs.get(lane.song.id())==lane.song) idle.add(lane);
        else allocated.remove(lane.index);
    }
    private void leave(Run run,boolean home) {
        Player player=run.player;
        UUID id=player.getUniqueId();
        if(runs.get(id)!=run) return;
        if(returning.add(id)) {
            for(Request q:List.copyOf(loading.values())) if(q.target==run) {
                cancel(q.player.getUniqueId());
                tell(q.player,"watch.gone");
            }
            watches.end(run);
            try { run.stop(); }
            catch(RuntimeException failure) { getLogger().log(Level.WARNING,"Lane cleanup failed "+id,failure); }
        }
        if(home && player.isOnline() && player.getWorld()==world) {
            boolean returned=false;
            try {
                player.setFallDistance(0);
                returned=player.teleport(run.home);
            } catch(RuntimeException failure) {
                getLogger().log(Level.WARNING,"Return teleport failed "+id,failure);
            }
            if(!returned && runs.get(id)==run && player.isOnline() && isEnabled()) {
                tell(player,"error.return");
                return;
            }
        }
        // A world change or quit may already have completed the release.
        if(runs.remove(id,run)) {
            returning.remove(id);
            controls.restore(player);
            if(run.demo!=null) run.demo.restore();
            release(run.lane);
            if(!shuttingDown && player.isOnline() && inLobby(player)) controls.lobby(player,lang,false);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void jump(PlayerJumpEvent e) {
        Run run=runs.get(e.getPlayer().getUniqueId());
        if(run!=null && !returning.contains(e.getPlayer().getUniqueId())) run.jump(e.getFrom(),now());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void move(PlayerMoveEvent e) {
        if(e instanceof PlayerTeleportEvent) return;
        Run run=activeRun(e.getPlayer());
        if(run!=null) run.moved(e.getFrom(),e.getTo(),now());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e) {
        Run run=activeRun(e.getPlayer());
        if(run!=null) run.clearEdgeTakeoff();
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        watches.leave(e.getPlayer(),false);
        mixes.remove(id);
        loading.remove(id); // The connection is closing, so don't send another pack packet.
        cancel(id);
        loaded.remove(id);
        Run run=runs.get(id);
        if(run!=null) leave(run,false);
        controls.restore(e.getPlayer());
    }
    boolean inLobby(Player p) {
        return p.getWorld()==getServer().getWorlds().getFirst() && !runs.containsKey(p.getUniqueId()) && !watches.has(p);
    }
    @EventHandler public void respawn(PlayerRespawnEvent e) {
        Player p=e.getPlayer();
        getServer().getScheduler().runTask(this,()->{ if(p.isOnline() && inLobby(p)) controls.lobby(p,lang,false); });
    }
    @EventHandler public void join(PlayerJoinEvent e) {
        Player p=e.getPlayer();
        if(p.getWorld()==world) {
            p.setFallDistance(0);
            p.teleport(getServer().getWorlds().getFirst().getSpawnLocation());
        }
        if(inLobby(p)) controls.lobby(p,lang,true);
    }
    @EventHandler public void changeWorld(PlayerChangedWorldEvent e) {
        if(watches.has(e.getPlayer())) return;
        Run run=runs.get(e.getPlayer().getUniqueId());
        if(run!=null && e.getFrom()==world) leave(run,false);
        else if(run==null && !shuttingDown) {
            if(inLobby(e.getPlayer())) controls.lobby(e.getPlayer(),lang,false);
            else controls.restore(e.getPlayer());
        }
    }
    @EventHandler public void damage(EntityDamageEvent e) {
        if(runs.containsKey(e.getEntity().getUniqueId()) || watches.has(e.getEntity())) e.setCancelled(true);
    }
    @EventHandler public void camera(com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent e) {
        Run run=activeRun(e.getPlayer());
        if(run!=null && run.demo!=null && !run.demo.allows(e.getNewSpectatorTarget())) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void demoMove(PlayerMoveEvent e) {
        Run run=activeRun(e.getPlayer());
        if(run==null || run.demo==null || run.lane.allowsView(e.getTo())) return;
        e.setCancelled(true);
        if(!(e instanceof PlayerTeleportEvent) && run.demo.view()==Autoplay.View.FREE && !e.getPlayer().isFlying()) {
            e.getPlayer().setAllowFlight(true);
            e.getPlayer().setFlying(true);
            e.getPlayer().setFallDistance(0);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void demoTeleport(PlayerTeleportEvent e) { demoMove(e); }
    @EventHandler public void demoInteract(PlayerInteractEntityEvent e) {
        Run run=activeRun(e.getPlayer());
        if(run!=null && run.demo!=null) e.setCancelled(true);
    }
    @EventHandler public void demoInteractAt(PlayerInteractAtEntityEvent e) { demoInteract(e); }
    @EventHandler public void demoAttack(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if(e.getDamager() instanceof Player p) {
            Run run=activeRun(p);
            if(run!=null && run.demo!=null) e.setCancelled(true);
        }
    }
    @EventHandler public void hunger(FoodLevelChangeEvent e) {
        if(runs.containsKey(e.getEntity().getUniqueId()) || watches.has(e.getEntity())) e.setCancelled(true);
    }
    @EventHandler public void breakBlock(BlockBreakEvent e) { if(e.getBlock().getWorld()==world) e.setCancelled(true); }
    private Run activeRun(Player p) {
        UUID id=p.getUniqueId();
        return returning.contains(id)?null:runs.get(id);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void placeBlock(BlockPlaceEvent e) {
        if(e.getBlock().getWorld()!=world) return;
        Run run=activeRun(e.getPlayer());
        if(run==null || !run.canPlace(e)) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent e) {
        if(e.getBlock().getWorld()!=world) return;
        Run run=activeRun(e.getPlayer());
        if(run!=null) run.placed(e,now());
    }
    @EventHandler public void interact(PlayerInteractEvent e) {
        if(controls.interact(e,now()) || e.getPlayer().getWorld()!=world) return;
        var run=activeRun(e.getPlayer());
        if(run!=null && e.getHand()==org.bukkit.inventory.EquipmentSlot.HAND && e.getClickedBlock()!=null
                && (e.getAction().isRightClick() || e.getAction().isLeftClick())
                && run.interact(e.getClickedBlock(),e.getBlockFace(),e.getAction().isLeftClick(),now())) return;
        e.setCancelled(true);
    }
}
