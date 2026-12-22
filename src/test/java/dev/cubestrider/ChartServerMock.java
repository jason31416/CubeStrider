package dev.cubestrider;

import org.bukkit.block.data.BlockData;
import org.mockbukkit.mockbukkit.ServerMock;

/** MockBukkit lacks some decorative block properties. Keep support surfaces exact. */
class ChartServerMock extends ServerMock {
    @Override public BlockData createBlockData(String state) {
        try { return super.createBlockData(state); }
        catch (IllegalArgumentException ex) {
            int split=state.indexOf('[');
            if(split<0 || !(ex.getMessage().startsWith("Unknown block data key:") || ex.getMessage().startsWith("Can not apply block data key"))
                    || state.startsWith("minecraft:iron_trapdoor")) throw ex;
            return super.createBlockData(state.substring(0,split));
        }
    }
}
