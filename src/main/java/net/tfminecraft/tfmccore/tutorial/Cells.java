package net.tfminecraft.tfmccore.tutorial;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The blocks inside one chunk's part of a station, read from a clean copy or from the running world.
 *
 * <p>The running world hands its blocks over as a vanilla structure, and takes them back as one. So the server itself
 * turns a saved chest or sign into a real one, and nothing here has to know what is inside them.
 */
final class Cells {
    /** A block with its state, and what a chest, sign or the like holds. {@code data} is empty for all others. */
    record Cell(Map<String, Object> state, Map<String, Object> data) {
        /** Without {@code minecraft:}. */
        String name() {
            return state.get("Name").toString().substring("minecraft:".length());
        }
    }

    private static final int SECTION = 4096;
    private static final Map<String, Object> AIR = Map.of("Name", "minecraft:air");

    final Box box;
    private final Cell[] cells;

    private Cells(Box box) {
        this.box = box;
        this.cells = new Cell[box.size()];
        Arrays.fill(cells, new Cell(AIR, Map.of()));
    }

    Cell at(int index) {
        return cells[index];
    }

    // ---- a saved chunk ----

    static Cells saved(Map<String, Object> chunk, Box box) {
        Cells cells = new Cells(box);
        for (Map<String, Object> section : Nbt.maps(chunk.get("sections"))) {
            int bottom = Nbt.number(section.get("Y")) * 16;
            if (bottom + 15 < box.y0() || bottom > box.y1() || !section.containsKey("block_states")) continue;
            Map<String, Object> states = Nbt.map(section.get("block_states"));
            List<Cell> palette = Nbt.maps(states.get("palette")).stream().map(state -> new Cell(state, Map.of())).toList();
            int[] blocks = unpack((LongBuffer) states.get("data"), palette.size());
            for (int y = Math.max(bottom, box.y0()); y <= Math.min(bottom + 15, box.y1()); y++) {
                for (int z = box.z0(); z <= box.z1(); z++) {
                    for (int x = box.x0(); x <= box.x1(); x++) {
                        cells.cells[box.index(x, y, z)] = palette.get(blocks[inSection(x, y, z)]);
                    }
                }
            }
        }
        for (Map<String, Object> data : Nbt.maps(chunk.get("block_entities"))) {
            int x = Nbt.number(data.get("x"));
            int y = Nbt.number(data.get("y"));
            int z = Nbt.number(data.get("z"));
            if (!box.contains(x, y, z)) continue;
            Map<String, Object> own = new LinkedHashMap<>(data);
            own.keySet().removeAll(List.of("x", "y", "z", "keepPacked"));
            int index = box.index(x, y, z);
            cells.cells[index] = new Cell(cells.cells[index].state(), own);
        }
        return cells;
    }

    /** Puts these blocks into a saved chunk. The server works out light and heights again when it loads it. */
    static void change(Map<String, Object> chunk, Box box, Map<Integer, Cell> changes) throws IOException {
        Map<Integer, Map<Integer, Cell>> sections = new HashMap<>();
        changes.forEach((index, cell) -> sections.computeIfAbsent(box.y(index) >> 4, y -> new HashMap<>())
                .put(inSection(box.x(index), box.y(index), box.z(index)), cell));
        for (Map<String, Object> section : Nbt.maps(chunk.get("sections"))) {
            Map<Integer, Cell> own = sections.remove(Nbt.number(section.get("Y")));
            if (own == null) continue;
            Map<String, Object> states = Nbt.map(section.get("block_states"));
            List<Map<String, Object>> palette = new ArrayList<>(Nbt.maps(states.get("palette")));
            int[] blocks = unpack((LongBuffer) states.get("data"), palette.size());
            own.forEach((block, cell) -> {
                if (!palette.contains(cell.state())) palette.add(cell.state());
                blocks[block] = palette.indexOf(cell.state());
            });
            states.put("palette", palette);
            if (palette.size() > 1) states.put("data", pack(blocks, palette.size()));
        }
        if (!sections.isEmpty()) throw new IOException("the clean copy has no room for blocks at this height");
        List<Map<String, Object>> data = new ArrayList<>(Nbt.maps(chunk.get("block_entities")));
        data.removeIf(old -> {
            int x = Nbt.number(old.get("x"));
            int y = Nbt.number(old.get("y"));
            int z = Nbt.number(old.get("z"));
            return box.contains(x, y, z) && changes.containsKey(box.index(x, y, z));
        });
        changes.forEach((index, cell) -> {
            if (cell.data().isEmpty()) return;
            Map<String, Object> own = new LinkedHashMap<>(cell.data());
            own.put("x", box.x(index));
            own.put("y", box.y(index));
            own.put("z", box.z(index));
            own.put("keepPacked", (byte) 0);
            data.add(own);
        });
        chunk.put("block_entities", data);
        chunk.remove("Heightmaps");
        chunk.remove("isLightOn");
    }

