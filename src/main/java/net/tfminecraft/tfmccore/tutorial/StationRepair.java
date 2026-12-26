package net.tfminecraft.tfmccore.tutorial;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.Plugin;
import org.bukkit.structure.Structure;
import org.bukkit.structure.StructureManager;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;

import io.papermc.paper.entity.EntitySerializationFlag;

/**
 * Compares a station with the clean copy, puts it back, or saves it, while people play. One station at a time and one
 * chunk after the other. Files are read and compared on the worker; the server thread only takes a picture of
 * the blocks and later places a few per tick.
 */
final class StationRepair {
    private static final int BLOCKS_PER_TICK = 100;
    private static final Set<EntityType> CARRIES_ITSELF =
            Set.of(EntityType.ITEM_FRAME, EntityType.GLOW_ITEM_FRAME, EntityType.PAINTING, EntityType.ARMOR_STAND);
    /** How far from its hitbox a piece of furniture stands. */
    private static final double HITBOX = 1.6;

    record Spot(int x, int y, int z) {}

    /**
     * What a look or a repair found.
     *
     * @param changed places that a repair puts back
     * @param left how many only the restart puts back
     * @param stopped somebody came in before it was done
     */
    record Damage(Set<Spot> changed, int left, boolean stopped) {
        static final Damage NONE = new Damage(Set.of(), 0, false);

        Damage and(Damage other) {
            Set<Spot> all = new HashSet<>(changed);
            all.addAll(other.changed);
            return new Damage(all, left + other.left, stopped || other.stopped);
        }
    }

    /** {@code all} are the entities of the whole station: furniture may stand on the edge of a chunk. */
    private record Saved(Map<String, Object> chunk, Cells blocks, List<Map<String, Object>> entities,
            List<Map<String, Object>> all) {}

    private record Living(Entity entity, Map<String, Object> data) {}

    /** {@code around} are the entities in and next to this part of the station. */
    private record Live(byte[] structure, List<Living> entities, List<Living> around) {}

    private record Repair(Box box, int dataVersion, Cells live, Map<Integer, Cells.Cell> blocks, List<Map<String, Object>> entities,
            List<Entity> wrong, Damage damage) {}

    private interface Work<T> {
        T get() throws IOException;
    }

    private final Plugin plugin;
    private final CleanCopies copies;
    private final Executor worker;
    private final Executor main;
    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    StationRepair(Plugin plugin, CleanCopies copies, Executor worker, Executor main) {
        this.plugin = plugin;
        this.copies = copies;
        this.worker = worker;
        this.main = main;
    }

    /** What differs from the clean copy. Changes nothing. */
    CompletableFuture<Damage> look(Station station) {
        return each(station, () -> true, repair -> CompletableFuture.completedFuture(repair.damage()));
    }

    /** Puts the station back. {@code goOn} is asked before every step, on the server thread. */
    CompletableFuture<Damage> repair(Station station, BooleanSupplier goOn) {
        return each(station, goOn, repair -> put(repair, goOn));
    }

    private synchronized <T> CompletableFuture<T> queue(Supplier<CompletableFuture<T>> job) {
        CompletableFuture<T> next = last.handle((done, failed) -> null).thenCompose(ready -> job.get());
        last = next;
        return next;
    }

    private CompletableFuture<Damage> each(Station station, BooleanSupplier goOn,
            Function<Repair, CompletableFuture<Damage>> step) {
        return queue(() -> work(() -> entities(station), worker).thenCompose(entities -> {
            CompletableFuture<Damage> all = CompletableFuture.completedFuture(Damage.NONE);
            for (Box part : station.borders().chunks()) {
                all = all.thenCompose(before -> before.stopped() ? CompletableFuture.completedFuture(before)
                        : withChunk(part, entities, (saved, live) -> compare(station, part, saved, live), step).thenApply(before::and));
            }
            return all;
        }));
    }

    private interface Comparison<T> {
        T compare(Saved saved, Live live) throws IOException;
    }

    /** Reads both sides of one chunk, compares them on the worker and hands the result on, with the chunk kept loaded. */
    private <T, R> CompletableFuture<R> withChunk(Box part, List<Map<String, Object>> entities, Comparison<T> comparison,
            Function<T, CompletableFuture<R>> then) {
        return work(() -> saved(part, entities), worker).thenComposeAsync(saved -> {
            World world = plugin.getServer().getWorld(MapData.WORLD);
            return world.getChunkAtAsync(part.chunkX(), part.chunkZ()).thenCompose(chunk -> {
                chunk.addPluginChunkTicket(plugin);
                return work(() -> live(world, chunk, part), main)
                        .thenCompose(live -> work(() -> comparison.compare(saved, live), worker))
                        .thenCompose(then)
                        .whenCompleteAsync((done, failed) -> chunk.removePluginChunkTicket(plugin), main);
            });
        }, main);
    }

