package net.tfminecraft.tfmccore.tutorial;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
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

    private RegionFiles() {}

    /** The chunk's place in the region file it belongs to. */
    static int index(int chunkX, int chunkZ) {
        return (chunkX & 31) + (chunkZ & 31) * 32;
    }

    static String name(int chunkX, int chunkZ) {
        return "r." + (chunkX >> 5) + "." + (chunkZ >> 5) + ".mca";
    }

    /** One chunk, or null when the file has none there. */
    static Map<String, Object> chunk(Path file, int index) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(index * 4L);
            int place = in.readInt();
            if (place == 0) return null;
            in.seek((place >>> 8) * (long) SECTOR);
            byte[] packed = new byte[in.readInt() - 1];
            byte how = in.readByte();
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
                chunk = new byte[4 + old.getInt(start)];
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
            Map<String, Object> chunk = chunk(from, index);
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
