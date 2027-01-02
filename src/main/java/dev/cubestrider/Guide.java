package dev.cubestrider;

import org.bukkit.Color;
import org.bukkit.Location;

import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;

/** First-person route cues with a growing departure ring and a compact next-hop marker. */
final class Guide {
    static final int CYAN=0x33edff, GOLD=0xffbd36, MINT=0x50ff94;
    static final int DIGIT=0xfff2cf, STOP=0xff655c;
    static final int SECOND=0x999aff;
    static final int WAIT=0x989898;
    private static final int WAVE_TICKS=5, WAVE_INTERVAL=50;
    private static final long BY_DRAW=Long.MIN_VALUE;
    private static final double WAVE_START=.14;
    private static final int[] WAVE_COUNTS={8,12,14,12,10};
    private static final int GO_WINDOW=220;
    private static final int RING_LEAD_MS=900;
    static final int RING_DOTS=32;
    private static final double COUNT_HEIGHT=2.65, COUNT_SPACING=.16;
    private static final float COUNT_SIZE=1.35f;
    private static final byte[][] NUMBERS={null,{0b010,0b110,0b010,0b010,0b111},{0b111,0b001,0b111,0b100,0b111},{0b111,0b001,0b011,0b001,0b111}};

    // Grey before departure, cyan in flight, gold during the landing window.
    private static final double PREVIEW_RADIUS=.97, READY_RADIUS=.52, CORE_RADIUS=.20, RELEASE_RADIUS=.26;
    private static final Vector UP=new Vector(0,1,0);

    private static final class HitWave {
        final Location center;
        final double reach;
        final long bornAt;
        int painted;

        HitWave(Location center,double reach,long bornAt) {
            this.center=center;
            this.reach=reach;
            this.bornAt=bornAt;
        }
    }

    private record Point(int ms,double x,double y,double z,boolean jump,double velocity,boolean stop) {}
    private record Jump(int fromIndex,int toIndex,int fromMs,int toMs,int early,int late) {}
    private final HashMap<Integer,Integer> byNote=new HashMap<>();
    private final int continueMs;
    private record Rest(int startIndex,int endIndex,int startMs,int endMs) {}
    private record View(Location eye,Vector forward,Vector right,Vector up) {
        Location point(double ahead,double rise) {
            return eye.clone()
                    .add(forward.clone().multiply(ahead))
                    .add(up.clone().multiply(rise));
        }
    }

    private final Lane lane;
    private final Player player;
    private final List<Point> path;
    private final List<Jump> jumps=new ArrayList<>();
    private final List<Rest> rests=new ArrayList<>();
    private final List<HitWave> hitWaves=new ArrayList<>();
    private final double beatMs;
    private final int hitWindow;

    private long resolvedThroughMs=Long.MIN_VALUE;
    private int index;
    private boolean firstRunningDraw;
    private int suppressedDeparture=Integer.MIN_VALUE;
    private int suppressedRest=Integer.MIN_VALUE;

    Guide(Lane lane, Player player) {
        this(lane,player,250);
    }

    Guide(Lane lane, Player player, int hitWindow) {
        this(lane,player,hitWindow,Attempt.LIMIT_MS);
    }

    Guide(Lane lane, Player player, int hitWindow, int continueMs) {

        this.lane=lane;
        this.player=player;
        this.hitWindow=Math.max(0,hitWindow);
        this.continueMs=continueMs;
        List<Point> points=new ArrayList<>();
        Chart chart=lane.song.chart();
        for(var w:chart.routeGuide()) {
            int[] p=w.pos();
            String kind=w.kind()==null?"":w.kind().toLowerCase(Locale.ROOT);
            boolean stop=w.stop() || List.of("stop","rest","hold","wait").contains(kind);
            points.add(new Point(w.ms(),p[0],p[1],p[2],w.jump(),w.velocity(),stop));
        }
        if(points.isEmpty()) {
            var notes=chart.notes().stream().filter(n->!n.independent()).toList();
            for(int i=0;i<notes.size();i++) {
                var n=notes.get(i);
                int[] p=n.pos();
                if(n.landing()!=null && n.landing()<n.ms())
                    points.add(new Point(n.landing(),p[0],p[1],p[2],false,0,false));
                boolean jump=i+1<notes.size() && notes.get(i+1).condition()==null;
                points.add(new Point(n.ms(),p[0],p[1],p[2],jump,0,false));
            }
        }
        path=List.copyOf(points);
        beatMs=beatMillis(lane.song.chart().bpm());
        indexGuide();
    }

