package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** How a visitor finds a tutorial: the window, the search, the join lines, and the lines at the end of a station. */
class CityMenuTest {
  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final World world = mock(World.class);
  private final Player player = mock(Player.class);
  private final Kits kits = mock(Kits.class);
  private final Lobby lobby = mock(Lobby.class);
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
    Lesson lesson = new Lesson(topic, Material.STONE, "to " + id, "a " + id, List.of(search), topic.isEmpty() ? List.of() : List.of(x + 5.0, 1.0, 0.0));
    return new Station(id, name, lesson, List.of(x, 0f, 0f, 0f, 0f), new Box(0, 0, 0, 1, 1, 1), List.of(), Map.of(), Set.of(), List.of(), "", "");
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
    menu = new CityMenu(plugin, course, Shortcut.all(shortcuts), kits, visits, lobby);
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
    assertEquals(List.of(Material.COMPASS, Material.BOOK), course.topics().stream().map(Course.Topic::icon).toList());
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
    new CityMenu(plugin, course, Shortcut.all(one), kits, visits, lobby).open(player);
    click(36, false);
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
    assertEquals(Set.of(4, 12, 13, 36, 37, 38, 45, 49, 53), windows.buttons.keySet());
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
    click(4);
    assertEquals(List.of("This is Character."), said.only(player));
  }

  @Test
  void whoWantsToTrySomethingIsThereAtOnce() {
    menu.open(player);
    assertEquals("Try: Dummies: Hit them / Click to go there", windows.buttons.get(36));
    assertEquals("Try: Practice gear: Free gear / Click to see them", windows.buttons.get(37));
    click(36, false);
    said.nothing();
    click(37);
    assertEquals("Practice gear", windows.title);
    assertEquals(Map.of(12, "Iron: All iron / Click to use it / Right-click to hand it back", 13, "Magic: Every spell / Click to use it",
        22, "Back to all topics"), windows.buttons);
    click(12, false);
    verify(player).chat("/tfmc kit iron remove");
    click(12);
    verify(player).chat("/tfmc kit iron");
    assertEquals("What do you want to learn?", windows.title);
    assertTrue(windows.isOpen());
    click(36);
    assertFalse(windows.isOpen());
    verify(player).teleportAsync(new Location(world, 310, 1, 2, 90, 5));
    assertEquals(List.of("This is Guns."), said.only(player));
    menu.open(player);
    click(38);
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

  private final Map<Entity, String> standing = new HashMap<>();
  private boolean valid = true;

  @SuppressWarnings("unchecked")
  private void spawns() {
    when(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer(call -> call.<Integer>getArgument(0) != 505 >> 4);
    when(world.spawn(any(Location.class), any(Class.class), any(Consumer.class))).thenAnswer(call -> {
      Entity entity = mock(call.<Class<? extends Entity>>getArgument(1));
      Location at = call.getArgument(0);
      when(entity.isValid()).thenAnswer(ask -> valid);
      if (entity instanceof TextDisplay text) {
        doAnswer(set -> standing.put(entity, at.getX() + " " + at.getY() + " "
            + PlainTextComponentSerializer.plainText().serialize(set.<Component>getArgument(0)))).when(text).text(any());
      } else standing.put(entity, at.getX() + " " + at.getY() + " box");
      doAnswer(gone -> standing.remove(entity)).when(entity).remove();
      call.<Consumer<Entity>>getArgument(2).accept(entity);
      verify(entity).setPersistent(false);
      return entity;
    });
  }

  private boolean rightClick(Signs signs, Entity entity, EquipmentSlot hand) {
    PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(player, entity, hand);
    signs.onClick(event);
    return event.isCancelled();
  }

  private Entity box(String at) {
    return standing.entrySet().stream().filter(one -> one.getValue().equals(at + " box") && one.getKey() instanceof Interaction)
        .findFirst().orElseThrow().getKey();
  }

  @Test
  void theEndOfAStationLeadsOnAndTheEndOfATopicToTheMenu() {
    spawns();
    Signs signs = new Signs(menu);
    signs.look(null);
    signs.look(world);
    assertEquals(14, standing.size());
    assertTrue(standing.containsValue("105.0 " + (1 + (double) 0.3f) + " Next: Quick chat\nRight-click to go there"), standing.toString());
    assertTrue(standing.containsValue("105.0 1.0 All tutorials"));
    assertTrue(standing.containsValue("205.0 " + (1 + (double) 0.3f) + " You know enough to play\nRight-click for all tutorials"));
    assertTrue(standing.containsValue("205.0 1.0 Back to the Lobby"));
    assertTrue(standing.containsValue("405.0 1.0 Next: pick a topic\nRight-click for all tutorials"));
    assertFalse(rightClick(signs, player, EquipmentSlot.HAND));
    assertTrue(rightClick(signs, box("105.0 " + (1 + (double) 0.3f)), EquipmentSlot.OFF_HAND));
    said.nothing();
    assertTrue(rightClick(signs, box("105.0 " + (1 + (double) 0.3f)), EquipmentSlot.HAND));
    assertEquals(List.of("This is Quick chat."), said.only(player));
    assertEquals("character,quick_chat", visited);
    visited = null;
    rightClick(signs, box("205.0 1.0"), EquipmentSlot.HAND);
    assertEquals("quick_chat", visited); // the Lobby keeps it too
    verify(lobby).send(player);
    assertFalse(windows.isOpen());
    rightClick(signs, box("405.0 1.0"), EquipmentSlot.HAND);
    assertTrue(windows.isOpen());
    assertNotEquals("quick_chat", visited);
    player.closeInventory();
    rightClick(signs, box("205.0 " + (1 + (double) 0.3f)), EquipmentSlot.HAND);
    assertTrue(windows.isOpen());

    Set<Entity> before = Set.copyOf(standing.keySet());
    signs.look(world);
    assertEquals(before, standing.keySet());
    valid = false;
    signs.look(world);
    valid = true;
    assertEquals(14, standing.size());
    assertTrue(standing.keySet().stream().noneMatch(before::contains));
    signs.close();
    assertEquals(Map.of(), standing);
  }
}
