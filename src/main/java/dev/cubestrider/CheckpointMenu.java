package dev.cubestrider;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;

final class CheckpointMenu implements InventoryHolder {
    private static final int PAGE=27;
    final Run run;
    private final int page;
    private final Inventory inventory;
    CheckpointMenu(Run run,int page) {
        this.run=run;
        this.page=page;
        Lang l=run.lang;
        inventory=Bukkit.createInventory(this,36,l.text("auto.choose"));
        var points=run.demo.checkpoints;
        for(int slot=0;slot<PAGE && page*PAGE+slot<points.size();slot++) {
            int i=page*PAGE+slot;
            int at=run.lane.song.chart().notes().get(points.get(i)).ms();
            inventory.setItem(slot,SongMenu.item(Material.CLOCK,l.text("auto.point","index",i+1,"time",Lang.time(at))));
        }
        if(page>0) inventory.setItem(27,SongMenu.item(Material.ARROW,l.text("menu.previous")));
        if((page+1)*PAGE<points.size()) inventory.setItem(35,SongMenu.item(Material.ARROW,l.text("menu.next")));
    }
    @Override public Inventory getInventory() { return inventory; }
    static CheckpointMenu current(Player p) {
        var top=p.getOpenInventory().getTopInventory();
        return top!=null && top.getHolder() instanceof CheckpointMenu menu?menu:null;
    }
    void click(Player p,int slot) {
        if(slot<0 || slot>=inventory.getSize() || inventory.getItem(slot)==null) return;
        if(slot>=PAGE) p.openInventory(new CheckpointMenu(run,page+(slot==27?-1:1)).getInventory());
        else {
            p.closeInventory();
            p.performCommand("cs seek "+(page*PAGE+slot+1));
        }
    }
}
