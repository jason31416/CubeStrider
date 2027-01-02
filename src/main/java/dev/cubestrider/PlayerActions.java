package dev.cubestrider;

import io.papermc.paper.block.BlockPredicate;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAdventurePredicate;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.set.RegistrySet;
import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;
import static dev.cubestrider.Chart.*;

/** Attempt-local changes only. Slot 3 mirrors the chart stock for the upcoming placement. */
final class PlayerActions {
    private static final Set<String> effects=Set.of("levitation","slow_falling","jump_boost","speed","slowness");
    private final Map<PotionEffectType,PotionEffect> applied=new HashMap<>();
    private final Set<String> sounds=new HashSet<>();
    private static final NamespacedKey BUILDING=NamespacedKey.fromString("cubestrider:building");
    private static final NamespacedKey WINGS=NamespacedKey.fromString("cubestrider:wings");
    private static final int BUILD_SLOT=2;
    private boolean wearingWings;
    private ItemStack previousChest;
    private final Map<Material,Integer> stock=new LinkedHashMap<>();
    private final Lane lane;
    private final BiConsumer<ItemStack,Set<Material>> applySupports;
    private Set<Material> equippedSupports=Set.of();
    private boolean stockChanged;
    private int selectedFor=-1;
    private Pos placement;
    private Material selectedType;
    private boolean supportsDirty;
    private boolean timeChanged,weatherChanged,relative;
    private long previousTime;
    private WeatherType previousWeather;
    private TimeChange timeChange;

    private record TimeChange(int startMs,int from,Environment target) {
        boolean complete(int ms) { return (long)ms-startMs>=target.duration(); }

        int at(int ms) {
            if(complete(ms)) return target.time();
            float progress=Math.max(0,ms-startMs)/(float)target.duration();
            float eased=Chart.ease(progress,target.easing()==null?"smooth":target.easing());
            int distance=Math.floorMod(target.time()-from,24000);
            return (from+Math.round(distance*eased))%24000;
        }
    }

    PlayerActions(Lane lane,BiConsumer<ItemStack,Set<Material>> applySupports) {
        this.applySupports=applySupports;
        this.lane=lane;
    }

    static void validate(Action a) throws IOException {
        boolean valid=switch(a.type()) {
            case "effect" -> effects.contains(a.effect()) && a.ticks()>0 && a.ticks()<=600 && a.amplifier()>=0 && a.amplifier()<=10;
            case "velocity","boost" -> a.vector()!=null && a.vector().length==3 && Arrays.stream(a.vector()).allMatch(v->Math.abs(v)<=3);
            case "teleport" -> true;
            case "give","take" -> a.item()!=null && a.item().matches("[a-z0-9_]+") && a.amount()>0 && a.amount()<=64;
            default -> false;
        };
        if(!valid) throw new IOException("Invalid player action "+a.type());
    }

    void restore(Player p,Chart chart,int ms,Attempt attempt) { restore(p,chart,ms,true,attempt); }
    Material demoItem() { return stock.isEmpty()?Material.AIR:stock.keySet().iterator().next(); }
    void restore(Player p,Chart chart,int ms,boolean inventory) { restore(p,chart,ms,inventory,null); }
    private void restore(Player p,Chart chart,int ms,boolean inventory,Attempt attempt) {
        environment(p,chart.environment(),0);
        // Reconstruct only authored, persistent changes. No past impulse or sound is replayed.
        int noteIndex=1;
        for(Event e:chart.events()) {
            if(e.ms()>ms) break;
            if(attempt!=null && !attempt.shouldRestore(e)) continue;
            if(e.environment()!=null) {
                // Contact at the checkpoint has already happened. Its departure is still pending.
                if(e.trigger()==null || e.ms()<ms || !e.signal().equals("jump"))
                    environment(p,e.environment(),e.ms());
            }
            if(e.ms()<ms && e.action()!=null && isStock(e.action())) {
                noteIndex=consumeBefore(chart,noteIndex,e.ms(),attempt);
                stock(e.action());
            }
        }
        updateTime(p,ms);
        noteIndex=consumeBefore(chart,noteIndex,ms,attempt);
        if(inventory) syncStock(p,chart,noteIndex);
    }

