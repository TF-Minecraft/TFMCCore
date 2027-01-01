package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.bukkit.Server;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.structure.Structure;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compares, repairs and saves a station that reaches over two chunks. */
class StationRepairTest {
  private static final String AT = "2026-12-28T10:00:00";
  private static final Map<String, Object> TABLE = FakeCity.furniture("tfmc:table", 12.5, 1.03, 11.5);

  @TempDir Path directory;
  private final JavaPlugin plugin = mock(JavaPlugin.class);
  private final Station station = station(List.of());
  private FakeCity city;
  private CleanCopies copies;
  private StationRepair repair;
  private int ticks;

  private static Station station(List<Box> leave) {
    return new Station("forging", "Forging", Lesson.NONE, List.of(), FakeCity.BOX, leave, Map.of(), Set.of(), Set.of(), List.of(), "", "");
  }

  @BeforeEach
  void setUp() throws IOException {
    city = new FakeCity(plugin, mock(Server.class), new FakeTutorial(directory.toRealPath().resolve("server")));
    for (int x = 10; x <= 20; x++) for (int z = 10; z <= 12; z++) city.set(x, 0, z, "stone");
    city.set(11, 1, 10, MapFilesTest.cell("chest", Map.of("id", "minecraft:chest", "Items", List.of(Map.of("id", "minecraft:bread")))));
    city.set(12, 1, 11, "barrier");
    city.stand(TABLE);
    city.stand(FakeCity.entity("item_frame", 18.5, 2.5, 10.03, Map.of("Item", "map 1", "Fixed", (byte) 1)));
    city.stand(FakeCity.entity("armor_stand", 19.5, 1, 11.5, Map.of("Health", 20f)));
    var dead = city.stand(FakeCity.entity("armor_stand", 19.5, 1, 12.5, Map.of("Health", 0f)));
    city.stand(FakeCity.entity("item_frame", 40.5, 1, 11.5, Map.of()));
    city.stand(FakeCity.furniture("playbox_custom_crops:wheat", 15.5, 1, 12.5));
    save();
    dead.remove();
  }

  private void save() throws IOException {
    copies = city.saved();
    repair = new StationRepair(plugin, copies, Runnable::run, work -> { ticks++; work.run(); });
  }

  private StationRepair.Damage fix() {
    return repair.repair(station, () -> true).join();
  }

  private static StationRepair.Spot spot(int x, int y, int z) {
    return new StationRepair.Spot(x, y, z);
  }

  private Entity standing(String kind) {
    return city.entities.entrySet().stream().filter(entry -> kind.equals(Rules.furniture(entry.getValue()))).findFirst().orElseThrow().getKey();
  }

  @Test
  void anUntouchedStationHasNothingToRepair() throws IOException {
    assertEquals(StationRepair.Damage.NONE, repair.look(station).join());
    assertEquals(StationRepair.Damage.NONE, fix());
    verify(city.structures, never()).loadStructure(any(java.io.InputStream.class));
    for (var chunk : city.chunks) {
      verify(chunk, times(2)).addPluginChunkTicket(plugin);
      verify(chunk, times(2)).removePluginChunkTicket(plugin);
    }
  }

  @Test
  void brokenBlocksAndEmptiedChestsComeBackAndWhatAPlayerLocksStays() {
    var before = new HashMap<>(city.blocks);
    city.set(10, 0, 10, "air");
    city.set(20, 0, 12, "dirt");
    city.set(16, 3, 11, "fire");
    city.set(11, 1, 10, MapFilesTest.cell("chest", Map.of("id", "minecraft:chest")));
    city.set(14, 1, 11, "chest");
    var damage = new StationRepair.Damage(Set.of(spot(10, 0, 10), spot(20, 0, 12), spot(16, 3, 11), spot(11, 1, 10)), 1, false);
    assertEquals(damage, repair.look(station).join());
    assertEquals("dirt", city.at(20, 0, 12));
    assertEquals(damage, fix());
    assertEquals("chest", city.at(14, 1, 11));
    city.set(14, 1, 11, "air");
    assertEquals(before, city.blocks);
  }

  @Test
  void furnitureComesBackWithItsHitboxAndAFrameWithWhatWasInIt() {
    standing("tfmc:table").remove();
    city.set(12, 1, 11, "air");
    city.entities.entrySet().stream().filter(entry -> "map 1".equals(entry.getValue().get("Item"))).findFirst().orElseThrow().getValue().put("Item", "dirt");
    var damage = fix();
    assertEquals(Set.of(spot(12, 1, 11), spot(18, 2, 10)), damage.changed());
    assertEquals(0, damage.left());
    assertEquals("barrier", city.at(12, 1, 11));
    assertNotNull(standing("tfmc:table"));
    assertEquals(5, city.entities.size());
    assertEquals(StationRepair.Damage.NONE, fix());
  }