    /** beat=60000/bpm. A missing or invalid BPM disables beat-based countdowns. */
    static double beatMillis(double bpm) {
        return Double.isFinite(bpm)&&bpm>0?60000.0/bpm:0;
    }

    private void indexGuide() {
        var notes=lane.song.chart().notes();
        var arrivals=new HashMap<Integer,Integer>();
        for(int i=1;i<notes.size();i++) if(notes.get(i).landing()!=null) arrivals.put(notes.get(i).landing(),i);
        for(int i=0;i+1<path.size();i++) {
            Point from=path.get(i),to=path.get(i+1);
            if(!from.jump()) continue;
            Integer target=arrivals.get(to.ms());
            int early=hitWindow,late=hitWindow;
            if(target!=null) {
                Chart.Note n=notes.get(target);
                byNote.put(target,jumps.size());
                early=n.earlyWindow(hitWindow);
                late=n.lateWindow(hitWindow,continueMs);
            }
            jumps.add(new Jump(i,i+1,from.ms(),to.ms(),early,late));
        }
        // Only an explicit stop flag (or an explicit stop/rest kind) creates a
        // rest. Repeated coordinates alone can be ordinary arc simulation ticks.
        for(int start=0;start<path.size();) {
            int end=start;
            while(end+1<path.size() && samePos(path.get(start),path.get(end+1))) end++;
            boolean marked=false;
            for(int i=start;i<=end;i++) if(path.get(i).stop()) { marked=true; break; }
            if(marked) {
                int endMs=path.get(end).ms();
                // A single marker with no matching sample holds until the next
                // route event; a plateau uses its own departure waypoint.
                if(end==start && start+1<path.size()) endMs=path.get(start+1).ms();
                if(endMs>path.get(start).ms()) rests.add(new Rest(start,end,path.get(start).ms(),endMs));
            }
            start=end+1;
        }
    }

    private static boolean samePos(Point a,Point b) {
        return Math.abs(a.x()-b.x())<1e-6
                && Math.abs(a.y()-b.y())<1e-6 && Math.abs(a.z()-b.z())<1e-6;
    }

    void rewind() {
        index=0;
        hitWaves.clear();
        firstRunningDraw=true;
        suppressedDeparture=Integer.MIN_VALUE;
        suppressedRest=Integer.MIN_VALUE;
        resolvedThroughMs=Long.MIN_VALUE;
    }

    void rewind(int ms) {
        rewind();
        resolvedThroughMs=ms;
        for(Rest rest:rests) {
            if(ms>=rest.startMs && ms<rest.endMs) {
                suppressedRest=rest.startMs;
                break;
            }
        }
    }

    private Location at(int[] p) { return lane.surface(p[0],p[1],p[2]); }

    private Location location(Point p) {
        return lane.surface(p.x(),p.y(),p.z());
    }

    // Vanilla upward speed starts at 0.42 blocks/tick, then gravity and drag.
    // Clamp the last fraction of a tick to the receiving block's top face.
    static double height(double ticks, double landing, double velocity) {
        double y=0, v=velocity==0?.42:velocity;
        for(int i=0;i<ticks && i<40;i++) {
            y+=v*Math.min(1,ticks-i);
            v=(v-.08)*.98;
        }
        return v<0 ? Math.max(y,landing) : y;
    }

