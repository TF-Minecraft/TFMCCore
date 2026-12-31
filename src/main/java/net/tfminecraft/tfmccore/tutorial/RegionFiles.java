package net.tfminecraft.tfmccore.tutorial;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Reads single chunks out of a saved map file, and makes a new file with some chunks changed. Only for the files of a
 * clean copy: the ones of the running world belong to the server.
 */
final class RegionFiles {
    private static final int SECTOR = 4096;
    private static final int CHUNKS = 1024;
    private static final byte DEFLATE = 2;
    private static final Set<Object> ON_THE_GROUND = Set.of("minecraft:item", "minecraft:experience_orb");
    private static final String TEMP_CHEST_KEY = "tfmccore:tutorial_chest";

    private RegionFiles() {}

    /** The chunk's place in the region file it belongs to. */
    static int index(int chunkX, int chunkZ) {
        return (chunkX & 31) + (chunkZ & 31) * 32;
    }

    static String name(int chunkX, int chunkZ) {
        return "r." + (chunkX >> 5) + "." + (chunkZ >> 5) + ".mca";
    }

    /** One chunk, or null when the file has none there or when {@code skipExternal} is true and the chunk is external (.mcc). */
    private static Map<String, Object> chunk(Path file, int index, boolean skipExternal) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(index * 4L);
            int place = in.readInt();
            if (place == 0) return null;
            long offset = (place >>> 8) * (long) SECTOR;
            if (offset < 2L * SECTOR || offset + 5 > in.length()) throw new IOException("chunk " + index + " is damaged");
            in.seek(offset);
            int len = in.readInt();
            byte how = in.readByte();
            if (skipExternal && (how & 0x80) != 0) return null;
            if (len < 1 || offset + 4L + len > in.length()) throw new IOException("chunk " + index + " is damaged");
            byte[] packed = new byte[len - 1];
            in.readFully(packed);
            ByteArrayInputStream bytes = new ByteArrayInputStream(packed);
            InputStream plain = switch (how) {
                case 1 -> new GZIPInputStream(bytes);
                case DEFLATE -> new InflaterInputStream(bytes);
                default -> throw new IOException("chunk packed in a way that can't be read: " + how);
            };
            return Nbt.read(new DataInputStream(new BufferedInputStream(plain)));
        }
    }

    /** One chunk, or null when the file has none there. */
    static Map<String, Object> chunk(Path file, int index) throws IOException {
        return chunk(file, index, false);
    }

    /** Writes the file again with these chunks in place of its own. All others are copied as they are. {@code from} may be null. */
    static void replace(Path from, Path to, Map<Integer, Map<String, Object>> chunks) throws IOException {
        ByteBuffer old = ByteBuffer.wrap(from == null ? new byte[2 * SECTOR] : Files.readAllBytes(from));
        ByteBuffer places = ByteBuffer.allocate(SECTOR);
        ByteArrayOutputStream body = new ByteArrayOutputStream(old.capacity());
        for (int index = 0; index < CHUNKS; index++) {
            byte[] chunk;
            if (chunks.containsKey(index)) {
                chunk = pack(chunks.get(index));
            } else {
                int place = old.getInt(index * 4);
                if (place == 0) continue;
                int start = (place >>> 8) * SECTOR;
                if (start < 2 * SECTOR || start + 4 > old.capacity()) throw new IOException("chunk " + index + " is damaged");
                int len = old.getInt(start);
                if (len < 0 || start + 4 + len > old.capacity()) throw new IOException("chunk " + index + " is damaged");
                chunk = new byte[4 + len];
                old.get(start, chunk);
            }
            int sectors = (chunk.length + SECTOR - 1) / SECTOR;
            if (sectors > 255) throw new IOException("chunk " + index + " is too large");
            places.putInt(index * 4, (body.size() / SECTOR + 2) << 8 | sectors);
            body.write(chunk);
            body.write(new byte[sectors * SECTOR - chunk.length]);
        }
        try (var out = Files.newOutputStream(to)) {
            out.write(places.array());
            out.write(old.array(), SECTOR, SECTOR); // when each chunk was saved
            body.writeTo(out);
        }
    }

    /**
     * Writes a file with entities again without the items and experience that lie on the ground.
     *
     * @return whether there was any; without it nothing is written
     */
    static boolean sweep(Path from, Path to) throws IOException {
        Map<Integer, Map<String, Object>> swept = new HashMap<>();
        if (Files.size(from) < 2 * SECTOR) return false; // the server makes empty ones
        for (int index = 0; index < CHUNKS; index++) {
            Map<String, Object> chunk = chunk(from, index, true);
            List<Map<String, Object>> all = chunk == null ? List.of() : Nbt.maps(chunk.get("Entities"));
            List<Map<String, Object>> kept = all.stream().filter(entity -> !ON_THE_GROUND.contains(entity.get("id"))).toList();
            if (kept.size() == all.size()) continue;
            chunk.put("Entities", kept);
            swept.put(index, chunk);
        }
        if (swept.isEmpty()) return false;
        Files.createDirectories(to.getParent());
        replace(from, to, swept);
        return true;
    }

    /**
     * Clears the contents of any placed temporary tutorial chests in a terrain region file so a clean copy can never
     * duplicate their contents across resets.
     *
     * @return whether any temporary chest had contents cleared; without it nothing is written
     */
    @SuppressWarnings("unchecked")
    static boolean sweepTemporaryChests(Path from, Path to) throws IOException {
        Map<Integer, Map<String, Object>> swept = new HashMap<>();
        if (Files.size(from) < 2 * SECTOR) return false;
        for (int index = 0; index < CHUNKS; index++) {
            Map<String, Object> chunk = chunk(from, index, true);
            if (chunk == null) continue;
            if (stripTempChests(chunk)) swept.put(index, chunk);
        }
        if (swept.isEmpty()) return false;
        Files.createDirectories(to.getParent());
        replace(from, to, swept);
        return true;
    }

    /** Sweeps an external {@code .mcc} chunk file for dropped items (when {@code entities}) or temporary chest contents. */
    static boolean sweepExternal(Path from, Path to, boolean entities) throws IOException {
        byte[] raw = Files.readAllBytes(from);
        if (raw.length == 0) return false;
        boolean gzip = raw.length >= 2 && raw[0] == (byte) 0x1f && raw[1] == (byte) 0x8b;
        InputStream in = gzip ? new GZIPInputStream(new ByteArrayInputStream(raw)) : new InflaterInputStream(new ByteArrayInputStream(raw));
        Map<String, Object> chunk = Nbt.read(new DataInputStream(new BufferedInputStream(in)));
        boolean changed;
        if (entities) {
            List<Map<String, Object>> all = Nbt.maps(chunk.get("Entities"));
            List<Map<String, Object>> kept = all.stream().filter(e -> !ON_THE_GROUND.contains(e.get("id"))).toList();
            changed = kept.size() != all.size();
            if (changed) chunk.put("Entities", kept);
        } else {
            changed = stripTempChests(chunk);
        }
        if (!changed) return false;
        Files.createDirectories(to.getParent());
        OutputStream compressed = gzip ? new GZIPOutputStream(Files.newOutputStream(to)) : new DeflaterOutputStream(Files.newOutputStream(to));
        try (DataOutputStream out = new DataOutputStream(compressed)) {
            Nbt.write(out, chunk);
        }
        return true;
    }

    static boolean isTemporaryChest(Map<String, Object> blockEntity) {
        Object bukkit = blockEntity.get("PublicBukkitValues");
        return bukkit instanceof Map<?, ?> values && values.containsKey(TEMP_CHEST_KEY);
    }

    private static boolean stripTempChests(Map<String, Object> chunk) {
        List<Map<String, Object>> blockEntities = Nbt.maps(chunk.get("block_entities"));
        boolean changed = false;
        for (Map<String, Object> be : blockEntities) {
            if (!isTemporaryChest(be)) continue;
            List<Map<String, Object>> items = Nbt.maps(be.get("Items"));
            if (!items.isEmpty()) {
                be.put("Items", List.of());
                changed = true;
            }
        }
        return changed;
    }

    private static byte[] pack(Map<String, Object> chunk) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        packed.write(new byte[4]);
        packed.write(DEFLATE);
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(packed))) {
            Nbt.write(out, chunk);
        }
        byte[] bytes = packed.toByteArray();
        ByteBuffer.wrap(bytes).putInt(bytes.length - 4);
        return bytes;
    }
}
