package net.tfminecraft.tfmccore.tutorial;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.stream.Collectors;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.util.BoundingBox;

import dev.lone.itemsadder.api.CustomFurniture;
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent;
import dev.lone.itemsadder.api.Events.FurniturePlaceSuccessEvent;
import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.database.Database;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.interactiblefurniture.manager.FurnitureManager;
import net.tfminecraft.interactiblefurniture.manager.handlers.FurnitureRestoreHandler;

/**
 * What a visitor leaves behind and a {@link StationRepair} can't see, because only a plugin knows about it: a recipe on
 * a work station, furniture, and what is in, or missing from, the cookware. It goes as soon as the station is empty, so
 * the next visitor finds it free. Nothing drops: the materials were lent.
 */
final class Leftovers implements Listener {
    private static final NamespacedKey FURNITURE = NamespacedKey.fromString(Rules.FURNITURE);
    private static final String COOKWARE = "InteractibleFurniture/data/chunks/" + MapData.WORLD + "/";

    private final Plugin plugin;
    private final CleanCopies copies;
    private final List<Station> stations;
    private final Executor worker;
    private final Executor main;
    private final Set<UUID> builders;
    /** ItemsAdder furniture that visitors put down in a station since the start. */
    private final Set<UUID> placed = new HashSet<>();
    private boolean clearing;
    private int vanished;

