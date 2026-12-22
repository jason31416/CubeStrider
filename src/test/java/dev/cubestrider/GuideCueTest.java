package dev.cubestrider;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class GuideCueTest {
    private static ServerMock server;
    private static WorldMock world;
    private static int id;
    @BeforeAll static void setup() {
        server=MockBukkit.mock(new ChartServerMock());
        world=new WorldMock(Material.AIR,-64,320,64); world.setName("guide"); server.addWorld(world);
    }
    @AfterAll static void close() { MockBukkit.unmock(); }

    @Test void departureRingFillsThenTurnsCyan() {
        Chart.Waypoint a=new Chart.Waypoint(0,new int[]{0,0,0},true,0);
        Chart.Waypoint b=new Chart.Waypoint(1200,new int[]{4,0,0},true,0);
        Chart.Waypoint c=new Chart.Waypoint(2400,new int[]{8,0,0},false,0);
        Chart chart=new Chart("test","test",120,new int[]{0,0,0},List.of(),List.of(),List.of(a,b,c),List.of());
        Chart.Song song=new Chart.Song("test",chart,Map.of(),Map.of(),new Pack(new byte[0],new byte[0],"/x"),"x");
        Lane lane=new Lane(world,1,song);
        var player=new Capture(server,"Ring"); server.addPlayer(player);
        Location loc=lane.surface(0,0,0); loc.setDirection(new Vector(1,0,0)); player.teleport(loc);
        Guide guide=new Guide(lane,player);
        guide.draw(300,true,300);
        assertEquals(0,player.count(Guide.WAIT));
        player.clear(); guide.draw(750,true,750);
        assertEquals(Guide.RING_DOTS/2,player.count(Guide.WAIT));
        player.clear(); guide.draw(1199,true,1199);
        assertEquals(Guide.RING_DOTS-1,player.count(Guide.WAIT));
        player.clear(); guide.draw(1200,true,1200);
        assertEquals(Guide.RING_DOTS,player.count(Guide.CYAN));
        assertEquals(0,player.played.size());
    }

    static final class Capture extends PlayerMock {
        final List<Integer> colors=new ArrayList<>();
        final List<String> played=new ArrayList<>();
        Capture(ServerMock server,String name) { super(server,name); }
        @Override public <T> void spawnParticle(Particle type,double x,double y,double z,int count,double dx,double dy,double dz,double speed,T data) {
            if(data instanceof Particle.Trail trail) colors.add(trail.getColor().asRGB());
        }
        @Override public void playSound(org.bukkit.entity.Entity source,String sound,SoundCategory category,float volume,float pitch) { played.add(sound); }
        int count(int rgb) { return (int)colors.stream().filter(c->c==rgb).count(); }
        void clear() { colors.clear(); }
    }
}
