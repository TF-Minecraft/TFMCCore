package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dev.lone.itemsadder.api.CustomFurniture;
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent;
import dev.lone.itemsadder.api.Events.FurniturePlaceSuccessEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.database.Database;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.interactiblefurniture.manager.FurnitureManager;
import net.tfminecraft.interactiblefurniture.manager.handlers.FurnitureRestoreHandler;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

/** What the next visitor no longer finds. */
class LeftoversTest {
  @TempDir Path plugins;
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final PluginManager manager = mock(PluginManager.class);
  private final World world = mock(World.class);
  private final CleanCopies copies = mock(CleanCopies.class);
  private final Block table = mock(Block.class);
  private final List<String> log = new ArrayList<>();
  private final Set<UUID> builders = new HashSet<>();
  private final List<HandlerList> lists = new ArrayList<>();
  private final List<RegisteredListener> listeners = new ArrayList<>();
  private final Station forge = new Station("forge", "Forge", Lesson.NONE, List.of(), new Box(0, 0, 0, 9, 9, 9), List.of(),
      Map.of("AdvancedCrafting", "2.13.0", "InteractibleFurniture", "0.3.2"), Set.of(new StationRepair.Spot(1, 2, 3)), Set.of(), List.of(), "", "");
  private final Leftovers leftovers = new Leftovers(plugin, copies, List.of(forge), Runnable::run, Runnable::run, builders);

  @BeforeEach
  void setUp() {
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    logger.addHandler(new Handler() {
      @Override public void publish(LogRecord record) { log.add(record.getMessage()); }
      @Override public void flush() {}
      @Override public void close() {}
    });
    when(plugin.getLogger()).thenReturn(logger);
    when(plugin.getServer()).thenReturn(server);
    when(plugin.getDataFolder()).thenReturn(plugins.resolve("TFMCCore").toFile());
    when(server.getPluginManager()).thenReturn(manager);
    when(server.getWorld(MapData.WORLD)).thenReturn(world);
    when(world.getName()).thenReturn(MapData.WORLD);
    when(world.getBlockAt(1, 2, 3)).thenReturn(table);
    when(table.getWorld()).thenReturn(world);
    when(table.getX()).thenReturn(1);
    when(world.getChunkAtAsync(anyInt(), anyInt())).thenReturn(CompletableFuture.completedFuture(mock(Chunk.class)));
  }

  @AfterEach
  void forget() {
    for (int i = 0; i < lists.size(); i++) lists.get(i).unregister(listeners.get(i));
  }

  private void listens(String name, HandlerList list, boolean ignoreCancelled, Consumer<Event> does) {
    Plugin other = mock(Plugin.class);
    when(other.getName()).thenReturn(name);
    when(other.isEnabled()).thenReturn(true);
    RegisteredListener listener = new RegisteredListener(mock(Listener.class), (self, event) -> does.accept(event),
        EventPriority.NORMAL, other, ignoreCancelled);
    list.register(listener);
    lists.add(list);
    listeners.add(listener);
  }

  private ItemSpawnEvent drop() {
    ItemSpawnEvent drop = new ItemSpawnEvent(mock(Item.class));
    leftovers.onDrop(drop);
    return drop;
  }

  private Location at(double x) {
    Location at = mock(Location.class);
    when(at.isWorldLoaded()).thenReturn(true);
    when(at.getWorld()).thenReturn(world);
    when(at.getX()).thenReturn(x);
    return at;
  }

  private Entity place(double x, UUID by) {
    Entity piece = mock(Entity.class);
    UUID id = UUID.randomUUID();
    when(piece.getUniqueId()).thenReturn(id);
    Location at = at(x);
    when(piece.getLocation()).thenReturn(at);
    when(world.getEntity(id)).thenReturn(piece);
    Player player = mock(Player.class);
    when(player.getUniqueId()).thenReturn(by);
    leftovers.onPlace(new FurniturePlaceSuccessEvent(player, piece, null));
    return piece;
  }

