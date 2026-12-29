package net.tfminecraft.tfmccore.manager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.Test;

class PlacedLogTrackerTest {
    private final PlacedLogTracker tracker = new PlacedLogTracker();
    private final LogTestWorld world = new LogTestWorld();
    private final Block log = world.block(-1, -30, -1);

    @Test
    void placementSurvivesNewTrackerAndBlockWrappersAndStripping() throws Exception {
        place(log);
        Block reloaded = mock(Block.class);
        var savedChunk = log.getChunk();
        when(reloaded.getChunk()).thenReturn(savedChunk);
        when(reloaded.getX()).thenReturn(-1);
        when(reloaded.getY()).thenReturn(-30);
        when(reloaded.getZ()).thenReturn(-1);
        when(reloaded.getType()).thenReturn(Material.STRIPPED_OAK_LOG);
        assertTrue(PlacedLogTracker.isPlaced(reloaded));
        dispatch(new PlacedLogTracker(), new BlockBreakEvent(reloaded, mock(Player.class)));
        assertTrue(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void positionsAreIsolatedAcrossHeightChunksAndWorlds() throws Exception {
        place(log);
        assertFalse(PlacedLogTracker.isPlaced(world.block(-1, -29, -1)));
        assertFalse(PlacedLogTracker.isPlaced(world.block(15, -30, -1)));
        assertFalse(PlacedLogTracker.isPlaced(new LogTestWorld().block(-1, -30, -1)));
        assertTrue(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void cancelledPlacementAndBreakDoNotChangeMarkers() throws Exception {
        BlockPlaceEvent placement = placement(log);
        when(placement.isCancelled()).thenReturn(true);
        dispatch(tracker, placement);
        assertFalse(PlacedLogTracker.isPlaced(log));
        place(log);
        BlockBreakEvent breaking = new BlockBreakEvent(log, mock(Player.class));
        breaking.setCancelled(true);
        dispatch(tracker, breaking);
        assertTrue(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void deniedBuildDoesNotMarkLog() throws Exception {
        BlockPlaceEvent event = placement(log);
        when(event.canBuild()).thenReturn(false);
        dispatch(tracker, event);
        assertFalse(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void existingLogMarkersSurviveProbesAndFakeBreaks() throws Exception {
        log.getChunk().getPersistentDataContainer().set(
                new org.bukkit.NamespacedKey("tfmccore", "placed_log/15/-30/15"),
                org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        dispatch(tracker, new BlockBreakEvent(log, mock(Player.class)));
        assertTrue(PlacedLogTracker.isPlaced(log));
        Block fresh = world.block(5, 5, 5);
        BlockPlaceEvent probe = placement(fresh);
        when(probe.getBlockReplacedState().getType()).thenReturn(Material.OAK_LOG);
        dispatch(tracker, probe);
        assertFalse(PlacedLogTracker.isPlaced(fresh));
    }

    @Test
    void configuredRewardsAndNaturalCaneGrowth() throws Exception {
        var config = java.nio.file.Files.createTempFile("placed-drops", ".yml");
        try {
            java.nio.file.Files.writeString(config, "drops:\n  sample:\n    materials: [stone, diamond_ore, sugar_cane, pumpkin, kelp, short_grass, tall_grass, fern, large_fern, wheat]\n    drops: ['v.apple(1)']\n");
            assertTrue(new net.tfminecraft.tfmccore.loader.DropLoader().load(config.toFile()));
            for (Material type : List.of(Material.STONE, Material.DIAMOND_ORE, Material.SUGAR_CANE,
                    Material.PUMPKIN, Material.KELP, Material.FERN, Material.WHEAT)) {
                Block block = world.block(1, type.ordinal(), 1);
                when(block.getType()).thenReturn(type);
                place(block);
                org.junit.jupiter.api.Assertions.assertEquals(type != Material.WHEAT, PlacedLogTracker.isPlaced(block));
            }
            Block cane = world.block(1, Material.SUGAR_CANE.ordinal(), 1);
            BlockState growth = mock(BlockState.class);
            when(growth.getBlock()).thenReturn(cane);
            when(growth.getType()).thenReturn(Material.SUGAR_CANE);
            dispatch(tracker, new org.bukkit.event.block.BlockGrowEvent(cane, growth));
            assertTrue(PlacedLogTracker.isPlaced(cane));
            when(cane.getType()).thenReturn(Material.AIR);
            dispatch(tracker, new org.bukkit.event.block.BlockGrowEvent(cane, growth));
            when(cane.getType()).thenReturn(Material.SUGAR_CANE);
            assertFalse(PlacedLogTracker.isPlaced(cane));
            var shapes = java.util.Map.of(Material.KELP, Material.KELP_PLANT,
                    Material.SHORT_GRASS, Material.TALL_GRASS, Material.FERN, Material.LARGE_FERN);
            shapes.forEach((planted, grown) -> {
                Block plant = world.block(2, planted.ordinal(), 2);
                when(plant.getType()).thenReturn(planted);
                tracker.onPlace(placement(plant));
                when(growth.getBlock()).thenReturn(plant);
                when(growth.getType()).thenReturn(grown);
                tracker.onPlant(new org.bukkit.event.block.BlockGrowEvent(plant, growth));
                when(plant.getType()).thenReturn(grown);
                assertTrue(PlacedLogTracker.isPlaced(plant), planted + " bone-mealed");
            });
        } finally {
            net.tfminecraft.tfmccore.loader.DropLoader.clear();
            java.nio.file.Files.deleteIfExists(config);
        }
    }

    @Test
    void spreadingGrowthReplacesAnOldMark() throws Exception {
        place(log);
        BlockState growth = mock(BlockState.class);
        when(growth.getBlock()).thenReturn(log);
        when(growth.getType()).thenReturn(Material.BIRCH_LOG);
        tracker.onSpread(new org.bukkit.event.block.BlockSpreadEvent(log, log, growth));
        assertFalse(PlacedLogTracker.isPlaced(log), "Another reward block grew there");
        place(log);
        when(growth.getType()).thenReturn(Material.OAK_LOG);
        tracker.onSpread(new org.bukkit.event.block.BlockSpreadEvent(log, log, growth));
        assertTrue(PlacedLogTracker.isPlaced(log), "The same plant only aged");
    }

    @Test
    void landedDebrisIsPlacedAndFormedBlocksAreNatural() {
        var data = mock(org.bukkit.block.data.BlockData.class);
        when(data.getMaterial()).thenReturn(Material.BIRCH_LOG);
        tracker.onEntityChange(new org.bukkit.event.entity.EntityChangeBlockEvent(
                mock(org.bukkit.entity.FallingBlock.class), log, data));
        assertTrue(PlacedLogTracker.isPlaced(log));
        BlockState formed = mock(BlockState.class);
        when(formed.getBlock()).thenReturn(log);
        when(formed.getType()).thenReturn(Material.BIRCH_LOG);
        when(log.getType()).thenReturn(Material.AIR);
        tracker.onForm(new org.bukkit.event.block.BlockFormEvent(log, formed));
        when(log.getType()).thenReturn(Material.BIRCH_LOG);
        assertFalse(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void bothHalvesOfATallPlacementAreMarked() {
        Block upper = world.block(log.getX(), log.getY() + 1, log.getZ());
        BlockState lowerState = mock(BlockState.class);
        BlockState upperState = mock(BlockState.class);
        when(lowerState.getBlock()).thenReturn(log);
        when(upperState.getBlock()).thenReturn(upper);
        var event = mock(org.bukkit.event.block.BlockMultiPlaceEvent.class);
        when(event.canBuild()).thenReturn(true);
        when(event.getReplacedBlockStates()).thenReturn(List.of(lowerState, upperState));
        tracker.onPlace(event);
        assertTrue(PlacedLogTracker.isPlaced(log));
        assertTrue(PlacedLogTracker.isPlaced(upper));
    }

    @Test
    void naturalGrowthClearsOldPlacementOnlyWhenSuccessful() throws Exception {
        place(log);
        StructureGrowEvent event = mock(StructureGrowEvent.class);
        BlockState state = mock(BlockState.class);
        when(state.getBlock()).thenReturn(log);
        when(state.getType()).thenReturn(Material.BIRCH_LOG);
        when(event.getBlocks()).thenReturn(List.of(state));
        when(event.isCancelled()).thenReturn(true);
        dispatch(tracker, event);
        assertTrue(PlacedLogTracker.isPlaced(log));
        when(event.isCancelled()).thenReturn(false);
        when(log.getType()).thenReturn(Material.AIR);
        dispatch(tracker, event);
        when(log.getType()).thenReturn(Material.OAK_LOG);
        assertFalse(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void bonemealWaitsForSuccessfulFertilizationBeforeClearingMarker() throws Exception {
        place(log);
        BlockState state = mock(BlockState.class);
        when(state.getBlock()).thenReturn(log);
        when(state.getType()).thenReturn(Material.BIRCH_LOG);
        StructureGrowEvent growth = mock(StructureGrowEvent.class);
        when(growth.isFromBonemeal()).thenReturn(true);
        when(growth.getBlocks()).thenReturn(List.of(state));
        dispatch(tracker, growth);
        assertTrue(PlacedLogTracker.isPlaced(log));

        BlockFertilizeEvent fertilization = mock(BlockFertilizeEvent.class);
        when(fertilization.getBlocks()).thenReturn(List.of(state));
        when(fertilization.isCancelled()).thenReturn(true);
        dispatch(tracker, fertilization);
        assertTrue(PlacedLogTracker.isPlaced(log));

        when(fertilization.isCancelled()).thenReturn(false);
        when(log.getType()).thenReturn(Material.AIR);
        dispatch(tracker, fertilization);
        when(log.getType()).thenReturn(Material.OAK_LOG);
        assertFalse(PlacedLogTracker.isPlaced(log));
    }

    @Test
    void pistonChainPreservesPlacedAndNaturalOriginsAcrossChunkBoundary() throws Exception {
        Block first = world.block(15, 80, 0);
        Block second = world.block(16, 80, 0);
        Block third = world.block(17, 80, 0);
        place(first);
        place(third); // Stale destination marker must not infect a natural log.
        BlockPistonExtendEvent event = new BlockPistonExtendEvent(first,
                List.of(first, second), BlockFace.EAST);
        dispatch(tracker, event);
        assertFalse(PlacedLogTracker.isPlaced(first));
        assertTrue(PlacedLogTracker.isPlaced(second));
        assertFalse(PlacedLogTracker.isPlaced(third));

        dispatch(tracker, new BlockPistonRetractEvent(first, List.of(second), BlockFace.WEST));
        assertTrue(PlacedLogTracker.isPlaced(first));
        assertFalse(PlacedLogTracker.isPlaced(second));
    }

    @Test
    void cancelledPistonDoesNotMoveMarker() throws Exception {
        place(log);
        BlockPistonExtendEvent event = new BlockPistonExtendEvent(log, List.of(log), BlockFace.UP);
        event.setCancelled(true);
        dispatch(tracker, event);
        assertTrue(PlacedLogTracker.isPlaced(log));
        assertFalse(PlacedLogTracker.isPlaced(log.getRelative(BlockFace.UP)));
    }

    @Test
    void pistonBreakingFlowerDoesNotClearUnmovedLogBeyondIt() throws Exception {
        Block pushed = world.block(0, 80, 0);
        Block flower = world.block(1, 80, 0);
        Block untouched = world.block(2, 80, 0);
        when(flower.getType()).thenReturn(Material.DANDELION);
        when(flower.getPistonMoveReaction()).thenReturn(PistonMoveReaction.BREAK);
        place(pushed);
        place(untouched);
        dispatch(tracker, new BlockPistonExtendEvent(pushed, List.of(pushed, flower), BlockFace.EAST));
        when(flower.getType()).thenReturn(Material.OAK_LOG);
        assertTrue(PlacedLogTracker.isPlaced(flower));
        assertTrue(PlacedLogTracker.isPlaced(untouched));
        assertFalse(PlacedLogTracker.isPlaced(pushed));
    }

    @Test
    void fireAndExplosionsRetainMarksForRollback() throws Exception {
        place(log);
        BlockBurnEvent burn = mock(BlockBurnEvent.class);
        when(burn.getBlock()).thenReturn(log);
        dispatch(tracker, burn);
        assertTrue(PlacedLogTracker.isPlaced(log));
        place(log);
        BlockExplodeEvent blockExplosion = mock(BlockExplodeEvent.class);
        when(blockExplosion.blockList()).thenReturn(List.of(log));
        dispatch(tracker, blockExplosion);
        assertTrue(PlacedLogTracker.isPlaced(log));
        place(log);
        EntityExplodeEvent entityExplosion = mock(EntityExplodeEvent.class);
        when(entityExplosion.blockList()).thenReturn(List.of(log));
        dispatch(tracker, entityExplosion);
        assertTrue(PlacedLogTracker.isPlaced(log));
    }

    private void place(Block block) throws Exception {
        dispatch(tracker, placement(block));
    }

    static BlockPlaceEvent placement(Block block) {
        BlockPlaceEvent event = mock(BlockPlaceEvent.class);
        when(event.getBlockPlaced()).thenReturn(block);
        when(event.getBlockReplacedState()).thenReturn(mock(BlockState.class));
        when(event.canBuild()).thenReturn(true);
        return event;
    }

    private static void dispatch(PlacedLogTracker tracker, Event event) throws Exception {
        // Use Bukkit's dispatcher so ignoreCancelled is exercised, not bypassed.
        for (var method : PlacedLogTracker.class.getDeclaredMethods()) {
            EventHandler handler = method.getAnnotation(EventHandler.class);
            if (handler == null || !method.getParameterTypes()[0].isInstance(event)) {
                continue;
            }
            new RegisteredListener(tracker, (listener, delivered) -> {
                try {
                    method.invoke(listener, delivered);
                } catch (ReflectiveOperationException error) {
                    throw new EventException(error);
                }
            }, handler.priority(), mock(Plugin.class), handler.ignoreCancelled()).callEvent(event);
        }
    }
}
