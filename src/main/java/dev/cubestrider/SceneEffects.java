package dev.cubestrider;

import org.bukkit.*;
import org.bukkit.entity.Player;
import java.util.*;
import static dev.cubestrider.Chart.*;

/** Particle and sound coordinates are sampled once, independent of a later camera turn. */
final class SceneEffects {
    private static final Map<String,Particle> particles=new HashMap<>();
    static {
        for(Particle p:Particle.values()) if(p.getDataType()==Void.class || p==Particle.DUST
                || p==Particle.DUST_COLOR_TRANSITION || p==Particle.TRAIL)
            particles.put(p.getKey().toString(),p);
    }
    static Particle particle(Event e) {
        if(e.particle()==null) return Particle.DUST;
        var p=particles.get(e.particle());
        if(p==null || e.path()==null && (p==Particle.DUST_COLOR_TRANSITION || p==Particle.TRAIL))
            throw new IllegalArgumentException("Unsupported particle "+e.particle()+" @"+e.ms());
        return p;
    }
    static Location center(Lane lane,Event e,Player player) {
        Pos p=Pos.at(e.pos());
        if(e.space()==null || "map".equals(e.space())) return lane.surface(p.x(),p.y(),p.z()).subtract(0,.5,0);
        Location origin;
        double yaw;
        if(e.relative()) {
            origin=lane.demoEye==null?player.getEyeLocation():lane.demoEye.clone();
            yaw=Math.toRadians(origin.getYaw());
        } else {
            var notes=lane.song.chart().notes();
            int i=e.trigger();
            origin=lane.spawn(notes.get(i));
            if("note".equals(e.space())) return origin.add(p.x(),p.y(),p.z());
            int j=Math.min(i,notes.size()-2);
            int[] a=notes.get(j).pos(),b=notes.get(j+1).pos();
            yaw=Math.atan2(a[0]-b[0],b[2]-a[2]);
        }
        double fx=-Math.sin(yaw),fz=Math.cos(yaw);
        return origin.add(fx*p.z()-fz*p.x(),p.y(),fz*p.z()+fx*p.x());
    }
    static void burst(Lane lane,Player player,Event e) {
        Location center=center(lane,e,player);
        double x=center.getX(),y=center.getY(),z=center.getZ();
        Particle type=particle(e);
        Object data=type==Particle.DUST?new Particle.DustOptions(Color.fromRGB(e.rgb()),1.2f):null;
        String shape=e.shape();
        double speed=e.speed(), spread=e.spread();
        if(shape==null || shape.equals("cloud") || shape.equals("point")) {
            if(shape==null && e.particle()==null) spread=.32;
            if("point".equals(shape)) spread=0;
            lane.particle(player,type,x,y,z,e.count(),spread,spread,spread,speed,data);
            return;
        }
        for(int i=0;i<e.count();i++) {
            boolean sphere=shape.equals("sphere");
            double h=sphere?1-(2.0*i+1)/e.count():0, r=Math.sqrt(1-h*h);
            double angle=sphere?i*Math.PI*(3-Math.sqrt(5)):i*2*Math.PI/e.count();
            double dx=r*Math.cos(angle),dz=r*Math.sin(angle);
            if(shape.equals("line")) { dx=0; dz=0; h=e.count()==1?0:2.0*i/(e.count()-1)-1; }
            lane.particle(player,type,x+dx*spread,y+h*spread,z+dz*spread,0,dx,h,dz,speed,data);
        }
    }
}