  @Test
  void onlyThePluginsOfTheStationClearTheirWorkAndNothingDrops() {
    List<String> heard = new ArrayList<>();
    List<ItemSpawnEvent> drops = new ArrayList<>();
    listens("Protection", BlockBreakEvent.getHandlerList(), false, event -> heard.add("protection"));
    listens("AdvancedCrafting", BlockBreakEvent.getHandlerList(), true, event -> {
      heard.add("guard");
      ((Cancellable) event).setCancelled(true);
    });
    listens("AdvancedCrafting", BlockBreakEvent.getHandlerList(), true, event -> { throw new IllegalStateException("broken"); });
    listens("AdvancedCrafting", BlockBreakEvent.getHandlerList(), true, event -> {
      assertSame(table, ((BlockBreakEvent) event).getBlock());
      heard.add("recipe");
      drops.add(drop());
    });
    leftovers.clear(forge, () -> true).join();
    assertEquals(List.of("guard", "recipe"), heard);
    assertTrue(drops.getFirst().isCancelled());
    assertFalse(drop().isCancelled()); // only what the clearing itself lets fall
    assertEquals(List.of("AdvancedCrafting could not clear station forge",
        "Station forge cleared for the next visitor: 0 placed pieces and 1 items taken away"), log);
    assertFalse(leftovers.clear(forge, () -> false).join());
    assertEquals(2, heard.size());
  }

  @Test
  void furnitureOfVisitorsGoesAndThatOfBuildersStays() {
    when(manager.isPluginEnabled("ItemsAdder")).thenReturn(true);
    UUID builder = UUID.randomUUID();
    builders.add(builder);
    Entity house = place(5, UUID.randomUUID());
    Entity sign = place(5, builder);
    Entity elsewhere = place(50, UUID.randomUUID());
    Entity gone = place(5, UUID.randomUUID());
    when(world.getEntity(gone.getUniqueId())).thenReturn(null);
    List<Entity> broken = new ArrayList<>();
    List<String> names = new ArrayList<>();
    listens("AdvancedCrafting", FurnitureBreakEvent.getHandlerList(), true,
        event -> {
          broken.add(((FurnitureBreakEvent) event).getBukkitEntity());
          names.add(((FurnitureBreakEvent) event).getNamespacedID());
        });
    CustomFurniture piece = mock(CustomFurniture.class);
    when(piece.getEntity()).thenReturn(house);
    Entity anvil = mock(Entity.class);
    Entity bystander = mock(Entity.class);
    Entity spoiled = mock(Entity.class);
    for (Entity entity : List.of(anvil, bystander, spoiled)) {
      PersistentDataContainer data = mock(PersistentDataContainer.class);
      when(data.has(NamespacedKey.fromString("itemsadder:placeable_entity_item"))).thenReturn(entity != bystander);
      when(entity.getPersistentDataContainer()).thenReturn(data);
    }
    when(world.getNearbyEntities(new BoundingBox(1, 0, 0, 2, 1, 1))).thenReturn(List.of(bystander, spoiled, anvil));
    CustomFurniture station = mock(CustomFurniture.class);
    when(station.getEntity()).thenReturn(anvil);
    when(station.getNamespacedID()).thenReturn("tfmc:forging_station");
    try (MockedStatic<CustomFurniture> furniture = mockStatic(CustomFurniture.class)) {
      furniture.when(() -> CustomFurniture.byAlreadySpawned(house)).thenReturn(piece);
      furniture.when(() -> CustomFurniture.byAlreadySpawned(anvil)).thenReturn(station);
      leftovers.clear(forge, () -> true).join();
      leftovers.clear(forge, () -> true).join();
      furniture.verify(() -> CustomFurniture.byAlreadySpawned(bystander), never());
      furniture.verify(() -> CustomFurniture.byAlreadySpawned(sign), never());
      furniture.verify(() -> CustomFurniture.byAlreadySpawned(elsewhere), never());
    }
    assertEquals(List.of(anvil, house, anvil), broken);
    assertEquals("tfmc:forging_station", names.getFirst());
    verify(piece).remove(false);
    verify(station, never()).remove(anyBoolean());
    assertEquals(List.of("Station forge cleared for the next visitor: 1 placed pieces and 0 items taken away"), log);
  }

