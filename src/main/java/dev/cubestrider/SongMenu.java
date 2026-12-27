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
    private final int page,pages,shortcut;

    SongMenu(Map<String,Song> catalog,Map<String,String> recommendations,int requested,UUID user,Scores scores,Lang lang) throws SQLException {
        var featured=recommendations.keySet().stream().map(catalog::get).filter(Objects::nonNull).toList();
        var others=catalog.values().stream().filter(song->!recommendations.containsKey(song.id())).toList();
        int featuredPages=Math.ceilDiv(featured.size(),PAGE);
        int otherPages=Math.ceilDiv(others.size(),PAGE);
        pages=Math.max(1,featuredPages+otherPages);
        page=Math.clamp(requested,0,pages-1);
        boolean recommended=page<featuredPages;
        var songs=recommended?featured:others;
        int sectionPage=recommended?page:page-featuredPages;
        inventory=Bukkit.createInventory(this,45,lang.text(recommended?"menu.featured-title":"menu.title"));
        Material accent=recommended?Material.YELLOW_STAINED_GLASS_PANE:Material.CYAN_STAINED_GLASS_PANE;
        for(int i=0;i<9;i++) {
            var edge=item(i==4 || recommended && (i==3 || i==5)?accent:Material.GRAY_STAINED_GLASS_PANE,Component.empty());
            inventory.setItem(i,edge);
            inventory.setItem(i+36,edge);
        }
        shortcut=featured.isEmpty() || others.isEmpty()?-1:recommended?featuredPages:0;
        if(!featured.isEmpty()) {
            var lore=new ArrayList<Component>();
            lore.add(lang.text("menu.section","count",songs.size(),"page",sectionPage+1,"pages",recommended?featuredPages:otherPages));
            if(shortcut>=0) lore.add(lang.text(recommended?"menu.to-others":"menu.to-featured"));
            inventory.setItem(4,item(recommended?Material.NETHER_STAR:Material.HEART_OF_THE_SEA,
                    lang.text(recommended?"menu.featured":"menu.others"),lore.toArray(Component[]::new)));
        }
        if(songs.isEmpty()) inventory.setItem(22,item(Material.BARRIER,lang.text("menu.empty")));
        int start=sectionPage*PAGE;
        int count=Math.min(PAGE,songs.size()-start);
        for(int j=0;j<count;j++) {
            int index=start+j;
            var song=songs.get(index);
            int slot=count<=4?22+(2*j-count+1):10+9*(j/7)+j%7;
            if(recommended && count>=5 && count<=7) slot=22-count/2+j;
            ids.put(slot,song.id());
            var meta=song.chart().meta();
            var best=scores.best(song.scoreKey(),user);
            var lore=new ArrayList<Component>();
            lore.add(lang.text("menu.info","artist",lang.artist(song),"time",time(length(song))));
            String description=recommendations.get(song.id());
            if(description!=null && !description.isBlank()) lore.add(lang.text("menu.description","description",description));
            lore.add(Component.empty());
            if(meta.difficulty()!=null) lore.add(lang.text("menu.difficulty","level",meta.difficulty()));
            if(meta.mapper()!=null) lore.add(lang.text("menu.mapper","mapper",meta.mapper()));
            lore.add(best==null?lang.text("menu.unplayed"):lang.text("menu.best","points",number(best.points()),"grade",lang.grade(best)));
            lore.add(Component.empty());
            lore.add(lang.text("menu.play"));
            lore.add(lang.text("menu.top"));
            lore.add(lang.text("menu.auto"));
            Material icon=meta.icon()==null?null:Material.matchMaterial(meta.icon());
            if(icon==null || !icon.isItem() || icon.isAir()) icon=DISCS[index%DISCS.length];
            var name=lang.text(recommended?"menu.featured-song":"menu.song","song",lang.title(song));
            var entry=item(icon,name,lore.toArray(Component[]::new));
            if(recommended) entry.editMeta(m->m.setEnchantmentGlintOverride(true));
            inventory.setItem(slot,entry);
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
        if(slot==4) return shortcut;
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
