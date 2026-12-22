package dev.cubestrider;

import java.sql.SQLException;
import java.time.Duration;
import net.kyori.adventure.title.Title;
import java.util.Locale;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import static dev.cubestrider.Attempt.Score;
import static dev.cubestrider.Chart.Song;
import static dev.cubestrider.Lang.*;

record Results(Scores db,Logger logger) {
    private Component breakdown(Lang l,Score s) {
        return l.text("result.judgments","perfect",s.perfect(),"early",s.early(),"late",s.late(),"miss",s.miss());
    }
    private Component details(Lang l,Score s) {
        return l.text("result.details","combo",s.maxCombo(),"deaths",s.deaths(),"retries",s.retries());
    }
    void finish(Player p,Lang l,Song song,Score score) {
        var badge=l.badge(score);
        var grade=l.grade(score);
        String points=number(score.points());
        p.showTitle(Title.title(l.text("result.headline","badge",badge),
                l.text("result.subtitle","grade",grade,"points",points),
                Title.Times.times(Duration.ofMillis(150),Duration.ofMillis(1500),Duration.ofMillis(450))));
        Component best;
        try {
            Score previous=db.best(song.scoreKey(),p.getUniqueId());
            db.record(song.scoreKey(),p.getUniqueId(),p.getName(),score);
            best=previous==null?l.text("result.first"):score.points()>previous.points()?l.text("result.record"):
                    l.text("result.best","points",number(previous.points()));
        } catch(SQLException e) {
            logger.warning(e.toString());
            best=l.text("error.save");
        }
        p.sendMessage(Component.empty());
        p.sendMessage(l.text("result.title","song",l.title(song),"grade",grade,"badge",badge));
        p.sendMessage(l.text("result.points","points",points,"accuracy",String.format(Locale.ROOT,"%.2f",score.points()/10000.0),"best",best));
        p.sendMessage(breakdown(l,score));
        p.sendMessage(details(l,score));
        p.sendMessage(l.text("result.actions","again",l.button("again","play "+song.id()),
                "top",l.button("top","top "+song.id()),"select",l.button("select","")));
    }
    void top(CommandSender sender,Lang l,Song song) {
        try {
            var entries=db.top(song.scoreKey());
            if(sender instanceof Player p) p.sendMessage(Component.empty());
            sender.sendMessage(l.text("top.title","song",l.title(song)));
            if(entries.isEmpty()) sender.sendMessage(l.text("top.empty"));
            int i=0;
            for(var entry:entries) {
                Score s=entry.score();
                var row=l.text("top.row","place",++i,"player",entry.name(),"points",number(s.points()),"grade",l.grade(s),"badge",l.badge(s));
                sender.sendMessage(row.hoverEvent(HoverEvent.showText(breakdown(l,s).appendNewline().append(details(l,s)))));
            }
            if(sender instanceof Player p) {
                Score best=db.best(song.scoreKey(),p.getUniqueId());
                if(best!=null) p.sendMessage(l.text("menu.best","points",number(best.points()),"grade",l.grade(best)));
                p.sendMessage(l.text("top.actions","play",l.button("play","play "+song.id()),"select",l.button("select","")));
            }
        } catch(SQLException e) { sender.sendMessage(l.text("error.query")); logger.warning(e.toString()); }
    }
}