    Location sample(int ms) {
        if(path.isEmpty()) return player.getLocation().clone();
        int i=index;
        if(i>=path.size() || ms<path.get(i).ms()) i=0;
        while(i+1<path.size() && path.get(i+1).ms()<=ms) i++;
        Point a=path.get(i);
        if(i+1==path.size() || ms<=a.ms()) return location(a);
        Point b=path.get(i+1);
        double f=(double)(ms-a.ms())/(b.ms()-a.ms());
        double dy=b.y()-a.y();
        return location(a).add(f*(b.x()-a.x()),a.jump()?height((ms-a.ms())/50.0,dy,a.velocity()):f*dy,
                f*(b.z()-a.z()));
    }

    void draw(int ms,boolean running,long now) {
        draw(ms,running,now,-1);
    }

    void draw(int ms,boolean running,long now,int next) {
        animate(now);
        if(path.isEmpty()) return;
        if(index>=path.size() || ms<path.get(index).ms()) index=0;
        while(index+1<path.size() && path.get(index+1).ms()<=ms) index++;
        if(running && firstRunningDraw) {
            firstRunningDraw=false;
            // A checkpoint retry can start exactly on a rest's departure beat.
            // Suppress that stale burst; the player is already taking off.
            for(Rest rest:rests) {
                if(suppressedDeparture==Integer.MIN_VALUE && ms>=rest.endMs && ms-rest.endMs<GO_WINDOW) {
                    suppressedDeparture=rest.endMs;
                }
                if(ms>rest.startMs && ms<rest.endMs) suppressedRest=rest.startMs;
            }
        }

        if(lane.rings.containsKey(next)) {
            drawGlide(next,ms);
            if(running) drawRest(ms);
            return;
        }
        if(next<lane.song.chart().notes().size() && lane.rings.containsKey(next-1)) {
            drawLanding(lane.song.chart().notes().get(next),ms);
            return;
        }
        Integer paired=byNote.get(next);
        boolean follow=paired!=null;
        if(index+1==path.size() && !follow) return;

        // Exactly one landing ring. Gold marks the actual hit window, never just the preview.
        int current=follow?paired:currentJump(ms);
        if(current>=0) {
            Jump jump=jumps.get(current);
            Point to=path.get(jump.toIndex);
            Location target=location(to).add(0,.14,0);
            if(follow || jump.fromMs<=ms+RING_LEAD_MS) {
                double radius=!running?.8:ms<jump.fromMs?PREVIEW_RADIUS:landingRadius(jump,ms);
                int dots=running && ms<jump.fromMs?ringProgressDots(current,ms):RING_DOTS;
                int color=ringColor(current,ms,running);
                for(int j=0;j<dots;j++) {
                    double angle=j*Math.PI*2/RING_DOTS+now*.002;
                    dot(target.clone().add(radius*Math.cos(angle),0,radius*Math.sin(angle)),color);
                }
            }
        }

        if(follow && lane.rings.containsKey(next+1)) drawGlide(next+1,ms);
        else if(follow && current+1<jumps.size()) drawSecond(jumps.get(current+1));
        if(running) drawRest(ms);
    }

    private void drawRest(int ms) {
        Rest rest=restAt(ms);
        if(rest!=null) {
            int number=rest.startMs==suppressedRest?0:countdownNumber(rest,ms);
            if(number>0) drawNumber(number,rest);
            else drawStop(rest);
        }
        Rest left=departureAt(ms);
        if(left!=null && left.endMs!=suppressedDeparture) {
            double progress=(ms-left.endMs)/(double)GO_WINDOW;
            drawGo(left,progress);
        }
    }

    private void drawGlide(int next,int ms) {
        var notes=lane.song.chart().notes();
        for(int i=next;i<next+3;i++) {
            GlideRing ring=lane.rings.get(i);
            if(ring==null) {
                drawLanding(notes.get(i),ms);
                break;
            }
            Chart.Note n=notes.get(i);
            int color=i==next ? CYAN : SECOND;
            if(!n.blocksRoute()) color=MINT;
            if(inWindow(n,ms)) color=GOLD;
            int dots=i==next ? RING_DOTS : RING_DOTS/2;
            for(int k=0;k<dots;k++) dot(ring.point(k*2*Math.PI/dots),color);
        }
    }

