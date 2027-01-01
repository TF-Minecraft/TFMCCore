package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.rpcharacters.lifecycle.CharacterActivatedEvent;
import net.tfminecraft.tfmccore.testsupport.Said;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import net.tfminecraft.tlibs.objects.api.subapi.ItemCreator;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;

/** How a visitor finds a tutorial: the window, the search, the join lines, and the lines at the end of a station. */
class CityMenuTest {
  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final World world = mock(World.class);
  private final Player player = mock(Player.class);
  private final Kits kits = mock(Kits.class);
  private final Lobby lobby = mock(Lobby.class);
  private final Storage storage = mock(Storage.class);
  private final List<Runnable> later = new ArrayList<>();
  private final List<String> log = new ArrayList<>();
  private final Station spawn = station("spawn", "Spawn", "", 0);
  private final Station character = station("character", "Character", "start", 100, "name");
  private final Station chat = station("quick_chat", "Quick chat", "start", 200, "talk");
  private final Station guns = station("guns", "Guns", "fight", 300, "gun", "rifle");
  private final Station death = station("fights_and_death", "Fights and death", "fight", 400, "rifle", "grave digging");
  private final Station lost = station("lost", "Lost", "nowhere", 500);
  private final List<Station> all = List.of(spawn, character, chat, guns, death, lost);
  private String visited;
  private Course course;
  private Visits visits;
  private CityMenu menu;
  private FakeWindows windows;

  private static Station station(String id, String name, String topic, float x, String... search) {
    Lesson lesson = new Lesson(topic, new Icon("", Material.STONE), "to " + id, "a " + id, List.of(search), search.length > 1 ? "to_" + id : "", topic.isEmpty() ? List.of() : List.of(x + 5.0, 1.0, 0.0));
    return new Station(id, name, lesson, List.of(x, 0f, 0f, 0f, 0f), new Box(0, 0, 0, 1, 1, 1), List.of(), Map.of(), Set.of(), Set.of(), List.of(), "", "");
  }

