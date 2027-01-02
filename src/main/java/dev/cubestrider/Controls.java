package dev.cubestrider;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Only marked items are controls. All player inventory changes are reversible. */
final class Controls implements Listener {
    private final JavaPlugin plugin;
    private Watches watches;
    void watches(Watches value) { watches=value; }
    private final NamespacedKey key;
    private final java.util.function.Consumer<ItemStack> enableUse;
    private final Map<UUID,Run> runs;
    private final Map<UUID,Press> presses=new HashMap<>();
    private final Map<UUID,Slots> slots=new HashMap<>();
    private record Slots(ItemStack[] contents,int held,GameMode mode) {}
    private record Press(String action,long until,int generation,boolean released) {}
    Controls(JavaPlugin plugin,Map<UUID,Run> runs) {
        this(plugin,runs,item->item.setData(DataComponentTypes.CONSUMABLE,Consumable.consumable()
                .consumeSeconds(3600).animation(ItemUseAnimation.NONE).hasConsumeParticles(false).build()));
    }
    Controls(JavaPlugin plugin,Map<UUID,Run> runs,java.util.function.Consumer<ItemStack> enableUse) {
        this.enableUse=enableUse;
        this.plugin=plugin;
        this.runs=runs;
        key=new NamespacedKey(plugin,"control");
    }
    private ItemStack make(Lang l,Material material,String action) {
        var item=SongMenu.item(material,l.text("item."+action),l.text("item."+action+"-info"));
        var meta=item.getItemMeta();
        meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,action);
        item.setItemMeta(meta);
        // An extended use action gives us an actual release packet between clicks.
        if(action.equals("retry") || action.equals("restart") || action.equals("leave")) enableUse.accept(item);
        return item;
    }
    private String action(ItemStack item) {
        if(item==null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(key,PersistentDataType.STRING);
    }
    private boolean locked(ItemStack item) {
        return action(item)!=null || PlayerActions.isBuildingItem(item) || PlayerActions.isWings(item);
    }
    private void clear(Player p) {
        var inv=p.getInventory();
        for(int i=0;i<inv.getSize();i++) if(locked(inv.getItem(i))) inv.setItem(i,null);
        if(locked(p.getItemOnCursor())) p.setItemOnCursor(null);
    }
    void lobby(Player p,Lang l,boolean welcome) {
        if(slots.containsKey(p.getUniqueId())) return;
        clear(p);
        var inv=p.getInventory();
        for(int i=0;i<9;i++) {
            int slot=(4+i)%9;
            var item=inv.getItem(slot);
            if(item!=null && !item.getType().isAir()) continue;
            inv.setItem(slot,make(l,Material.COMPASS,"select"));
            for(int j=0;j<9;j++) {
                int other=(5+j)%9;
                if(inv.getItem(other)==null || inv.getItem(other).getType().isAir()) {
                    inv.setItem(other,make(l,Material.SPYGLASS,"watch"));
                    break;
                }
            }
            if(welcome) p.sendMessage(l.message("lobby.welcome"));
            return;
        }
        if(welcome) p.sendMessage(l.text("lobby.full"));
    }
    void enter(Player p,Lang l) {
        var retry=make(l,Material.ECHO_SHARD,"retry");
        var restart=make(l,Material.ORANGE_DYE,"restart");
        var leave=make(l,Material.RED_DYE,"leave");
        reserve(p);
        var inv=p.getInventory();
        inv.setItem(0,retry);
        inv.setItem(1,restart);
        inv.setItem(8,leave);
        inv.setHeldItemSlot(4);
    }
    void demo(Player p,Lang l) {
        reserve(p);
        var inv=p.getInventory();
        inv.setItem(0,make(l,Material.ECHO_SHARD,"replay"));
        inv.setItem(2,make(l,Material.SPYGLASS,"first"));
        inv.setItem(4,make(l,Material.COMPASS,"chase"));
        inv.setItem(6,make(l,Material.CLOCK,"seek"));
        inv.setItem(8,make(l,Material.RED_DYE,"back"));
        inv.setHeldItemSlot(3);
    }
    void watch(Player p,Lang l) {
        reserve(p);
        var inv=p.getInventory();
        inv.setItem(0,make(l,Material.COMPASS,"near"));
        inv.setItem(1,make(l,Material.SPYGLASS,"camera"));
        inv.setItem(4,make(l,Material.PLAYER_HEAD,"watch"));
        inv.setItem(6,make(l,Material.LIME_DYE,"viewers"));
        inv.setItem(7,make(l,Material.FEATHER,"speed"));
        inv.setItem(8,make(l,Material.RED_DYE,"back"));
        inv.setHeldItemSlot(3);
    }
    private void reserve(Player p) {
        p.closeInventory();
        clear(p);
        var inv=p.getInventory();
        slots.put(p.getUniqueId(),new Slots(inv.getContents(),inv.getHeldItemSlot(),p.getGameMode()));
        p.setGameMode(GameMode.ADVENTURE);
        if(p.getGameMode()!=GameMode.ADVENTURE) throw new IllegalStateException("Adventure mode required");
        inv.clear();
    }
    void restore(Player p) {
        clear(p);
        presses.remove(p.getUniqueId());
        var old=slots.remove(p.getUniqueId());
        if(old==null) return;
        var inv=p.getInventory();
        p.setGameMode(old.mode);
        inv.setContents(old.contents);
        inv.setHeldItemSlot(old.held);
    }
    private void cancel(Player p) {
        presses.remove(p.getUniqueId());
        Run r=runs.get(p.getUniqueId());
        if(r!=null) r.timing.cancel();
    }
    boolean interact(PlayerInteractEvent e,long now) {
        if(e.getHand()!=EquipmentSlot.HAND) return false;
        Player p=e.getPlayer();
        String action=action(e.getItem());
        if(!e.getAction().isRightClick() || action==null) {
            cancel(p);
            if(action!=null) e.setCancelled(true);
            return action!=null;
        }
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);
        UUID id=p.getUniqueId();
        Run r=runs.get(id);
        if(action.equals("select")) {
            if(r==null) p.performCommand("cs");
            return true;
        }
        if(action.equals("watch")) {
            if(r==null) p.performCommand("cs watch");
            return true;
        }
        if(watches!=null && watches.control(p,action,now)) return true;
        if(r!=null && r.demo!=null) {
            switch(action) {
                case "replay" -> p.performCommand("cs retry");
                case "seek" -> p.performCommand("cs seek");
                case "first","chase" -> p.performCommand("cs view "+action);
                case "back" -> p.performCommand("cs leave");
            }
            return true;
        }
        if(r==null || (r.finished() && !action.equals("leave"))) return true;
        var first=presses.get(id);
        if(first!=null && first.action.equals(action) && first.generation==r.generation() && now<=first.until) {
            if(first.released) {
                cancel(p);
                p.performCommand("cs "+action);
            }
            return true;
        }
        e.setUseItemInHand(Event.Result.ALLOW);
        presses.put(id,new Press(action,now+1500,r.generation(),false));
        r.timing.confirm(action,now+1500);
        return true;
    }
    @EventHandler public void release(PlayerStopUsingItemEvent e) {
        presses.computeIfPresent(e.getPlayer().getUniqueId(),(id,first)->first.action.equals(action(e.getItem()))
                ?new Press(first.action,first.until,first.generation,true):first);
    }
    @EventHandler public void held(PlayerItemHeldEvent e) { cancel(e.getPlayer()); }
    @EventHandler public void consume(PlayerItemConsumeEvent e) { if(locked(e.getItem())) e.setCancelled(true); }
    @EventHandler public void pickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if(runs.containsKey(e.getEntity().getUniqueId()) || watches!=null && watches.has(e.getEntity())) e.setCancelled(true);
    }
    @EventHandler public void drop(PlayerDropItemEvent e) {
        if(locked(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }
    @EventHandler public void swap(PlayerSwapHandItemsEvent e) {
        if(locked(e.getMainHandItem()) || locked(e.getOffHandItem())) e.setCancelled(true);
    }
    @EventHandler public void death(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::locked);
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if(!(e.getWhoClicked() instanceof Player p)) return;
        cancel(p);
        if(e.getView().getTopInventory().getHolder() instanceof CheckpointMenu cp) {
            e.setCancelled(true);
            if(e.getClick()!=ClickType.LEFT) return;
            int slot=e.getRawSlot();
            Bukkit.getScheduler().runTask(plugin,()->{
                if(p.isOnline() && CheckpointMenu.current(p)==cp
                        && runs.get(p.getUniqueId())==cp.run) cp.click(p,slot);
            });
            return;
        }
        var menu=SongMenu.current(p);
        if(menu!=null) {
            e.setCancelled(true);
            if(e.getClick()!=ClickType.LEFT && e.getClick()!=ClickType.RIGHT && e.getClick()!=ClickType.SHIFT_LEFT) return;
            int slot=e.getRawSlot();
            String song=menu.song(slot);
            int page=menu.navigate(slot);
            if(song==null && page<0) return;
            String command=song==null?"cs page "+page:(e.getClick()==ClickType.SHIFT_LEFT?"cs auto ":e.isLeftClick()?"cs play ":"cs top ")+song;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(!p.isOnline() || SongMenu.current(p)!=menu) return;
                p.closeInventory();
                p.performCommand(command);
            });
            return;
        }
        var inv=p.getInventory();
        if(locked(e.getCurrentItem()) || locked(e.getCursor()) ||
                e.getHotbarButton()>=0 && locked(inv.getItem(e.getHotbarButton())) ||
                e.getClick()==ClickType.SWAP_OFFHAND && locked(inv.getItemInOffHand()))
            e.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent e) {
        if(e.getView().getTopInventory().getHolder() instanceof CheckpointMenu || e.getWhoClicked() instanceof Player p && SongMenu.current(p)!=null || locked(e.getOldCursor()) ||
            e.getRawSlots().stream().anyMatch(slot->locked(e.getView().getItem(slot)))) e.setCancelled(true);
    }
}