    private static int inSection(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    private static int bits(int palette) {
        return Math.max(4, 32 - Integer.numberOfLeadingZeros(palette - 1));
    }

    /** Which of the section's kinds of blocks stands where. A section of one kind has no list. */
    private static int[] unpack(LongBuffer data, int palette) {
        int[] blocks = new int[SECTION];
        if (data == null) return blocks;
        int bits = bits(palette);
        int each = 64 / bits;
        for (int i = 0; i < SECTION; i++) blocks[i] = (int) (data.get(i / each) >>> i % each * bits) & (1 << bits) - 1;
        return blocks;
    }

    private static LongBuffer pack(int[] blocks, int palette) {
        int bits = bits(palette);
        int each = 64 / bits;
        long[] data = new long[(SECTION + each - 1) / each];
        for (int i = 0; i < SECTION; i++) data[i / each] |= (long) blocks[i] << i % each * bits;
        return LongBuffer.wrap(data);
    }

    // ---- a structure of the running world ----

    /** From what the server saved a structure of exactly this box as. */
    static Cells live(byte[] structure, Box box) throws IOException {
        Map<String, Object> read = Nbt.read(new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(structure))));
        List<Map<String, Object>> palette = Nbt.maps(read.get("palette"));
        Cells cells = new Cells(box);
        for (Map<String, Object> block : Nbt.maps(read.get("blocks"))) {
            List<?> at = (List<?>) block.get("pos");
            cells.cells[box.index(box.x0() + Nbt.number(at.get(0)), box.y0() + Nbt.number(at.get(1)),
                    box.z0() + Nbt.number(at.get(2)))] =
                            new Cell(palette.get(Nbt.number(block.get("state"))), Nbt.map(block.get("nbt")));
        }
        return cells;
    }

    /** A structure with only these blocks and entities, for the server to read. */
    static byte[] structure(int dataVersion, Box box, Map<Integer, Cell> blocks, List<Map<String, Object>> entities)
            throws IOException {
        List<Object> palette = new ArrayList<>();
        List<Object> places = new ArrayList<>();
        blocks.forEach((index, cell) -> {
            if (!palette.contains(cell.state())) palette.add(cell.state());
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("pos", List.of(box.x(index) - box.x0(), box.y(index) - box.y0(), box.z(index) - box.z0()));
            block.put("state", palette.indexOf(cell.state()));
            if (!cell.data().isEmpty()) block.put("nbt", cell.data());
            places.add(block);
        });
        List<Object> inside = new ArrayList<>();
        for (Map<String, Object> entity : entities) {
            Place at = Place.of(entity);
            inside.add(Map.of("pos", List.of(at.x() - box.x0(), at.y() - box.y0(), at.z() - box.z0()),
                    "blockPos", List.of(at.blockX() - box.x0(), at.blockY() - box.y0(), at.blockZ() - box.z0()),
                    "nbt", entity));
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            Nbt.write(out, Map.of("DataVersion", dataVersion, "size", List.of(box.width(), box.height(), box.depth()),
                    "palette", palette, "blocks", places, "entities", inside));
        }
        return bytes.toByteArray();
    }

    /** Where a saved entity stands. */
    record Place(double x, double y, double z) {
        static Place of(Map<String, Object> entity) {
            List<?> at = (List<?>) entity.get("Pos");
            return new Place((Double) at.get(0), (Double) at.get(1), (Double) at.get(2));
        }

        int blockX() {
            return (int) Math.floor(x);
        }

        int blockY() {
            return (int) Math.floor(y);
        }

        int blockZ() {
            return (int) Math.floor(z);
        }

        double distance(Place other) {
            return Math.sqrt(Math.pow(x - other.x, 2) + Math.pow(y - other.y, 2) + Math.pow(z - other.z, 2));
        }

        boolean near(Place other, double by) {
            return Math.abs(x - other.x) < by && Math.abs(y - other.y) < by && Math.abs(z - other.z) < by;
        }
    }
}
