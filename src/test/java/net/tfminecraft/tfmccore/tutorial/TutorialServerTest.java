package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import io.papermc.paper.plugin.lifecycle.event.handler.LifecycleEventHandler;
import io.papermc.paper.plugin.lifecycle.event.registrar.ReloadableRegistrarEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEventType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.tfminecraft.tfmccore.testsupport.Said;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class TutorialServerTest {
  private static final String CONFIG = "plugins/TFMCCore/tutorial.yml";
  private static final String UNSAVED =
      "No save is planned. What you built is gone after the next restart, unless you use /tutorial save all.";

  @RegisterExtension final Said said = new Said();
  @TempDir Path directory;
  private final JavaPlugin plugin = mock(JavaPlugin.class);
  private final Server server = mock(Server.class);
  private final List<String> log = new ArrayList<>();
  private final List<Integer> halted = new ArrayList<>();
  private final Player player = mock(Player.class);
  private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
  private final Set<String> permissions =
      new HashSet<>(Set.of(TutorialCommand.EDIT, TutorialCommand.FIX, TutorialCommand.SAVE, TutorialCommand.STATUS));
  private FakeTutorial tutorial;
  private String visited;
  private FakeWindows windows;

  @BeforeEach
  void setUp() throws IOException {
    tutorial = new FakeTutorial(directory.toRealPath().resolve("server")).saved();
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    logger.addHandler(new Handler() {
      @Override public void publish(LogRecord record) { log.add(record.getLevel() + " " + record.getMessage()); }
      @Override public void flush() {}
      @Override public void close() {}
    });
    when(plugin.getLogger()).thenReturn(logger);
    when(plugin.getServer()).thenReturn(server);
    when(plugin.getDataFolder()).thenReturn(tutorial.server.resolve("plugins/TFMCCore").toFile());
    when(server.getWorldContainer()).thenReturn(tutorial.server.toFile());
    when(server.getMessenger()).thenReturn(mock(Messenger.class));
    when(server.getScheduler()).thenReturn(scheduler);
    when(player.getName()).thenReturn("Builder");
    when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    when(player.getServer()).thenReturn(server);
    PersistentDataContainer own = mock(PersistentDataContainer.class);
    when(player.getPersistentDataContainer()).thenReturn(own);
    when(own.get(any(), any())).thenAnswer(call -> visited);
    doAnswer(call -> visited = call.getArgument(2)).when(own).set(any(), any(), any());
    when(player.hasPermission(anyString())).thenAnswer(call -> permissions.contains(call.<String>getArgument(0)));
  }

  @AfterEach
  void tearDown() {
    if (windows != null) windows.close();
  }

  private TutorialServer load() {
    TutorialServer on = TutorialServer.load(plugin, directory.resolve("none"), Clock.fixed(tutorial.now, ZoneOffset.UTC), 0, halted::add);
    if (on != null) on.startStations();
    return on;
  }

  private TutorialServer on() throws IOException {
    tutorial.write(CONFIG, "enabled: true\ndaily-reset: true\nbuttons:\n  storage:\n    icon: CHEST\n");
    return load();
  }

  private static void run(TutorialServer on, CommandSender sender, String command) throws CommandSyntaxException {
    CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    dispatcher.getRoot().addChild(new TutorialCommand(on).build());
    CommandSourceStack source = mock(CommandSourceStack.class);
    when(source.getSender()).thenReturn(sender);
    dispatcher.execute(command, source);
  }

  private List<String> says(TutorialServer on, String command) throws CommandSyntaxException {
    run(on, player, command);
    return said.only(player);
  }

  // ---- lock 1 ----

  @Test
  void lock1WithoutTheFileNothingHappensAtAll() throws IOException {
    tutorial.wreck();
    Map<String, String> before = tutorial.files();
    assertNull(TutorialServer.load(plugin));
    assertEquals(before, tutorial.files());
    assertEquals(List.of(), log);
    verify(plugin, never()).getServer();
  }

  @Test
  void lock1OnlyARealYesSwitchesItOn() throws IOException {
    tutorial.wreck();
    for (String config : List.of("", "enabled: false\ndaily-reset: true\n", "enabled: 'true'\ndaily-reset: true\n", "daily-reset: true\n")) {
      tutorial.write(CONFIG, config);
      Map<String, String> before = tutorial.files();
      assertNull(load());
      assertEquals(before, tutorial.files());
      assertEquals(List.of(), log);
    }
    for (String config : List.of("enabled: true\n", "enabled: true\ndaily-reset: false\n", "enabled: true\ndaily-reset: 1\n")) {
      tutorial.write(CONFIG, config);
      Map<String, String> before = tutorial.files();
      assertNotNull(load());
      assertEquals(before, tutorial.files());
      assertEquals(List.of(), log);
    }
    tutorial.write(CONFIG, "enabled: [true\n");
    Map<String, String> before = tutorial.files();
    assertNull(load());
    assertEquals(before, tutorial.files());
    assertTrue(log.getFirst().startsWith("SEVERE tutorial.yml could not be read"), log.toString());

    // a broken config must not leave a half-done reset behind
    tutorial.write("tutorial-reset/days/20261227-080012/journal.json",
        "{\"state\":\"started\",\"moved\":[],\"put\":[\"" + FakeTutorial.FACTION + "\"]}");
    tutorial.write(FakeTutorial.FACTION, "half");
    assertNull(load());
    assertFalse(Files.exists(tutorial.server.resolve(FakeTutorial.FACTION)));
    assertTrue(log.contains("WARNING The last map reset was cut off. The old files are back."), log.toString());

    Files.delete(tutorial.server.resolve("server.properties"));
    Files.createDirectories(tutorial.server.resolve("server.properties"));
    assertNull(load());
    assertEquals(List.of(), halted);
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void aConfigThatCannotBeSeenStillRepairsAHalfReset() throws IOException {
    tutorial.write(CONFIG, "enabled: true\ndaily-reset: true\n");
    tutorial.write("tutorial-reset/days/20261227-080012/journal.json",
        "{\"state\":\"started\",\"moved\":[],\"put\":[\"" + FakeTutorial.FACTION + "\"]}");
    tutorial.write(FakeTutorial.FACTION, "half");
    Path folder = tutorial.server.resolve(CONFIG).getParent();
    Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rw-------"));
    try {
      assertNull(load());
    } finally {
      Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
    }
    assertFalse(Files.exists(tutorial.server.resolve(FakeTutorial.FACTION)));
    assertTrue(log.getFirst().startsWith("SEVERE tutorial.yml could not be read"), log.toString());
  }

  // ---- the start ----

  @Test
  void theStartResetsAndLogsWhatItDid() throws IOException {
    tutorial.wreck();
    assertNotNull(on());
    assertEquals("clean city", tutorial.read(MapData.CITY));
    assertEquals(1, log.size());
    assertTrue(log.getFirst().startsWith("INFO Map reset to clean copy 1: 3 files put back, 5 removed, 0.0 MB written, "), log.toString());
  }

  @Test
  void aRefusedResetLogsOneClearErrorAndTheServerGoesOn() throws IOException {
    tutorial.wreck();
    Files.delete(tutorial.server.resolve("tutorial-server.txt"));
    assertNotNull(on());
    assertEquals(List.of("SEVERE THE MAP WAS NOT RESET: tutorial-server.txt is missing in the server folder"), log);
    assertEquals(List.of(), halted);
  }

  @Test
  void anUnexpectedErrorDoesNotStopTheStart() throws IOException {
    tutorial.wreck();
    when(server.getWorldContainer()).thenReturn(directory.resolve("gone").toFile());
    assertNull(on());
    assertTrue(log.getFirst().startsWith("SEVERE The daily reset could not run"), log.toString());
    assertEquals("wrecked city", tutorial.read(MapData.CITY));
    assertEquals(List.of(), halted);
  }

  @Test
  void aPluginReloadCannotResetTheMap() throws IOException {
    tutorial.wreck();
    when(server.getWorlds()).thenReturn(List.of(mock(World.class)));
    on();
    assertEquals("wrecked city", tutorial.read(MapData.CITY));
    assertTrue(log.getFirst().contains("already loaded"));
  }

  @Test
  void aCutOffResetIsRepairedAndAnUnrepairableOneStopsTheServer() throws IOException {
    String journal = "tutorial-reset/days/20261227-090000/journal.json";
    tutorial.write(journal, "{\"state\":\"started\",\"moved\":[],\"put\":[\"" + FakeTutorial.FACTION + "\"]}");
    tutorial.write(FakeTutorial.FACTION, "half");
    tutorial.write("tutorial-reset/days/99999999-999999/x", "x");
    on();
    assertEquals("WARNING The last map reset was cut off. The old files are back.", log.get(0));
    assertTrue(log.get(2).startsWith("SEVERE Map reset: the map was reset, but old files"), log.toString());

    tutorial.write(journal, "{\"state\":\"started\",\"moved\":[\"" + FakeTutorial.FACTION + "\"],\"put\":[]}");
    assertNull(on());
    assertEquals(List.of(1), halted);
    assertTrue(log.getLast().startsWith("SEVERE The server stops now"), log.toString());
  }

  @Test
  @SuppressWarnings({"rawtypes", "unchecked"})
  void theCommandAndTheListenerAreRegisteredOnlyHere() throws Exception {
    // Paper's event types need a running server; this is the same stand-in PluginLifecycleCoverageTest uses
    Class type = Class.forName("io.papermc.paper.plugin.lifecycle.event.types.LifecycleEventTypeProvider");
    Object provider = mock(type, RETURNS_DEEP_STUBS);
    var method = type.getDeclaredMethod("provider");
    method.setAccessible(true);
    LifecycleEventManager<Plugin> lifecycle = mock(LifecycleEventManager.class);
    when(plugin.getLifecycleManager()).thenReturn(lifecycle);
    PluginManager manager = mock(PluginManager.class);
    when(server.getPluginManager()).thenReturn(manager);
    when(manager.getPlugin("RPCharacters")).thenReturn(mock(Plugin.class));
    when(manager.getPlugin("ItemsAdder")).thenReturn(mock(Plugin.class));
    tutorial.write(CONFIG, "enabled: true\ndaily-reset: true\nwall-map: {frames: 0 0 0 1 1 0, corner: [0, 0]}\n"
        + "training: {one: [10, 20, 30, 90]}\n");
    TutorialServer on = load();
    try (var providers = mockStatic(type)) {
      providers.when(() -> method.invoke(null)).thenReturn(provider);
      on.enable();
    }
    verify(manager).registerEvents(on, plugin);
    verify(manager).registerEvents(any(Kits.class), eq(plugin));
    verify(manager).registerEvents(any(Leftovers.class), eq(plugin));
    verify(manager).registerEvents(any(Signs.class), eq(plugin));
    verify(manager).registerEvents(any(Storage.class), eq(plugin));
    verify(manager).registerEvents(any(Warps.class), eq(plugin));
    verify(manager).registerEvents(any(Window.Clicks.class), eq(plugin));
    verify(manager).registerEvents(any(Arrivals.class), eq(plugin));
    verify(manager).registerEvents(any(WallMap.class), eq(plugin));
    verify(manager).registerEvents(any(Training.class), eq(plugin));
    ArgumentCaptor<Runnable> look = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler, atLeastOnce()).runTaskTimer(eq(plugin), look.capture(), eq(100L), eq(100L));
    look.getValue().run();
    verify(scheduler, atLeastOnce()).runTaskTimer(eq(plugin), look.capture(), eq(10L), eq(10L));
    look.getAllValues().forEach(Runnable::run);
    on.close();
    ArgumentCaptor<LifecycleEventHandler> handler = ArgumentCaptor.forClass(LifecycleEventHandler.class);
    verify(lifecycle).registerEventHandler(any(LifecycleEventType.Prioritizable.class), handler.capture());
    ReloadableRegistrarEvent<Commands> event = mock(ReloadableRegistrarEvent.class);
    Commands commands = mock(Commands.class);
    when(event.registrar()).thenReturn(commands);
    handler.getValue().run(event);
    verify(commands).register(argThat(node -> node.getName().equals("tutorial")), eq(TutorialCommand.DESCRIPTION));
  }

  // ---- the commands ----

  @Test
  void editModeRemindsABuilderToSave() throws Exception {
    TutorialServer on = on();
    assertEquals(List.of("Edit mode is on. The map goes back to its clean copy at the next restart, so save your work with "
        + "/tutorial save all."), says(on, "tutorial edit"));
    on.onJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty()));
    assertEquals(List.of(UNSAVED), said.only(player));
    assertTrue(says(on, "tutorial status").contains("In edit mode: Builder"));
    assertEquals(List.of("Edit mode is off.", UNSAVED), says(on, "tutorial edit"));
    on.onJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty()));
    said.nothing();

    says(on, "tutorial edit");
    says(on, "tutorial save all confirm");
    assertEquals(List.of("Edit mode is off."), says(on, "tutorial edit"));
    says(on, "tutorial undo");
    says(on, "tutorial edit");
    tutorial.reset().copies.request(new CleanCopies.Request("undo", 1, "Builder", "2026-12-28T11:00:00"));
    assertEquals(List.of("Edit mode is off.", UNSAVED), says(on, "tutorial edit"));
  }

  @Test
  void saveAsksFirstAndUndoCancelsOrGoesBack() throws Exception {
    TutorialServer on = on();
    CleanCopies copies = tutorial.reset().copies;
    assertTrue(says(on, "tutorial save all").getFirst().startsWith("This makes the whole map"));
    assertNull(copies.request());
    assertEquals(List.of("The map will be saved at the next restart, before the reset. /tutorial undo cancels that."),
        says(on, "tutorial save all confirm"));
    assertEquals(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T08:00:12"), copies.request());
    assertTrue(says(on, "tutorial status").contains("Next restart: the map is saved first, asked by Builder."));
    assertEquals(List.of("Cancelled. The next restart puts back the current clean copy."), says(on, "tutorial undo"));
    assertNull(copies.request());
    assertEquals(List.of("There is no older clean copy."), says(on, "tutorial undo"));

    says(on, "tutorial save all confirm");
    tutorial.write(MapData.CITY, "built city");
    tutorial.now = tutorial.now.plusSeconds(60);
    on = load();
    assertEquals(List.of("The map goes back to clean copy 1 at the next restart. /tutorial undo cancels that."),
        says(on, "tutorial undo"));
    assertTrue(says(on, "tutorial status").contains("Next restart: back to the clean copy before this one, asked by Builder."));
    tutorial.now = tutorial.now.plusSeconds(60);
    load();
    assertEquals("clean city", tutorial.read(MapData.CITY));
  }

  @Test
  void statusTellsWhatTheLastResetDid() throws Exception {
    tutorial.wreck();
    TutorialServer on = on();
    on.onJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty()));
    assertEquals(List.of("Tutorial map", "Last reset: 2026-12-28 08:00 UTC, clean copy 1, 8 files changed.",
        "Clean copy 1, saved 2026-12-27 08:00 UTC by Builder.", "Visitors since the restart: 1"), says(on, "tutorial status"));

    tutorial.write(CONFIG, "enabled: true\n");
    assertEquals("The daily reset is switched off.", says(load(), "tutorial status").get(1));
    // nothing would take the save, so it isn't promised either
    assertEquals(List.of("That did not work: the daily reset is switched off, and only it saves or goes back"),
        says(load(), "tutorial save all confirm"));
    assertFalse(Files.exists(tutorial.server.resolve("tutorial-reset/request.json")));

    Files.delete(tutorial.server.resolve("tutorial-reset/current"));
    on = on();
    assertEquals(List.of("Tutorial map", "Not reset on 2026-12-28 08:00 UTC: there is no clean copy 0",
        "Visitors since the restart: 0"), says(on, "tutorial status"));
    assertEquals(List.of("There is no older clean copy."), says(on, "tutorial undo"));
    tutorial.write("tutorial-reset/current", "x");
    assertEquals(List.of("That did not work: For input string: \"x\""), says(on, "tutorial undo"));
  }

  @Test
  void eachCommandNeedsItsPermission() throws Exception {
    TutorialServer on = on();
    windows = new FakeWindows(server, player); // every /tutorial opens one
    assertEquals("Usage: /tutorial status, fix, edit, save, undo or reset.", says(on, "tutorial").getLast());
    for (String only : List.of(TutorialCommand.EDIT, TutorialCommand.FIX, TutorialCommand.SAVE, TutorialCommand.STATUS)) {
      permissions.clear();
      permissions.add(only);
      says(on, "tutorial");
      Map<String, String> needs = Map.of("tutorial edit", TutorialCommand.EDIT, "tutorial save all", TutorialCommand.SAVE,
          "tutorial undo", TutorialCommand.SAVE, "tutorial status", TutorialCommand.STATUS, "tutorial fix all", TutorialCommand.FIX,
          "tutorial fix nowhere", TutorialCommand.FIX, "tutorial save nowhere", TutorialCommand.SAVE, "tutorial reset cancel", TutorialCommand.SAVE,
          "tutorial reset", TutorialCommand.SAVE);
      for (var command : needs.entrySet()) {
        if (command.getValue().equals(only)) says(on, command.getKey());
        else assertThrows(CommandSyntaxException.class, () -> run(on, player, command.getKey()), command.getKey());
      }
    }
    permissions.clear();
    assertEquals(List.of(), says(on, "tutorial"));
    ConsoleCommandSender console = mock(ConsoleCommandSender.class);
    when(console.hasPermission(anyString())).thenReturn(true);
    assertThrows(CommandSyntaxException.class, () -> run(on, console, "tutorial edit"));
    assertThrows(CommandSyntaxException.class, () -> run(on, console, "tutorial fix here"));
    for (String own : List.of("go forge", "return", "empty", "forge")) assertThrows(CommandSyntaxException.class, () -> run(on, console, "tutorial " + own));
  }

  // ---- visitors ----

  @Test
  void aVisitorGoesToAStationAndLeavesWithEmptyBags() throws Exception {
    TutorialServer on = withStation(new ArrayList<>());
    permissions.clear();
    ConsoleCommandSender console = mock(ConsoleCommandSender.class);
    run(on, console, "tutorial");
    assertEquals(List.of("What do you want to learn?", "■ Craft: Forge, Farm"), said.only(console));
    when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.completedFuture(true), CompletableFuture.completedFuture(false));
    assertEquals(List.of("This is Forge.", "Read more with /guide smithing."), says(on, "tutorial go forge"));
    ArgumentCaptor<Location> place = ArgumentCaptor.forClass(Location.class);
    verify(player).teleportAsync(place.capture());
    assertEquals(new Location(server.getWorld(MapData.WORLD), 11, 1, 11, 90, 5), place.getValue());
    assertEquals(List.of("There is no way there right now."), says(on, "tutorial go forge"));
    when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.failedFuture(new IllegalStateException()));
    assertEquals(List.of("There is no way there right now."), says(on, "tutorial go forge"));
    when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.completedFuture(true));
    assertEquals(List.of("This is Farm."), says(on, "tutorial go farm"));
    when(server.getWorld(MapData.WORLD)).thenReturn(null);
    assertEquals(List.of("There is no way there right now."), says(on, "tutorial go forge"));

    PlayerInventory inventory = mock(PlayerInventory.class);
    when(player.getInventory()).thenReturn(inventory);
    InventoryView view = mock(InventoryView.class);
    when(player.getOpenInventory()).thenReturn(view);
    Inventory chest = mock(Inventory.class);
    when(view.getTopInventory()).thenReturn(chest);
    assertEquals(List.of("Nothing you carry was lent to you."), says(on, "tutorial return"));
    ItemStack lent = mock(ItemStack.class);
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(lent.getPersistentDataContainer()).thenReturn(data);
    when(data.get(any(), any())).thenReturn("forge/0");
    when(player.getItemOnCursor()).thenReturn(lent);
    assertEquals(List.of("What was lent to you is back with the lantern."), says(on, "tutorial return"));
    assertEquals(List.of("Everything you carry and wear will be gone for good. [Empty my bags]"), says(on, "tutorial empty"));
    verify(inventory, never()).clear();
    assertEquals(List.of("Your bags are empty."), says(on, "tutorial empty confirm"));
    verify(inventory).clear();
    verify(chest, never()).clear();
    CraftingInventory grid = mock(CraftingInventory.class);
    when(view.getTopInventory()).thenReturn(grid);
    when(grid.getMatrix()).thenReturn(new ItemStack[4]);
    when(grid.getHolder()).thenReturn(player);
    says(on, "tutorial empty confirm");
    verify(grid).clear();
  }

  @Test
  void aVisitorTypesWhatTheyLookFor() throws Exception {
    TutorialServer on = withStation(new ArrayList<>());
    permissions.clear();
    when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.completedFuture(true));
    assertEquals(List.of("This is Farm."), says(on, "tutorial where is my wheat"));
    assertEquals(List.of("Which one do you mean? Forge, Farm"), says(on, "tutorial helmet"));
    assertThrows(CommandSyntaxException.class, () -> run(on, player, "tutorial status"));
    CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    dispatcher.getRoot().addChild(new TutorialCommand(on).build());
    CommandSourceStack source = mock(CommandSourceStack.class);
    when(source.getSender()).thenReturn(player);
    assertEquals(List.of("wheat"), dispatcher.getCompletionSuggestions(dispatcher.parse("tutorial wh", source)).get().getList().stream()
        .map(Suggestion::getText).toList());
  }

  @Test
  void whoeverJoinsIsWelcomedOnceTheyHaveACharacter() throws Exception {
    TutorialServer on = withStation(new ArrayList<>());
    ArgumentCaptor<Runnable> welcome = ArgumentCaptor.forClass(Runnable.class);
    on.arrived(player); // a character changed later
    verify(scheduler, never()).runTaskLater(any(), any(Runnable.class), anyLong());
    on.onJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty())); // no RPCharacters here: at once
    on.arrived(player);
    verify(scheduler).runTaskLater(eq(plugin), welcome.capture(), anyLong());
    welcome.getValue().run();
    said.nothing();
    when(player.isOnline()).thenReturn(true);
    welcome.getValue().run();
    assertEquals(List.of("Welcome, Builder! Here you learn the game by trying it.", "[New here? Start, about 10 minutes]  [I'm looking for something]"), said.only(player));
  }

  // ---- stations ----

  /** A server with one station over two chunks. Work for the server thread waits in {@code later}. */
  private TutorialServer withStation(List<Runnable> later) throws IOException {
    FakeCity city = new FakeCity(plugin, server, tutorial);
    city.set(11, 0, 11, "stone");
    city.saved();
    city.set(11, 0, 11, "air");
    PluginManager manager = mock(PluginManager.class);
    when(server.getPluginManager()).thenReturn(manager);
    when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
      synchronized (later) {
        later.add(call.getArgument(1));
      }
      return null;
    });
    when(player.getLocation()).thenReturn(new Location(city.world, 11, 1, 11), new Location(city.world, 90, 1, 90));
    tutorial.write(CONFIG, "enabled: true\ndaily-reset: true\nlobby: hub\ntopics: {craft: {name: Craft, icon: ANVIL}}\nstations:\n  forge:\n    name: Forge\n"
        + "    topic: craft\n    search: [helmet]\n    guide: smithing\n    place: [11, 1, 11, 90, 5]\n    borders: 10 0 10 20 5 12\n"
        + "  farm: {name: Farm, topic: craft, search: [helmet, wheat], place: [90, 1, 11, 0, 0], borders: 200 0 200 201 5 201}\n"
        + "  pier: {name: Pier, place: [90, 1, 11, 0, 0], borders: 200 0 200 201 5 201}\n"
        + "wall-map: {frames: 0 0 0 1 1 0, corner: [0, 0]}\n");
    return load();
  }

  /** Runs the server thread's work until this many answers were sent. */
  private List<String> answers(List<Runnable> later, int count) throws InterruptedException {
    List<String> answers = new ArrayList<>();
    for (long end = System.nanoTime() + 20_000_000_000L; answers.size() < count && System.nanoTime() < end; Thread.sleep(2)) {
      List<Runnable> now;
      synchronized (later) {
        now = List.copyOf(later);
        later.clear();
      }
      now.forEach(Runnable::run);
      answers.addAll(said.only(player));
    }
    return answers;
  }

  @Test
  void aHelperPutsTheStationBackAndABuilderSavesIt() throws Exception {
    List<Runnable> later = new ArrayList<>();
    TutorialServer on = withStation(later);
    run(on, player, "tutorial fix here");
    assertEquals(List.of("Forge: 1 places put back, 0 wait for the restart.", "The repair is done."), answers(later, 2));
    assertEquals(List.of("You are not in a station."), says(on, "tutorial fix here"));
    assertEquals(List.of("There is no station called mine."), says(on, "tutorial fix mine"));
    run(on, player, "tutorial save FORGE");
    assertEquals(List.of("Forge is part of the clean copy now, 0 places changed. /tutorial undo takes it back at the next restart."),
        answers(later, 1));

    CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    dispatcher.getRoot().addChild(new TutorialCommand(on).build());
    CommandSourceStack source = mock(CommandSourceStack.class);
    when(source.getSender()).thenReturn(player);
    assertEquals(List.of("all", "farm", "forge", "here", "pier"), dispatcher.getCompletionSuggestions(dispatcher.parse("tutorial fix ", source)).get()
        .getList().stream().map(Suggestion::getText).toList());
  }

  @Test
  void theStationsAreLookedAtEveryFewSeconds() throws Exception {
    TutorialServer on = withStation(new ArrayList<>());
    doReturn(List.of(player)).when(server).getOnlinePlayers();
    Location forge = new Location(player.getLocation().getWorld(), 11, 1, 11);
    when(player.getLocation()).thenReturn(forge);
    says(on, "tutorial edit");
    ArgumentCaptor<Runnable> look = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler).runTaskTimer(eq(plugin), look.capture(), eq(100L), eq(100L));
    look.getValue().run();
    assertTrue(says(on, "tutorial status").contains("Left alone for builders: Forge"));
    says(on, "tutorial edit");
    assertFalse(says(on, "tutorial status").contains("Left alone for builders: Forge"));

    // a builder who just came is seen before the next look
    Location away = new Location(forge.getWorld(), 500, 1, 500);
    when(player.getLocation()).thenReturn(away);
    says(on, "tutorial edit");
    when(player.getLocation()).thenReturn(forge);
    assertEquals(List.of("Forge is left alone, a builder works there or waits for the save at the restart.", "The repair is done."),
        says(on, "tutorial fix forge"));
  }

  @Test
  void withoutAResetThatWorkedTheStationsAreOff() throws Exception {
    withStation(new ArrayList<>());
    TutorialServer on = on();
    says(on, "tutorial reset");
    verify(scheduler).runTaskTimer(eq(plugin), any(Runnable.class), eq(0L), eq(20L));
    String config = "enabled: true\nstations: {forge: {place: [1, 1, 1, 0, 0], borders: 10 0 10 20 5 12}}\n";
    for (String reset : List.of("", "daily-reset: true\n")) {
      tutorial.write(CONFIG, config + reset);
      if (!reset.isEmpty()) Files.delete(tutorial.server.resolve("tutorial-server.txt"));
      on = load();
      for (String command : List.of("reset", "fix all", "fix here", "fix forge", "save forge"))
        assertEquals(List.of("The map was not put back at the last start, so stations are switched off. See /tutorial status."),
            says(on, "tutorial " + command));
      assertEquals(List.of(), on.stations().all());
    }
  }

  @Test
  void whenThePlanCannotBeReadNothingIsPutBackOverIt() throws Exception {
    TutorialServer on = on();
    says(on, "tutorial edit");
    Files.createDirectories(tutorial.server.resolve("tutorial-reset/request.json"));
    on.startStations();
    assertEquals(List.of("Edit mode is off."), says(on, "tutorial edit"));
    assertTrue(log.contains("WARNING What is planned for the restart could not be read"), log.toString());
  }

  @Test
  void theReasonIsTheOneAtTheBottom() {
    assertEquals("full", TutorialServer.reason(new RuntimeException("outer", new IOException("full"))));
    assertEquals("java.lang.IllegalStateException", TutorialServer.reason(new IllegalStateException()));
  }

  @Test
  void aDamagedPlanDoesNotStopTheStart() throws Exception {
    on();
    Files.writeString(tutorial.server.resolve("tutorial-reset/request.json"), "not a plan");
    log.clear();
    says(on(), "tutorial edit");
    assertTrue(log.contains("WARNING What is planned for the restart could not be read"), log.toString());
  }
}
