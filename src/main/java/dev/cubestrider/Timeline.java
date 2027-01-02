package dev.cubestrider;

import java.util.*;
import java.util.function.BiConsumer;
import static dev.cubestrider.Chart.*;

/** One clock and one contact history for every scene cue on a lane. */
final class Timeline {
    private record Signal(int index,String kind) {}
    private record Entry(int order,Cue cue) {}
    private record Due(int time,Entry entry) {}
    private final List<Note> notes;
    private final List<Entry> scheduled=new ArrayList<>();
    private final Map<Signal,List<Entry>> waiting=new HashMap<>();
    private final Map<Signal,Integer> fired=new HashMap<>();
    private final PriorityQueue<Due> queue=new PriorityQueue<>(Comparator.comparingInt(Due::time).thenComparingInt(d->d.entry.order));
    private int cursor;

    Timeline(Chart chart) {
        notes=chart.notes();
        var cues=new ArrayList<Cue>(chart.events());
        cues.addAll(chart.displays());
        cues.sort(Comparator.comparingInt(Cue::ms));
        for(int i=0;i<cues.size();i++) {
            Cue c=cues.get(i);
            Entry entry=new Entry(i,c);
            if(c.trigger()==null || c.ms()<c.anchor(notes)) scheduled.add(entry);
            else waiting.computeIfAbsent(new Signal(c.trigger(),c.signal()),k->new ArrayList<>()).add(entry);
        }
    }

    void seek(int ms) {
        cursor=0;
        fired.clear();
        queue.clear();
        while(cursor<scheduled.size() && scheduled.get(cursor).cue.ms()<ms) {
            Entry entry=scheduled.get(cursor++);
            if(entry.cue instanceof Event e && e.path()!=null && (long)e.ms()+e.path().duration()>ms)
                queue.add(new Due(e.ms(),entry));
            if(entry.cue instanceof Decoration d && d.ms()+d.duration()>ms &&
                    (d.trigger()==null || notes.get(d.trigger()).ms()>ms)) queue.add(new Due(d.ms(),entry));
        }
    }

    void signal(int i,String kind,int ms) { signal(i,kind,ms,null); }
    void signal(int i,String kind,int ms,java.util.function.Consumer<Event> immediate) {
        var key=new Signal(i,kind);
        if(fired.putIfAbsent(key,ms)!=null) return;
        var list=waiting.get(key);
        if(list!=null) for(Entry e:list) {
            int delay=e.cue.ms()-e.cue.anchor(notes);
            // A takeoff impulse must be applied in the jump callback itself.
            if(delay==0 && immediate!=null && e.cue instanceof Event event && event.action()!=null) immediate.accept(event);
            else queue.add(new Due(ms+delay,e));
        }
    }

    int elapsed(Cue c,int now) {
        if(c.trigger()==null) return now-c.ms();
        Integer at=fired.get(new Signal(c.trigger(),c.signal()));
        return at==null?-1:now-at-Math.max(0,c.ms()-c.anchor(notes));
    }

    void advance(int ms,BiConsumer<Cue,Integer> consume) {
        while(cursor<scheduled.size() && scheduled.get(cursor).cue.ms()<=ms) {
            var e=scheduled.get(cursor++);
            queue.add(new Due(e.cue.ms(),e));
        }
        while(!queue.isEmpty() && queue.peek().time<=ms) {
            Due d=queue.remove();
            consume.accept(d.entry.cue,d.time);
        }
    }
}
