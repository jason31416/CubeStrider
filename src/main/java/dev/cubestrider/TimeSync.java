package dev.cubestrider;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.entity.Player;

// Paper 1.21.8 sends the Bukkit player clock every 20 ticks. Flush changes
// immediately so short transitions reach the client at the lane's tick rate.
final class TimeSync {
    private record Sender(Method handle,Field connection,Constructor<?> packet,Method send) {
        static Sender create() throws ReflectiveOperationException {
            var handle=Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
            var connection=handle.getReturnType().getField("connection");
            var packet=Class.forName("net.minecraft.network.protocol.game.ClientboundSetTimePacket")
                    .getConstructor(long.class,long.class,boolean.class);
            var send=connection.getType().getMethod("send",Class.forName("net.minecraft.network.protocol.Packet"));
            return new Sender(handle,connection,packet,send);
        }

        void update(Player player,boolean relative) throws ReflectiveOperationException {
            var listener=connection.get(handle.invoke(player));
            if(listener==null) return;
            var world=player.getWorld();
            boolean ticking=relative && Boolean.TRUE.equals(world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE));
            send.invoke(listener,packet.newInstance(world.getGameTime(),player.getPlayerTime(),ticking));
        }
    }

    private static Sender sender;
    private static boolean unavailable;

    static void set(Player player,long time,boolean relative) {
        player.setPlayerTime(time,relative);
        if(unavailable || !player.isOnline()) return;
        try {
            if(sender==null) sender=Sender.create();
            sender.update(player,relative);
        } catch(ReflectiveOperationException | LinkageError ex) {
            unavailable=true;
            Bukkit.getLogger().warning("[CubeStrider] Using periodic time updates: "+ex);
        }
    }
}
