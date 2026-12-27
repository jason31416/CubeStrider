package dev.cubestrider;

import java.util.Locale;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import dev.cubestrider.Chart.Song;
import static dev.cubestrider.Lang.*;

final class TimingMeter {
    private static final int HALF=15;
    private final BossBar progress=BossBar.bossBar(Component.empty(),0,BossBar.Color.BLUE,BossBar.Overlay.PROGRESS);
    private final Player player;
    private final Lang lang;
    private final int length;
    private final Component title;
    private final Component[] bars=new Component[HALF*2+1];
    private Component line,confirm;
    private long confirmUntil,savedUntil;
    private int lastSecond=-1,lastPoints=-1,lastMaximum=-1;
    private boolean visible;

    TimingMeter(Player p,Lang lang,Song song) {
        this.player=p;
        this.lang=lang;
        title=lang.title(song);
        length=length(song);
        var marker=lang.text("meter.marker");
        var tick=lang.text("meter.tick");
        var ticks=new Component[bars.length];
        for(int i=0;i<ticks.length;i++) ticks[i]=tick.color(colorAt(i));
        for(int pos=0;pos<bars.length;pos++) {
            var bar=Component.text();
            for(int i=0;i<ticks.length;i++) bar.append(i==pos?marker:ticks[i]);
            bars[pos]=bar.build();
        }
    }

    // Keep the original green plateau and warm shoulders on both sides of zero.
    static TextColor colorAt(int index) {
        double d=Math.abs(index-HALF)/(double)HALF;
        var green=TextColor.color(0x55ee8b);
        var yellow=TextColor.color(0xffdf56);
        var orange=TextColor.color(0xff9038);
        var red=TextColor.color(0xff3e58);
        if(d<=.18) return green;
        if(d<=.50) return TextColor.lerp((float)((d-.18)/.32),green,yellow);
        if(d<=.78) return TextColor.lerp((float)((d-.50)/.28),yellow,orange);
        return TextColor.lerp((float)((d-.78)/.22),orange,red);
    }
    private boolean demo;
    void demo() { demo=true; }
    void reset(Attempt a) {
        line=lang.text(demo?"auto.ready":"run.ready");
        confirmUntil=savedUntil=0;
        lastSecond=-1;
        show(0,a.start().ms(),a.score().points(),a.maxPoints());
        if(!visible) { player.showBossBar(progress); visible=true; }
    }
    Component judgment() { return line; }
    void started() { line=Component.empty(); }
    void confirm(String action,long until) {
        confirm=lang.text("item.confirm-"+action);
        confirmUntil=until;
        player.sendActionBar(confirm);
    }
    void cancel() { confirmUntil=0; }
    void checkpoint(long now,int ms,int points,int maximum) {
        if(demo) return;
        savedUntil=now+1300;
        progress.name(lang.text("run.saved","time",time(ms),"points",number(points),"maximum",number(maximum)));
        progress.color(BossBar.Color.YELLOW);
        lastSecond=-1;
        cancel();
    }
    void judge(Attempt.Result result,int delta,int skipped) {
        String key=result.name().toLowerCase(Locale.ROOT);
        if(result==Attempt.Result.PERFECT)
            key=Math.abs(delta)<=Attempt.FULL_CREDIT_MS?"perfect-gold":"perfect-blue";
        var label=lang.text("meter."+key);
        if(skipped>0 && result!=Attempt.Result.MISS) label=lang.text("meter.skip","result",label);
        int pos=Math.clamp(HALF+Math.round(delta*(float)HALF/Attempt.LIMIT_MS),0,HALF*2);
        line=lang.text("meter.readout","bar",bars[pos],"result",label);
    }
    void show(long now,int ms,int points,int maximum) {
        player.sendActionBar(now<confirmUntil?confirm:line);
        ms=Math.clamp(ms,0,length);
        progress.progress(ms/(float)length);
        if(now>=savedUntil && (lastSecond!=ms/1000 || points!=lastPoints || maximum!=lastMaximum)) {
            progress.color(BossBar.Color.BLUE);
            progress.name(lang.text(demo?"auto.progress":"run.progress","song",title,"time",time(ms),"length",time(length),"points",number(points),"maximum",number(maximum)));
            lastSecond=ms/1000;
            lastPoints=points;
            lastMaximum=maximum;
        }
    }
    void hide() {
        if(visible) player.hideBossBar(progress);
        visible=false;
        player.sendActionBar(Component.empty());
    }
}
