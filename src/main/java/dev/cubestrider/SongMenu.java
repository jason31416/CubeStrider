package dev.cubestrider;

import java.sql.SQLException;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import static dev.cubestrider.Chart.Song;
import static dev.cubestrider.Lang.*;

final class SongMenu implements InventoryHolder {
    private static final int PAGE=21;
    private static final Material[] DISCS={Material.MUSIC_DISC_CAT,Material.MUSIC_DISC_OTHERSIDE,
            Material.MUSIC_DISC_CREATOR,Material.MUSIC_DISC_MALL,Material.MUSIC_DISC_FAR,Material.MUSIC_DISC_WAIT};
    private final Inventory inventory;
    private final Map<Integer,String> ids=new HashMap<>();
    private final int page,pages;

    SongMenu(List<Song> songs,int requested,UUID user,Scores scores,Lang lang) throws SQLException {
        pages=Math.max(1,(songs.size()+PAGE-1)/PAGE);
        page=Math.clamp(requested,0,pages-1);
        inventory=Bukkit.createInventory(this,45,lang.text("menu.title"));
        for(int i=0;i<9;i++) {
            var edge=item(i==4?Material.CYAN_STAINED_GLASS_PANE:Material.GRAY_STAINED_GLASS_PANE,Component.empty());
            inventory.setItem(i,edge);
            inventory.setItem(i+36,edge);
        }
        if(songs.isEmpty()) inventory.setItem(22,item(Material.BARRIER,lang.text("menu.empty")));
        int count=Math.min(PAGE,songs.size()-page*PAGE);
        for(int j=0;j<count;j++) {
            int index=page*PAGE+j;
            var song=songs.get(index);
            int slot=count<=4?22+(2*j-count+1):10+9*(j/7)+j%7;
            ids.put(slot,song.id());
            var meta=song.chart().meta();
            var best=scores.best(song.scoreKey(),user);
            var lore=new ArrayList<Component>();
            lore.add(lang.text("menu.info","artist",lang.artist(song),"time",time(length(song))));
            lore.add(Component.empty());
            if(meta.difficulty()!=null) lore.add(lang.text("menu.difficulty","level",meta.difficulty()));
            if(meta.mapper()!=null) lore.add(lang.text("menu.mapper","mapper",meta.mapper()));
            lore.add(best==null?lang.text("menu.unplayed"):lang.text("menu.best","points",number(best.points()),"grade",lang.grade(best)));
            lore.add(Component.empty());
            lore.add(lang.text("menu.play"));
            lore.add(lang.text("menu.top"));
            Material icon=meta.icon()==null?null:Material.matchMaterial(meta.icon());
            if(icon==null || !icon.isItem() || icon.isAir()) icon=DISCS[index%DISCS.length];
            inventory.setItem(slot,item(icon,lang.text("menu.song","song",lang.title(song)),lore.toArray(Component[]::new)));
        }
        if(page>0) inventory.setItem(36,item(Material.ARROW,lang.text("menu.previous")));
        if(page+1<pages) inventory.setItem(44,item(Material.ARROW,lang.text("menu.next")));
        if(pages>1) inventory.setItem(40,item(Material.PAPER,lang.text("menu.page","page",page+1,"pages",pages)));
    }
    static SongMenu current(Player p) {
        var top=p.getOpenInventory().getTopInventory();
        return top!=null && top.getHolder() instanceof SongMenu menu?menu:null;
    }
    @Override public Inventory getInventory() { return inventory; }
    String song(int slot) { return ids.get(slot); }
    int navigate(int slot) {
        if(slot==36 && page>0) return page-1;
        if(slot==44 && page+1<pages) return page+1;
        return -1;
    }
    static ItemStack item(Material type,Component name,Component... lore) {
        var item=new ItemStack(type);
        var meta=item.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC,false));
        meta.lore(Arrays.stream(lore).map(c->c.decoration(TextDecoration.ITALIC,false)).toList());
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        item.setItemMeta(meta);
        return item;
    }
}