    private int consumeBefore(Chart chart,int index,int ms,Attempt attempt) {
        while(index<chart.notes().size() && chart.notes().get(index).ms()<ms) {
            var n=chart.notes().get(index++);
            if(n.independent() && attempt!=null && !attempt.activated(index-1)) continue;
            if(!n.optional() && n.condition()!=null && n.condition().type().equals("place_block")) consume(n.condition().block());
        }
        return index;
    }

    void environment(Player p,Environment env,int due) {
        if(env==null) return;
        if(env.time()!=null) {
            if(!timeChanged) { previousTime=p.getPlayerTimeOffset(); relative=p.isPlayerTimeRelative(); timeChanged=true; }
            // Sample the preceding transition at the cue time, even when one tick spans several cues.
            int from=env.time();
            if(env.duration()>0)
                from=timeChange==null ? Math.floorMod(p.getPlayerTime(),24000) : timeChange.at(due);
            timeChange=new TimeChange(due,from,env);
        }
        if(env.weather()!=null) {
            if(!weatherChanged) { previousWeather=p.getPlayerWeather(); weatherChanged=true; }
            p.setPlayerWeather(env.weather().equals("clear")?WeatherType.CLEAR:WeatherType.DOWNFALL);
        }
    }

    void updateTime(Player p,int ms) {
        if(timeChange==null) return;
        int time=timeChange.at(ms);
        if(p.isPlayerTimeRelative() || p.getPlayerTimeOffset()!=time) TimeSync.set(p,time,false);
        if(timeChange.complete(ms)) timeChange=null;
    }

    void sound(Lane lane,Player p,Event e) {
        String sound=e.sound().endsWith(".ogg")?Pack.key(lane.song.id(),e.sound()):e.sound();
        sounds.add(sound);
        Location center=SceneEffects.center(lane,e,p);
        float volume=e.volume()==null?1:e.volume(), pitch=e.pitch()==null?1:e.pitch();
        p.playSound(center,sound,SoundCategory.BLOCKS,volume,pitch);
        for(Watch w:lane.viewers) w.sound(center,sound,volume,pitch);
    }

