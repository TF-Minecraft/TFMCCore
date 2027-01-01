package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reading and changing saved chunks, and what a repair may touch. */
class MapFilesTest {
  @TempDir Path directory;

  private static byte[] bytes(Map<String, Object> value) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    Nbt.write(new DataOutputStream(bytes), value);
    return bytes.toByteArray();
  }

  private static Map<String, Object> read(byte[] bytes) throws IOException {
    return Nbt.read(new DataInputStream(new ByteArrayInputStream(bytes)));
  }

  // ---- the format ----

  @Test
  void everyKindOfValueIsReadAsItWasWritten() throws IOException {
    Map<String, Object> all = new LinkedHashMap<>();
    all.put("byte", (byte) 1);
    all.put("short", (short) 2);
    all.put("int", 3);
    all.put("long", 4L);
    all.put("float", 5.5f);
    all.put("double", 6.5);
    all.put("bytes", ByteBuffer.wrap(new byte[] {7, 8}));
    all.put("text", "nine");
    all.put("list", List.of("a", "b"));
    all.put("empty", List.of());
    all.put("inside", Map.of("deep", List.of(Map.of("x", 1))));
    all.put("ints", IntBuffer.wrap(new int[] {10, 11}));
    all.put("longs", LongBuffer.wrap(new long[] {12, 13}));
    assertEquals(all, read(bytes(all)));
  }

  @Test
  void whatIsNotMinecraftDataIsRefused() {
    assertThrows(IOException.class, () -> read(new byte[] {1, 0, 0}));
    assertThrows(IOException.class, () -> read(new byte[] {10, 0, 0, 99, 0, 0}));
    assertThrows(IOException.class, () -> bytes(Map.of("x", new Object())));
  }

  // ---- region files ----

  private Path region(Map<Integer, Map<String, Object>> chunks) throws IOException {
    Path empty = Files.write(directory.resolve("empty.mca"), new byte[8192]);
    Path file = directory.resolve("r.0.0.mca");
    RegionFiles.replace(empty, file, chunks);
    return file;
  }

  @Test
  void oneChunkIsReplacedAndTheOthersStayAsTheyWere() throws IOException {
    Path file = region(Map.of(0, Map.of("a", "one"), 1023, Map.of("a", "last"), 40, Map.of("a", "old")));
    byte[] before = Files.readAllBytes(file);
    before[4096 + 160] = 77; // when chunk 40 was saved
    Files.write(file, before);
    long[] much = new java.util.Random(1).longs(2000).toArray();
    Path changed = directory.resolve("changed.mca");
    RegionFiles.replace(file, changed, Map.of(40, Map.of("a", LongBuffer.wrap(much))));
    assertEquals(Map.of("a", "one"), RegionFiles.chunk(changed, 0));
    assertEquals(Map.of("a", "last"), RegionFiles.chunk(changed, 1023));
    assertEquals(Map.of("a", LongBuffer.wrap(much)), RegionFiles.chunk(changed, 40));
    assertNull(RegionFiles.chunk(changed, 5));
    assertEquals(77, Files.readAllBytes(changed)[4096 + 160]);
    assertEquals(0, Files.size(changed) % 4096);

    long[] huge = new java.util.Random(1).longs(140_000).toArray();
    assertThrows(IOException.class, () -> RegionFiles.replace(file, changed, Map.of(1, Map.of("a", LongBuffer.wrap(huge)))));
  }

  @Test
  void whatLiesOnTheGroundIsSweptOutAndTheRestStays() throws IOException {
    Map<String, Object> frame = Map.of("id", "minecraft:item_frame"), sign = Map.of("id", "minecraft:item"), experience = Map.of("id", "minecraft:experience_orb");
    Path file = region(Map.of(0, Map.of("Entities", List.of(frame, sign)), 3, Map.of("Entities", List.of(experience), "a", "x"),
        7, Map.of("Entities", List.of(frame)), 9, Map.of("a", "no entities")));
    Path swept = directory.resolve("new/swept.mca");
    assertTrue(RegionFiles.sweep(file, swept));
    assertEquals(Map.of("Entities", List.of(frame)), RegionFiles.chunk(swept, 0));
    assertEquals(Map.of("Entities", List.of(), "a", "x"), RegionFiles.chunk(swept, 3));
    assertEquals(Map.of("Entities", List.of(frame)), RegionFiles.chunk(swept, 7));
    assertEquals(Map.of("a", "no entities"), RegionFiles.chunk(swept, 9));
    Path again = directory.resolve("again.mca");
    assertFalse(RegionFiles.sweep(swept, again));
    assertFalse(RegionFiles.sweep(Files.write(directory.resolve("none.mca"), new byte[0]), again));
    assertFalse(Files.exists(again));
  }

  @Test
  void chunksPackedTheOlderWayAreReadAndUnknownOnesRefused() throws IOException {
    ByteArrayOutputStream packed = new ByteArrayOutputStream();
    try (var out = new GZIPOutputStream(packed)) {
      out.write(bytes(Map.of("a", "gzip")));
    }
    ByteBuffer file = ByteBuffer.allocate(3 * 4096);
    file.putInt(0, 2 << 8 | 1).putInt(8192, packed.size() + 1).put(8196, (byte) 1).put(8197, packed.toByteArray());
    Path path = Files.write(directory.resolve("old.mca"), file.array());
    assertEquals(Map.of("a", "gzip"), RegionFiles.chunk(path, 0));
    file.put(8196, (byte) 9);
    Files.write(path, file.array());
    assertThrows(IOException.class, () -> RegionFiles.chunk(path, 0));
    file.put(8196, (byte) (128 | 2));
    Files.write(path, file.array());
    assertFalse(RegionFiles.sweep(path, directory.resolve("ext.mca")));
  }

  @Test
  void temporaryChestsHaveTheirItemsClearedOnCleanSave() throws IOException {
    Map<String, Object> item = Map.of("id", "minecraft:diamond", "count", (byte) 4);
    Map<String, Object> tempChest = new java.util.LinkedHashMap<>(Map.of(
        "id", "minecraft:chest",
        "PublicBukkitValues", Map.of("tfmccore:tutorial_chest", (byte) 1),
        "Items", List.of(item)));
    Map<String, Object> normalChest = new java.util.LinkedHashMap<>(Map.of(
        "id", "minecraft:chest",
        "Items", List.of(item)));
    Path file = region(Map.of(0, Map.of("block_entities", List.of(tempChest, normalChest))));
    Path swept = directory.resolve("new/chests.mca");
    assertTrue(RegionFiles.sweepTemporaryChests(file, swept));
    List<Map<String, Object>> bes = Nbt.maps(RegionFiles.chunk(swept, 0).get("block_entities"));
    assertEquals(List.of(), Nbt.maps(bes.get(0).get("Items")));
    assertEquals(List.of(item), Nbt.maps(bes.get(1).get("Items")));
    assertFalse(RegionFiles.sweepTemporaryChests(swept, directory.resolve("chests2.mca")));
  }

  @Test
  void externalMccChunksAreSweptForDropsAndTemporaryChests() throws IOException {
    Map<String, Object> frame = Map.of("id", "minecraft:item_frame"), sign = Map.of("id", "minecraft:item");
    Path entMcc = directory.resolve("c.0.0.mcc");
    try (var out = new java.io.DataOutputStream(new java.util.zip.DeflaterOutputStream(Files.newOutputStream(entMcc)))) {
      Nbt.write(out, Map.of("Entities", List.of(frame, sign)));
    }
    Path entOut = directory.resolve("out/c.0.0.mcc");
    assertTrue(RegionFiles.sweepExternal(entMcc, entOut, true));
    assertFalse(RegionFiles.sweepExternal(entOut, directory.resolve("out/c.0.0b.mcc"), true));

    Map<String, Object> item = Map.of("id", "minecraft:diamond", "count", (byte) 2);
    Map<String, Object> tempChest = new java.util.LinkedHashMap<>(Map.of(
        "id", "minecraft:chest",
        "PublicBukkitValues", Map.of("tfmccore:tutorial_chest", (byte) 1),
        "Items", List.of(item)));
    Path regMcc = directory.resolve("c.1.0.mcc");
    try (var out = new java.io.DataOutputStream(new GZIPOutputStream(Files.newOutputStream(regMcc)))) {
      Nbt.write(out, Map.of("block_entities", List.of(tempChest)));
    }
    Path regOut = directory.resolve("out/c.1.0.mcc");
    assertTrue(RegionFiles.sweepExternal(regMcc, regOut, false));
    assertFalse(RegionFiles.sweepExternal(regOut, directory.resolve("out/c.1.0b.mcc"), false));
    assertFalse(RegionFiles.sweepExternal(Files.write(directory.resolve("empty.mcc"), new byte[0]), regOut, true));
  }

  @Test
  void aChunkHasOnePlaceInOneFile() {
    assertEquals("r.0.0.mca", RegionFiles.name(8, 25));
    assertEquals("r.-1.1.mca", RegionFiles.name(-1, 32));
    assertEquals(8 + 25 * 32, RegionFiles.index(8, 25));
    assertEquals(31, RegionFiles.index(-1, 32));
  }

  // ---- borders ----

  @Test
  void aBoxKnowsItsBlocksAndChunks() {
    Box box = Box.parse(" 14 0 -2, 17 1 1 ");
    assertEquals(new Box(14, 0, -2, 17, 1, 1), box);
    assertEquals(32, box.size());
    for (int i = 0; i < box.size(); i++) assertEquals(i, box.index(box.x(i), box.y(i), box.z(i)));
    assertTrue(box.contains(17.9, 1.9, 1.9));
    assertFalse(box.contains(18, 1, 1));
    assertFalse(box.contains(14, 2, 1));
    assertFalse(box.contains(14, 1, 2));
    assertFalse(box.contains(13.9, 0, 0));
    assertFalse(box.contains(14, -0.1, 0));
    assertFalse(box.contains(14, 0, -2.1));
    assertEquals(new Box(12, -2, -4, 19, 3, 3), box.grown(2));
    List<Box> chunks = box.chunks();
    assertEquals(4, chunks.size());
    assertEquals(32, chunks.stream().mapToInt(Box::size).sum());
    assertEquals(new Box(14, 0, -2, 15, 1, -1), chunks.getFirst());
    assertEquals(-1, chunks.getFirst().chunkZ());
    assertEquals(1, chunks.getLast().chunkX());
    assertThrows(IllegalArgumentException.class, () -> Box.parse("1 2 3"));
    for (String wrong : List.of("5 0 0 4 1 1", "0 5 0 1 4 1", "0 0 5 1 1 4")) assertThrows(IllegalArgumentException.class, () -> Box.parse(wrong));
  }

  // ---- the blocks of a chunk ----

  @Test
  void blocksAreReadTheWayTheGamePacksThem() throws IOException {
    // 17 kinds of blocks need 5 bits each, so 12 fit in a long and none is split over two
    List<Map<String, Object>> palette = new ArrayList<>();
    for (int i = 0; i < 17; i++) palette.add(Map.of("Name", "minecraft:kind" + i));
    long[] data = new long[342];
    data[0] = 16L | 3L << 55; // blocks 0 and 11
    data[1] = 5L; // block 12
    Map<String, Object> chunk = Map.of("sections", List.of(
        Map.of("Y", (byte) 0, "block_states", Map.of("palette", palette, "data", LongBuffer.wrap(data))),
        Map.of("Y", (byte) 1, "block_states", Map.of("palette", List.of(Map.of("Name", "minecraft:stone")))),
        Map.of("Y", (byte) 2), Map.of("Y", (byte) 9, "block_states", Map.of()), Map.of("Y", (byte) -4)),
        "block_entities", List.of(Map.of("id", "minecraft:sign", "x", 1, "y", 0, "z", 0, "keepPacked", (byte) 0, "text", "hi"),
            Map.of("id", "minecraft:sign", "x", 1, "y", 200, "z", 0)));
    Cells cells = Cells.saved(chunk, new Box(0, 0, 0, 15, 32, 15));
    assertEquals("kind16", cells.at(0).name());
    assertEquals("kind0", cells.at(1).name());
    assertEquals(Map.of("id", "minecraft:sign", "text", "hi"), cells.at(1).data());
    assertEquals("kind3", cells.at(11).name());
    assertEquals("kind5", cells.at(12).name());
    assertEquals("stone", cells.at(cells.box.index(4, 16, 4)).name());
    assertEquals("air", cells.at(cells.box.index(4, 32, 4)).name());
  }

  static Map<String, Object> chunk() {
    Map<String, Object> section = new LinkedHashMap<>(Map.of("Y", (byte) 0,
        "block_states", new LinkedHashMap<>(Map.of("palette", List.of(Map.of("Name", "minecraft:air"))))));
    return new LinkedHashMap<>(Map.of("DataVersion", 4556, "sections", List.of(section, Map.of("Y", (byte) 5)),
        "Heightmaps", Map.of(), "isLightOn", (byte) 1));
  }

  static Cells.Cell cell(String name, Map<String, Object> data) {
    return new Cells.Cell(Map.of("Name", "minecraft:" + name), data);
  }

  @Test
  void changedBlocksAreInTheChunkAndTheRestIsNotTouched() throws IOException {
    Map<String, Object> chunk = chunk();
    Box box = new Box(0, 0, 0, 15, 15, 15);
    Map<Integer, Cells.Cell> blocks = new LinkedHashMap<>();
    for (int i = 0; i < 40; i++) blocks.put(i * 7, cell("kind" + i, Map.of()));
    Cells.change(chunk, box, blocks);
    Cells.change(chunk, box, Map.of(300, cell("chest", Map.of("id", "minecraft:chest")), 301, cell("sign", Map.of("id", "minecraft:sign"))));
    Cells.change(chunk, box, Map.of(301, cell("stone", Map.of()), 302, cell("stone", Map.of())));
    Cells cells = Cells.saved(chunk, box);
    for (int i = 0; i < 40; i++) assertEquals("kind" + i, cells.at(i * 7).name());
    assertEquals("air", cells.at(1).name());
    assertEquals(cell("chest", Map.of("id", "minecraft:chest")), cells.at(300));
    assertEquals(cell("stone", Map.of()), cells.at(301));
    assertEquals(1, Nbt.maps(chunk.get("block_entities")).size());
    assertFalse(chunk.containsKey("Heightmaps") || chunk.containsKey("isLightOn"));
    assertThrows(IOException.class, () -> Cells.change(chunk(), new Box(0, 40, 0, 1, 41, 1), Map.of(0, cell("stone", Map.of()))));

    Map<String, Object> same = chunk();
    Cells.change(same, box, Map.of(5, cell("air", Map.of())));
    assertEquals("air", Cells.saved(same, box).at(5).name());
  }

  @Test
  void anEntityBelowZeroBelongsToTheBlockItIsIn() throws IOException {
    byte[] bytes = Cells.structure(4556, new Box(-4, -40, 0, 3, -30, 3), Map.of(),
        List.of(Map.of("id", "minecraft:painting", "Pos", List.of(-0.5, -32.5, 1.5))));
    var entity = Nbt.maps(Nbt.read(new DataInputStream(new java.util.zip.GZIPInputStream(new ByteArrayInputStream(bytes)))).get("entities")).getFirst();
    assertEquals(List.of(3, 7, 1), entity.get("blockPos"));
    assertEquals(List.of(3.5, 7.5, 1.5), entity.get("pos"));
  }

  @Test
  void theServersPictureOfABoxIsReadBack() throws IOException {
    Box box = new Box(16, 60, 32, 20, 62, 35);
    Cells.Cell chest = cell("chest", Map.of("id", "minecraft:chest"));
    Cells cells = Cells.live(Cells.structure(4556, box, Map.of(3, chest, 59, cell("stone", Map.of())), List.of()), box);
    assertEquals(chest, cells.at(3));
    assertEquals("stone", cells.at(59).name());
    assertEquals("air", cells.at(4).name());
  }

  // ---- what may be put back ----

  private static Cells.Cell cell(String name, Map<String, Object> state, Map<String, Object> data) {
    return new Cells.Cell(Map.of("Name", "minecraft:" + name, "Properties", state), data);
  }

  private static void judged(Rules.Verdict verdict, String clean, String live) {
    assertEquals(verdict, Rules.verdict(cell(clean, Map.of("a", "1"), Map.of()), cell(live, Map.of("a", "2"), Map.of())), clean + " now " + live);
  }

  @Test
  void aRepairLeavesWhatPluginsKnowAbout() {
    for (String[] put : new String[][] {{"stone", "air"}, {"stone", "dirt"}, {"oak_sign", "air"}, {"chest", "water"}, {"oak_door", "oak_door"},
        {"chest", "chest"}, {"air", "fire"}, {"lectern", "air"}, {"stone", "stone"}}) judged(Rules.Verdict.PUT, put[0], put[1]);
    for (String[] left : new String[][] {{"air", "chest"}, {"stone", "trapped_chest"}, {"air", "oak_wall_sign"}, {"dirt", "farmland"},
        {"air", "barrier"}, {"barrier", "air"}, {"air", "red_mushroom_block"}, {"light", "air"}, {"water_cauldron", "water_cauldron"},
        {"lectern", "lectern"}, {"air", "red_shulker_box"}, {"air", "smithing_table"}}) judged(Rules.Verdict.LEAVE, left[0], left[1]);
    judged(Rules.Verdict.SAME, "air", "cave_air");
    judged(Rules.Verdict.PUT, "air", "stone");
    assertEquals(Rules.Verdict.SAME, Rules.verdict(cell("oak_leaves", Map.of("distance", "1"), Map.of()), cell("oak_leaves", Map.of("distance", "7"), Map.of())));
    assertEquals(Rules.Verdict.SAME, Rules.verdict(cell("hopper", Map.of(), Map.of("id", "a", "TransferCooldown", 1)), cell("hopper", Map.of(), Map.of("components", Map.of()))));
    // a bow from an older save, in a barrel or a frame
    Map<String, Object> older = bow(Map.of("hide_tooltip", (byte) 0, "hidden_components", List.of("lore"))), newer = bow(Map.of("hidden_components", List.of("lore")));
    Map<String, Object> hidden = bow(Map.of("hide_tooltip", (byte) 1, "hidden_components", List.of("lore")));
    assertEquals(Rules.Verdict.SAME, Rules.verdict(cell("barrel", Map.of(), Map.of("Items", List.of(older))), cell("barrel", Map.of(), Map.of("Items", List.of(newer)))));
    assertNotEquals(Rules.Verdict.SAME, Rules.verdict(cell("barrel", Map.of(), Map.of("Items", List.of(older))), cell("barrel", Map.of(), Map.of("Items", List.of(hidden)))));
    assertTrue(Rules.sameHanging(Map.of("Item", older), Map.of("Item", newer)));
    assertFalse(Rules.sameHanging(Map.of("Item", older), Map.of("Item", hidden)));
    assertEquals(Rules.Verdict.PUT, Rules.verdict(cell("chest", Map.of(), Map.of("Items", List.of(1))), cell("chest", Map.of(), Map.of())));
  }

  @Test
  void onlyThingsThatCarryAllTheyNeedComeBack() {
    assertTrue(Rules.comesBack(Map.of("id", "minecraft:item_frame")));
    assertTrue(Rules.comesBack(Map.of("id", "minecraft:painting")));
    assertFalse(Rules.comesBack(Map.of("id", "minecraft:armor_stand")));
    assertTrue(Rules.comesBack(furniture("tfmc:lantern")));
    assertFalse(Rules.comesBack(furniture("playbox_custom_crops:wheat_1")));
  }

  static Map<String, Object> furniture(String id) {
    return Map.of("id", "minecraft:item_frame", "BukkitValues", Map.of("itemsadder:placeable_entity_item", id));
  }

  // ---- the list of stations ----

  @Test
  void aStationWithAMistakeIsLeftOutAndTheOthersWork() throws Exception {
    YamlConfiguration config = new YamlConfiguration();
    config.loadFromString("""
        stations:
          forging:
            name: Forging
            topic: craft
            icon: anvil
            learn: Learn to forge
            do: Make a helmet
            search: [armour]
            warp: smithy
            end: [1, 2.5, 3]
            place: [1.5, 2, 3.5, 90, 0]
            borders: 0 0 0 9 9 9
            leave: [1 1 1 2 2 2]
            checked: {AdvancedCrafting: '2.11.0'}
            work: [6 1 7]
            lanterns: [3 1 4]
            kit: [give %player% iron_ingot 8]
            note: Buy Iron Smith
            guide: smithing
          noplace: {borders: 0 0 0 1 1 1}
          noborders: {place: [1, 2, 3, 4, 5]}
          noend: {place: [1, 2, 3, 4, 5], borders: 0 0 0 1 1 1, end: [1]}
          plain: {place: [1, 2, 3, 4, 5], borders: 0 0 0 1 1 1}
        """);
    List<String> log = new ArrayList<>();
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    logger.addHandler(new Handler() {
      @Override public void publish(LogRecord record) { log.add(record.getMessage()); }
      @Override public void flush() {}
      @Override public void close() {}
    });
    List<Station> stations = Station.all(config, logger);
    assertEquals(List.of("forging", "plain"), stations.stream().map(Station::id).toList());
    Station forging = stations.getFirst();
    assertEquals(new Station("forging", "Forging", new Lesson("craft", new Icon("", Material.ANVIL), "Learn to forge", "Make a helmet", List.of("armour"), "smithy",
        List.of(1.0, 2.5, 3.0)), List.of(1.5f, 2f, 3.5f, 90f, 0f), new Box(0, 0, 0, 9, 9, 9),
        List.of(new Box(1, 1, 1, 2, 2, 2)), Map.of("AdvancedCrafting", "2.11.0"),
        Set.of(new StationRepair.Spot(6, 1, 7)), Set.of(new StationRepair.Spot(3, 1, 4)), List.of("give %player% iron_ingot 8"), "Buy Iron Smith", "smithing"), forging);
    assertTrue(forging.leaves(2, 2, 2));
    assertFalse(forging.leaves(3, 2, 2));
    assertEquals("plain", stations.getLast().name());
    assertEquals(3, log.size());
    assertTrue(log.getFirst().startsWith("tutorial.yml: station noplace is left out: place needs"), log.toString());
    assertEquals(List.of(), Station.all(new YamlConfiguration(), logger));
  }

  private static Map<String, Object> bow(Map<String, Object> tooltip) {
    return Map.of("id", "minecraft:bow", "components", Map.of("minecraft:tooltip_display", tooltip));
  }
}