  @Test
  void cookwareThatIsOnlyDecorationIsLeftAlone() throws IOException {
    when(manager.isPluginEnabled("InteractibleFurniture")).thenReturn(true);
    Station magic = new Station("magic", "Magic", Lesson.NONE, List.of(), new Box(0, 0, 0, 9, 9, 9), List.of(),
        Map.of("Magic", "0.22.0"), Set.of(), Set.of(), List.of(), "", "");
    leftovers.clear(magic, () -> true).join();
    verify(copies, never()).file(anyString());
    assertEquals(List.of(), log);
  }

  @Test
  void aRemovedNodeIsForgottenAtOnce() {
    when(manager.isPluginEnabled(anyString())).thenAnswer(call -> !call.getArgument(0).equals("InteractibleFurniture"));
    FakeDowsing dowsing = mock(FakeDowsing.class);
    when(manager.getPlugin("Dowsing")).thenReturn(dowsing);
    Entity node = place(5, UUID.randomUUID());
    CustomFurniture piece = mock(CustomFurniture.class);
    when(piece.getEntity()).thenReturn(node);
    try (MockedStatic<CustomFurniture> furniture = mockStatic(CustomFurniture.class)) {
      furniture.when(() -> CustomFurniture.byAlreadySpawned(node)).thenReturn(piece);
      FakeDowsing.looked = 0;
      leftovers.clear(forge, () -> true).join();
      leftovers.clear(forge, () -> true).join();
      assertEquals(1, FakeDowsing.looked);
    }
  }

  /** Dowsing as far as it is asked. */
  public abstract static class FakeDowsing implements Plugin {
    static int looked;

    public static FakeDowsing.Nodes getNodeManager() { return new Nodes(); }

    public static class Nodes {
      public void validate() { looked++; }
    }
  }

  private Furniture piece(UUID id, double x, Map<UUID, Furniture> all) {
    Furniture piece = mock(Furniture.class);
    when(piece.getEntityId()).thenReturn(id);
    Location at = at(x);
    when(piece.getLoc()).thenReturn(at);
    if (all != null) all.put(id, piece);
    return piece;
  }