  @Test
  void anArmourStandWhereFurnitureStoodStays() {
    Entity table = standing("tfmc:table");
    var place = city.entities.get(table);
    table.remove();
    Entity own = city.stand(new HashMap<>(Map.of("id", place.get("id"), "Pos", place.get("Pos"))));
    assertEquals(Set.of(spot(12, 1, 11)), fix().changed());
    assertTrue(city.entities.containsKey(own));
    assertNotNull(standing("tfmc:table"));
  }

  @Test
  void whatAPluginMayKnowIsLeftForTheRestart() {
    for (Entity entity : List.copyOf(city.entities.keySet())) entity.remove();
    city.set(12, 1, 11, "air");
    city.set(10, 1, 10, "barrier");
    city.stand(FakeCity.furniture("tfmc:chair", 12.6, 1.03, 11.4));
    var damage = fix();
    assertEquals(Set.of(spot(18, 2, 10)), damage.changed());
    // the table with its hitbox, the crop, the armour stand and the barrier
    assertEquals(5, damage.left());

    city.set(10, 0, 10, "air");
    station(List.of()).leaves(0, 0, 0);
    Station careful = station(List.of(new Box(10, 0, 10, 20, 5, 12)));
    for (Entity entity : List.copyOf(city.entities.keySet())) entity.remove();
    damage = repair.repair(careful, () -> true).join();
    assertEquals(Set.of(), damage.changed());
    assertEquals("air", city.at(10, 0, 10));
    city.stand(FakeCity.furniture("tfmc:lamp", 14.5, 1.03, 11.5));
    assertEquals(Set.of(), repair.save(careful, "Builder", AT, 0).join().changed());
  }

  @Test
  void furnitureOnTheEdgeOfAChunkComesBackWhole() throws IOException {
    city.stand(FakeCity.furniture("tfmc:wide", 15.5, 3.03, 11.5));
    city.set(15, 3, 11, "barrier");
    city.set(16, 3, 11, "barrier");
    // closer to a shelf that a plugin keeps a record of
    city.stand(FakeCity.entity("armor_stand", 17.5, 3, 11.5, Map.of()));
    city.set(17, 3, 11, "barrier");
    save();
    standing("tfmc:wide").remove();
    for (int x = 15; x <= 17; x++) city.set(x, 3, 11, "air");
    var damage = fix();
    assertEquals(Set.of(spot(15, 3, 11), spot(16, 3, 11)), damage.changed());
    assertEquals(1, damage.left());
    assertEquals("barrier", city.at(16, 3, 11));
    assertEquals("air", city.at(17, 3, 11));
  }

  @Test
  void whatSomebodyPlacesDuringTheRepairStays() {
    city.set(10, 0, 10, "air");
    city.set(11, 0, 10, "air");
    int[] asked = {0};
    var damage = repair.repair(station, () -> {
      if (asked[0]++ == 0) city.set(10, 0, 10, "chest");
      return true;
    }).join();
    assertEquals(2, damage.changed().size());
    assertEquals("chest", city.at(10, 0, 10));
    assertEquals("stone", city.at(11, 0, 10));

    // the furniture waits when somebody comes in after the last block
    standing("tfmc:table").remove();
    asked[0] = 0;
    assertTrue(repair.repair(station, () -> asked[0]++ < 1).join().stopped());
    assertEquals(4, city.entities.size());
  }

  @Test
  void aBigHoleIsFilledInStepsAndStopsWhenSomebodyComesIn() throws IOException {
    for (int x = 10; x <= 15; x++) for (int y = 0; y <= 5; y++) for (int z = 10; z <= 12; z++) city.set(x, y, z, "bricks");
    city.set(20, 5, 12, "bricks");
    save();
    city.blocks.clear();
    int[] asked = {0};
    assertEquals(new StationRepair.Damage(Set.of(), 0, true), repair.repair(station, () -> ++asked[0] < 2).join());
    assertEquals(100, city.blocks.size());
    assertEquals("air", city.at(20, 5, 12));
    ticks = 0;
    assertEquals(24, fix().changed().size());
    // per chunk: load, picture, start, blocks, entities, release
    assertEquals(12, ticks);
    assertEquals("bricks", city.at(20, 5, 12));
  }