    private static <T> CompletableFuture<T> work(Work<T> work, Executor where) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.get();
            } catch (IOException failed) {
                throw new UncheckedIOException(failed.getMessage(), failed);
            }
        }, where);
    }

    // ---- the two sides ----

    private List<Map<String, Object>> entities(Station station) throws IOException {
        List<Map<String, Object>> entities = new ArrayList<>();
        for (Box part : station.borders().chunks()) {
            for (Map<String, Object> entity : Nbt.maps(Nbt.map(chunk("entities", part)).get("Entities")))
                if (inside(part, entity) && !Rules.dead(entity)) entities.add(entity);
        }
        return entities;
    }

    private Saved saved(Box part, List<Map<String, Object>> entities) throws IOException {
        Map<String, Object> chunk = chunk("region", part);
        if (chunk == null) throw new Refused("the clean copy has no blocks there");
        return new Saved(chunk, Cells.saved(chunk, part), entities.stream().filter(entity -> inside(part, entity)).toList(), entities);
    }

    private Map<String, Object> chunk(String kind, Box part) throws IOException {
        Path file = copies.file(file(kind, part));
        return file == null ? null : RegionFiles.chunk(file, RegionFiles.index(part.chunkX(), part.chunkZ()));
    }

    private static String file(String kind, Box part) {
        return MapData.WORLD + "/" + kind + "/" + RegionFiles.name(part.chunkX(), part.chunkZ());
    }

    private static boolean inside(Box part, Map<String, Object> entity) {
        Cells.Place at = Cells.Place.of(entity);
        return part.contains(at.x(), at.y(), at.z());
    }

    private Live live(World world, Chunk chunk, Box part) throws IOException {
        StructureManager structures = plugin.getServer().getStructureManager();
        Structure structure = structures.createStructure();
        structure.fill(new Location(world, part.x0(), part.y0(), part.z0()),
                new BlockVector(part.width(), part.height(), part.depth()), false);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        structures.saveStructure(bytes, structure);
        chunk.getEntities(); // waits until they are loaded
        List<Living> around = new ArrayList<>();
        BoundingBox reach = new BoundingBox(part.x0(), part.y0(), part.z0(), part.x1() + 1, part.y1() + 1, part.z1() + 1).expand(HITBOX);
        for (Entity entity : world.getNearbyEntities(reach, entity -> CARRIES_ITSELF.contains(entity.getType())
                && entity.isPersistent())) { // the others are only shown by a plugin, and never saved with the world
            // Some old furniture stands there with no health left. It is real, but without FORCE the server refuses it as dead
            byte[] data = plugin.getServer().getUnsafe().serializeEntity(entity, EntitySerializationFlag.FORCE);
            around.add(new Living(entity, Nbt.read(new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data))))));
        }
        return new Live(bytes.toByteArray(), around.stream().filter(living -> inside(part, living.data())).toList(), around);
    }

    // ---- putting back ----

    private Repair compare(Station station, Box part, Saved saved, Live now) throws IOException {
        Cells live = Cells.live(now.structure(), part);
        Map<Integer, Cells.Cell> blocks = new LinkedHashMap<>();
        Set<Integer> left = new HashSet<>();
        for (int i = 0; i < part.size(); i++) {
            Cells.Cell clean = saved.blocks().at(i);
            Rules.Verdict verdict = Rules.verdict(clean, live.at(i));
            if (verdict == Rules.Verdict.SAME) continue;
            if (station.leaves(part.x(i), part.y(i), part.z(i)) || verdict == Rules.Verdict.LEAVE
                    && !hitbox(i, saved.blocks(), live, saved.all(), furniture -> !otherFurniture(furniture, now))) left.add(i);
            else blocks.put(i, clean);
        }
        List<Map<String, Object>> entities = new ArrayList<>();
        List<Entity> wrong = new ArrayList<>();
        int leftEntities = 0;
        for (Map<String, Object> clean : saved.entities()) {
            if (!CARRIES_ITSELF.contains(type(clean)) || stands(clean, now)) continue;
            Spot spot = spot(clean);
            if (!Rules.comesBack(clean) || left.contains(part.index(spot.x(), spot.y(), spot.z())) || otherFurniture(clean, now)
                    || station.leaves(spot.x(), spot.y(), spot.z())) {
                leftEntities++;
                continue;
            }
            for (Living living : now.entities()) {
                if (samePlace(clean, living.data()) && Rules.comesBack(living.data())) wrong.add(living.entity());
            }
            entities.add(clean);
        }
        Set<Spot> changed = new HashSet<>();
        for (int i : blocks.keySet()) changed.add(new Spot(part.x(i), part.y(i), part.z(i)));
        for (Map<String, Object> entity : entities) changed.add(spot(entity));
        return new Repair(part, Nbt.number(saved.chunk().get("DataVersion")), live, blocks, entities, wrong,
                new Damage(changed, left.size() + leftEntities, false));
    }

    private static EntityType type(Map<String, Object> entity) {
        return EntityType.fromName(entity.get("id").toString().substring("minecraft:".length()));
    }

    /** Whether a frame, painting or piece of furniture hangs or stands where the other one does. */
    private static boolean samePlace(Map<String, Object> one, Map<String, Object> other) {
        return one.get("id").equals(other.get("id")) && Objects.equals(one.get("Facing"), other.get("Facing"))
                && Cells.Place.of(one).near(Cells.Place.of(other), 0.3);
    }

    /** Furniture is the same by its name, a frame only with the same thing in it. */
    private static boolean same(Map<String, Object> one, Map<String, Object> other) {
        return samePlace(one, other) && Objects.equals(Rules.furniture(one), Rules.furniture(other))
                && (Rules.furniture(one) != null || Rules.sameHanging(one, other));
    }

    /** Another piece stands there now, and may belong to a plugin. */
    private static boolean otherFurniture(Map<String, Object> clean, Live now) {
        Cells.Place at = Cells.Place.of(clean);
        return now.around().stream().map(Living::data).anyMatch(data -> Rules.furniture(data) != null
                && !same(clean, data) && at.near(Cells.Place.of(data), 0.9));
    }

    /**
     * Whether this invisible block, which only one side has, belongs to a piece of furniture that comes back: the
     * nearest one of that side. Next to anything else it is somebody else's.
     */
    private static boolean hitbox(int i, Cells with, Cells without, List<Map<String, Object>> entities,
            Predicate<Map<String, Object>> wanted) {
        if (!with.at(i).name().equals("barrier") || !without.at(i).name().endsWith("air")) return false;
        Cells.Place middle = new Cells.Place(with.box.x(i) + 0.5, with.box.y(i) + 0.5, with.box.z(i) + 0.5);
        return entities.stream().filter(entity -> Cells.Place.of(entity).near(middle, HITBOX))
                .min(Comparator.comparingDouble(entity -> Cells.Place.of(entity).distance(middle)))
                .filter(entity -> Rules.furniture(entity) != null && Rules.comesBack(entity)).filter(wanted).isPresent();
    }

    private CompletableFuture<Damage> put(Repair repair, BooleanSupplier goOn) {
        if (repair.damage().changed().isEmpty()) return CompletableFuture.completedFuture(repair.damage());
        return work(() -> structure(repair, repair.blocks(), List.of()).getPalettes().getFirst().getBlocks().iterator(), main)
                .thenCompose(blocks -> blocks(repair, blocks, goOn))
                .thenCompose(done -> work(() -> {
                    if (!done || !goOn.getAsBoolean()) return new Damage(Set.of(), 0, true);
                    entities(repair);
                    return repair.damage();
                }, main));
    }

    private Structure structure(Repair repair, Map<Integer, Cells.Cell> blocks, List<Map<String, Object>> entities)
            throws IOException {
        return plugin.getServer().getStructureManager().loadStructure(new ByteArrayInputStream(
                Cells.structure(repair.dataVersion(), repair.box(), blocks, entities)));
    }

    /** Some blocks now, the rest in the next ticks. Without physics: nothing falls, breaks off or drops. */
    private CompletableFuture<Boolean> blocks(Repair repair, Iterator<BlockState> blocks, BooleanSupplier goOn) {
        return work(() -> {
            if (!goOn.getAsBoolean()) return false;
            Box box = repair.box();
            World world = plugin.getServer().getWorld(MapData.WORLD);
            for (int i = 0; i < BLOCKS_PER_TICK && blocks.hasNext(); i++) {
                BlockState block = blocks.next();
                Location at = new Location(world, box.x0() + block.getX(), box.y0() + block.getY(), box.z0() + block.getZ());
                String seen = repair.live().at(box.index(at.getBlockX(), at.getBlockY(), at.getBlockZ())).name();
                // Somebody may have placed a chest there since the comparison
                if (world.getBlockAt(at).getType().getKey().getKey().equals(seen)) block.copy(at).update(true, false);
            }
            return true;
        }, main).thenCompose(done -> done && blocks.hasNext() ? blocks(repair, blocks, goOn) : CompletableFuture.completedFuture(done));
    }

    private void entities(Repair repair) throws IOException {
        repair.wrong().forEach(Entity::remove);
        if (repair.entities().isEmpty()) return;
        Box box = repair.box();
        structure(repair, Map.of(), repair.entities()).place(
                new Location(plugin.getServer().getWorld(MapData.WORLD), box.x0(), box.y0(), box.z0()),
                true, StructureRotation.NONE, Mirror.NONE, 0, 1, new Random());
    }

    // ---- saving ----

    /** Makes the station as it stands part of the clean copy. The result says how much was saved and what couldn't be. */
    CompletableFuture<Damage> save(Station station, String by, String at, long spare) {
        return queue(() -> work(() -> entities(station), worker).thenCompose(entities -> {
            Map<String, Map<Integer, Map<String, Object>>> changes = new HashMap<>();
            CompletableFuture<Damage> all = CompletableFuture.completedFuture(Damage.NONE);
            for (Box part : station.borders().chunks()) {
                all = all.thenCompose(before -> withChunk(part, entities, (saved, live) -> take(station, part, saved, live, changes),
                        CompletableFuture::completedFuture).thenApply(before::and));
            }
            return all.thenCompose(taken -> work(() -> {
                copies.nothingPlanned();
                if (!changes.isEmpty()) copies.change(changes, by, at, spare);
                return taken;
            }, worker));
        }));
    }

    private Damage take(Station station, Box part, Saved saved, Live now,
            Map<String, Map<Integer, Map<String, Object>>> changes) throws IOException {
        Cells live = Cells.live(now.structure(), part);
        Map<Integer, Cells.Cell> blocks = new LinkedHashMap<>();
        List<Map<String, Object>> around = now.around().stream().map(Living::data).toList();
        int left = 0;
        for (int i = 0; i < part.size(); i++) {
            Cells.Cell clean = saved.blocks().at(i);
            if (Rules.verdict(clean, live.at(i)) == Rules.Verdict.SAME) continue;
            boolean owned = (Rules.owned(clean) || Rules.owned(live.at(i))) && !hitbox(i, saved.blocks(), live, saved.all(), gone -> true)
                    && !hitbox(i, live, saved.blocks(), around, added -> true);
            if (owned || station.leaves(part.x(i), part.y(i), part.z(i))) left++;
            else blocks.put(i, live.at(i));
        }
        Predicate<Map<String, Object>> counts = entity -> {
            Spot spot = spot(entity);
            return Rules.comesBack(entity) && !station.leaves(spot.x(), spot.y(), spot.z());
        };
        List<Map<String, Object>> gone = saved.entities().stream().filter(counts).filter(clean -> !stands(clean, now)).toList();
        List<Map<String, Object>> added = now.entities().stream().map(Living::data).filter(counts)
                .filter(entity -> saved.entities().stream().noneMatch(clean -> same(clean, entity))).toList();

        int index = RegionFiles.index(part.chunkX(), part.chunkZ());
        Set<Spot> changed = new HashSet<>();
        if (!blocks.isEmpty()) {
            Cells.change(saved.chunk(), part, blocks);
            changes.computeIfAbsent(file("region", part), file -> new HashMap<>()).put(index, saved.chunk());
            for (int i : blocks.keySet()) changed.add(new Spot(part.x(i), part.y(i), part.z(i)));
        }
        if (!gone.isEmpty() || !added.isEmpty()) {
            Map<String, Object> chunk = chunk("entities", part);
            if (chunk == null) {
                chunk = new LinkedHashMap<>(Map.of("DataVersion", saved.chunk().get("DataVersion"),
                        "Position", IntBuffer.wrap(new int[] {part.chunkX(), part.chunkZ()})));
            }
            List<Map<String, Object>> entities = new ArrayList<>(Nbt.maps(chunk.get("Entities")));
            entities.removeAll(gone);
            for (Map<String, Object> entity : added) {
                entity.remove("DataVersion");
                entities.add(entity);
            }
            chunk.put("Entities", entities);
            changes.computeIfAbsent(file("entities", part), file -> new HashMap<>()).put(index, chunk);
            Stream.concat(gone.stream(), added.stream()).forEach(entity -> changed.add(spot(entity)));
        }
        return new Damage(changed, left, false);
    }

    private static boolean stands(Map<String, Object> clean, Live now) {
        return now.entities().stream().anyMatch(living -> same(clean, living.data()));
    }

    private static Spot spot(Map<String, Object> entity) {
        Cells.Place at = Cells.Place.of(entity);
        return new Spot(at.blockX(), at.blockY(), at.blockZ());
    }
}
