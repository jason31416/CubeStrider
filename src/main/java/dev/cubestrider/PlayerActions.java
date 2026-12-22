package dev.cubestrider;

import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;
import static dev.cubestrider.Chart.*;

/** Attempt-local changes only. Inventory stays untouched: building uses virtual stock. */
final class PlayerActions {
    private static final Set<String> effects=Set.of("levitation","slow_falling","jump_boost","speed","slowness");
    private final Map<PotionEffectType,PotionEffect> applied=new HashMap<>();
    private final Set<String> sounds=new HashSet<>();
    private final Map<String,Integer> stock=new HashMap<>();
    private boolean timeChanged,weatherChanged,relative;
    private long previousTime;
    private WeatherType previousWeather;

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

    void restore(Player p,Chart chart,int ms) {
        environment(p,chart.environment());
        // Reconstruct only authored, persistent changes. No past impulse or sound is replayed.
        int noteIndex=1;
        for(Event e:chart.events()) {
            if(e.ms()>ms) break;
            if(e.environment()!=null && (e.trigger()==null || e.ms()<ms)) environment(p,e.environment());
            if(e.ms()<ms && e.action()!=null && isStock(e.action())) {
                noteIndex=consumeBefore(chart,noteIndex,e.ms());
                stock(e.action());
            }
        }
        consumeBefore(chart,noteIndex,ms);
    }

    private int consumeBefore(Chart chart,int index,int ms) {
        while(index<chart.notes().size() && chart.notes().get(index).ms()<ms) {
            var n=chart.notes().get(index++);
            if(!n.optional() && n.condition()!=null && n.condition().type().equals("place_block")) consume(n.condition().block());
        }
        return index;
    }

    void environment(Player p,Environment env) {
        if(env==null) return;
        if(env.time()!=null) {
            if(!timeChanged) { previousTime=p.getPlayerTimeOffset(); relative=p.isPlayerTimeRelative(); timeChanged=true; }
            p.setPlayerTime(env.time(),false);
        }
        if(env.weather()!=null) {
            if(!weatherChanged) { previousWeather=p.getPlayerWeather(); weatherChanged=true; }
            p.setPlayerWeather(env.weather().equals("clear")?WeatherType.CLEAR:WeatherType.DOWNFALL);
        }
    }

    void sound(Lane lane,Player p,Event e) {
        String sound=e.sound().endsWith(".ogg")?Pack.key(lane.song.id(),e.sound()):e.sound();
        sounds.add(sound);
        p.playSound(SceneEffects.center(lane,e,p),sound,SoundCategory.BLOCKS,e.volume()==null?1:e.volume(),e.pitch()==null?1:e.pitch());
    }

    private static boolean isStock(Action a) { return a.type().equals("give") || a.type().equals("take"); }
    private void stock(Action a) { stock.compute(a.item(),(key,n)->Math.clamp((n==null?0:n)+(a.type().equals("give")?a.amount():-a.amount()),0,64)); }
    boolean consume(String item) {
        int n=stock.getOrDefault(item,0);
        if(n<1) return false;
        stock.put(item,n-1);
        return true;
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

    void clear(Player p) {
        if(timeChanged) p.setPlayerTime(previousTime,relative);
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
    }
}
