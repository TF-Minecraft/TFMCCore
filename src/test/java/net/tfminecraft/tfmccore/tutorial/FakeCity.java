package net.tfminecraft.tfmccore.tutorial;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.structure.Palette;
import org.bukkit.structure.Structure;
import org.bukkit.structure.StructureManager;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;

/** Two chunks of a running world that takes and gives structures, and a clean copy of them. */
final class FakeCity {
  /** Reaches over the edge between the two chunks. */
  static final Box BOX = new Box(10, 0, 10, 20, 5, 12);

  final World world = mock(World.class);
  final StructureManager structures = mock(StructureManager.class);
  final Map<StationRepair.Spot, Cells.Cell> blocks = new HashMap<>();
  final Map<Entity, Map<String, Object>> entities = new LinkedHashMap<>();
  final Chunk[] chunks = {mock(Chunk.class), mock(Chunk.class)};
  final FakeTutorial tutorial;

  FakeCity(JavaPlugin plugin, Server server, FakeTutorial tutorial) throws IOException {
    this.tutorial = tutorial;
    when(plugin.getServer()).thenReturn(server);
    when(server.getWorld(MapData.WORLD)).thenReturn(world);
    when(world.getName()).thenReturn(MapData.WORLD);
    when(server.getStructureManager()).thenReturn(structures);
    UnsafeValues unsafe = mock(UnsafeValues.class);
    when(server.getUnsafe()).thenReturn(unsafe);
    when(unsafe.serializeEntity(any(), eq(io.papermc.paper.entity.EntitySerializationFlag.FORCE))).thenAnswer(call -> {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
        Nbt.write(out, entities.get(call.<Entity>getArgument(0)));
      }
      return bytes.toByteArray();
    });
    for (int i = 0; i < 2; i++) {
      int x = i;
      when(world.getChunkAtAsync(x, 0)).thenReturn(CompletableFuture.completedFuture(chunks[x]));
    }
    when(world.getNearbyEntities(any(BoundingBox.class), any())).thenAnswer(call -> entities.keySet().stream()
        .filter(entity -> call.<BoundingBox>getArgument(0).contains(entity.getLocation().toVector()))
        .filter(call.<Predicate<Entity>>getArgument(1)).toList());
    when(world.getBlockAt(any(Location.class))).thenAnswer(call -> {
      Location at = call.getArgument(0);
      Block block = mock(Block.class);
      when(block.getType()).thenReturn(Material.matchMaterial(at(at.getBlockX(), at.getBlockY(), at.getBlockZ())));
      return block;
    });
    when(structures.createStructure()).thenAnswer(call -> taken());
    doAnswer(call -> {
      call.<OutputStream>getArgument(0).write(((Picture) call.getArgument(1)).bytes());
      return null;
    }).when(structures).saveStructure(any(OutputStream.class), any(Structure.class));
    when(structures.loadStructure(any(InputStream.class))).thenAnswer(call -> given(call.<InputStream>getArgument(0).readAllBytes()));
  }

  private interface Picture extends Structure {
    byte[] bytes();
  }

  private Structure taken() {
    Picture picture = mock(Picture.class);
    doAnswer(call -> {
      Location at = call.getArgument(0);
      BlockVector size = call.getArgument(1);
      Box box = new Box(at.getBlockX(), at.getBlockY(), at.getBlockZ(), at.getBlockX() + size.getBlockX() - 1,
          at.getBlockY() + size.getBlockY() - 1, at.getBlockZ() + size.getBlockZ() - 1);
      Map<Integer, Cells.Cell> inside = new LinkedHashMap<>();
      blocks.forEach((spot, cell) -> {
        if (box.contains(spot.x(), spot.y(), spot.z())) inside.put(box.index(spot.x(), spot.y(), spot.z()), cell);
      });
      byte[] bytes = Cells.structure(4556, box, inside, List.of());
      when(picture.bytes()).thenReturn(bytes);
      return null;
    }).when(picture).fill(any(Location.class), any(BlockVector.class), eq(false));
    return picture;
  }

  /** A structure the server loaded: its blocks can be copied into the world, and it can be placed. */
  private Structure given(byte[] bytes) throws IOException {
    Map<String, Object> read = Nbt.read(new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(bytes))));
    List<Map<String, Object>> kinds = Nbt.maps(read.get("palette"));
    List<BlockState> states = new ArrayList<>();
    for (Map<String, Object> block : Nbt.maps(read.get("blocks"))) {
      List<?> pos = (List<?>) block.get("pos");
      Cells.Cell cell = new Cells.Cell(kinds.get((Integer) block.get("state")), Nbt.map(block.get("nbt")));
      BlockState state = mock(BlockState.class);
      when(state.getX()).thenReturn((Integer) pos.get(0));
      when(state.getY()).thenReturn((Integer) pos.get(1));
      when(state.getZ()).thenReturn((Integer) pos.get(2));
      when(state.copy(any())).thenAnswer(call -> {
        Location at = call.getArgument(0);
        BlockState there = mock(BlockState.class);
        when(there.update(true, false)).thenAnswer(done -> {
          set(at.getBlockX(), at.getBlockY(), at.getBlockZ(), cell);
          return true;
        });
        return there;
      });
      states.add(state);
    }
    Structure structure = mock(Structure.class);
    Palette palette = mock(Palette.class);
    when(structure.getPalettes()).thenReturn(List.of(palette));
    when(palette.getBlocks()).thenReturn(states);
    doAnswer(call -> {
      for (Map<String, Object> entity : Nbt.maps(read.get("entities"))) stand(Nbt.map(entity.get("nbt")));
      return null;
    }).when(structure).place(any(Location.class), eq(true), any(), any(), eq(0), eq(1f), any());
    return structure;
  }

  void set(int x, int y, int z, Cells.Cell cell) {
    if (cell.name().equals("air")) blocks.remove(new StationRepair.Spot(x, y, z));
    else blocks.put(new StationRepair.Spot(x, y, z), cell);
  }

  void set(int x, int y, int z, String name) {
    set(x, y, z, MapFilesTest.cell(name, Map.of()));
  }

  String at(int x, int y, int z) {
    Cells.Cell cell = blocks.get(new StationRepair.Spot(x, y, z));
    return cell == null ? "air" : cell.name();
  }

  Entity stand(Map<String, Object> data) {
    Entity entity = mock(Entity.class);
    when(entity.isPersistent()).thenReturn(true);
    Cells.Place at = Cells.Place.of(data);
    when(entity.getLocation()).thenReturn(new Location(world, at.x(), at.y(), at.z()));
    when(entity.getType()).thenReturn(EntityType.valueOf(data.get("id").toString().substring(10).toUpperCase(java.util.Locale.ROOT)));
    doAnswer(call -> entities.remove(entity)).when(entity).remove();
    entities.put(entity, new LinkedHashMap<>(data));
    return entity;
  }

  static Map<String, Object> entity(String id, double x, double y, double z, Map<String, Object> more) {
    Map<String, Object> entity = new LinkedHashMap<>(more);
    entity.put("id", "minecraft:" + id);
    entity.put("Pos", List.of(x, y, z));
    entity.put("Facing", (byte) 1);
    return entity;
  }

  static Map<String, Object> furniture(String id, double x, double y, double z) {
    return entity("item_frame", x, y, z, Map.of("BukkitValues", Map.of("itemsadder:placeable_entity_item", id)));
  }

  /** The world as it stands becomes the clean copy. */
  CleanCopies saved() throws IOException {
    Map<Integer, Map<String, Object>> region = new HashMap<>();
    Map<Integer, Map<String, Object>> things = new HashMap<>();
    for (int x = 0; x < 2; x++) {
      Box box = new Box(x * 16, 0, 0, x * 16 + 15, 15, 15);
      Map<Integer, Cells.Cell> inside = new HashMap<>();
      blocks.forEach((spot, cell) -> {
        if (box.contains(spot.x(), spot.y(), spot.z())) inside.put(box.index(spot.x(), spot.y(), spot.z()), cell);
      });
      Map<String, Object> chunk = MapFilesTest.chunk();
      Cells.change(chunk, box, inside);
      region.put(x, chunk);
      int own = x;
      List<Map<String, Object>> standing = entities.entrySet().stream()
          .filter(entry -> entry.getKey().getLocation().getBlockX() >> 4 == own).map(Map.Entry::getValue).toList();
      if (!standing.isEmpty()) things.put(x, new LinkedHashMap<>(Map.of("Entities", standing)));
    }
    Path empty = Files.write(tutorial.server.resolveSibling("empty.mca"), new byte[8192]);
    RegionFiles.replace(empty, tutorial.server.resolve(MapData.CITY), region);
    Path file = tutorial.server.resolve("TFMC_S2/entities/r.0.0.mca");
    Files.createDirectories(file.getParent());
    Files.deleteIfExists(file);
    if (!things.isEmpty()) RegionFiles.replace(empty, file, things);
    return tutorial.saved().reset().copies;
  }
}