    private boolean inWindow(Chart.Note note,int ms) {
        long delta=(long)ms-note.landing();
        return delta>=-note.earlyWindow(hitWindow) && delta<=note.lateWindow(hitWindow,continueMs);
    }

    private void drawLanding(Chart.Note pad,int ms) {
        Location center=at(pad.pos()).add(0,.12,0);
        int color=inWindow(pad,ms) ? GOLD : CYAN;
        for(int k=0;k<RING_DOTS;k++) {
            double angle=k*2*Math.PI/RING_DOTS;
            dot(center.clone().add(pad.radius()*Math.cos(angle),0,pad.radius()*Math.sin(angle)),color);
        }
    }

    private int ringProgressDots(int current,int ms) {
        Jump jump=jumps.get(current);
        int start=jump.fromMs-RING_LEAD_MS;
        double progress=Math.clamp((ms-(double)start)/(jump.fromMs-start),0,1);
        return (int)Math.floor(progress*RING_DOTS+1e-9);
    }

    private int ringColor(int current,int ms,boolean running) {
        if(!running) return CYAN;
        Jump jump=jumps.get(current);
        if(ms<jump.fromMs) {
            // Never flash white on a fast chain. Only a deliberate stop gets a fade.
            int remaining=jump.fromMs-ms;
            if(remaining>=200 || current==0 || jump.fromMs-jumps.get(current-1).toMs<500) return WAIT;
            int grey=152+80*(200-remaining)/200;
            return grey*0x010101;
        }
        if(ms==jump.fromMs) return CYAN;
        return ms>=(long)jump.toMs-jump.early && ms<=(long)jump.toMs+jump.late?GOLD:CYAN;
    }

    private void drawSecond(Jump jump) {
        View view=view();
        Location target=location(path.get(jump.toIndex)).add(0,.62,0);
        for(int sign:new int[]{-1,1}) {
            dot(target.clone().add(view.right.clone().multiply(.29*sign)),SECOND);
            dot(target.clone().add(view.up.clone().multiply(.29*sign)),SECOND);
        }
    }

    private int currentJump(int ms) {
        int active=-1;
        for(int i=0;i<jumps.size();i++) {
            Jump jump=jumps.get(i);
            if(jump.toMs<=resolvedThroughMs) continue;
            if((long)jump.toMs+jump.late<ms) continue;
            if(jump.fromMs>=ms) {
                if(jump.fromMs-ms<=RING_LEAD_MS) return i;
                break;
            }
            active=i;
        }
        return active;
    }

    private double landingRadius(Jump jump,int ms) {
        long target=jump.toMs, opens=target-jump.early;
        if(ms<opens) {
            long span=opens-jump.fromMs;
            double f=span>0?Math.clamp((opens-ms)/(double)span,0.0,1.0):1;
            return READY_RADIUS+(PREVIEW_RADIUS-READY_RADIUS)*f;
        }
        if(ms<=target) {
            double f=jump.early==0?0:Math.clamp((target-ms)/(double)jump.early,0.0,1.0);
            return CORE_RADIUS+(READY_RADIUS-CORE_RADIUS)*f;
        }
        double f=jump.late==0?1:Math.clamp((ms-target)/(double)jump.late,0.0,1.0);
        return CORE_RADIUS+(RELEASE_RADIUS-CORE_RADIUS)*f;
    }