    Leftovers(Plugin plugin, CleanCopies copies, List<Station> stations, Executor worker, Executor main, Set<UUID> builders) {
        this.plugin = plugin;
        this.copies = copies;
        this.stations = stations;
        this.worker = worker;
        this.main = main;
        this.builders = builders;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(FurniturePlaceSuccessEvent event) {
        Player player = event.getPlayer();
        Entity piece = event.getBukkitEntity();
        if (player == null || piece == null || builders.contains(player.getUniqueId())) return;
        if (stations.stream().anyMatch(station -> in(station, piece.getLocation()))) placed.add(piece.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(ItemSpawnEvent event) {
        if (!clearing) return;
        event.setCancelled(true);
        vanished++;
    }

    /** {@code goOn} is asked on the server thread, right before anything goes. The result is what it said. */
    CompletableFuture<Boolean> clear(Station station, BooleanSupplier goOn) {
        World world = plugin.getServer().getWorld(MapData.WORLD);
        CompletableFuture<?> loaded = CompletableFuture.allOf(station.borders().chunks().stream()
                .map(part -> world.getChunkAtAsync(part.chunkX(), part.chunkZ())).toArray(CompletableFuture[]::new));
        return CompletableFuture.supplyAsync(() -> cookware(station), worker).thenCombine(loaded, (clean, ready) -> clean)
                .thenApplyAsync(clean -> {
                    boolean may = goOn.getAsBoolean();
                    if (may) clear(world, station, clean);
                    return may;
                }, main).exceptionally(failed -> {
                    plugin.getLogger().log(Level.WARNING, "Station " + station.id() + " could not be cleared", failed);
                    return true; // not again every moment: the next visitor starts it again
                });
    }

    private void clear(World world, Station station, Map<Box, byte[]> cookware) {
        clearing = true;
        vanished = 0;
        int pieces = 0;
        try {
            for (StationRepair.Spot spot : station.work()) finish(station, world.getBlockAt(spot.x(), spot.y(), spot.z()));
            if (runs("ItemsAdder")) pieces = furniture(world, station);
            if (pieces > 0 && runs("Dowsing")) forgetNodes();
            if (teachesCookware(station) && runs("InteractibleFurniture")) putBack(world, station, cookware);
        } catch (IOException | ReflectiveOperationException failed) {
            throw new IllegalStateException(failed);
        } finally {
            clearing = false;
        }
        if (pieces + vanished > 0) plugin.getLogger().info("Station " + station.id() + " cleared for the next visitor: "
                + pieces + " placed pieces and " + vanished + " items taken away");
    }

    private boolean runs(String name) {
        return plugin.getServer().getPluginManager().isPluginEnabled(name);
    }

    private static boolean in(Station station, Location at) {
        return at.isWorldLoaded() && at.getWorld().getName().equals(MapData.WORLD) && station.contains(at.getX(), at.getY(), at.getZ());
    }

    // ---- work stations and furniture ----

    /** To the plugins this station teaches it looks as if the work station broke. They give up what was on it; it stays. */
    private void finish(Station station, Block block) {
        if (runs("ItemsAdder")) {
            for (Entity entity : block.getWorld().getNearbyEntities(BoundingBox.of(block))) {
                // It throws for anything else
                if (!entity.getPersistentDataContainer().has(FURNITURE)) continue;
                CustomFurniture furniture = CustomFurniture.byAlreadySpawned(entity);
                if (furniture != null) tell(station, new Broken(furniture));
            }
        }
        tell(station, new BlockBreakEvent(block, null));
    }

    private int furniture(World world, Station station) {
        int gone = 0;
        for (UUID id : List.copyOf(placed)) {
            Entity entity = world.getEntity(id);
            if (entity == null || !in(station, entity.getLocation())) continue;
            placed.remove(id);
            CustomFurniture furniture = CustomFurniture.byAlreadySpawned(entity);
            if (furniture == null) continue;
            tell(station, new Broken(furniture));
            furniture.remove(false);
            gone++;
        }
        return gone;
    }

    /** ItemsAdder takes the name from a part of the furniture that its API hides. */
    private static final class Broken extends FurnitureBreakEvent {
        private final String name;

        Broken(CustomFurniture furniture) {
            super(null, furniture.getEntity(), null);
            name = furniture.getNamespacedID();
        }

        @Override
        public String getNamespacedID() {
            return name;
        }
    }

    /** Only the plugins the station teaches hear it. One that protects its work station from breaking doesn't stop the others. */
    private void tell(Station station, Event event) {
        for (RegisteredListener listener : event.getHandlers().getRegisteredListeners()) {
            if (!station.checked().containsKey(listener.getPlugin().getName())) continue;
            ((Cancellable) event).setCancelled(false);
            try {
                listener.callEvent(event);
            } catch (EventException | RuntimeException failed) {
                plugin.getLogger().log(Level.WARNING, listener.getPlugin().getName() + " could not clear station " + station.id(), failed);
            }
        }
    }

    /** Dowsing looks once a minute which nodes are gone. Until then a new node in the same place would be the old one. */
    private void forgetNodes() throws ReflectiveOperationException {
        Object nodes = plugin.getServer().getPluginManager().getPlugin("Dowsing").getClass().getMethod("getNodeManager").invoke(null);
        nodes.getClass().getMethod("validate").invoke(nodes);
    }

    // ---- InteractibleFurniture ----
    // No method here names one of its classes: without the plugin the server could not register the listeners above

    /** Elsewhere it is only decoration, and locked. */
    private static boolean teachesCookware(Station station) {
        return station.checked().containsKey("InteractibleFurniture");
    }

    /** What the clean copy knows of the furniture in each chunk of the station. */
    private Map<Box, byte[]> cookware(Station station) {
        try {
            Map<Box, byte[]> clean = new HashMap<>();
            if (!teachesCookware(station)) return clean;
            for (Box part : station.borders().chunks()) {
                Path file = copies.file("plugins/" + COOKWARE + name(part));
                if (file != null) clean.put(part, Files.readAllBytes(file));
            }
            return clean;
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static String name(Box part) {
        return name(part.chunkX(), part.chunkZ());
    }

    private static String name(int x, int z) {
        return x + "_" + z + ".json";
    }

    /** All of it goes, also what somebody carried away, and the clean pieces come back. */
    private void putBack(World world, Station station, Map<Box, byte[]> clean) throws IOException {
        FurnitureManager manager = InteractibleFurniture.getInstance().getFurnitureManager();
        Map<UUID, Furniture> all = manager.getPlacedFurniture();
        Set<String> files = station.borders().chunks().stream().map(Leftovers::name).collect(Collectors.toSet());
        for (Furniture piece : List.copyOf(all.values())) {
            Database.ChunkKey from = piece.isCarried() ? piece.getCarriedRecordChunk() : null;
            boolean ours = piece.isCarried() ? from != null && from.world().equals(MapData.WORLD) && files.contains(name(from.x(), from.z()))
                    : in(station, piece.getLoc());
            if (ours) manager.removePlugin(piece);
        }
        for (Map.Entry<Box, byte[]> chunk : clean.entrySet()) {
            Box part = chunk.getKey();
            Chunk loaded = world.getChunkAt(part.chunkX(), part.chunkZ());
            try {
                // It reads its own file only
                Files.write(new File(plugin.getDataFolder().getParentFile(), COOKWARE + name(part)).toPath(), chunk.getValue());
                for (Furniture piece : manager.getDatabase().loadChunk(MapData.WORLD, part.chunkX(), part.chunkZ())) {
                    if (!in(station, piece.getLoc()) || all.containsKey(piece.getEntityId())) continue;
                    Furniture restored = FurnitureRestoreHandler.restore(piece, all);
                    if (restored != null) all.put(restored.getEntityId(), restored);
                }
            } finally {
                // The file now lacks what stands in this chunk outside the station: write all of it, whatever went wrong
                manager.persistChunk(loaded);
            }
        }
    }
}
