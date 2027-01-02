package dev.cubestrider;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.EulerAngle;
import dev.cubestrider.Chart.Note;
import dev.cubestrider.Chart.Pos;

/** A demonstration owns a lane, but the player is only its camera operator. */
final class Autoplay {
    enum View { FIRST, CHASE, FREE }
    private final Run run;
    private final Plugin plugin;
    private final Player player;
    private final Lane lane;
    private final PlaybackPath path;
    private final boolean flight,flying,collidable,silent;
    private final List<Note> notes;
    final List<Integer> checkpoints=new ArrayList<>();
    private ArmorStand actor;
    private ItemDisplay eyes,chase;
    private Location feet;
    private View view=View.FIRST;
    private int attachDelay,attack=-1000;
    private Material held=Material.AIR;
    private long readyAt;
    private int departure;
    private boolean closed, gliding;
    private record Region(int x,int z) {
        Region(Location pos) { this(pos.getBlockX()>>4,pos.getBlockZ()>>4); }
    }
    private final Set<Region> pinned=new HashSet<>();

    // The operator can fly far away. Keep only the actor and camera chunks loaded.
    private void pin(Location back) {
        World world=feet.getWorld();
        Region runner=new Region(feet),camera=new Region(back);
        for(Region r:List.of(runner,camera)) {
            if(!pinned.contains(r) && world.addPluginChunkTicket(r.x,r.z,plugin)) pinned.add(r);
        }
        pinned.removeIf(r->{
            if(r.equals(runner) || r.equals(camera)) return false;
            world.removePluginChunkTicket(r.x,r.z,plugin);
            return true;
        });
    }

