package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.papermc.paper.plugin.configuration.PluginMeta;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.tfminecraft.coreprotect.CoreProtect;
import net.tfminecraft.coreprotect.CoreProtectAPI;
import net.tfminecraft.tfmccore.testsupport.Said;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;

/** Who is where, when a station repairs itself, and what helpers are told. */
class StationKeeperTest {
  private static final StationRepair.Spot BROKEN = new StationRepair.Spot(1, 2, 3);
  private static final String DONE = "The repair is done.";

  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final PluginManager plugins = mock(PluginManager.class);
  private final World world = mock(World.class);
  private final StationRepair repair = mock(StationRepair.class);
  private final Leftovers leftovers = mock(Leftovers.class);
  private final Culprits culprits = mock(Culprits.class);
  private final CommandSender helper = mock(CommandSender.class);
  private final List<String> log = new ArrayList<>();
  private final List<Player> online = new ArrayList<>();
  private final Station forge = station("forge", "Forge", new Box(0, 0, 0, 9, 9, 9));
  private final Station farm = station("farm", "Farm", new Box(5, 0, 5, 30, 9, 30));
  private Instant now = Instant.parse("2026-12-28T10:00:00Z");
  private boolean savePlanned;
  private StationKeeper keeper;

  private static Station station(String id, String name, Box borders) {
    return new Station(id, name, Lesson.NONE, List.of(), borders, List.of(), Map.of("Cooking", "0.7.13"), Set.of(), Set.of(), List.of(), "", "");
  }