    private Rest restAt(int ms) {
        for(Rest rest:rests) if(ms>=rest.startMs && ms<rest.endMs) return rest;
        return null;
    }
    private Rest departureAt(int ms) {
        for(Rest rest:rests) if(ms>=rest.endMs && ms<rest.endMs+GO_WINDOW) return rest;
        return null;
    }
    private int countdownNumber(Rest rest,int ms) {
        if(beatMs<=0 || ms<rest.startMs || ms>=rest.endMs) return 0;
        double remaining=rest.endMs-(double)ms, eps=1e-6;
        if(rest.endMs-rest.startMs+eps>=beatMs*3) {
            if(remaining>beatMs*2+eps && remaining<=beatMs*3+eps) return 3;
            if(remaining>beatMs+eps && remaining<=beatMs*2+eps) return 2;
            if(remaining>eps && remaining<=beatMs+eps) return 1;
            return 0;
        }
        return remaining>eps && remaining<=beatMs+eps?1:0;
    }
    /** Fixed world-space countdown billboard above the marked rest point. */
    private void drawNumber(int number,Rest rest) {
        CountdownFrame frame=countdownFrame(rest);
        byte[] rows=NUMBERS[number];
        for(int row=0;row<rows.length;row++) for(int column=0;column<3;column++) {
            if((rows[row]&(1<<(2-column)))==0) continue;
            Location point=frame.center.clone().add(frame.right.clone().multiply((column-1)*COUNT_SPACING))
                    .add(frame.up.clone().multiply((2-row)*COUNT_SPACING));
            dust(point,DIGIT,COUNT_SIZE,1);
        }
    }
    private void drawStop(Rest rest) {
        CountdownFrame frame=countdownFrame(rest);
        for(int i=0;i<10;i++) {
            double angle=i*Math.PI/5;
            dust(frame.center.clone().add(frame.right.clone().multiply(Math.cos(angle)*.24))
                    .add(frame.up.clone().multiply(Math.sin(angle)*.24)),STOP,1.1f,1);
        }
    }
    private void drawGo(Rest rest,double progress) {
        CountdownFrame frame=countdownFrame(rest);
        double radius=.10+.82*Math.clamp(progress,0,1);
        float size=(float)(1.15-.26*Math.clamp(progress,0,1));
        for(int i=0;i<14;i++) {
            double angle=i*Math.PI/7;
            dust(frame.center.clone().add(frame.right.clone().multiply(Math.cos(angle)*radius))
                    .add(frame.up.clone().multiply(Math.sin(angle)*radius)),MINT,size,1);
        }
    }

    private record CountdownFrame(Location center,Vector right,Vector up) {}

    private CountdownFrame countdownFrame(Rest rest) {
        Point anchor=path.get(rest.startIndex());
        Location center=location(anchor).add(0,COUNT_HEIGHT,0);
        Vector forward=new Vector(0,0,0);
        for(int i=rest.startIndex()+1;i<path.size();i++) {
            Point next=path.get(i);
            if(!samePos(anchor,next)) {
                forward=new Vector(next.x()-anchor.x(),0,next.z()-anchor.z());
                break;
            }
        }
        if(forward.lengthSquared()<1e-5) {
            for(int i=rest.startIndex()-1;i>=0;i--) {
                Point previous=path.get(i);
                if(!samePos(anchor,previous)) {
                    forward=new Vector(anchor.x()-previous.x(),0,anchor.z()-previous.z());
                    break;
                }
            }
        }
        // A degenerate vertical-only route still needs a deterministic billboard
        // orientation. Keep it world-fixed instead of consulting the player's view.
        if(forward.lengthSquared()<1e-5) forward=new Vector(1,0,0);
        forward.normalize();
        Vector right=new Vector(-forward.getZ(),0,forward.getX()).normalize();
        return new CountdownFrame(center,right,new Vector(0,1,0));
    }
    private View view() {
        Location eye=lane.demoEye==null?player.getEyeLocation().clone():lane.demoEye.clone(); Vector forward=eye.getDirection();
        if(forward==null || !Double.isFinite(forward.getX()) || forward.lengthSquared()<1e-5) forward=new Vector(0,0,1);
        forward.normalize(); Vector right=forward.clone().crossProduct(new Vector(0,1,0));
        if(right.lengthSquared()<1e-5) right=new Vector(1,0,0);
        right.normalize(); return new View(eye,forward,right,right.clone().crossProduct(forward).normalize());
    }
    private void dust(Location l,int rgb,float size,int count) {
        lane.particle(player,Particle.DUST,l.getX(),l.getY(),l.getZ(),count,0,0,0,0,new Particle.DustOptions(Color.fromRGB(rgb),size));
    }

