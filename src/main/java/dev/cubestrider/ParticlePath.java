package dev.cubestrider;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** A pair of sampled 3D curves. Both spatial interpolation and animation use the song clock. */
record ParticlePath(int duration, List<double[]> points, List<double[]> to,
                    double[] shift, double[] spin, Double scale, double flow, Double span,
                    double[] direction, Float size, Integer endRgb, Integer interval) {
    int cadence() { return interval==null?50:interval; }

    private static boolean triple(double[] v,double limit) {
        if(v==null || v.length!=3) return false;
        for(double n:v) if(!Double.isFinite(n) || Math.abs(n)>limit) return false;
        return true;
    }

    void validate(Chart.Event event) throws IOException {
        if(event.particle()==null || event.shape()!=null || duration<1 || duration>60000 ||
                points==null || points.size()<2 || points.size()>256 ||
                points.stream().anyMatch(p->!triple(p,512)) ||
                to!=null && (to.size()!=points.size() || to.stream().anyMatch(p->!triple(p,512))) ||
                shift!=null && !triple(shift,512) || spin!=null && !triple(spin,36000) ||
                direction!=null && !triple(direction,16) ||
                scale!=null && !(scale>=0 && scale<=16) || !(Math.abs(flow)<=128) ||
                span!=null && !(span>=0 && span<=1) || size!=null && !(size>=.01f && size<=4) ||
                endRgb!=null && (endRgb&0xff000000)!=0 || cadence()<50 || cadence()>duration && interval!=null)
            throw new IOException("Invalid particle path @"+event.ms());
    }

    private double coord(int index,int axis,double t) {
        double value=points.get(index)[axis];
        return to==null?value:value+(to.get(index)[axis]-value)*t;
    }

    private double interpolate(int i,int axis,double t,double f) {
        double start=coord(i,axis,t);
        return start+(coord(i+1,axis,t)-start)*f;
    }

    Vector sample(double u,double t) {
        double index=u*(points.size()-1);
        int i=Math.min((int)index,points.size()-2);
        double f=index-i;
        var value=new Vector(interpolate(i,0,t,f),interpolate(i,1,t,f),interpolate(i,2,t,f));
        if(scale!=null) value.multiply(1+(scale-1)*t);
        if(spin!=null) {
            value.rotateAroundX(Math.toRadians(spin[0]*t));
            value.rotateAroundY(Math.toRadians(spin[1]*t));
            value.rotateAroundZ(Math.toRadians(spin[2]*t));
        }
        if(shift!=null) value.add(new Vector(shift[0],shift[1],shift[2]).multiply(t));
        return value;
    }

    static final class Emitter {
        private final Chart.Event event;
        private final ParticlePath path;
        private final Particle type;
        private final Location origin;
        private final int start;
        private final Object data;
        private int previous=-1;

        Emitter(Lane lane,Player player,Chart.Event event,int start) {
            this.start=start;
            this.event=event;
            path=event.path();
            type=SceneEffects.particle(event);
            origin=SceneEffects.center(lane,event,player);
            float size=path.size==null?1.1f:path.size;
            var color=Color.fromRGB(event.rgb());
            data=switch(type) {
                case DUST -> new Particle.DustOptions(color,size);
                case DUST_COLOR_TRANSITION -> new Particle.DustTransition(color,
                        path.endRgb==null?color:Color.fromRGB(path.endRgb),size);
                default -> null;
            };
        }

        boolean expired(int now) { return (long)now-start>=path.duration; }

        int draw(Lane lane,Player player,Location eye,int now,int budget) {
            int frame=(now-start)/path.cadence();
            if(frame<=previous) return 0;
            previous=frame;
            double t=(now-start)/(double)path.duration;
            double width=path.span==null?1:path.span;
            double offset=path.flow*t;
            double[] v=path.direction;
            double dx=v==null?0:v[0], dy=v==null?0:v[1], dz=v==null?0:v[2];
            int sent=0;
            int count=Math.min(event.count(),budget);
            var random=ThreadLocalRandom.current();
            for(int i=0;i<count;i++) {
                double u=offset+width*(i+.5)/count;
                Vector pos=path.sample(u-Math.floor(u),t);
                if(event.spread()>0) {
                    pos.add(new Vector(random.nextGaussian(),random.nextGaussian(),
                            random.nextGaussian()).multiply(event.spread()));
                }
                double x=origin.getX()+pos.getX(), y=origin.getY()+pos.getY(), z=origin.getZ()+pos.getZ();
                double a=x-eye.getX(), b=y-eye.getY(), c=z-eye.getZ();
                double distanceSq=a*a+b*b+c*c;
                if(distanceSq>96*96 || distanceSq>56*56 && (i+frame)%2==1) continue;
                Object payload=data;
                if(type==Particle.TRAIL) {
                    var target=new Location(origin.getWorld(),x+dx,y+dy,z+dz);
                    payload=new Particle.Trail(target,Color.fromRGB(event.rgb()),6);
                }
                lane.pathParticle(player,type,x,y,z,dx,dy,dz,event.speed(),payload);
                sent++;
            }
            return sent;
        }
    }
}
