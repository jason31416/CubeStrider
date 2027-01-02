package dev.cubestrider;

import java.util.*;
import org.bukkit.Location;
import static dev.cubestrider.Chart.*;

/** Pure song-time sampling. Camera cuts and seeks give identical poses at the same time. */
final class PlaybackPath {
    private final Lane lane;
    private final List<Waypoint> path;
    private final List<Note> hands;
    private final float[] yaw,pitch;
    private final Set<Integer> lifts=new HashSet<>();

    PlaybackPath(Lane lane) {
        this.lane=lane;
        Chart c=lane.song.chart();
        hands=c.notes().stream().filter(n->n.condition()!=null && !n.ring() && !n.condition().type().equals("enter")).toList();
        path=new ArrayList<>(c.routeGuide());
        if(path.size()<2) {
            path.clear();
            for(Note n:c.notes()) {
                if(n.condition()!=null) continue;
                if(n.landing()!=null && n.landing()<n.ms()) path.add(new Waypoint(n.landing(),n.pos(),false,0));
                path.add(new Waypoint(n.ms(),n.pos(),true,0));
            }
        }
        for(Event e:c.events()) if(e.action()!=null && "levitation".equals(e.action().effect())) lifts.add(e.ms());
        yaw=new float[path.size()]; pitch=new float[path.size()];
        float heading=c.notes().getFirst().yaw(),tilt=20;
        for(int i=path.size()-1;i>=0;i--) {
            if(i+1<path.size()) {
                int[] a=path.get(i).pos(),b=path.get(i+1).pos();
                double dx=b[0]-a[0],dz=b[2]-a[2],dy=b[1]-a[1];
                if(dx!=0 || dz!=0) {
                    heading=(float)Math.toDegrees(Math.atan2(-dx,dz));
                    double slope=Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz)));
                    tilt="glide".equals(path.get(i).kind()) ? (float)-slope : (float)Math.clamp(22-slope*.68,9,63);
                }
            }
            yaw[i]=heading; pitch[i]=tilt;
        }
        if(path.size()>1) {
            yaw[path.size()-1]=yaw[path.size()-2]; pitch[path.size()-1]=pitch[path.size()-2];
        }
    }
    private static double smooth(double f) {
        f=Math.clamp(f,0,1);
        return f*f*(3-2*f);
    }
    private static float turn(float from,float to,double f) {
        return (float)(from+Math.IEEEremainder(to-from,360)*f);
    }
    Location pose(int ms) {
        Location feet=sample(ms);
        for(Note hand:hands) {
            int dt=hand.landing()-ms;
            if(dt>420) break;
            if(dt < -300) continue;
            int[] site=hand.condition().pos();
            double fall=hand.condition().type().equals("place_block")?1:.5;
            // Release the aim after contact without turning back to a block behind us.
            Location from=dt<0?sample(hand.landing()):feet;
            var aim=lane.surface(site[0],site[1],site[2]).subtract(from).subtract(0,1.62+fall,0).toVector();
            if(aim.lengthSquared()<.001) continue;
            var look=feet.clone().setDirection(aim);
            double weight=smooth(1-Math.abs(dt)/(dt>0?420.0:300.0));
            if(Math.hypot(aim.getX(),aim.getZ())>.1) feet.setYaw(turn(feet.getYaw(),look.getYaw(),weight));
            feet.setPitch((float)(feet.getPitch()+(look.getPitch()-feet.getPitch())*weight));
        }
        return feet;
    }
    private Location sample(int ms) {
        int lo=0,hi=path.size();
        while(lo+1<hi) {
            int mid=(lo+hi)>>>1;
            if(path.get(mid).ms()<=ms) lo=mid; else hi=mid;
        }
        Waypoint a=path.get(lo);
        int[] p=a.pos();
        Location feet=lane.surface(p[0],p[1],p[2]);
        feet.setYaw(yaw[lo]); feet.setPitch(pitch[lo]);
        if(hi==path.size()) return feet;
        Waypoint b=path.get(hi);
        int[] q=b.pos();
        double duration=b.ms()-a.ms(),f=Math.clamp((ms-a.ms())/duration,0,1);
        double dy=q[1]-p[1],y=f*dy;
        if(a.jump()) {
            if(lifts.contains(a.ms())) y=dy*smooth(f)+1.15*Math.sin(Math.PI*f);
            else {
                double t=duration/50;
                y=Guide.height(t*f,dy,a.velocity());
                // Blend residual height into the authored endpoint on short custom arcs.
                y+=(dy-Guide.height(t,dy,a.velocity()))*smooth((f-.62)/.38);
            }
        }
        double u=a.jump()?f+.09*f*(1-f):f;
        feet.add(u*(q[0]-p[0]),y,u*(q[2]-p[2]));
        double pan=smooth((f-.34)/.66);
        feet.setYaw(turn(yaw[lo],yaw[hi],pan));
        feet.setPitch((float)(pitch[lo]+(pitch[hi]-pitch[lo])*pan));
        if(Arrays.equals(p,q) && duration>800) feet.setPitch((float)(pitch[lo]-17*Math.sin(Math.PI*f)));
        return feet;
    }
}