    void interactions(Attempt attempt,int ms) {
        var notes=lane.song.chart().notes();
        Location eye=lane.demoEye==null ? player.getEyeLocation() : lane.demoEye;
        for(int i=attempt.nextInteraction(0);i>=0;i=attempt.nextInteraction(i+1)) {
            Chart.Note n=notes.get(i);
            long delta=(long)ms-n.landing();
            if(delta < -RING_LEAD_MS) break;
            if(!attempt.available(i)) continue;
            Location center=at(n.condition().pos());
            if(center.distanceSquared(eye)>64) continue;
            int color=delta>Attempt.LIMIT_MS ? WAIT : Math.abs(delta)<=hitWindow ? GOLD : CYAN;
            for(int k=0;k<8;k++) {
                double angle=k*Math.PI/4;
                dot(center.clone().add(.58*Math.cos(angle),.06,.58*Math.sin(angle)),color);
            }
        }
    }

    private void dot(Location l,int rgb) {
        // A short lifetime keeps previous ring radii and old route dots from obscuring new cues.
        lane.particle(player,Particle.TRAIL,l.getX(),l.getY(),l.getZ(),1,0,0,0,0,
                new Particle.Trail(l.clone(),Color.fromRGB(rgb),3));
    }

    // Follow the closing ring with wider rings that rise into forward view.
    void hit(Chart.Note n) {
        hit(n,BY_DRAW);
    }

    void hit(Chart.Note n,long now) {
        if(n.ring()) {
            resolve(n);
            burst(at(n.pos()),MINT,12);
            return;
        }
        if(n.independent()) {
            burst(at(n.condition().pos()),MINT,8);
            return;
        }
        Location target=at(n.pos());
        if(n.landing()!=null) {
            resolvedThroughMs=Math.max(resolvedThroughMs,n.landing());
            HitWave wave=new HitWave(target,Math.max(1.35,n.radius()*1.45),now);
            paint(wave,0);
            hitWaves.add(wave);

            return;
        }
        for(int i=0;i+1<path.size();i++) {
            if(path.get(i).ms()>n.ms()) break;
            if(path.get(i).ms()==n.ms() && path.get(i).jump()) {
                target=location(path.get(i+1));
                break;
            }
        }
        burst(target,MINT,14);

    }

    void animate(long now) {
        for(int i=hitWaves.size()-1;i>=0;i--) {
            HitWave wave=hitWaves.get(i);
            int target=wave.bornAt==BY_DRAW
                    ? wave.painted+1
                    : (int)Math.max(0,(now-wave.bornAt)/WAVE_INTERVAL);
            target=Math.min(target,WAVE_TICKS-1);
            while(wave.painted<target) paint(wave,++wave.painted);
            if(wave.painted==WAVE_TICKS-1) hitWaves.remove(i);
        }
    }

    private void paint(HitWave wave,int stage) {
        double progress=stage/(double)(WAVE_TICKS-1);
        double radius=WAVE_START+(wave.reach-WAVE_START)*progress;
        double y=wave.center.getY()+.18+progress*.38;
        float size=(float)(.72-progress*.28);
        int count=WAVE_COUNTS[stage];
        double phase=stage*Math.PI/WAVE_COUNTS[1];
        for(int i=0;i<count;i++) {
            double angle=phase+i*Math.PI*2/count;
            lane.particle(player,Particle.DUST,
                    wave.center.getX()+radius*Math.cos(angle),y,
                    wave.center.getZ()+radius*Math.sin(angle),
                    1,0,0,0,0,new Particle.DustOptions(Color.fromRGB(MINT),size));
        }
    }

    void resolve(Chart.Note n) {
        if(!n.independent() && n.landing()!=null) resolvedThroughMs=Math.max(resolvedThroughMs,n.landing());
    }

    void touch(Chart.Note n) { burst(at(n.independent()?n.condition().pos():n.pos()),n.checkpoint()?GOLD:CYAN,8); }

    private void burst(Location target,int rgb,int count) {
        lane.particle(player,Particle.DUST,target.getX(),target.getY()+.35,target.getZ(),count,.36,.20,.36,0,
                new Particle.DustOptions(Color.fromRGB(rgb),1.18f));
    }
}
