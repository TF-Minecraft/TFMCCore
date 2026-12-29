package net.tfminecraft.tfmccore.manager;

import java.util.List;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import net.tfminecraft.tfmccore.loader.DropLoader;
import org.bukkit.block.BlockState;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.persistence.PersistentDataType;

/** Placement markers saved with each chunk; unrecorded logs remain eligible. */
public class PlacedLogTracker implements Listener {

    public static boolean isLog(Material material) {
        String name = material.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_HYPHAE")
                || name.endsWith("CRIMSON_STEM") || name.endsWith("WARPED_STEM");
    }

    private static boolean tracked(Material type) {
        return isLog(type) || DropLoader.tracks(type) || type == Material.KELP_PLANT && DropLoader.tracks(Material.KELP);
    }

    public static boolean isPlaced(Block block) {
        if (!tracked(block.getType())) return false;
        return section(block).get(index(block)) || block.getChunk().getPersistentDataContainer()
                .has(legacyKey(block), PersistentDataType.BYTE);
    }

    private static NamespacedKey legacyKey(Block block) {
        // Local X/Z plus signed Y are unique within a chunk, including below Y=0.
        return new NamespacedKey("tfmccore", "placed_log/" + (block.getX() & 15)
                + "/" + block.getY() + "/" + (block.getZ() & 15));
    }

    private static void mark(Block block, boolean placed) {
        if (!placed) block.getChunk().getPersistentDataContainer().remove(legacyKey(block));
        BitSet marks = section(block);
        int index = index(block);
        if (marks.get(index) == placed) return;
        marks.set(index, placed);
        var data = block.getChunk().getPersistentDataContainer();
        if (marks.isEmpty()) {
            data.remove(key(block));
        } else {
            data.set(key(block), PersistentDataType.LONG_ARRAY, marks.toLongArray());
        }
    }

    private static BitSet section(Block block) {
        long[] marks = block.getChunk().getPersistentDataContainer()
                .get(key(block), PersistentDataType.LONG_ARRAY);
        return marks == null ? new BitSet() : BitSet.valueOf(marks);
    }

    private static NamespacedKey key(Block block) {
        return new NamespacedKey("tfmccore", "placed_block/" + (block.getY() >> 4));
    }

    private static int index(Block block) {
        return (block.getY() & 15) << 8 | (block.getZ() & 15) << 4 | (block.getX() & 15);
    }

    // Do not clear on break, burn or explosion. Events can be probes or rolled back.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!event.canBuild()) return;
        if (event instanceof BlockMultiPlaceEvent multi) {
            for (BlockState old : multi.getReplacedBlockStates()) {
                placed(old.getBlock(), old);
            }
        } else {
            placed(event.getBlockPlaced(), event.getBlockReplacedState());
        }
    }

    private static void placed(Block block, BlockState old) {
        if (tracked(block.getType()) && old.getType() != block.getType()) mark(block, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent event) {
        if (tracked(event.getTo())) mark(event.getBlock(), true);
    }

    /** Bone-mealed kelp, grass and ferns change material but are still the planted block. */
    private static Material plant(Material type) {
        return switch (type) {
            case KELP_PLANT -> Material.KELP;
            case TALL_GRASS -> Material.SHORT_GRASS;
            case LARGE_FERN -> Material.FERN;
            default -> type;
        };
    }

    private static void natural(BlockState state) {
        Block block = state.getBlock();
        // Cane that only ages is still the planted block.
        if (tracked(state.getType()) && plant(block.getType()) != plant(state.getType())) {
            mark(block, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlant(BlockGrowEvent event) {
        natural(event.getNewState());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent event) {
        natural(event.getNewState());
    }

    // Kelp grows with this one. Each of these events has its own handler list.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        natural(event.getNewState());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTree(StructureGrowEvent event) {
        if (!event.isFromBonemeal()) event.getBlocks().forEach(PlacedLogTracker::natural);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent event) {
        event.getBlocks().forEach(PlacedLogTracker::natural);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        move(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        // Paper supplies the movement direction for both extension and retraction.
        move(event.getBlocks(), event.getDirection());
    }

    private static void move(List<Block> blocks, BlockFace direction) {
        // Snapshot before clearing: a destination can also be another moved source.
        Map<Block, Boolean> arrivals = new LinkedHashMap<>();
        for (Block block : blocks) {
            if (tracked(block.getType()) && block.getPistonMoveReaction() != PistonMoveReaction.BREAK) {
                arrivals.put(block.getRelative(direction), isPlaced(block));
            }
        }
        for (Block block : blocks) {
            if (tracked(block.getType())) mark(block, false);
        }
        arrivals.forEach(PlacedLogTracker::mark);
    }
}