  @Test
  void anErrorEndsOneRepairAndNotTheNextOnes() throws IOException {
    doThrow(new IOException("full")).when(city.structures).saveStructure(any(OutputStream.class), any(Structure.class));
    CompletableFuture<StationRepair.Damage> failed = repair.look(station);
    assertEquals("full", TutorialServer.reason(assertThrows(CompletionException.class, failed::join)));
    verify(city.chunks[0]).removePluginChunkTicket(plugin);
    Station outside = new Station("far", "Far", Lesson.NONE, List.of(), new Box(40, 0, 0, 41, 1, 1), List.of(), Map.of(), Set.of(), Set.of(), List.of(), "", "");
    assertEquals("the clean copy has no blocks there",
        TutorialServer.reason(assertThrows(CompletionException.class, repair.look(outside)::join)));
    Station further = new Station("far", "Far", Lesson.NONE, List.of(), new Box(-9, 0, 0, -8, 1, 1), List.of(), Map.of(), Set.of(), Set.of(), List.of(), "", "");
    assertThrows(CompletionException.class, repair.look(further)::join);
  }

  // ---- saving ----

  @Test
  void aSavedStationIsTheNewCleanCopy() throws IOException {
    CleanCopies.Version old = copies.version(1);
    city.set(10, 0, 10, "gold_block");
    city.set(17, 1, 11, "chest");
    city.set(13, 4, 11, "barrier");
    standing("tfmc:table").remove();
    city.set(12, 1, 11, "air");
    city.stand(FakeCity.furniture("tfmc:lamp", 14.5, 1.03, 11.5));
    city.set(14, 1, 11, "barrier");
    city.entities.values().forEach(data -> data.put("DataVersion", 4556));
    var saved = repair.save(station, "Builder", AT, 0).join();
    assertEquals(Set.of(spot(10, 0, 10), spot(17, 1, 11), spot(12, 1, 11), spot(14, 1, 11)), saved.changed());
    assertEquals(1, saved.left());

    CleanCopies.Version now = copies.version(copies.current());
    assertEquals(2, now.version());
    assertEquals(1, now.parent());
    assertEquals("Builder", now.by());
    assertEquals(old.files().keySet(), now.files().keySet());
    assertEquals(2, old.files().entrySet().stream().filter(entry -> !entry.getValue().equals(now.files().get(entry.getKey()))).count());
    assertEquals(new StationRepair.Damage(Set.of(), 1, false), repair.look(station).join());
    city.set(10, 0, 10, "stone");
    fix();
    assertEquals("gold_block", city.at(10, 0, 10));

    // nothing new, no new version
    repair.save(station, "Builder", AT, 0).join();
    assertEquals(2, copies.current());
    assertNull(copies.request());
  }

  @Test
  void aChunkWithoutAnythingStandingInItCanGetSomething() throws IOException {
    for (Entity entity : List.copyOf(city.entities.keySet())) entity.remove();
    save();
    city.stand(FakeCity.entity("painting", 13.5, 2.5, 10.03, Map.of("variant", "minecraft:kebab")));
    assertEquals(Set.of(spot(13, 2, 10)), repair.save(station, "Builder", AT, 0).join().changed());
    assertEquals(StationRepair.Damage.NONE, repair.look(station).join());
  }

  @Test
  void whatIsPlannedForTheRestartIsNotForgotten() throws IOException {
    int current = copies.current();
    for (String action : List.of("save", "undo", "save", "undo")) {
      copies.plan(action, "Other", AT);
      String reason = TutorialServer.reason(assertThrows(CompletionException.class, repair.save(station, "Builder", AT, 0)::join));
      assertTrue(reason.startsWith(action.equals("save") ? "the whole map is saved" : "going back"), reason);
      assertEquals(new CleanCopies.Request(action, current, "Other", AT), copies.request());
      assertEquals(current, copies.current());
      city.set(10, 0, 10, "gold_block"); // the first two times nothing had changed
    }
  }

  @Test
  void furnitureThatFallsApartIsNeitherPutBackNorSavedAgain() throws IOException {
    Map<String, Object> chair = FakeCity.furniture("tfmc:chair", 14.5, 1.03, 11.5);
    chair.put("Health", 0f); // the city has some: the server removes them soon after loading
    Entity dying = city.stand(chair);
    save();
    int current = copies.current();
    for (int i = 0; i < 2; i++) {
      assertEquals(StationRepair.Damage.NONE, fix());
      assertEquals(StationRepair.Damage.NONE, repair.save(station, "Builder", AT, 0).join());
    }
    dying.remove();
    assertEquals(StationRepair.Damage.NONE, fix());
    assertEquals(StationRepair.Damage.NONE, repair.save(station, "Builder", AT, 0).join());
    assertEquals(current, copies.current());
  }

  @Test
  void whatAPluginOnlyShowsIsNotThere() {
    Entity shown = city.stand(FakeCity.furniture("tfmc:lamp", 14.5, 1.03, 11.5));
    when(shown.isPersistent()).thenReturn(false);
    assertEquals(StationRepair.Damage.NONE, fix());
    assertEquals(StationRepair.Damage.NONE, repair.save(station, "Builder", AT, 0).join());
  }
}