  @BeforeEach
  void setUp() throws Exception {
    when(plugin.getServer()).thenReturn(server);
    BukkitScheduler scheduler = mock(BukkitScheduler.class);
    when(server.getScheduler()).thenReturn(scheduler);
    when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
      later.add(call.getArgument(1));
      return null;
    });
    when(server.getWorld(MapData.WORLD)).thenReturn(world);
    when(world.getName()).thenReturn(MapData.WORLD);
    when(player.getName()).thenReturn("Visitor");
    when(player.teleportAsync(any(Location.class))).thenReturn(CompletableFuture.completedFuture(true));
    PersistentDataContainer own = mock(PersistentDataContainer.class);
    when(player.getPersistentDataContainer()).thenReturn(own);
    when(own.get(any(), any())).thenAnswer(call -> visited);
    doAnswer(call -> visited = call.getArgument(2)).when(own).set(any(), any(), any());
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    logger.addHandler(new Handler() {
      @Override public void publish(LogRecord record) { log.add(record.getMessage()); }
      @Override public void flush() {}
      @Override public void close() {}
    });
    YamlConfiguration config = new YamlConfiguration();
    config.loadFromString("{start: {name: Start here, icon: COMPASS}, fight: {name: Fight, icon: nonsense}, empty: {name: Empty}, wrong: 1}");
    course = new Course(config, all, logger);
    visits = new Visits(all);
    YamlConfiguration shortcuts = new YamlConfiguration();
    shortcuts.loadFromString("""
        dummies: {name: Dummies, icon: ARMOR_STAND, about: Hit them, go: guns, place: [310, 1, 2, 90, 5]}
        gear:
          name: Practice gear
          about: Free gear
          page:
            iron: {name: Iron, about: All iron, run: tfmc kit iron, undo: tfmc kit iron remove}
            magic: {name: Magic, about: Every spell, run: tfmc magic help}
        magic: {name: Magic, about: To the ring, go: quick_chat}
        wrong: 1
        """);
    menu = new CityMenu(plugin, course, Shortcut.all(shortcuts), Map.of("start", new Icon("", Material.TORCH)), kits, visits, storage, lobby);
    windows = new FakeWindows(server, player);
  }

  @AfterEach
  void tearDown() {
    windows.close();
  }

  private void click(int slot) {
    click(slot, true);
  }

  private void click(int slot, boolean left) {
    windows.click(slot, left);
    List<Runnable> now = List.copyOf(later);
    later.clear();
    now.forEach(Runnable::run);
  }

  private static List<String> ids(List<Station> stations) {
    return stations.stream().map(Station::id).toList();
  }

  // ---- the order ----

  @Test
  void topicsHoldTheirStationsInOrder() {
    assertEquals(List.of("Start here", "Fight"), course.topics().stream().map(Course.Topic::name).toList());
    assertEquals(List.of(Material.COMPASS, Material.BOOK), course.topics().stream().map(topic -> topic.icon().plain()).toList());
    assertEquals(List.of("tutorial.yml: station lost has an unknown topic, so the menu leaves it out"), log);
    assertSame(chat, course.next(character));
    assertNull(course.next(chat));
    assertNull(course.next(spawn));
    assertEquals(List.of(), new Course(null, List.of(spawn), Logger.getAnonymousLogger()).topics());
    assertNull(new Course(null, List.of(spawn), Logger.getAnonymousLogger()).resume(List.of()));
  }

  @Test
  void aVisitorGoesOnAfterTheStationSeenLast() {
    assertSame(character, course.resume(List.of()));
    assertSame(chat, course.resume(List.of("character")));
    assertSame(death, course.resume(List.of("guns")));
    assertSame(character, course.resume(List.of("guns", "fights_and_death")));
    assertSame(character, course.resume(List.of("a station of the past")));
    assertNull(course.resume(List.of("guns", "fights_and_death", "character", "quick_chat")));
  }

  // ---- the search ----

  @Test
  void aFewWordsFindTheStation() {
    assertEquals(List.of("guns"), ids(course.find("gun")));
    assertEquals(List.of("guns"), ids(course.find("How to make a GUN?")));
    assertEquals(List.of("guns"), ids(course.find("gunsmith")));
    assertEquals(List.of("quick_chat"), ids(course.find("quick_chat")));
    assertEquals(List.of("quick_chat"), ids(course.find(" quick chat ")));
    assertEquals(List.of("quick_chat"), ids(course.find("chatting")));
    assertEquals(List.of("fights_and_death"), ids(course.find("grave")));
    assertEquals(List.of("guns", "fights_and_death"), ids(course.find("rifle")));
    assertEquals(List.of("fights_and_death"), ids(course.find("rifle death")));
    assertEquals(List.of(), course.find("and"));
    assertEquals(List.of(), course.find("gu"));
    assertEquals(List.of(), course.find("?!"));
    assertEquals(Set.of("guns", "gun"), course.suggest("Gu"));
    assertEquals(Set.of("spawn", "character", "quick chat", "guns", "fights and death", "lost"), course.suggest(""));
  }

  @Test
  void theSearchGoesThereOrAsks() {
    menu.search(player, "gun");
    assertEquals(List.of("This is Guns."), said.only(player));
    assertEquals("guns", visited);
    menu.search(player, "rifle");
    assertEquals(List.of("Which one do you mean? Guns, Fights and death"), said.only(player));
    menu.search(player, "<red>cheese");
    assertEquals(List.of("There is no tutorial about <red>cheese. [See all tutorials]"), said.only(player));
  }

  @Test
  void aShortcutOnTheFirstPageIsHandedBackWithARightClickToo() throws Exception {
    YamlConfiguration one = new YamlConfiguration();
    one.loadFromString("iron: {name: Iron, about: All iron, run: tfmc kit iron, undo: tfmc kit iron remove}");
    new CityMenu(plugin, course, Shortcut.all(one), Map.of(), kits, visits, storage, lobby).open(player);
    click(31, false);
    verify(player).chat("/tfmc kit iron remove");
  }

  // ---- visits ----

  @Test
  void eachVisitIsKeptOnceAndTheLastOneComesLast() {
    assertEquals(List.of(), visits.of(player));
    visited = "";
    assertEquals(List.of(), visits.of(player));
    visits.add(player, guns);
    visits.add(player, character);
    visits.add(player, character);
    assertEquals(List.of("guns", "character"), visits.of(player));
    visits.add(player, guns);
    visits.add(player, spawn);
    assertEquals(List.of("character", "guns"), visits.of(player));
  }

  @Test
  void onFootAStationCountsAfterAMomentThere() {
    when(player.getLocation()).thenReturn(new Location(world, 104, 0, 0), new Location(world, 150, 0, 0), new Location(world, 104, 0, 0),
        new Location(world, 197, 0, 0), new Location(world, 201, 0, 0));
    for (int look = 0; look < 4; look++) visits.look(List.of(player));
    assertNull(visited);
    visits.look(List.of(player));
    assertEquals("quick_chat", visited);
    World elsewhere = mock(World.class);
    when(elsewhere.getName()).thenReturn("lobby");
    when(player.getLocation()).thenReturn(new Location(elsewhere, 300, 0, 0));
    visits.look(List.of(player));
    visits.look(List.of(player));
    assertEquals("quick_chat", visited);
  }

  // ---- the window ----

  @Test
  void theWindowShowsTheTopicsAndLeadsToAStation() {
    menu.open(player);
    assertEquals("What do you want to learn?", windows.title);
    assertEquals("New here? Start: The basics in about 10 minutes, one station after the other / You can stop or skip at any time", windows.buttons.get(4));
    assertEquals("Start here: ■ Character / ■ Quick chat / Click to see them", windows.buttons.get(12));
    assertEquals(Set.of(4, 12, 13, 30, 31, 32, 45, 47, 49, 51, 53), windows.buttons.keySet());
    click(20);
    click(60);
    click(13);
    assertEquals("Fight", windows.title);
    assertEquals(Map.of(12, "Guns: Learn: to guns / Do: a guns / Click to go there",
        13, "Fights and death: Learn: to fights_and_death / Do: a fights_and_death / Click to go there",
        22, "Back to all topics"), windows.buttons);
    click(22);
    click(13);
    click(12);
    assertFalse(windows.isOpen());
    assertEquals(List.of("This is Guns."), said.only(player));
    verify(player).teleportAsync(new Location(world, 300, 0, 0, 0, 0));
    menu.open(player);
    assertEquals("Continue: Fights and death: Or pick anything else, in any order", windows.buttons.get(4));
    assertEquals("Fight: ✔ Guns / ■ Fights and death / Click to see them", windows.buttons.get(13));
    click(13);
    assertTrue(windows.buttons.get(12).contains("✔ Visited"));
    visited = "character,quick_chat,guns,fights_and_death";
    menu.open(player);
    assertFalse(windows.buttons.containsKey(4));
  }

  @Test
  void theOtherButtonsDoWhatTheySay() {
    menu.open(player);
    click(45);
    assertEquals(List.of("Nothing you carry was lent to you."), said.only(player));
    assertFalse(windows.isOpen());
    menu.open(player);
    click(49);
    assertEquals(List.of("This is Spawn."), said.only(player));
    assertNull(visited);
    menu.open(player);
    click(53);
    assertEquals(List.of("Everything you carry and wear will be gone for good. [Empty my bags]"), said.only(player));
    menu.open(player);
    assertTrue(windows.made.contains(Material.TORCH));
    click(4);
    assertEquals(List.of("This is Character."), said.only(player));
    menu.open(player);
    click(51);
    verify(storage).giveChest(player);
    assertFalse(windows.isOpen());
    menu.open(player);
    click(47);
    verify(storage).open(player);
  }

  @Test
  void whoWantsToTrySomethingIsThereAtOnce() {
    menu.open(player);
    assertEquals("Try: Dummies: Hit them / Click to go there", windows.buttons.get(30));
    assertEquals("Try: Practice gear: Free gear / Click to see them", windows.buttons.get(31));
    click(30, false);
    said.nothing();
    click(31);
    assertEquals("Practice gear", windows.title);
    assertEquals(Map.of(12, "Iron: All iron / Click to use it / Right-click to hand it back", 13, "Magic: Every spell / Click to use it",
        22, "Back to all topics"), windows.buttons);
    click(12, false);
    verify(player).chat("/tfmc kit iron remove");
    click(12);
    verify(player).chat("/tfmc kit iron");
    assertEquals("What do you want to learn?", windows.title);
    assertTrue(windows.isOpen());
    click(30);
    assertFalse(windows.isOpen());
    verify(player).teleportAsync(new Location(world, 310, 1, 2, 90, 5));
    assertEquals(List.of("This is Guns."), said.only(player));
    menu.open(player);
    click(32);
    verify(player).teleportAsync(new Location(world, 200, 0, 0, 0, 0));
    assertEquals(List.of(), Shortcut.all(null));
  }

  @Test
  void aClickCountsOnlyWhileTheWindowIsOpen() {
    menu.open(player);
    windows.click(4);
    player.closeInventory();
    later.forEach(Runnable::run);
    said.nothing();
  }

  // ---- joining ----

  @Test
  void aNewcomerStartsAndOthersGoOn() {
    menu.welcome(player);
    assertEquals(List.of("Welcome, Visitor! Here you learn the game by trying it.", "[New here? Start, about 10 minutes]  [I'm looking for something]"), said.only(player));
    visited = "character";
    menu.welcome(player);
    assertEquals("[Continue: Quick chat]  [I'm looking for something]", said.only(player).getLast());
    visited = "character,quick_chat,guns,fights_and_death";
    menu.welcome(player);
    assertEquals("You have seen every tutorial. [I'm looking for something]", said.only(player).getLast());
  }

  @Test
  void aChosenCharacterCountsAsArriving() {
    List<Player> arrived = new ArrayList<>();
    CharacterActivatedEvent event = mock(CharacterActivatedEvent.class);
    new Arrivals(arrived::add).onCharacter(event);
    when(event.getOwner()).thenReturn(player);
    new Arrivals(arrived::add).onCharacter(event);
    assertEquals(List.of(player), arrived);
  }

  // ---- the end of a station ----

  private final Map<Entity, Location> standing = new HashMap<>();
  private final Map<Entity, String> texts = new HashMap<>();
  private final Set<Entity> seen = new HashSet<>();
  private boolean valid = true;

  @SuppressWarnings("unchecked")
  private void spawns() {
    when(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer(call -> call.<Integer>getArgument(0) != 505 >> 4);
    when(world.spawn(any(Location.class), any(Class.class), any(Consumer.class))).thenAnswer(call -> {
      Entity entity = mock(call.<Class<? extends Entity>>getArgument(1));
      standing.put(entity, call.getArgument(0));
      when(entity.isValid()).thenAnswer(ask -> valid);
      if (entity instanceof TextDisplay text) doAnswer(set -> texts.put(entity,
          PlainTextComponentSerializer.plainText().serialize(set.<Component>getArgument(0)))).when(text).text(any());
      doAnswer(gone -> standing.remove(entity)).when(entity).remove();
      call.<Consumer<Entity>>getArgument(2).accept(entity);
      verify(entity).setPersistent(false);
      verify(entity).setVisibleByDefault(false);
      return entity;
    });
    when(player.canSee(any(Entity.class))).thenAnswer(call -> seen.contains(call.<Entity>getArgument(0)));
    doAnswer(call -> seen.add(call.getArgument(1))).when(player).showEntity(eq(plugin), any());
    doAnswer(call -> seen.remove(call.<Entity>getArgument(1))).when(player).hideEntity(eq(plugin), any());
  }

  private Entity text(double x) {
    return at(TextDisplay.class, x);
  }

  private Entity area(double x) {
    return at(Interaction.class, x);
  }

  private Entity at(Class<?> kind, double x) {
    return standing.entrySet().stream().filter(one -> kind.isInstance(one.getKey()) && one.getValue().getX() == x).findFirst().orElseThrow().getKey();
  }

  /** Puts the eyes there, looking at this point of the text at x: so far right of its middle, so far above its lower edge. */
  private void lookAt(Vector eye, double x, double right, double up) {
    Vector look = new Vector(x, 1, 0).subtract(eye);
    // The text turns with the view, so the aim is found step by step
    for (int step = 0; step < 50; step++) {
      Vector ahead = look.clone().normalize(), side = ahead.clone().crossProduct(new Vector(0, 1, 0)).normalize();
      look = new Vector(x, 1, 0).add(side.clone().multiply(right)).add(side.clone().crossProduct(ahead).multiply(up)).subtract(eye);
    }
    Location at = new Location(world, eye.getX(), eye.getY(), eye.getZ()).setDirection(look);
    when(player.getEyeLocation()).thenAnswer(call -> at.clone());
    when(player.getLocation()).thenAnswer(call -> at.clone().subtract(0, 1.62, 0));
  }

  private boolean rightClick(Signs signs, Entity entity, EquipmentSlot hand) {
    PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(player, entity, hand);
    signs.onClick(event);
    return event.isCancelled();
  }

  private Signs signs() {
    spawns();
    Signs signs = new Signs(plugin, menu);
    signs.look(null);
    signs.look(world);
    return signs;
  }

  @Test
  void theEndOfAStationLeadsOnAndTheEndOfATopicToTheMenu() {
    Signs signs = signs();
    assertEquals(8, standing.size()); // not the one whose chunk is not loaded
    assertEquals("Next: Quick chat\nRight-click to go there\n\nAll tutorials", texts.get(text(105)));
    assertEquals("You know enough to play\nRight-click for all tutorials\n\nBack to the Lobby", texts.get(text(205)));
    assertEquals("Next: pick a topic\nRight-click for all tutorials", texts.get(text(405)));
    Vector near = new Vector(105, 2, 3);
    lookAt(near, 105, 0, 0.6);
    assertFalse(rightClick(signs, player, EquipmentSlot.HAND));
    assertTrue(rightClick(signs, area(105), EquipmentSlot.OFF_HAND));
    said.nothing();
    assertTrue(rightClick(signs, area(105), EquipmentSlot.HAND));
    assertEquals(List.of("This is Quick chat."), said.only(player));
    assertEquals("character,quick_chat", visited);
    visited = null;
    lookAt(new Vector(208, 2, 0), 205, 0, 0.1);
    rightClick(signs, area(205), EquipmentSlot.HAND);
    assertEquals("quick_chat", visited); // the Lobby keeps it too
    verify(lobby).send(player);
    assertFalse(windows.isOpen());
    lookAt(new Vector(402, 3, 1), 405, 0, 0.1);
    rightClick(signs, area(405), EquipmentSlot.HAND);
    assertTrue(windows.isOpen());

    Set<Entity> before = Set.copyOf(standing.keySet());
    signs.look(world);
    assertEquals(before, standing.keySet());
    valid = false;
    signs.look(world);
    signs.follow(List.of(player)); // nothing to show between the two looks
    valid = true;
    assertEquals(8, standing.size());
    assertTrue(standing.keySet().stream().noneMatch(before::contains));
    signs.close();
    assertEquals(Map.of(), standing);
  }

  @Test
  void theLineUnderTheCrosshairIsTheOneThatReacts() {
    Signs signs = signs();
    // From every side, close by and far away, from above and from below
    for (Vector from : List.of(new Vector(0, 1.6, 1), new Vector(0, 0.6, 4), new Vector(3, 1, -3), new Vector(-2, 2.5, 0.5), new Vector(1, -1.5, 2))) {
      Vector eye = new Vector(105, 1, 0).add(from);
      Map<Double, String> reacts = Map.of(-0.3, "", -0.1, "menu", 0.12, "menu", 0.36, "menu", 0.39, "next", 0.6, "next", 0.95, "next", 1.2, "");
      reacts.forEach((up, expected) -> {
        for (double right : new double[] {-0.8, 0, 0.8}) assertEquals(expected, clicked(signs, eye, right, up), from + " " + right + " " + up);
      });
      if (from.length() < 3) continue; // too close to look at both ends
      assertEquals("next", clicked(signs, eye, 1.7, 0.6));
      assertEquals("", clicked(signs, eye, 1.7, 0.1)); // that line is shorter
      assertEquals("", clicked(signs, eye, -2.3, 0.6));
    }
    Location away = new Location(world, 105, 2, 3).setDirection(new Vector(0, 0, 1));
    when(player.getEyeLocation()).thenReturn(away);
    rightClick(signs, area(105), EquipmentSlot.HAND);
    said.nothing();
  }

  private String clicked(Signs signs, Vector eye, double right, double up) {
    player.closeInventory();
    lookAt(eye, 105, right, up);
    assertTrue(rightClick(signs, area(105), EquipmentSlot.HAND));
    return windows.isOpen() ? "menu" : said.only(player).isEmpty() ? "" : "next";
  }

  @Test
  void theLinesShowAtTheSameDistanceForEverybodyAndOnlyWhoLooksAtThemCanClick() {
    Signs signs = signs();
    lookAt(new Vector(105, 2.62, 12.5), 105, 0, 0.6);
    signs.follow(List.of(player));
    assertEquals(Set.of(), seen);
    lookAt(new Vector(105, 2.62, 11.9), 105, 0, 0.6);
    signs.follow(List.of(player));
    assertEquals(Set.of(text(105)), seen);
    lookAt(new Vector(105, 2.62, 4), 105, 0, 0.6);
    signs.follow(List.of(player));
    signs.follow(List.of(player));
    assertEquals(Set.of(text(105), area(105)), seen);
    verify(player, times(2)).showEntity(eq(plugin), any());
    when(world.rayTraceBlocks(any(), any(), anyDouble(), any(), anyBoolean())).thenReturn(mock(RayTraceResult.class));
    signs.follow(List.of(player));
    assertEquals(Set.of(text(105)), seen); // a chest in front of it
    when(world.rayTraceBlocks(any(), any(), anyDouble(), any(), anyBoolean())).thenReturn(null);
    lookAt(new Vector(105, 2.62, 4), 105, 0, -1);
    signs.follow(List.of(player));
    assertEquals(Set.of(text(105)), seen);
    World elsewhere = mock(World.class);
    when(player.getLocation()).thenReturn(new Location(elsewhere, 105, 1, 1));
    signs.follow(List.of(player));
    assertEquals(Set.of(), seen);
  }

  // ---- /warp ----

  private boolean types(String command) {
    PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(player, command, Set.of());
    new Warps(menu).onCommand(event);
    return event.isCancelled();
  }

  @Test
  void warpIsTheSameAsTutorial() {
    assertTrue(types("/warp guns"));
    assertEquals(List.of("This is Guns."), said.only(player));
    assertEquals("guns", visited);
    assertTrue(types("/EWarp  TO_fights_and_death ")); // only the warp has this name
    assertEquals(List.of("This is Fights and death."), said.only(player));
    assertTrue(types("/essentials:warp rifle"));
    assertEquals(List.of("Which one do you mean? Guns, Fights and death"), said.only(player));
    assertTrue(types("/warp quick chat"));
    assertEquals(List.of("This is Quick chat."), said.only(player));
    for (String all : List.of("/warp", "/warps", "/warps 2")) {
      assertTrue(types(all));
      assertTrue(windows.isOpen());
      player.closeInventory();
    }
    for (String other : List.of("/warpinfo guns", "/setwarp guns", "/tutorial guns", "/home warp")) assertFalse(types(other));
    said.nothing();
  }

  @Test
  void staffCanStillSendSomebodyWithIt() {
    when(server.getPlayerExact("Friend")).thenReturn(mock(Player.class));
    assertTrue(types("/warp quick Friend"));
    said.only(player);
    when(player.hasPermission("essentials.warp.otherplayers")).thenReturn(true);
    assertFalse(types("/warp guns Friend"));
    assertTrue(types("/warp quick chat"));
  }

  // ---- how a button looks ----

  @Test
  void aButtonLooksLikeAnItemOfAnotherPluginWhenThereIsOne() {
    ItemStack real = mock(ItemStack.class);
    ItemMeta meta = mock(ItemMeta.class);
    CustomModelDataComponent model = mock(CustomModelDataComponent.class);
    when(real.getItemMeta()).thenReturn(meta);
    ItemCreator creator = mock(ItemCreator.class);
    ItemAPI items = mock(ItemAPI.class);
    when(items.getCreator()).thenReturn(creator);
    when(creator.getItemFromPath("m.guns.musket")).thenReturn(real);
    when(creator.getItemFromPath("m.wrong.type")).thenThrow(new NullPointerException());
    try (MockedStatic<TLibs> tlibs = mockStatic(TLibs.class)) {
      tlibs.when(TLibs::getItemAPI).thenReturn(items);
      when(real.getType()).thenReturn(Material.CROSSBOW);
      ItemMeta plain = new Icon("m.guns.musket", Material.BOOK).stack().getItemMeta();
      verifyNoInteractions(plain);
      when(meta.hasCustomModelDataComponent()).thenReturn(true);
      when(meta.getCustomModelDataComponent()).thenReturn(model);
      when(meta.hasItemModel()).thenReturn(true);
      org.bukkit.NamespacedKey modelKey = new org.bukkit.NamespacedKey("tfmc", "musket");
      when(meta.getItemModel()).thenReturn(modelKey);
      ItemMeta look = new Icon("m.guns.musket", Material.BOOK).stack().getItemMeta();
      verify(look).setCustomModelDataComponent(model);
      verify(look).setItemModel(modelKey);
      windows.made.clear();
      new Icon("m.guns.musket", Material.BOOK).stack();
      when(real.getType()).thenReturn(Material.DIRT); // what TLibs hands out for a missing one
      new Icon("m.guns.musket", Material.BOOK).stack();
      new Icon("m.guns.lost", Material.ANVIL).stack();
      new Icon("m.wrong.type", Material.BELL).stack();
      assertEquals(List.of(Material.CROSSBOW, Material.BOOK, Material.ANVIL, Material.BELL), windows.made);
    }
  }
}