    Autoplay(Run run,Plugin plugin) {
        this.run=run; this.plugin=plugin;
        player=run.player; lane=run.lane;
        flight=player.getAllowFlight(); flying=player.isFlying();
        collidable=player.isCollidable(); silent=player.isSilent();
        notes=lane.song.chart().notes();
        for(int i=0;i<notes.size();i++) if(notes.get(i).checkpoint()) checkpoints.add(i);
        path=new PlaybackPath(lane);
    }
    Entity camera() { return eyes; }
    Entity actor() { return actor; }
    Location feet() { return feet.clone(); }
    View view() { return view; }
    boolean allows(Entity entity) { return !closed && view!=View.FREE && entity==target(); }
    private Entity target() { return view==View.FIRST?eyes:chase; }
    private ItemDisplay lens(Location loc) {
        return loc.getWorld().spawn(loc,ItemDisplay.class,e->{
            e.setPersistent(false); e.setGravity(false); e.setTeleportDuration(1);
        });
    }
    private void spawn() {
        Location back=behind();
        pin(back);
        eyes=lens(lane.demoEye);
        chase=lens(back);
        actor=feet.getWorld().spawn(feet,ArmorStand.class,e->{
            e.setPersistent(false); e.setInvulnerable(true); e.setGravity(false);
            e.setSilent(true); e.setArms(true); e.setBasePlate(false); e.setCollidable(false);
            var head=new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta=(SkullMeta)head.getItemMeta();
            meta.setPlayerProfile(player.getPlayerProfile()); head.setItemMeta(meta);
            var armor=e.getEquipment();
            armor.setHelmet(head); armor.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
            armor.setLeggings(new ItemStack(Material.NETHERITE_LEGGINGS));
            armor.setBoots(new ItemStack(Material.GOLDEN_BOOTS));
        });
    }
    private Location behind() {
        Location focus=lane.demoEye.clone();
        focus.setPitch(0);
        var back=focus.getDirection().multiply(-.36).setY(.16);
        Location loc=focus.clone();
        for(int i=0;i<10;i++) {
            var next=loc.clone().add(back);
            if(next.getBlock().getType().isSolid()) break;
            loc=next;
        }
        loc.setPitch(22);
        return loc;
    }
    void visibility(Player viewer,boolean inside) {
        if(actor==null) return;
        if(inside) viewer.hideEntity(plugin,actor); else viewer.showEntity(plugin,actor);
    }
    boolean seek(int index,long now) {
        if(closed || !checkpoints.contains(index)) return false;
        if(eyes!=null) {
            for(Watch w:List.copyOf(lane.viewers)) w.beforeSeek();
            if(player.getGameMode()==GameMode.SPECTATOR) player.setSpectatorTarget(null);
            run.stopMedia();
            lane.seek(notes.get(index).ms());
        }
        departure=index;
        attack=-1000;
        int ms=notes.get(index).ms();
        feet=path.pose(ms);
        lane.demoEye=feet.clone().add(0,1.62,0);
        player.setSilent(false); player.setCollidable(false);
        if((eyes==null || view!=View.FREE) && (!player.teleport(feet) || closed)) return false;
        run.resetDemo(index);
        if(eyes==null) spawn();
        if(!position(ms)) return false;
        if(index>0) lane.remind(player,index);
        readyAt=now+850;
        return select(view);
    }
    boolean select(View mode) {
        if(closed) return false;
        view=mode;
        attachDelay=0;
        if(player.getGameMode()==GameMode.SPECTATOR) player.setSpectatorTarget(null);
        visibility(player,mode==View.FIRST);
        if(mode==View.FREE) {
            player.setGameMode(GameMode.SURVIVAL);
            if(player.getGameMode()!=GameMode.SURVIVAL) return false;
            player.setAllowFlight(true); player.setFlying(true);
            player.setVelocity(new org.bukkit.util.Vector());
            player.setFallDistance(0);
        } else {
            player.closeInventory();
            player.setGameMode(GameMode.SPECTATOR);
            if(player.getGameMode()!=GameMode.SPECTATOR) return false;
            if(player.getLocation().distanceSquared(feet)>24*24 && !player.teleport(feet)) return false;
            attachDelay=5; // Let the client receive the camera entity after a world change.
        }
        player.sendMessage(run.lang.text("auto."+mode.name().toLowerCase(Locale.ROOT)));
        return true;
    }
    private void click(Note n,int at) {
        var c=n.condition();
        if(c==null || n.ring() || c.type().equals("enter")) return;
        attack=at;
        if(c.type().equals("break_block")) lane.change(Pos.at(c.pos()),Material.AIR.createBlockData());
        if(c.type().equals("place_block")) {
            lane.change(Pos.at(c.pos()),lane.song.states().get(c.block()));
            lane.actions.consume(c.block());
        }
    }
    private boolean position(int ms) {
        Location back=behind();
        pin(back);
        if(!eyes.teleport(lane.demoEye) || !chase.teleport(back) || !actor.teleport(feet)) return false;
        boolean inGlide=departure<notes.size() && (notes.get(departure).ring()
                || (departure>0 && notes.get(departure-1).ring() && ms<notes.get(departure).landing()));
        if(inGlide!=gliding) {
            gliding=inGlide;
            actor.getEquipment().setChestplate(new ItemStack(gliding?Material.ELYTRA:Material.DIAMOND_CHESTPLATE));
        }
        double stride=gliding || path.pose(ms+50).distanceSquared(feet)<.001?0:Math.sin(ms*Math.PI/300)*.58;
        double swing=Math.max(0,1-Math.abs(ms-attack-60)/145.0);
        actor.setHeadPose(new EulerAngle(Math.toRadians(feet.getPitch()),0,0));
        actor.setRightArmPose(new EulerAngle(-stride*.75-1.65*swing,0,.08));
        actor.setLeftArmPose(new EulerAngle(stride*.75,0,-.08));
        actor.setRightLegPose(new EulerAngle(stride,0,0));
        actor.setLeftLegPose(new EulerAngle(-stride,0,0));
        Material next=lane.actions.demoItem();
        if(held!=next) {
            actor.getEquipment().setItemInMainHand(new ItemStack(next));
            held=next;
        }
        return true;
    }
    boolean tick(long now) {
        if(closed) return false;
        if(view!=View.FREE) {
            if(player.getGameMode()!=GameMode.SPECTATOR) return select(View.FREE);
            if(attachDelay>0) {
                if(--attachDelay==0) player.setSpectatorTarget(target());
            } else if(player.getSpectatorTarget()!=target()) {
                if(!select(View.FREE)) return false;
            }
        }
        if(now<readyAt) return true;
        if(!run.started()) run.startDemo(now);
        int ms=run.elapsed(now);
        feet=path.pose(ms);
        lane.demoEye=feet.clone().add(0,1.62,0);
        // Resolve every crossed boundary exactly once, even after a late server tick.
        while(departure<notes.size()) {
            Note n=notes.get(departure);
            int at=n.landing()==null?n.ms():n.landing();
            if(at>ms) break;
            if(run.pendingDemo(departure)) {
                // Resolve authored block and inventory writes before an interaction at this time.
                if(n.condition()!=null) {
                    lane.advance(at,player);
                    click(n,at);
                }
                run.demoContact(departure,now-(ms-at));
            }
            if(n.ms()>ms) break;
            if(n.condition()==null && departure+1<notes.size()) lane.timeline.signal(departure,"jump",n.ms());
            departure++;
        }
        return run.drawDemo(now,ms) && position(ms);
    }
    void close() {
        closed=true;
        if(CheckpointMenu.current(player)!=null) player.closeInventory();
        if(player.getGameMode()==GameMode.SPECTATOR) player.setSpectatorTarget(null);
        if(actor!=null) { visibility(player,false); actor.remove(); }
        if(eyes!=null) eyes.remove();
        if(chase!=null) chase.remove();
        for(Region r:pinned) feet.getWorld().removePluginChunkTicket(r.x,r.z,plugin);
        pinned.clear();
        lane.demoEye=null;
        player.setFallDistance(0);
    }
    void restore() {
        player.setAllowFlight(flight);
        if(flight) player.setFlying(flying);
        player.setCollidable(collidable); player.setSilent(silent);
    }
}
