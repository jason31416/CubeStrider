package dev.cubestrider;

import java.util.*;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.joml.Matrix4f;
import static dev.cubestrider.Chart.Decoration;

/** A cue with a negative lead can already exist (e.g. a closed door) before contact. */
final class StageLights {
    private final Lane lane;
    private final Map<Decoration,BlockDisplay> active=new LinkedHashMap<>();
    private int lastUpdate=-1;

    StageLights(Lane lane) { this.lane=lane; }

    void clear() {
        active.values().forEach(BlockDisplay::remove);
        active.clear();
        lastUpdate=-1;
    }

    int elapsed(Decoration d,int ms) { return lane.timeline.elapsed(d,ms); }

    private static float interpolate(float a,float b,float t) { return a+(b-a)*t; }

    private static Matrix4f keyframe(Decoration d,int ms) {
        var frames=d.keyframes();
        int i=1;
        while(i+1<frames.size() && ms>frames.get(i).t()) i++;
        var a=frames.get(i-1);
        var b=frames.get(i);
        float t=Math.clamp((ms-a.t())/(float)(b.t()-a.t()),0f,1f);
        t=switch(b.easing()==null?"linear":b.easing()) {
            case "smooth" -> t*t*(3-2*t);
            case "outCubic" -> 1-(1-t)*(1-t)*(1-t);
            case "inOutSine" -> (float)((1-Math.cos(t*Math.PI))/2);
            case "step" -> t<1?0:1;
            default -> t;
        };
        var m=new Matrix4f();
        for(int j=0;j<3;j++) {
            float v=interpolate(a.translate()[j],b.translate()[j],t);
            m.translate(j==0?v:0,j==1?v:0,j==2?v:0);
        }
        for(int j=0;j<3;j++) m.rotate((float)Math.toRadians(interpolate(a.rotation()[j],b.rotation()[j],t)),j==0?1:0,j==1?1:0,j==2?1:0);
        return m.scale(interpolate(a.scale()[0],b.scale()[0],t),interpolate(a.scale()[1],b.scale()[1],t),
                interpolate(a.scale()[2],b.scale()[2],t)).translate(-.5f,-.5f,-.5f);
    }

    static Matrix4f pose(Decoration d,int elapsed) {
        if(d.keyframes()!=null) return keyframe(d,elapsed);
        var matrix=new Matrix4f();
        float[] shift=d.shift();
        if(shift!=null) matrix.translate(shift[0],shift[1],shift[2]);
        float factor=1;
        if(d.slide()!=null) {
            float f=Math.clamp((elapsed-d.delay())/(float)(d.travel()>0?d.travel():d.duration()),0f,1f);
            f=f*f*(3-2*f);
            matrix.translate(d.slide()[0]*f,d.slide()[1]*f,d.slide()[2]*f);
        } else {
            double phase=Math.clamp(elapsed/(double)d.duration(),0,1);
            factor=(float)Math.max(.001,Math.sin(Math.PI*phase));
            matrix.translate(0,d.rise()*(factor-1),0);
        }
        float[] scale=d.scale();
        return matrix.rotateY((float)Math.toRadians(-d.yaw()))
                .rotateX((float)Math.toRadians(d.angle()*factor))
                .scale(scale[0]*factor,scale[1]*factor,scale[2]*factor).translate(-.5f,-.5f,-.5f);
    }

    boolean expired(Decoration d,int ms) {
        if(d.trigger()!=null && d.ms()<d.anchor(lane.song.chart().notes())) return ms>=d.ms()+d.duration();
        return elapsed(d,ms)>=d.duration();
    }

    void advance(int ms) {
        if(lastUpdate>=0 && ms-lastUpdate<95) return;
        lastUpdate=ms;
        active.entrySet().removeIf(entry->{
            var d=entry.getKey();var display=entry.getValue();
            if(expired(d,ms) || !display.isValid()) {
                display.remove();
                return true;
            }
            int age=elapsed(d,ms);
            if(age>=0) {
                display.setTransformationMatrix(pose(d,age+100));
                display.setInterpolationDelay(0);
            }
            return false;
        });
    }

    void spawn(Decoration d,int ms) {
        if(expired(d,ms) || active.size()>=48) return;
        int[] p=d.pos();
        var anchor=lane.surface(p[0],p[1],p[2]);
        BlockDisplay display=anchor.getWorld().spawn(anchor,BlockDisplay.class,e->{
            e.setPersistent(false);
            e.setBlock(lane.song.states().get(d.block()));
            e.setBrightness(new Display.Brightness(15,15));
            e.setTransformationMatrix(pose(d,elapsed(d,ms)));
            e.setInterpolationDuration(2);
        });
        active.put(d,display);
    }
}