  @Test
  void cookwareIsBackAsInTheCleanCopy() throws IOException {
    when(manager.isPluginEnabled("InteractibleFurniture")).thenReturn(true);
    Path clean = Files.writeString(plugins.resolve("object"), "clean");
    String folder = "InteractibleFurniture/data/chunks/TFMC_S2/";
    when(copies.file("plugins/" + folder + "0_0.json")).thenReturn(clean);
    Path file = plugins.resolve(folder + "0_0.json");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "pot with soup");
    Map<UUID, Furniture> all = new HashMap<>();
    Furniture pot = piece(UUID.randomUUID(), 5, all);
    Furniture neighbour = piece(UUID.randomUUID(), 12, all);
    Furniture carried = piece(UUID.randomUUID(), 90, all);
    when(carried.isCarried()).thenReturn(true);
    when(carried.getCarriedRecordChunk()).thenReturn(new Database.ChunkKey(MapData.WORLD, 0, 0));
    Furniture foreign = piece(UUID.randomUUID(), 5, all);
    when(foreign.isCarried()).thenReturn(true);
    when(foreign.getCarriedRecordChunk()).thenReturn(new Database.ChunkKey(MapData.WORLD, 3, 0));
    FurnitureManager furniture = mock(FurnitureManager.class);
    when(furniture.getPlacedFurniture()).thenReturn(all);
    when(furniture.removePlugin(any())).thenAnswer(call -> {
      all.remove(call.<Furniture>getArgument(0).getEntityId());
      assertTrue(drop().isCancelled());
      return true;
    });
    Furniture cleanPot = piece(pot.getEntityId(), 5, null);
    Furniture pan = piece(carried.getEntityId(), 5, null);
    Furniture broken = piece(UUID.randomUUID(), 5, null);
    Furniture cleanNeighbour = piece(neighbour.getEntityId(), 12, null);
    Database database = mock(Database.class);
    when(furniture.getDatabase()).thenReturn(database);
    when(database.loadChunk(anyString(), eq(0), eq(0))).thenAnswer(call -> {
      // where InteractibleFurniture looks, and its own file isn't touched
      assertEquals("clean", Files.readString(plugins.resolve("InteractibleFurniture/data/chunks/" + call.getArgument(0) + "/0_0.json")));
      assertEquals("pot with soup", Files.readString(file));
      return List.of(cleanPot, pan, broken, cleanNeighbour);
    });
    InteractibleFurniture running = mock(InteractibleFurniture.class);
    when(running.getFurnitureManager()).thenReturn(furniture);
    try (MockedStatic<InteractibleFurniture> main = mockStatic(InteractibleFurniture.class);
        MockedStatic<FurnitureRestoreHandler> restore = mockStatic(FurnitureRestoreHandler.class)) {
      main.when(InteractibleFurniture::getInstance).thenReturn(running);
      restore.when(() -> FurnitureRestoreHandler.restore(any(), any())).thenAnswer(call -> call.getArgument(0) == broken ? null : call.getArgument(0));
      leftovers.clear(forge, () -> true).join();
    }
    assertEquals(Set.of(cleanPot, pan, neighbour, foreign), Set.copyOf(all.values()));
    verify(furniture).persistChunk(any());
    assertEquals(List.of("Station forge cleared for the next visitor: 0 placed pieces and 2 items taken away"), log);
  }

  @Test
  void anErrorLeavesTheFileWithTheNeighboursAlone() throws IOException {
    when(manager.isPluginEnabled("InteractibleFurniture")).thenReturn(true);
    String folder = "InteractibleFurniture/data/chunks/TFMC_S2/";
    when(copies.file("plugins/" + folder + "0_0.json")).thenReturn(Files.writeString(plugins.resolve("object"), "clean"));
    Path file = Files.createDirectories(plugins.resolve(folder)).resolve("0_0.json");
    Files.writeString(file, "pot and neighbour");
    Map<UUID, Furniture> all = new HashMap<>();
    Furniture neighbour = piece(UUID.randomUUID(), 12, all);
    FurnitureManager furniture = mock(FurnitureManager.class);
    when(furniture.getPlacedFurniture()).thenReturn(all);
    Database database = mock(Database.class);
    when(furniture.getDatabase()).thenReturn(database);
    when(database.loadChunk(any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("unreadable"));
    InteractibleFurniture running = mock(InteractibleFurniture.class);
    when(running.getFurnitureManager()).thenReturn(furniture);
    try (MockedStatic<InteractibleFurniture> main = mockStatic(InteractibleFurniture.class)) {
      main.when(InteractibleFurniture::getInstance).thenReturn(running);
      leftovers.clear(forge, () -> true).join();
    }
    assertEquals(Set.of(neighbour), Set.copyOf(all.values()));
    assertEquals("pot and neighbour", Files.readString(file));
    assertEquals(List.of("Station forge could not be cleared"), log);
  }

  @Test
  void dropsAreNormalAgainAfterAFailure() throws IOException {
    Files.writeString(plugins.resolve("TFMCCore"), "a file where its folder should be");
    when(manager.isPluginEnabled("InteractibleFurniture")).thenReturn(true);
    when(copies.file("plugins/InteractibleFurniture/data/chunks/TFMC_S2/0_0.json")).thenReturn(Files.writeString(plugins.resolve("object"), "clean"));
    InteractibleFurniture running = mock(InteractibleFurniture.class);
    when(running.getFurnitureManager()).thenReturn(mock(FurnitureManager.class));
    try (MockedStatic<InteractibleFurniture> main = mockStatic(InteractibleFurniture.class)) {
      main.when(InteractibleFurniture::getInstance).thenReturn(running);
      leftovers.clear(forge, () -> true).join();
    }
    assertEquals(List.of("Station forge could not be cleared"), log);
    assertFalse(drop().isCancelled());
  }

  @Test
  void anUnreadableCleanCopyChangesNothing() throws IOException {
    when(copies.file(anyString())).thenThrow(new IOException("disk"));
    leftovers.clear(forge, () -> fail("asked")).join();
    assertEquals(List.of("Station forge could not be cleared"), log);
  }

  @Test
  void itListensAlsoWithoutInteractibleFurniture() {
    for (java.lang.reflect.Method method : Leftovers.class.getDeclaredMethods()) {
      assertFalse(method.toGenericString().contains("interactiblefurniture"), method.toGenericString());
    }
  }
}
