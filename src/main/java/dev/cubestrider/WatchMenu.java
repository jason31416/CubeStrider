package dev.cubestrider;

import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import static dev.cubestrider.Lang.*;
import static dev.cubestrider.SongMenu.item;

/** Keep a stable ordering while runs start and stop. Clicks bind to a specific run. */
final class WatchMenu implements InventoryHolder {
    private static final int PAGE=21;
    private final Inventory inventory;
    private final List<Run> order=new ArrayList<>();
    private final Map<Integer,Run> entries=new HashMap<>();
    private int page,pages;

    WatchMenu(Lang l) { inventory=Bukkit.createInventory(this,45,l.text("watch.title")); }
    @Override public Inventory getInventory() { return inventory; }
    static WatchMenu current(Player p) {
        var top=p.getOpenInventory().getTopInventory();
        return top!=null && top.getHolder() instanceof WatchMenu menu?menu:null;
    }
    Run at(int slot) { return entries.get(slot); }
    void navigate(int slot) {
        if(slot==36 && page>0) page--;
        if(slot==44 && page+1<pages) page++;
    }
    void refresh(Collection<Run> live,Lang l,long now) {
        order.retainAll(live);
        for(Run r:live) if(!order.contains(r)) order.add(r);
        pages=Math.max(1,(order.size()+PAGE-1)/PAGE);
        page=Math.min(page,pages-1);
        entries.clear();
        ItemStack[] items=new ItemStack[45];
        for(int i=0;i<9;i++) items[i]=items[36+i]=item(i==4?Material.CYAN_STAINED_GLASS_PANE:Material.GRAY_STAINED_GLASS_PANE,Component.empty());
        if(order.isEmpty()) items[22]=item(Material.BARRIER,l.text("watch.empty"));
        for(int j=0;j<PAGE && page*PAGE+j<order.size();j++) {
            Run r=order.get(page*PAGE+j);
            int slot=10+j/7*9+j%7;
            entries.put(slot,r);
            var song=r.lane.song;
            var score=r.score();
            var head=item(Material.PLAYER_HEAD,l.text(r.demo==null?"watch.name":"auto.name","player",r.player.getName()),
                    l.text("menu.song","song",l.title(song)),
                    l.text("menu.difficulty","level",song.chart().meta().difficulty()==null?l.text("menu.unknown"):song.chart().meta().difficulty()),
                    l.text(r.demo==null?"watch.stats":"auto.time","time",time(r.elapsed(now)),"length",time(length(song)),"points",number(score.points())),
                    l.text(r.demo==null?"watch.count":"auto.viewers","falls",score.deaths(),"count",r.lane.viewers.size()),
                    Component.empty(),l.text("watch.view"));
            SkullMeta meta=(SkullMeta)head.getItemMeta();
            meta.setPlayerProfile(r.player.getPlayerProfile());
            head.setItemMeta(meta);
            items[slot]=head;
        }
        if(page>0) items[36]=item(Material.ARROW,l.text("menu.previous"));
        if(page+1<pages) items[44]=item(Material.ARROW,l.text("menu.next"));
        items[40]=item(Material.PAPER,l.text("menu.page","page",page+1,"pages",pages));
        inventory.setContents(items);
    }
}
