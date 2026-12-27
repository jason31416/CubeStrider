package dev.cubestrider;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

/** Lifecycle and event isolation for observers. A run may have any number of viewers. */
final class Watches implements Listener {
    private final CubeStrider plugin;
    private final Controls controls;
    private final Map<UUID,Watch> watching=new HashMap<>();
    private final Set<Player> menus=new HashSet<>();
    private long refreshAt;

    Watches(CubeStrider plugin,Controls controls) { this.plugin=plugin; this.controls=controls; }
    boolean has(Entity p) { return watching.containsKey(p.getUniqueId()); }
    private Watch get(Player p) { return watching.get(p.getUniqueId()); }
    void menu(Player p) {
        var menu=new WatchMenu(plugin.language(p));
        refresh(menu,p);
        p.openInventory(menu.getInventory());
        menus.add(p);
    }
    private void refresh(WatchMenu menu,Player p) {
        menu.refresh(plugin.liveRuns(),plugin.language(p),CubeStrider.now());
    }
    @EventHandler public void close(InventoryCloseEvent e) {
        if(e.getInventory().getHolder() instanceof WatchMenu) menus.remove(e.getPlayer());
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if(!(e.getWhoClicked() instanceof Player p)) return;
        WatchMenu menu=WatchMenu.current(p);
        if(menu==null) return;
        e.setCancelled(true);
        if(e.getClick()!=ClickType.LEFT && e.getClick()!=ClickType.RIGHT) return;
        int slot=e.getRawSlot();
        Run target=menu.at(slot);
        plugin.getServer().getScheduler().runTask(plugin,()->{
            if(!p.isOnline() || WatchMenu.current(p)!=menu) return;
            if(target==null) { menu.navigate(slot); refresh(menu,p); return; }
            p.closeInventory();
            plugin.requestWatch(p,target);
        });
    }
    @EventHandler public void drag(InventoryDragEvent e) {
        if(e.getView().getTopInventory().getHolder() instanceof WatchMenu) e.setCancelled(true);
    }
    boolean selectCurrent(Player p,Run target) {
        Watch w=get(p);
        if(w==null || w.run!=target || w.returning) return false;
        w.freeFlight();
        return true;
    }
    void enter(Player p,Run target,AudioMix mix) {
        Lang l=plugin.language(p);
        if(!plugin.live(target) || has(p) || !plugin.inLobby(p) || p.isDead() || p.isInsideVehicle()) {
            p.sendMessage(l.message("watch.gone"));
            return;
        }
        Watch w=new Watch(p,target,l,mix);
        watching.put(p.getUniqueId(),w);
        try {
            controls.watch(p,l);
            target.player.hidePlayer(plugin,p);
            if(target.demo!=null) p.hidePlayer(plugin,target.player);
            for(var other:target.lane.viewers) if(other.hideOthers) other.player.hidePlayer(plugin,p);
            if(!w.enter()) { leave(p,true); return; }
        } catch(RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING,"Failed to join spectator session",ex);
            leave(p,true);
            p.sendMessage(l.message("error.course"));
        }
    }
    void end(Run r) {
        for(Watch w:List.copyOf(r.lane.viewers)) {
            if(!r.finished()) w.player.sendMessage(w.lang.message("watch.gone"));
            leave(w.player,true);
        }
    }
    boolean leave(Player p,boolean home) {
        Watch w=get(p);
        if(w==null) return true;
        if(!w.returning) {
            w.release();
            if(WatchMenu.current(p)!=null) p.closeInventory();
        }
        if(home && p.isOnline() && p.getWorld()!=w.home.getWorld()) {
            if(!p.teleport(w.home) && plugin.isEnabled()) {
                p.sendMessage(w.lang.message("error.return"));
                return false;
            }
        }
        if(!watching.remove(p.getUniqueId(),w)) return true;
        w.run.player.showPlayer(plugin,p);
        if(w.run.demo!=null) p.showPlayer(plugin,w.run.player);
        for(Watch other:w.run.lane.viewers) {
            if(w.hideOthers) p.showPlayer(plugin,other.player);
            if(other.hideOthers) other.player.showPlayer(plugin,p);
        }
        controls.restore(p);
        w.restore();
        if(home && p.isOnline() && plugin.inLobby(p)) controls.lobby(p,plugin.language(p),false);
        return true;
    }
    void shutdown() {
        for(Player p:List.copyOf(menus)) p.closeInventory();
        for(Watch w:List.copyOf(watching.values())) leave(w.player,true);
    }
    void tick(long now) {
        if(now>=refreshAt && !menus.isEmpty()) {
            refreshAt=now+1000;
            for(Player p:List.copyOf(menus)) {
                var m=WatchMenu.current(p);
                if(!p.isOnline() || m==null) menus.remove(p); else refresh(m,p);
            }
        }
        for(Watch w:List.copyOf(watching.values())) {
            if(w.returning) continue;
            try {
                if(!w.tick(now)) leave(w.player,true);
            } catch(RuntimeException ex) {
                plugin.getLogger().log(Level.WARNING,"Spectator update failed",ex);
                leave(w.player,true);
            }
        }
    }
    boolean control(Player p,String action,long now) {
        Watch w=get(p);
        if(w==null) return false;
        if(w.returning) return true;
        switch(action) {
            case "near" -> w.nearby();
            case "camera" -> w.attach();
            case "back" -> p.performCommand("cs leave");
            case "speed" -> w.speed(now);
            case "viewers" -> {
                w.hideOthers=!w.hideOthers;
                for(Watch other:w.run.lane.viewers) if(other!=w) {
                    if(w.hideOthers) p.hidePlayer(plugin,other.player);
                    else p.showPlayer(plugin,other.player);
                }
                w.notify(w.hideOthers?"watch.hidden":"watch.visible",now);
            }
        }
        return true;
    }
    private void clickTarget(Player p,Entity target,Cancellable event) {
        Watch w=get(p);
        if(w==null) return;
        event.setCancelled(true);
        if(target==w.run.player || w.run.demo!=null && target==w.run.demo.actor()) w.attach();
    }
    @EventHandler public void attack(PrePlayerAttackEntityEvent e) {
        clickTarget(e.getPlayer(),e.getAttacked(),e);
    }
    @EventHandler public void interact(PlayerInteractEntityEvent e) {
        if(e.getHand()==EquipmentSlot.HAND) clickTarget(e.getPlayer(),e.getRightClicked(),e);
        else if(has(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler public void interactAt(PlayerInteractAtEntityEvent e) { interact(e); }
    @EventHandler public void camera(PlayerStartSpectatingEntityEvent e) {
        Watch w=get(e.getPlayer());
        if(w!=null && !w.allowsCamera(e.getNewSpectatorTarget())) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void detached(PlayerStopSpectatingEntityEvent e) {
        Watch w=get(e.getPlayer());
        if(w!=null) w.detach();
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void move(PlayerMoveEvent e) {
        Watch w=get(e.getPlayer());
        if(w==null || e instanceof PlayerTeleportEvent || (!w.returning && w.contains(e.getTo()))) return;
        e.setCancelled(true);
        if(!w.returning && e.getTo().getY()<e.getFrom().getY() && !e.getPlayer().isFlying()) w.freeFlight();
        w.notify("watch.boundary",CubeStrider.now());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e) {
        Watch w=get(e.getPlayer());
        if(w==null) return;
        if(w.returning) {
            if(e.getTo().getWorld()!=w.home.getWorld()) e.setCancelled(true);
        } else if(!w.contains(e.getTo())) {
            e.setCancelled(true);
            w.notify("watch.boundary",CubeStrider.now());
        }
    }
    @EventHandler public void portal(PlayerPortalEvent e) { if(has(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void mount(EntityMountEvent e) { if(has(e.getEntity())) e.setCancelled(true); }
    @EventHandler public void damage(EntityDamageByEntityEvent e) { if(has(e.getDamager())) e.setCancelled(true); }
    @EventHandler public void vibration(org.bukkit.event.world.GenericGameEvent e) {
        if(e.getEntity() instanceof Player p && has(p)) e.setCancelled(true);
    }
    @EventHandler public void physical(EntityInteractEvent e) { if(has(e.getEntity())) e.setCancelled(true); }
    @EventHandler public void quit(PlayerQuitEvent e) { menus.remove(e.getPlayer()); }
}
