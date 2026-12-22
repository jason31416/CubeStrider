package dev.cubestrider;

import java.util.List;
import static dev.cubestrider.Chart.Note;

/** The committed prefix ends at the last checkpoint. Only its suffix can be replayed. */
final class Attempt {
    enum Result { PERFECT, EARLY, LATE, MISS, IGNORED }
    static final int PERFECT_MS=500, LIMIT_MS=1000;
    private final List<Note> notes;
    private final boolean landings;
    private final int total;
    private long origin;
    private boolean running;
    private int checkpoint, next, anchor, deaths, retries;
    private Tally committed=Tally.EMPTY, current=Tally.EMPTY;

    private record Tally(int perfect,int early,int late,int miss,int combo,int max,long units) {
        static final Tally EMPTY=new Tally(0,0,0,0,0,0,0);
        Tally add(Result result,long delta) {
            int chain=result==Result.MISS?0:combo+1;
            // 8000 units per target. The outer 400 ms of PERFECT cost up to 5%.
            long value=switch(result) {
                case PERFECT -> 8000-Math.max(0,Math.abs(delta)-100);
                case EARLY,LATE -> 4000;
                case MISS -> 0;
                default -> throw new IllegalArgumentException("Unresolved target");
            };
            return new Tally(perfect+(result==Result.PERFECT?1:0),early+(result==Result.EARLY?1:0),
                    late+(result==Result.LATE?1:0),miss+(result==Result.MISS?1:0),chain,Math.max(max,chain),units+value);
        }
    }
    record Score(int points,int perfect,int early,int late,int miss,int maxCombo,int deaths,int retries) {
        String grade() {
            return points>=990000?"ss":points>=960000?"s-plus":points>=930000?"s":points>=900000?"a":
                   points>=800000?"b":points>=700000?"c":"d";
        }
        String badge() {
            if(miss!=0 || retries!=0 || deaths!=0) return "clear";
            return early+late==0?"ap":"fc";
        }
    }
    Attempt(List<Note> notes) {
        this.notes=notes;
        landings=notes.getLast().landing()!=null;
        total=(int)notes.stream().filter(n->!n.optional()).count()-1;
    }
    boolean running() { return running; }
    int next() { return next; }
    Note start() { return notes.get(checkpoint); }
    int combo() { return current.combo; }
    Score score() {
        int points=(int)Math.round(current.units*125.0/total);
        return new Score(points,current.perfect,current.early,current.late,current.miss,current.max,deaths,retries);
    }
    int elapsed(long now) { return running ? (int)(now-origin) : start().ms(); }

    double fallLimit() {
        int lowest=notes.get(anchor).pos()[1];
        int count=0;
        for(int i=anchor+1;i<notes.size() && count<2;i++) {
            Note n=notes.get(i);
            if(n.optional()) continue;
            lowest=Math.min(lowest,n.pos()[1]);
            count++;
        }
        return lowest-2.0;
    }

    void reset(boolean restart) { reset(restart,false); }
    void reset(boolean restart,boolean fell) {
        if(restart) {
            checkpoint=deaths=retries=0;
            current=committed=Tally.EMPTY;
        } else {
            if(fell) deaths++; else retries++;
            current=new Tally(committed.perfect,committed.early,committed.late,committed.miss,0,committed.max,committed.units);
        }
        next=anchor=checkpoint;
        running=false;
    }
    boolean startOnMovement(long now) {
        if(!landings || running) return false;
        origin=now-start().ms();
        running=true;
        next=checkpoint+1;
        return true;
    }
    boolean reach(int i) {
        if(!running || i<=checkpoint || !notes.get(i).checkpoint()) return false;
        if(!landings) skipTo(i);
        checkpoint=anchor=i;
        committed=current;
        return true;
    }
    void skipTo(int index) {
        while(next<index) if(!notes.get(next++).optional()) current=current.add(Result.MISS,0);
    }
    Result jump(int i,long now) {
        if(i<next || i>=notes.size()-1) return Result.IGNORED;
        if(!running) {
            if(i!=checkpoint) return Result.IGNORED;
            if(startOnMovement(now)) return Result.IGNORED;
            origin=now-start().ms();
            running=true;
        }
        if(landings) return Result.IGNORED;
        return judge(i,(long)elapsed(now)-notes.get(i).ms());
    }
    Result land(int i,long now) {
        if(!landings || !running || i<next || i>=notes.size()) return Result.IGNORED;
        return judge(i,(long)elapsed(now)-notes.get(i).landing());
    }
    private Result judge(int i,long delta) {
        skipTo(i);
        next=i+1;
        Result result=Math.abs(delta)>LIMIT_MS?Result.MISS:delta < -PERFECT_MS?Result.EARLY:
                      delta>PERFECT_MS?Result.LATE:Result.PERFECT;
        Note note=notes.get(i);
        if(!note.optional()) {
            current=current.add(result,delta);
            anchor=i;
            if(landings && note.checkpoint()) reach(i);
        }
        return result;
    }
}