  private final Set<UUID> building = new java.util.HashSet<>();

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
    when(server.getPluginManager()).thenReturn(plugins);
    doAnswer(call -> online).when(server).getOnlinePlayers();
    when(world.getName()).thenReturn(MapData.WORLD);
    when(server.getWorld(MapData.WORLD)).thenReturn(world);
    when(helper.getName()).thenReturn("Helper");
    installed("0.7.14");
    repairs(StationRepair.Damage.NONE);
    when(leftovers.clear(any(), any())).thenReturn(CompletableFuture.completedFuture(true));
    Clock clock = mock(Clock.class);
    when(clock.instant()).thenAnswer(call -> now);
    when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    keeper = new StationKeeper(plugin, List.of(forge, farm), repair, leftovers, culprits, Runnable::run, Runnable::run, clock,
        () -> savePlanned, building, Duration.ofMinutes(10));
  }

  private void installed(String version) {
    Plugin cooking = mock(Plugin.class);
    PluginMeta meta = mock(PluginMeta.class);
    when(cooking.getPluginMeta()).thenReturn(meta);
    when(meta.getVersion()).thenReturn(version);
    when(plugins.getPlugin("Cooking")).thenReturn(cooking);
  }

  private void repairs(StationRepair.Damage damage) {
    when(repair.repair(any(), any())).thenReturn(CompletableFuture.completedFuture(damage));
    when(repair.look(any())).thenReturn(CompletableFuture.completedFuture(damage));
  }

  private static StationRepair.Damage damage(int left) {
    return new StationRepair.Damage(Set.of(BROKEN), left, false);
  }

  private Player player(double x, double z) {
    Player player = mock(Player.class);
    when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    walk(player, x, z);
    online.add(player);
    return player;
  }

  private void walk(Player player, double x, double z) {
    when(player.getLocation()).thenReturn(new Location(world, x, 1, z));
  }

  private void after(int minutes, Player... builders) {
    now = now.plus(Duration.ofMinutes(minutes));
    building.clear();
    for (Player builder : builders) building.add(builder.getUniqueId());
    keeper.look();
  }

  private BooleanSupplier goOn(Station station) {
    ArgumentCaptor<BooleanSupplier> goOn = ArgumentCaptor.forClass(BooleanSupplier.class);
    verify(repair, atLeastOnce()).repair(eq(station), goOn.capture());
    return goOn.getValue();
  }

  @Test
  void leftoversGoOnceAndOnlyWhenTheLastVisitorLeft() {
    Player first = player(1, 1);
    Player second = player(2, 2);
    keeper.tidy();
    walk(first, 100, 100);
    keeper.tidy();
    verify(leftovers, never()).clear(any(), any());
    walk(second, 100, 100);
    keeper.tidy();
    keeper.tidy();
    ArgumentCaptor<BooleanSupplier> goOn = ArgumentCaptor.forClass(BooleanSupplier.class);
    verify(leftovers, times(1)).clear(eq(forge), goOn.capture());
    assertTrue(goOn.getValue().getAsBoolean());
    when(leftovers.clear(any(), any())).thenReturn(CompletableFuture.completedFuture(false), CompletableFuture.completedFuture(true));
    walk(second, 1, 1); // somebody came in before the chunks were there
    assertFalse(goOn.getValue().getAsBoolean());
    keeper.tidy();
    online.clear(); // logging out is leaving too
    keeper.tidy();
    verify(leftovers, times(2)).clear(eq(forge), any());
    keeper.tidy(); // it was put off, so it is asked again, but only once
    keeper.tidy();
    verify(leftovers, times(3)).clear(eq(forge), any());
    verify(leftovers, never()).clear(eq(farm), any());
  }

  @Test
  void leftoversStayForABuilderAndAPlannedSaveAndGoWithAFix() {
    Player builder = player(1, 1);
    keeper.tidy();
    after(0, builder);
    walk(builder, 100, 100);
    keeper.tidy();
    keeper.editDone(builder.getUniqueId());
    building.clear();
    savePlanned = true;
    keeper.tidy();
    verify(leftovers, never()).clear(any(), any());
    savePlanned = false;
    keeper.tidy();
    verify(leftovers).clear(eq(forge), any());
    player(7, 20);
    ArgumentCaptor<BooleanSupplier> goOn = ArgumentCaptor.forClass(BooleanSupplier.class);
    keeper.fix(helper, List.of(farm)); // what a visitor is working on stays
    verify(leftovers).clear(eq(farm), goOn.capture());
    assertFalse(goOn.getValue().getAsBoolean());
    online.clear();
    keeper.fix(player(7, 20), List.of(farm)); // the helper stands there themselves
    verify(leftovers, times(2)).clear(eq(farm), goOn.capture());
    assertTrue(goOn.getValue().getAsBoolean());
  }

  @Test
  void aFixRepairsOnlyAfterTheLeftoversAreGone() {
    CompletableFuture<Boolean> clearing = new CompletableFuture<>();
    when(leftovers.clear(any(), any())).thenReturn(clearing);
    keeper.fix(helper, List.of(forge));
    verify(repair, never()).repair(any(), any());
    clearing.complete(true);
    verify(repair).repair(eq(forge), any());
  }

  @Test
  void aStationRepairsItselfTenMinutesAfterTheLastVisitor() {
    Player visitor = player(1, 1);
    after(0);
    after(9);
    walk(visitor, 100, 100);
    after(9);
    verify(repair, never()).repair(any(), any());
    when(culprits.of(any(), any(), any(), anyInt())).thenReturn(Set.of("Vandal"));
    repairs(damage(2));
    after(1);
    verify(repair).repair(eq(forge), any());
    verify(culprits).of(world, forge.borders(), Set.of(BROKEN), 19 * 60 + 1);
    assertEquals(List.of("Station forge put back: 1 places, 2 left for the restart, changed by Vandal"), log);
    after(60);
    verify(repair, times(1)).repair(any(), any());

    // the next visitor starts it again, and coming in stops it
    walk(visitor, 1, 1);
    after(0);
    walk(visitor, 100, 100);
    when(culprits.of(any(), any(), any(), anyInt())).thenReturn(Set.of("Another"));
    after(10);
    assertTrue(goOn(forge).getAsBoolean());
    savePlanned = true;
    assertFalse(goOn(forge).getAsBoolean());
    savePlanned = false;
    walk(visitor, 1, 1);
    assertFalse(goOn(forge).getAsBoolean());
    keeper.status(helper);
    assertEquals(List.of("Put back: Forge, 2 places, last at 10:89 UTC. Changed by Another, Vandal".replace("10:89", "11:29")), said.only(helper));
  }

  @Test
  void somebodyWhoComesInDuringTheRepairIsSeen() {
    Player visitor = player(1, 1);
    after(0);
    walk(visitor, 100, 100);
    CompletableFuture<StationRepair.Damage> slow = new CompletableFuture<>();
    when(repair.repair(any(), any())).thenReturn(slow);
    after(10);
    walk(visitor, 1, 1);
    after(1);
    walk(visitor, 100, 100);
    after(10);
    verify(repair, times(1)).repair(any(), any());
    slow.complete(StationRepair.Damage.NONE);
    repairs(StationRepair.Damage.NONE);
    after(0);
    verify(repair, times(2)).repair(eq(forge), any());
    assertEquals(List.of(), log);
  }

  @Test
  void aStoppedRepairGoesOnLater() {
    player(1, 1);
    after(0);
    walk(online.getFirst(), 100, 100);
    repairs(new StationRepair.Damage(Set.of(BROKEN), 0, true));
    after(10);
    verify(repair, times(1)).repair(any(), any());
    repairs(damage(0));
    after(0);
    after(0);
    verify(repair, times(2)).repair(any(), any());
  }

  @Test
  void aFailedRepairIsNotTriedEveryFewSeconds() {
    Player visitor = player(1, 1);
    after(0);
    walk(visitor, 100, 100);
    when(repair.repair(any(), any())).thenReturn(CompletableFuture.failedFuture(new Refused("no copy")));
    after(10);
    after(10);
    verify(repair, times(1)).repair(any(), any());
    assertEquals(List.of("Station forge could not be put back"), log);
    keeper.fix(helper, List.of(forge));
    assertEquals(List.of("That did not work: Forge, see the log", DONE), said.only(helper));
  }

  @Test
  void stationsNearABuilderAreLeftAlone() {
    Player builder = player(-6, 1);
    after(0, builder);
    walk(builder, -5, 1);
    after(0, builder);
    walk(player(1, 1), 1, 1);
    after(0, builder);
    walk(builder, 100, 100);
    walk(online.getLast(), 100, 100);
    after(20, builder);
    verify(repair, never()).repair(any(), any());
    keeper.fix(helper, keeper.all());
    assertEquals(List.of("Forge is left alone, a builder works there or waits for the save at the restart.", DONE), said.only(helper));
    verify(repair).repair(eq(farm), any());
    keeper.status(helper);
    assertEquals(List.of("Left alone for builders: Forge"), said.only(helper));

    // out of edit mode: what they built waits for the planned save
    keeper.editDone(builder.getUniqueId());
    savePlanned = true;
    after(20);
    verify(repair, never()).repair(eq(forge), any());
    keeper.fix(helper, List.of(forge));
    assertEquals(2, said.only(helper).size());
    savePlanned = false;
    after(0);
    verify(repair).repair(eq(forge), any());
    assertTrue(goOn(forge).getAsBoolean());
    walk(builder, 1, 1);
    building.add(builder.getUniqueId());
    assertFalse(goOn(forge).getAsBoolean()); // at once, not at the next look
    after(0, builder);
    assertFalse(goOn(forge).getAsBoolean());
  }

  @Test
  void aHelpersRepairDoesNotWaitForAnybody() {
    player(1, 1);
    repairs(damage(3));
    when(culprits.of(any(), any(), any(), anyInt())).thenThrow(new IllegalStateException("closed"));
    keeper.fix(helper, List.of(forge));
    assertTrue(goOn(forge).getAsBoolean());
    assertEquals(List.of("Forge: 1 places put back, 3 wait for the restart.", DONE), said.only(helper));
    assertEquals(List.of("CoreProtect could not be asked",
        "Station forge put back: 1 places, 3 left for the restart, changed by unknown"), log);
  }

  @Test
  void whereBordersOverlapTheFirstStationCounts() {
    assertEquals(forge, keeper.at(new Location(world, 6, 1, 6)));
    assertEquals(farm, keeper.at(new Location(world, 12, 1, 6)));
    assertNull(keeper.at(new Location(world, 50, 1, 6)));
    World other = mock(World.class);
    when(other.getName()).thenReturn("world");
    assertNull(keeper.at(new Location(other, 6, 1, 6)));
    Player elsewhere = player(1, 1);
    when(elsewhere.getLocation()).thenReturn(new Location(other, 1, 1, 1));
    after(0);
    after(10);
    verify(repair, never()).repair(any(), any());
  }

  @Test
  void theStatusNamesDamageAndStationsWithNewerPlugins() {
    player(1, 1);
    after(0);
    repairs(damage(4));
    when(culprits.of(any(), any(), any(), anyInt())).thenReturn(Set.of("Vandal"));
    installed("0.8.0");
    keeper.status(helper);
    assertEquals(List.of("Needs a check: Forge, Cooking 0.7.13 > 0.8.0", "Needs a check: Farm, Cooking 0.7.13 > 0.8.0",
        "Damaged: Forge, 1 places, 4 wait for the restart. Changed by Vandal"), said.only(helper));
    when(plugins.getPlugin("Cooking")).thenReturn(null);
    repairs(StationRepair.Damage.NONE);
    keeper.status(helper);
    assertEquals(List.of("Needs a check: Forge, Cooking 0.7.13 > -", "Needs a check: Farm, Cooking 0.7.13 > -"), said.only(helper));
  }

  @Test
  void savingAStationSaysWhatWasLeftOut() {
    when(repair.save(forge, "Helper", "now", 5)).thenReturn(CompletableFuture.completedFuture(damage(0)),
        CompletableFuture.completedFuture(damage(2)), CompletableFuture.failedFuture(new Refused("the disk is full")));
    String yes = "Forge is part of the clean copy now, 1 places changed. /tutorial undo takes it back at the next restart.";
    keeper.save(helper, forge, "now", 5);
    assertEquals(List.of(yes), said.only(helper));
    keeper.save(helper, forge, "now", 5);
    assertEquals(List.of(yes, "2 places were not saved: furniture that stores things, crops and the like need /tutorial save all."), said.only(helper));
    keeper.save(helper, forge, "now", 5);
    assertEquals(List.of("That did not work: the disk is full"), said.only(helper));
    assertEquals(List.of("Helper saved station forge: 1 places, 0 not saved", "Helper saved station forge: 1 places, 2 not saved",
        "Station forge could not be saved"), log);
  }

  // ---- CoreProtect ----

  private static CoreProtectAPI.ParseResult result(CoreProtectAPI api, String name, int x) {
    CoreProtectAPI.ParseResult result = mock(CoreProtectAPI.ParseResult.class);
    when(result.getPlayer()).thenReturn(name);
    when(result.getX()).thenReturn(x);
    when(result.getY()).thenReturn(2);
    when(result.getZ()).thenReturn(3);
    return result;
  }

  @Test
  void onlyPlayersWhoChangedExactlyThesePlacesAreNamed() {
    Culprits asked = new Culprits(server);
    assertEquals(Set.of(), asked.of(world, forge.borders(), Set.of(BROKEN), 60));

    CoreProtect coreProtect = mock(CoreProtect.class);
    CoreProtectAPI api = mock(CoreProtectAPI.class);
    when(plugins.getPlugin("CoreProtect")).thenReturn(coreProtect);
    when(coreProtect.getAPI()).thenReturn(api);
    when(api.performLookup(anyInt(), any(), any(), any(), any(), any(), anyInt(), any())).thenReturn(null);
    when(api.containerLookup(any())).thenReturn(null);
    assertEquals(Set.of(), asked.of(world, forge.borders(), Set.of(BROKEN), 60));

    String[] one = {"1"}, two = {"2"}, three = {"3"};
    when(api.performLookup(eq(60), isNull(), isNull(), isNull(), isNull(), eq(List.of(0, 1)), eq(6), any())).thenReturn(List.of(one, two, three));
    CoreProtectAPI.ParseResult vandal = result(api, "Vandal", 1), fire = result(api, "#fire", 1), near = result(api, "Near", 2);
    when(api.parseResult(one)).thenReturn(vandal);
    when(api.parseResult(two)).thenReturn(fire);
    when(api.parseResult(three)).thenReturn(near);
    assertEquals(Set.of("Vandal"), asked.of(world, forge.borders(), Set.of(BROKEN), 60));
  }
}
