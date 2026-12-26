package net.tfminecraft.tfmccore.tutorial;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.IntBuffer;
import java.util.ArrayList;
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

    private record Saved(Map<String, Object> chunk, Cells blocks, List<Map<String, Object>> entities) {}

    private record Living(Entity entity, Map<String, Object> data) {}

    private record Live(byte[] structure, List<Living> entities) {}

    private record Repair(Box box, int dataVersion, Map<Integer, Cells.Cell> blocks, List<Map<String, Object>> entities,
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
        return queue(() -> {
            CompletableFuture<Damage> all = CompletableFuture.completedFuture(Damage.NONE);
            for (Box part : station.borders().chunks()) {
                all = all.thenCompose(before -> before.stopped() ? CompletableFuture.completedFuture(before)
                        : withChunk(part, (saved, live) -> compare(station, part, saved, live), step).thenApply(before::and));
            }
            return all;
        });
    }

    private interface Comparison<T> {
        T compare(Saved saved, Live live) throws IOException;
    }

    /** Reads both sides of one chunk, compares them on the worker and hands the result on, with the chunk kept loaded. */
    private <T, R> CompletableFuture<R> withChunk(Box part, Comparison<T> comparison, Function<T, CompletableFuture<R>> then) {
        World world = plugin.getServer().getWorld(MapData.WORLD);
        return work(() -> saved(part), worker)
                .thenComposeAsync(saved -> world.getChunkAtAsync(part.chunkX(), part.chunkZ()).thenCompose(chunk -> {
                    chunk.addPluginChunkTicket(plugin);
                    return work(() -> live(world, chunk, part), main)
                            .thenCompose(live -> work(() -> comparison.compare(saved, live), worker))
                            .thenCompose(then)
                            .whenCompleteAsync((done, failed) -> chunk.removePluginChunkTicket(plugin), main);
                }), main);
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

    private Saved saved(Box part) throws IOException {
        Map<String, Object> chunk = chunk("region", part);
        if (chunk == null) throw new Refused("the clean copy has no blocks there");
        List<Map<String, Object>> entities = Nbt.maps(Nbt.map(chunk("entities", part)).get("Entities")).stream()
                .filter(entity -> inside(part, entity) && !Rules.dead(entity)).toList();
        return new Saved(chunk, Cells.saved(chunk, part), entities);
    }

    private Map<String, Object> chunk(String kind, Box part) throws IOException {
        return RegionFiles.chunk(copies.file(file(kind, part)), RegionFiles.index(part.chunkX(), part.chunkZ()));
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
        List<Living> entities = new ArrayList<>();
        for (Entity entity : chunk.getEntities()) {
            Location at = entity.getLocation();
            if (!CARRIES_ITSELF.contains(entity.getType()) || !part.contains(at.getX(), at.getY(), at.getZ())) continue;
            byte[] data = plugin.getServer().getUnsafe().serializeEntity(entity);
            entities.add(new Living(entity, Nbt.read(new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data))))));
        }
        return new Live(bytes.toByteArray(), entities);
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
            if (verdict == Rules.Verdict.LEAVE || station.leaves(part.x(i), part.y(i), part.z(i))) left.add(i);
            else blocks.put(i, clean);
        }
        List<Map<String, Object>> entities = new ArrayList<>();
        List<Entity> wrong = new ArrayList<>();
        int leftEntities = 0;
        for (Map<String, Object> clean : saved.entities()) {
            if (!CARRIES_ITSELF.contains(type(clean)) || stands(clean, now)) continue;
            Spot spot = spot(clean);
            int block = part.index(spot.x(), spot.y(), spot.z());
            // A piece of furniture comes back with its hitbox, which counts as someone else's until then
            Set<Integer> hitbox = hitbox(clean, saved.blocks(), live, left);
            if (!Rules.comesBack(clean) || left.contains(block) && !hitbox.contains(block) || otherFurniture(clean, now)
                    || station.leaves(spot.x(), spot.y(), spot.z())) {
                leftEntities++;
                continue;
            }
            for (int i : hitbox) blocks.put(i, saved.blocks().at(i));
            left.removeAll(hitbox);
            for (Living living : now.entities()) if (samePlace(clean, living.data())) wrong.add(living.entity());
            entities.add(clean);
        }
        Set<Spot> changed = new HashSet<>();
        for (int i : blocks.keySet()) changed.add(new Spot(part.x(i), part.y(i), part.z(i)));
        for (Map<String, Object> entity : entities) changed.add(spot(entity));
        return new Repair(part, Nbt.number(saved.chunk().get("DataVersion")), blocks, entities, wrong,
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
        return now.entities().stream().map(Living::data)
                .anyMatch(data -> Rules.furniture(data) != null && at.near(Cells.Place.of(data), 0.9));
    }

    /** The invisible blocks of a piece of furniture that only one side has, where the other side has nothing. */
    private static Set<Integer> hitbox(Map<String, Object> furniture, Cells with, Cells without, Set<Integer> left) {
        Set<Integer> hitbox = new HashSet<>();
        if (Rules.furniture(furniture) == null) return hitbox;
        Cells.Place at = Cells.Place.of(furniture);
        for (int i : left) {
            Cells.Place middle = new Cells.Place(with.box.x(i) + 0.5, with.box.y(i) + 0.5, with.box.z(i) + 0.5);
            if (with.at(i).name().equals("barrier") && without.at(i).name().endsWith("air") && at.near(middle, HITBOX)) hitbox.add(i);
        }
        return hitbox;
    }

    private CompletableFuture<Damage> put(Repair repair, BooleanSupplier goOn) {
        if (repair.damage().changed().isEmpty()) return CompletableFuture.completedFuture(repair.damage());
        return work(() -> structure(repair, repair.blocks(), List.of()).getPalettes().getFirst().getBlocks().iterator(), main)
                .thenCompose(blocks -> blocks(repair.box(), blocks, goOn))
                .thenCompose(done -> work(() -> {
                    if (done) entities(repair);
                    return done ? repair.damage() : new Damage(Set.of(), 0, true);
                }, main));
    }

    private Structure structure(Repair repair, Map<Integer, Cells.Cell> blocks, List<Map<String, Object>> entities)
            throws IOException {
        return plugin.getServer().getStructureManager().loadStructure(new ByteArrayInputStream(
                Cells.structure(repair.dataVersion(), repair.box(), blocks, entities)));
    }

    /** Some blocks now, the rest in the next ticks. Without physics: nothing falls, breaks off or drops. */
    private CompletableFuture<Boolean> blocks(Box box, Iterator<BlockState> blocks, BooleanSupplier goOn) {
        return work(() -> {
            if (!goOn.getAsBoolean()) return false;
            World world = plugin.getServer().getWorld(MapData.WORLD);
            for (int i = 0; i < BLOCKS_PER_TICK && blocks.hasNext(); i++) {
                BlockState block = blocks.next();
                block.copy(new Location(world, box.x0() + block.getX(), box.y0() + block.getY(), box.z0() + block.getZ()))
                        .update(true, false);
            }
            return true;
        }, main).thenCompose(done -> done && blocks.hasNext() ? blocks(box, blocks, goOn) : CompletableFuture.completedFuture(done));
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
        return queue(() -> {
            Map<String, Map<Integer, Map<String, Object>>> changes = new HashMap<>();
            CompletableFuture<Damage> all = CompletableFuture.completedFuture(Damage.NONE);
            for (Box part : station.borders().chunks()) {
                all = all.thenCompose(before -> withChunk(part, (saved, live) -> take(station, part, saved, live, changes),
                        CompletableFuture::completedFuture).thenApply(before::and));
            }
            return all.thenCompose(taken -> work(() -> {
                if (!changes.isEmpty()) copies.change(changes, by, at, spare);
                return taken;
            }, worker));
        });
    }

    private Damage take(Station station, Box part, Saved saved, Live now,
            Map<String, Map<Integer, Map<String, Object>>> changes) throws IOException {
        Cells live = Cells.live(now.structure(), part);
        Map<Integer, Cells.Cell> blocks = new LinkedHashMap<>();
        Set<Integer> left = new HashSet<>();
        for (int i = 0; i < part.size(); i++) {
            Cells.Cell clean = saved.blocks().at(i);
            if (Rules.verdict(clean, live.at(i)) == Rules.Verdict.SAME) continue;
            boolean owned = Rules.owned(clean) || Rules.owned(live.at(i));
            if (owned || station.leaves(part.x(i), part.y(i), part.z(i))) left.add(i);
            else blocks.put(i, live.at(i));
        }
        List<Map<String, Object>> gone = saved.entities().stream().filter(clean -> Rules.comesBack(clean) && !stands(clean, now)).toList();
        List<Map<String, Object>> added = now.entities().stream().map(Living::data)
                .filter(entity -> Rules.comesBack(entity) && saved.entities().stream().noneMatch(clean -> same(clean, entity))).toList();
        Set<Integer> hitboxes = new HashSet<>();
        for (Map<String, Object> furniture : gone) hitboxes.addAll(hitbox(furniture, saved.blocks(), live, left));
        for (Map<String, Object> furniture : added) hitboxes.addAll(hitbox(furniture, live, saved.blocks(), left));
        for (int i : hitboxes) blocks.put(i, live.at(i));
        left.removeAll(hitboxes);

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
        return new Damage(changed, left.size(), false);
    }

    private static boolean stands(Map<String, Object> clean, Live now) {
        return now.entities().stream().anyMatch(living -> same(clean, living.data()));
    }

    private static Spot spot(Map<String, Object> entity) {
        Cells.Place at = Cells.Place.of(entity);
        return new Spot((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
    }
}
