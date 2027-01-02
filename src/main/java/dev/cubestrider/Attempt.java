package dev.cubestrider;

import java.util.BitSet;
import java.util.List;
import static dev.cubestrider.Chart.Note;

/** The committed prefix ends at the last checkpoint. Only its suffix can be replayed. */
final class Attempt {
    enum Result { PERFECT, EARLY, LATE, MISS, IGNORED }
    static final int FULL_CREDIT_MS=100, PERFECT_MS=500, LIMIT_MS=1000;
    private final List<Note> notes;
    private final boolean landings;
    private final int total;
    private final BitSet independent=new BitSet();
    private final BitSet activated=new BitSet();
    private final BitSet judged=new BitSet();
    private final BitSet hits=new BitSet();
    private int segmentEnd, nextDeadline;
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
                case PERFECT -> 8000-Math.max(0,Math.abs(delta)-FULL_CREDIT_MS);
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
        for(int i=1;i<notes.size();i++) if(notes.get(i).independent()) independent.set(i);
        openSegment();
        landings=notes.getLast().landing()!=null;
        total=(int)notes.stream().filter(n->!n.optional()).count()-1;
    }
    // Only the current checkpoint interval accepts out-of-order input.
    private void openSegment() {
        segmentEnd=notes.size()-1;
        if(independent.isEmpty()) {
            nextDeadline=-1;
            return;
        }
        for(int i=checkpoint+1;i<segmentEnd;i++) {
            if(notes.get(i).checkpoint()) {
                segmentEnd=i;
                break;
            }
        }
        nextDeadline=nextInteraction(checkpoint+1);
    }
    int segmentEnd() { return segmentEnd; }
    int nextInteraction(int from) {
        int i=independent.nextSetBit(Math.max(from,checkpoint+1));
        return i>=0 && i<segmentEnd ? i : -1;
    }
    boolean available(int i) {
        return running && next<=segmentEnd && i>checkpoint && i<segmentEnd && independent.get(i) && !activated.get(i);
    }
    boolean activated(int i) { return activated.get(i); }
    boolean shouldRestore(Chart.Event event) {
        Integer i=event.trigger();
        if(i==null || (!independent.get(i) && !notes.get(i).ring())) return true;
        if(notes.get(i).optional()) return false;
        return switch(event.signal()) {
            case "contact" -> activated.get(i);
            case "hit" -> hits.get(i);
            default -> false;
        };
    }

    private void advanceRoute() {
        while(independent.get(next) && (!notes.get(next).blocksRoute() || activated.get(next))) next++;
    }

    // An expired score still leaves the physical action available.
    int expire(int ms) {
        int misses=0;
        while(nextDeadline>=0 && (long)ms-notes.get(nextDeadline).landing()>LIMIT_MS) {
            if(missInteraction(nextDeadline)) misses++;
            nextDeadline=nextInteraction(nextDeadline+1);
        }
        return misses;
    }
    private boolean missInteraction(int i) {
        if(judged.get(i)) return false;
        judged.set(i);
        if(notes.get(i).optional()) return false;
        current=current.add(Result.MISS,0);
        return true;
    }
    Result activate(int i,long now) {
        if(!available(i)) return Result.IGNORED;
        activated.set(i);
        advanceRoute();
        if(judged.get(i)) return Result.IGNORED;
        judged.set(i);
        long delta=(long)elapsed(now)-notes.get(i).landing();
        Result result=rating(delta);
        if(result!=Result.MISS) hits.set(i);
        if(!notes.get(i).optional()) current=current.add(result,delta);
        return result;
    }

    boolean running() { return running; }
    int next() { return next; }
    Note start() { return notes.get(checkpoint); }
    int combo() { return current.combo; }
    Score score() {
        int points=(int)Math.round(current.units*125.0/total);
        return new Score(points,current.perfect,current.early,current.late,current.miss,current.max,deaths,retries);
    }
    int maxPoints() {
        int resolved=current.perfect+current.early+current.late+current.miss;
        return (int)Math.round(resolved*1_000_000.0/total);
    }
    int elapsed(long now) { return running ? (int)(now-origin) : start().ms(); }

    double fallLimit() {
        double lowest=notes.get(anchor).bottom();
        int count=0;
        for(int i=anchor+1;i<notes.size() && count<2;i++) {
            Note n=notes.get(i);
            if(n.optional() || n.independent()) continue;
            lowest=Math.min(lowest,n.bottom());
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
            if(fell) {
                if(checkpoint>0) deaths++;
            } else retries++;
            current=new Tally(committed.perfect,committed.early,committed.late,committed.miss,0,committed.max,committed.units);
        }
        activated.clear(checkpoint+1,notes.size());
        judged.clear(checkpoint+1,notes.size());
        hits.clear(checkpoint+1,notes.size());
        openSegment();
        next=anchor=checkpoint;
        running=false;
    }
    void demoSeek(int index) {
        reset(true);
        for(int i=1;i<=index;i++) if(!notes.get(i).optional()) current=current.add(Result.PERFECT,0);
        checkpoint=anchor=next=index;
        openSegment();
        committed=current;
    }
    void demoStart(long now) {
        origin=now-start().ms();
        running=true;
        next=checkpoint+1;
        advanceRoute();
    }
    void demoTakeoff(int index) {
        if(landings || next!=index) return;
        if(notes.get(index).checkpoint()) reach(index);
        judge(index,0);
    }
    boolean startOnMovement(long now) {
        if(!landings || running) return false;
        origin=now-start().ms();
        running=true;
        next=checkpoint+1;
        advanceRoute();
        return true;
    }
    boolean reach(int i) {
        if(!running || i<=checkpoint || !notes.get(i).checkpoint()) return false;
        if(!landings) skipTo(i);
        checkpoint=anchor=i;
        openSegment();
        committed=current;
        return true;
    }
    void skipTo(int index) {
        while(next<index) {
            Note n=notes.get(next++);
            if(!n.optional() && !n.independent()) current=current.add(Result.MISS,0);
        }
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
        if(!landings || !running || i<next || i>segmentEnd || independent.get(i)) return Result.IGNORED;
        for(int k=nextInteraction(next);k>=0 && k<i;k=nextInteraction(k+1))
            if(notes.get(k).blocksRoute() && !activated.get(k)) return Result.IGNORED;
        return judge(i,(long)elapsed(now)-notes.get(i).landing());
    }
    private static Result rating(long delta) {
        return Math.abs(delta)>LIMIT_MS?Result.MISS:delta < -PERFECT_MS?Result.EARLY:
                delta>PERFECT_MS?Result.LATE:Result.PERFECT;
    }
    private Result judge(int i,long delta) {
        skipTo(i);
        if(i==segmentEnd) {
            for(int k=nextInteraction(0);k>=0;k=nextInteraction(k+1)) missInteraction(k);
        }
        next=i+1;
        advanceRoute();
        Result result=rating(delta);
        Note note=notes.get(i);
        if(note.ring()) {
            activated.set(i);
            if(result!=Result.MISS) hits.set(i);
        }
        if(!note.optional()) {
            current=current.add(result,delta);
            anchor=i;
            if(landings && note.checkpoint()) reach(i);
        }
        return result;
    }
}
