package dev.cubestrider;

import java.util.*;
import dev.cubestrider.Chart.Note;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static dev.cubestrider.Attempt.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class AttemptTest {
    private static Chart.Note note(int ms,Integer landing,boolean cp) {
        return new Chart.Note(ms,new int[3],.8,cp?"a.ogg":null,0,landing);
    }
    private static Attempt route() {
        return new Attempt(List.of(note(0,null,true),note(1200,1200,false),note(2400,2400,true),
                note(3700,3600,false),note(4800,4800,false),note(6000,6000,false)));
    }
    private static Note interaction(int ms,String mode,boolean optional) {
        var condition=new Chart.Condition("interact",new int[3],null,null,mode);
        return new Note(ms,new int[3],2,null,0,ms,0,optional,condition,null,null);
    }

    @Test void freeActionsDoNotConsumeEarlierPadsOrScoreTwice() {
        var a=new Attempt(List.of(note(0,null,true),note(500,500,false),interaction(900,"free",false),
                interaction(1100,"free",true),note(1300,1300,false),note(1800,1800,false)));
        a.startOnMovement(0);
        assertEquals(EARLY,a.activate(2,300));
        assertEquals(1,a.next());
        assertEquals(PERFECT,a.land(1,500));
        assertEquals(4,a.next());
        assertEquals(IGNORED,a.activate(2,900));
        assertEquals(PERFECT,a.land(4,1300));
        assertEquals(PERFECT,a.activate(3,1350));
        assertEquals(3,a.combo());
        assertEquals(PERFECT,a.land(5,1800));
        assertEquals(new Attempt.Score(875000,3,1,0,0,4,0,0),a.score());
    }

    @Test void requiredGatesUntilContactEvenAfterTimeout() {
        var a=new Attempt(List.of(note(0,null,true),note(400,400,false),interaction(600,"required",false),
                note(1800,1800,false),note(2100,2100,false)));
        a.startOnMovement(0);
        assertEquals(PERFECT,a.land(1,400));
        assertEquals(0,a.expire(1600));
        assertEquals(1,a.expire(1601));
        assertEquals(0,a.combo());
        assertEquals(IGNORED,a.land(3,1700));
        assertEquals(IGNORED,a.activate(2,1750));
        assertTrue(a.activated(2));
        assertEquals(PERFECT,a.land(3,1800));
        assertEquals(0,a.expire(1810));
        assertEquals(1,a.score().miss());
        a.reset(false);
        a.startOnMovement(2000);
        assertEquals(PERFECT,a.activate(2,2350));
        assertEquals(PERFECT,a.land(1,2400));
        assertEquals(3,a.next());
        assertEquals(0,a.score().miss());
    }

    @Test void checkpointAndFinishSettleOnlyTheirOwnSegment() {
        var a=new Attempt(List.of(note(0,null,true),interaction(500,"free",false),note(700,700,true),
                interaction(900,"free",false),interaction(1000,"free",true),note(1200,1200,false)));
        a.startOnMovement(0);
        assertEquals(IGNORED,a.activate(3,400));
        assertEquals(PERFECT,a.land(2,700));
        assertEquals(1,a.score().miss());
        assertEquals(IGNORED,a.activate(1,750));
        assertEquals(PERFECT,a.activate(3,900));
        a.reset(false);
        a.startOnMovement(2000);
        assertEquals(1,a.score().perfect());
        assertTrue(a.available(3));
        assertEquals(PERFECT,a.land(5,2500));
        assertEquals(2,a.score().miss());
        assertEquals(1000000,a.maxPoints());
    }

    @Test void boundariesAndFirstContact() {
        for(int d:new int[]{-1001,-1000,-501,-500,-100,0,100,500,501,1000,1001}) {
            var a=route();
            assertTrue(a.startOnMovement(10000));
            assertFalse(a.startOnMovement(10500));
            var expected=Math.abs(d)>1000?MISS:Math.abs(d)<=500?PERFECT:d<0?EARLY:LATE;
            assertEquals(expected,a.land(1,11200+d));
            assertEquals(IGNORED,a.land(1,11200));
            assertEquals(expected==MISS?0:expected!=PERFECT?100000:Math.abs(d)<=100?200000:190000,a.score().points());
            assertEquals(2,a.next());
            assertEquals(PERFECT,a.land(2,12400));
            assertEquals(expected==MISS?1:2,a.combo());
        }
    }
    @Test void lateFallPerfectOnlyPassingSegmentCounts() {
        var a=route();
        a.jump(0,0);
        a.land(1,1200);
        a.land(2,2400);
        var saved=a.score();
        assertEquals(LATE,a.land(3,4250));
        assertEquals(PERFECT,a.land(5,6000));
        assertEquals(1,a.score().miss());
        a.reset(false,true);
        assertEquals(saved.points(),a.score().points());
        assertEquals(2,a.score().maxCombo());
        assertEquals(0,a.combo());
        assertEquals(2400,a.elapsed(50000));
        a.startOnMovement(50000);
        assertEquals(PERFECT,a.land(3,51200));
        assertEquals(PERFECT,a.land(4,52400));
        assertEquals(PERFECT,a.land(5,53600));
        assertEquals(new Attempt.Score(1000000,5,0,0,0,3,1,0),a.score());
        assertEquals("clear",a.score().badge());
        a.reset(false);
        assertEquals(1,a.score().retries());
        assertEquals(1,a.score().deaths());
        a.reset(true);
        assertEquals(new Attempt.Score(0,0,0,0,0,0,0,0),a.score());
    }
    @Test void fallAtOpeningCheckpointDoesNotCountAsDeath() {
        var a=route();
        a.reset(false,true);
        assertEquals(0,a.score().deaths());
        assertEquals(0,a.score().retries());
        a.startOnMovement(0);
        assertEquals(PERFECT,a.land(1,1200));
        a.reset(false,true);
        assertEquals(0,a.score().deaths());
        assertEquals(0,a.score().retries());
        assertEquals(0,a.score().points());
        a.startOnMovement(5000);
        assertEquals(PERFECT,a.land(1,6200));
        assertEquals(PERFECT,a.land(2,7400));
        a.reset(false,true);
        assertEquals(1,a.score().deaths());
    }
    @Test void maximumPointsFollowsResolvedRequiredTargets() {
        var a=route();
        assertEquals(0,a.maxPoints());
        a.startOnMovement(0);
        assertEquals(PERFECT,a.land(1,1200));
        assertEquals(200000,a.maxPoints());
        assertEquals(PERFECT,a.land(2,2400));
        assertEquals(LATE,a.land(3,4250));
        assertEquals(500000,a.score().points());
        assertEquals(600000,a.maxPoints());
        a.reset(false,true);
        assertEquals(400000,a.score().points());
        assertEquals(400000,a.maxPoints());
        a.startOnMovement(50000);
        assertEquals(PERFECT,a.land(3,51200));
        assertEquals(600000,a.maxPoints());
        assertEquals(PERFECT,a.land(5,53600));
        assertEquals(1,a.score().miss());
        assertEquals(800000,a.score().points());
        assertEquals(1000000,a.maxPoints());
    }
    @Test void badCheckpointContactCommitsAndCannotBeRescored() {
        var a=route();
        a.startOnMovement(0);
        assertEquals(MISS,a.land(2,5000));
        assertEquals(2,a.score().miss());
        assertEquals(2400,a.start().ms());
        a.reset(false);
        a.jump(2,8000);
        assertEquals(IGNORED,a.land(2,8000));
        assertEquals(2,a.score().miss());
    }
    @Test void optionalIsNeutralAndFallLimitTracksRequiredPads() {
        var a=new Attempt(List.of(note(0,null,true),new Chart.Note(900,new int[]{0,20,0},1,null,0,900),
                new Chart.Note(1200,new int[]{0,-20,0},1,null,0,1200,1500,true),
                new Chart.Note(1800,new int[]{0,23,0},1,null,0,1800)));
        assertEquals(-2,a.fallLimit());
        a.startOnMovement(0);
        a.land(1,900);
        assertEquals(18,a.fallLimit());
        var saved=a.score();
        a.land(2,1200);
        assertEquals(saved,a.score());
        assertEquals(18,a.fallLimit());
        a.land(3,1800);
        assertEquals(1000000,a.score().points());
        assertEquals("ap",a.score().badge());
        a.reset(true);
        a.startOnMovement(0);
        a.land(1,900);
        a.land(3,2500);
        assertEquals("fc",a.score().badge());
    }
    @Test void legacyTakeoffStillCommitsOnlyBeforeCheckpointDeparture() {
        var a=new Attempt(List.of(note(0,null,true),note(900,null,false),note(2100,null,true),note(3000,null,false)));
        assertFalse(a.startOnMovement(0));
        assertEquals(PERFECT,a.jump(0,5000));
        assertTrue(a.reach(2));
        assertEquals(EARLY,a.jump(2,6500));
        a.reset(false);
        assertEquals(1,a.score().perfect());
        assertEquals(1,a.score().miss());
        assertEquals(0,a.score().early());
        assertEquals(PERFECT,a.jump(2,20000));
    }
    @Test void personalBestPerSongWithHistory(@TempDir Path temp) throws Exception {
        UUID id=UUID.randomUUID();
        Path file=temp.resolve("scores.sqlite");
        var best=new Attempt.Score(990000,10,0,0,0,7,1,2);
        var lower=new Attempt.Score(950000,9,1,0,0,10,0,0);
        try(Scores db=new Scores(file)) {
            assertNull(db.best("fixture",id));
            db.record("fixture",id,"A",best);
            db.record("fixture",id,"A",lower);
            db.record("fixture",UUID.randomUUID(),"B",lower);
            db.record("other",id,"A",lower);
        }
        try(Scores db=new Scores(file)) {
            assertEquals(best,db.best("fixture",id));
            assertEquals(List.of(new Scores.Entry("A",best),new Scores.Entry("B",lower)),db.top("fixture"));
        }
    }
}