    static boolean isStock(Action a) { return a.type().equals("give") || a.type().equals("take"); }
    static Material material(String name) {
        Material type=Material.matchMaterial(name);
        if(type==null || !type.isItem() || !type.isBlock() || type.isAir())
            throw new IllegalArgumentException("Invalid building item "+name);
        return type;
    }
    static boolean isBuildingItem(ItemStack stack) {
        return stack!=null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(BUILDING,PersistentDataType.BYTE);
    }
    private void stock(Action a) {
        Material type=material(a.item());
        int count=stock.getOrDefault(type,0)+(a.type().equals("give")?a.amount():-a.amount());
        if(count<=0) stock.remove(type);
        else stock.put(type,Math.min(count,type.getMaxStackSize()));
        stockChanged=true;
    }
    boolean hasStock() { return !stock.isEmpty(); }
    boolean hasStock(String block) { return stock.containsKey(material(block)); }
    boolean holding(Player p,ItemStack hand,Material type) {
        return p.getGameMode()==GameMode.ADVENTURE && p.getInventory().getHeldItemSlot()==BUILD_SLOT
                && isBuildingItem(hand) && hand.getType()==type && stock.containsKey(type);
    }
    void consume(String item) {
        stock.computeIfPresent(material(item),(type,n)->n==1?null:n-1);
        // Paper shrinks the actual stack after BlockPlaceEvent has returned.
        stockChanged=true;
    }
    void blockChanged(Pos pos) {
        if(placement==null || supportsDirty) return;
        int distance=Math.abs(pos.x()-placement.x())+Math.abs(pos.y()-placement.y())+Math.abs(pos.z()-placement.z());
        supportsDirty=distance==1;
    }
    static void setPlaceOn(ItemStack item,Set<Material> supports) {
        var blocks=RegistrySet.keySetFromValues(RegistryKey.BLOCK,supports.stream().map(Material::asBlockType).toList());
        var predicate=BlockPredicate.predicate().blocks(blocks).build();
        item.setData(DataComponentTypes.CAN_PLACE_ON,ItemAdventurePredicate.itemAdventurePredicate(List.of(predicate)));
    }
    private void selectPlacement(Chart chart,int next) {
        selectedFor=next;
        selectedType=stock.keySet().iterator().next();
        placement=null;
        for(int index=next;index<chart.notes().size();index++) {
            var note=chart.notes().get(index);
            var condition=note.condition();
            if(condition==null || !condition.type().equals("place_block")) continue;
            Material needed=material(condition.block());
            if(!stock.containsKey(needed)) continue;
            selectedType=needed;
            placement=Pos.at(condition.pos());
            break;
        }
    }
    void syncStock(Player p,Chart chart,int next) {
        if(!stockChanged && !supportsDirty && (stock.isEmpty() || next==selectedFor)) return;
        var inv=p.getInventory();
        ItemStack old=inv.getItem(BUILD_SLOT);
        supportsDirty=false;
        if(stock.isEmpty()) {
            stockChanged=false;
            placement=null;
            if(isBuildingItem(old)) inv.setItem(BUILD_SLOT,null);
            return;
        }
        if(stockChanged || next!=selectedFor) selectPlacement(chart,next);
        stockChanged=false;
        Material type=selectedType;
        Set<Material> allowed=placement==null?Set.of():lane.supportMaterials(placement);
        boolean same=isBuildingItem(old) && old.getType()==type;
        if(same && old.getAmount()==stock.get(type) && equippedSupports.equals(allowed)) return;
        var item=new ItemStack(type,stock.get(type));
        var meta=item.getItemMeta();
        meta.getPersistentDataContainer().set(BUILDING,PersistentDataType.BYTE,(byte)1);
        item.setItemMeta(meta);
        if(!allowed.isEmpty()) applySupports.accept(item,allowed);
        inv.setItem(BUILD_SLOT,item);
        equippedSupports=allowed;
        if(!same && inv.getHeldItemSlot()!=BUILD_SLOT) inv.setHeldItemSlot(BUILD_SLOT);
    }
    void apply(Lane lane,Player p,Event e) {
        Action a=e.action();
        switch(a.type()) {
            case "give","take" -> stock(a);
            case "effect" -> {
                var type=Objects.requireNonNull(PotionEffectType.getByKey(NamespacedKey.minecraft(a.effect())));
                if(!p.hasPotionEffect(type)) {
                    var effect=new PotionEffect(type,a.ticks(),a.amplifier(),false,false,false);
                    if(p.addPotionEffect(effect)) applied.put(type,effect);
                }
            }
            case "teleport" -> {
                int[] dest=e.pos();
                Location target=lane.surface(dest[0],dest[1],dest[2]);
                target.setDirection(p.getLocation().getDirection());
                if(p.teleport(target)) p.setFallDistance(0);
            }
            case "velocity","boost" -> {
                double[] v=a.vector();
                var delta=new Vector(v[0],v[1],v[2]);
                p.setVelocity(a.type().equals("velocity")?delta:p.getVelocity().add(delta));
            }
        }
    }

    static boolean isWings(ItemStack item) {
        return item!=null && item.getType()==Material.ELYTRA
                && item.getItemMeta().getPersistentDataContainer().has(WINGS,PersistentDataType.BYTE);
    }

    void wings(Player p,boolean equip) {
        if(equip==wearingWings) return;
        var inventory=p.getInventory();
        if(equip) {
            previousChest=inventory.getChestplate();
            var wings=new ItemStack(Material.ELYTRA);
            var meta=wings.getItemMeta();
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(WINGS,PersistentDataType.BYTE,(byte)1);
            wings.setItemMeta(meta);
            inventory.setChestplate(wings);
        } else {
            if(p.isGliding()) p.setGliding(false);
            inventory.setChestplate(previousChest);
            previousChest=null;
        }
        wearingWings=equip;
    }

    void clear(Player p) {
        wings(p,false);
        timeChange=null;
        if(timeChanged) TimeSync.set(p,previousTime,relative);
        if(weatherChanged) {
            if(previousWeather==null) p.resetPlayerWeather();
            else p.setPlayerWeather(previousWeather);
        }
        timeChanged=weatherChanged=false;
        for(var saved:applied.values()) {
            var actual=p.getPotionEffect(saved.getType());
            if(actual!=null && actual.getAmplifier()==saved.getAmplifier() && !actual.hasParticles() && actual.getDuration()<=saved.getDuration())
                p.removePotionEffect(saved.getType());
        }
        applied.clear();
        for(String sound:sounds) p.stopSound(sound,SoundCategory.BLOCKS);
        sounds.clear();
        stock.clear();
        stockChanged=false;
        placement=null;
        supportsDirty=false;
        var inv=p.getInventory();
        if(isBuildingItem(inv.getItem(BUILD_SLOT))) inv.setItem(BUILD_SLOT,null);
    }
}
