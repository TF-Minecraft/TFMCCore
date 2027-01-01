package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.tfminecraft.tfmccore.testsupport.Said;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.CommandException;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** What the lanterns lend, and that none of it leaves its station. */
class KitsTest {
  private static final String LENT = "The lantern lends you what you need here. It goes back when you leave.";
  private static final String COMPLETE = "You have everything the lantern can lend you here.";
  private static final String BACK = "What was lent to you is back with the lantern.";

  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final World world = mock(World.class);
  private final Player player = mock(Player.class);
  private final ItemStack[] slots = new ItemStack[6];
  private final Map<String, List<ItemStack>> gives = new HashMap<>();
  private final Map<ItemStack, String> tags = new HashMap<>();
  private final Station forge = station("forge", new Box(0, 0, 0, 9, 9, 9), "give %player% iron 8", "points %player% 1", "mi give HAMMER %player%");
  private final Station farm = station("farm", new Box(20, 0, 0, 29, 9, 9), "give %player% wheat 4");
  private final Visits visits = mock(Visits.class);
  private Kits kits;

  private static Station station(String id, Box borders, String... kit) {
    return new Station(id, id, Lesson.NONE, List.of(), borders, List.of(), Map.of(), Set.of(),
        Set.of(new StationRepair.Spot(borders.x0(), 1, 1)), List.of(kit), id.equals("forge") ? "<accent>Buy Iron Smith" : "", "");
  }

  @BeforeEach
  void setUp() {
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    when(plugin.getLogger()).thenReturn(logger);
    when(plugin.getServer()).thenReturn(server);
    when(world.getName()).thenReturn(MapData.WORLD);
    when(player.getName()).thenReturn("Visitor");
    doReturn(List.of(player)).when(server).getOnlinePlayers();
    at(1);
    PlayerInventory inventory = mock(PlayerInventory.class);
    when(player.getInventory()).thenReturn(inventory);
    holds(inventory, slots);
    when(inventory.getContents()).thenAnswer(call -> slots.clone());
    doAnswer(call -> { Arrays.fill(slots, null); return null; }).when(inventory).clear();
    doAnswer(call -> { System.arraycopy(call.getRawArguments()[0], 0, slots, 0, slots.length); return null; })
        .when(inventory).setContents(any(ItemStack[].class));
    when(inventory.addItem(any(ItemStack[].class))).thenAnswer(call -> {
      HashMap<Integer, ItemStack> left = new HashMap<>();
      for (Object item : call.getRawArguments()[0] instanceof ItemStack[] items ? items : new ItemStack[0])
        if (!add((ItemStack) item)) left.put(left.size(), (ItemStack) item);
      return left;
    });
    InventoryView view = mock(InventoryView.class);
    when(player.getOpenInventory()).thenReturn(view);
    Inventory chest = mock(Inventory.class);
    when(view.getTopInventory()).thenReturn(chest);
    when(server.dispatchCommand(any(), anyString())).thenAnswer(call -> {
      List<ItemStack> given = gives.get(call.<String>getArgument(1));
      if (given == null) throw new CommandException("no such item");
      given.forEach(item -> add(item.clone()));
      return true;
    });
    gives.put("give Visitor iron 8", List.of(item(Material.IRON_INGOT, 8, null)));
    gives.put("points Visitor 1", List.of());
    gives.put("mi give HAMMER Visitor", List.of(item(Material.PAPER, 1, null)));
    gives.put("give Visitor wheat 4", List.of(item(Material.WHEAT, 4, null)));
    kits = new Kits(plugin, List.of(forge, farm), visits);
  }

  private boolean add(ItemStack item) {
    for (int i = 0; i < slots.length; i++) {
      if (slots[i] != null) continue;
      slots[i] = item;
      return true;
    }
    return false;
  }

  private static void holds(Inventory inventory, ItemStack[] slots) {
    when(inventory.getSize()).thenReturn(slots.length);
    when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.<Integer>getArgument(0)]);
    doAnswer(call -> slots[call.<Integer>getArgument(0)] = call.getArgument(1)).when(inventory).setItem(anyInt(), any());
  }

  private ItemStack item(Material type, int amount, String tag) {
    ItemStack item = mock(ItemStack.class);
    int[] count = {amount};
    tags.put(item, tag);
    when(item.getType()).thenReturn(type);
    when(item.getAmount()).thenAnswer(call -> count[0]);
    doAnswer(call -> count[0] = call.getArgument(0)).when(item).setAmount(anyInt());
    when(item.clone()).thenAnswer(call -> item(type, count[0], tags.get(item)));
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(data.get(any(), any())).thenAnswer(call -> tags.get(item));
    doAnswer(call -> tags.put(item, call.getArgument(2))).when(data).set(any(), any(), any());
    when(item.getPersistentDataContainer()).thenReturn(data);
    when(item.editPersistentDataContainer(any())).thenAnswer(call -> {
      call.<Consumer<PersistentDataContainer>>getArgument(0).accept(data);
      return true;
    });
    return item;
  }

  private ItemStack holding(Material type, Object meta) {
    ItemStack item = item(type, 1, null);
    when(item.hasItemMeta()).thenReturn(true);
    when(item.getItemMeta()).thenReturn((ItemMeta) meta);
    ItemStack copy = item(type, 1, null);
    when(item.clone()).thenReturn(copy);
    return item;
  }

  private void at(double x) {
    when(player.getLocation()).thenReturn(new Location(world, x, 1, 1));
  }

  private boolean click(int x, EquipmentSlot hand, Action action) throws InterruptedException {
    Thread.sleep(2);
    Block block = mock(Block.class);
    when(block.getWorld()).thenReturn(world);
    when(block.getX()).thenReturn(x);
    when(block.getY()).thenReturn(1);
    when(block.getZ()).thenReturn(1);
    PlayerInteractEvent event = mock(PlayerInteractEvent.class);
    when(event.getClickedBlock()).thenReturn(block);
    when(event.getAction()).thenReturn(action);
    when(event.getHand()).thenReturn(hand);
    when(event.getPlayer()).thenReturn(player);
    boolean[] cancelled = {false};
    doAnswer(call -> cancelled[0] = true).when(event).setCancelled(true);
    kits.onClick(event);
    return cancelled[0];
  }

  /** What the player carries: how many, and the hidden tag. */
  private List<String> carries() {
    return Arrays.stream(slots).filter(java.util.Objects::nonNull)
        .map(item -> item.getAmount() + " " + item.getType() + (tags.get(item) == null ? "" : " " + tags.get(item))).toList();
  }

  /** Lets the pause between two clicks pass. */
  private void later() {
    kits = new Kits(plugin, List.of(forge, farm), visits);
  }

  @Test
  void theLanternLendsTheKitAndFillsUpWhatIsMissing() throws Exception {
    slots[1] = item(Material.IRON_INGOT, 3, null);
    assertTrue(click(0, EquipmentSlot.OFF_HAND, Action.RIGHT_CLICK_BLOCK));
    said.nothing();
    assertTrue(click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK));
    assertEquals(List.of("8 IRON_INGOT forge/0", "3 IRON_INGOT", "1 PAPER forge/2"), carries());
    assertEquals(List.of(LENT), said.only(player));
    verify(player).sendMessage(any(net.kyori.adventure.text.Component.class));
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    said.nothing();

    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(3, carries().size());
    assertEquals(List.of(COMPLETE), said.only(player));

    slots[0].setAmount(2);
    slots[2] = null;
    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("2 IRON_INGOT forge/0", "3 IRON_INGOT", "6 IRON_INGOT forge/0", "1 PAPER forge/2"), carries());
  }

  @Test
  void otherBlocksAndClicksAreNoLantern() throws Exception {
    assertFalse(click(5, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK));
    assertFalse(click(0, EquipmentSlot.HAND, Action.LEFT_CLICK_BLOCK));
    World other = mock(World.class);
    when(other.getName()).thenReturn("TFMC_Map");
    when(world.getName()).thenReturn("TFMC_Map");
    assertFalse(click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK));
    assertEquals(List.of(), carries());
  }

  @Test
  void anotherKitTakesTheFirstOneBack() throws Exception {
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    later();
    click(20, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("4 WHEAT farm/0"), carries());
  }

  @Test
  void differentStackSplitsDoNotIncreaseTheLoan() throws Exception {
    gives.put("give Visitor iron 8", List.of(item(Material.IRON_INGOT, 6, null), item(Material.IRON_INGOT, 2, null)));
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    said.only(player);
    gives.put("give Visitor iron 8", List.of(item(Material.IRON_INGOT, 3, null), item(Material.IRON_INGOT, 5, null)));
    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of(COMPLETE), said.only(player));
    verify(player, org.mockito.Mockito.times(2)).updateInventory();
    slots[0].setAmount(4);
    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("4 IRON_INGOT forge/0", "2 IRON_INGOT forge/0", "1 PAPER forge/2", "2 IRON_INGOT forge/0"), carries());
  }

  @Test
  void aSecondOutputDoesNotCountTowardsTheFirst() throws Exception {
    gives.put("give Visitor iron 8", List.of(item(Material.IRON_INGOT, 8, null), item(Material.STICK, 1, null)));
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    slots[0] = null;
    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("8 IRON_INGOT forge/0", "1 STICK forge/0", "1 PAPER forge/2"), carries());
  }

  @Test
  void neverLendAContainerThatCouldTakePersonalItemsWithIt() throws Exception {
    slots[0] = item(Material.DIAMOND, 1, null);
    gives.put("give Visitor iron 8", List.of(item(Material.BLUE_BUNDLE, 1, null)));
    gives.put("mi give HAMMER Visitor", List.of(item(Material.RED_SHULKER_BOX, 1, null)));
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("1 DIAMOND"), carries());
    assertEquals(List.of("The lantern could not lend you the whole kit. Please tell a helper."), said.only(player));
  }

  @Test
  void anUnhandledCommandDoesNotReportACompleteKit() throws Exception {
    doReturn(false).when(server).dispatchCommand(any(), anyString());
    slots[0] = item(Material.DIAMOND, 1, null);
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("1 DIAMOND"), carries());
    assertEquals(List.of("The lantern could not lend you the whole kit. Please tell a helper."), said.only(player));
  }

  @Test
  void fullBagsAndABrokenCommandLoseNothingOfThePlayer() throws Exception {
    for (int i = 0; i < 5; i++) slots[i] = item(Material.DIRT, i + 1, null);
    gives.remove("mi give HAMMER Visitor");
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(List.of("1 DIRT", "2 DIRT", "3 DIRT", "4 DIRT", "5 DIRT", "8 IRON_INGOT forge/0"), carries());
    assertEquals(List.of("The lantern could not lend you the whole kit. Please tell a helper."), said.only(player));
    slots[5] = item(Material.DIRT, 6, null);
    later();
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    assertEquals(6, carries().size());
    assertEquals(List.of("Your bags are full. Make room and try again."), said.only(player));
  }

  @Test
  void outsideTheStationLentThingsDisappear() throws Exception {
    click(0, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
    slots[3] = item(Material.STONE, 1, null);
    said.only(player);
    kits.look();
    assertEquals(3, carries().size());
    said.nothing();
    at(12);
    kits.look();
    assertEquals(List.of("1 STONE"), carries());
    assertEquals(List.of(BACK), said.only(player));
    kits.look();
    said.nothing();

    // also in another station, in another world, and what somebody else took out
    slots[0] = item(Material.IRON_INGOT, 1, "forge/0");
    at(21);
    kits.look();
    assertEquals(List.of("1 STONE"), carries());
    slots[0] = item(Material.IRON_INGOT, 1, "forge/0");
    World other = mock(World.class);
    when(other.getName()).thenReturn("world_nether");
    when(player.getLocation()).thenReturn(new Location(other, 1, 1, 1));
    kits.look();
    assertEquals(List.of("1 STONE"), carries());
  }

  @Test
  void nothingIsHiddenInTheHandTheCraftingFieldABundleOrABox() {
    at(12);
    ItemStack held = item(Material.PAPER, 1, "forge/2");
    when(player.getItemOnCursor()).thenReturn(held);
    ItemStack[] field = {item(Material.PAPER, 1, "forge/2"), null};
    Inventory crafting = mock(Inventory.class);
    holds(crafting, field);
    when(crafting.getHolder()).thenReturn(player);
    when(player.getOpenInventory().getTopInventory()).thenReturn(crafting);

    BundleMeta bundle = mock(BundleMeta.class);
    ItemStack own = item(Material.STONE, 1, null);
    List<ItemStack> packed = List.of(own, item(Material.PAPER, 1, "forge/2"));
    when(bundle.getItems()).thenReturn(packed);
    slots[0] = holding(Material.BUNDLE, bundle);
    BundleMeta clean = mock(BundleMeta.class);
    when(clean.getItems()).thenReturn(List.of(own));
    ItemStack cleanBundle = slots[1] = holding(Material.BUNDLE, clean);

    ItemStack[] inside = {null, item(Material.PAPER, 1, "forge/2")};
    slots[2] = holding(Material.RED_SHULKER_BOX, box(inside));
    ItemStack cleanBox = slots[3] = holding(Material.SHULKER_BOX, box(new ItemStack[1]));
    ItemStack named = slots[4] = holding(Material.PAPER, mock(ItemMeta.class));

    kits.look();
    verify(player).setItemOnCursor(null);
    assertNull(field[0]);
    verify(bundle).setItems(List.of(own));
    verify(slots[0]).setItemMeta(bundle);
    assertNull(inside[1]);
    verify(slots[2]).setItemMeta(any(BlockStateMeta.class));
    assertSame(cleanBundle, slots[1]);
    assertSame(cleanBox, slots[3]);
    assertSame(named, slots[4]);
  }

  private static BlockStateMeta box(ItemStack[] inside) {
    BlockStateMeta meta = mock(BlockStateMeta.class);
    ShulkerBox box = mock(ShulkerBox.class);
    Inventory inventory = mock(Inventory.class);
    holds(inventory, inside);
    when(meta.getBlockState()).thenReturn(box);
    when(box.getInventory()).thenReturn(inventory);
    return meta;
  }

  @Test
  void leavingTheServerOrDyingTakesItBackToo() {
    slots[0] = item(Material.IRON_INGOT, 1, "forge/0");
    slots[1] = item(Material.STONE, 1, null);
    PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
    when(quit.getPlayer()).thenReturn(player);
    kits.onQuit(quit);
    assertEquals(List.of("1 STONE"), carries());

    PlayerDeathEvent death = mock(PlayerDeathEvent.class);
    ItemStack own = item(Material.DIAMOND, 1, null);
    BundleMeta inner = bundle(own, item(Material.IRON_INGOT, 1, "forge/0"));
    ItemStack innerBundle = holding(Material.BUNDLE, inner);
    ItemStack cleanInner = innerBundle.clone();
    BundleMeta outer = bundle(innerBundle);
    ItemStack outerBundle = holding(Material.RED_BUNDLE, outer);
    List<ItemStack> drops = new ArrayList<>(List.of(slots[1], item(Material.IRON_INGOT, 1, "forge/0"), outerBundle));
    when(death.getDrops()).thenReturn(drops);
    kits.onDeath(death);
    assertEquals(List.of(slots[1], outerBundle.clone()), drops);
    verify(inner).setItems(List.of(own)); // the diamond stays, also in a bundle in a bundle
    verify(outer).setItems(List.of(cleanInner));
    kits.onDeath(death);
    assertEquals(2, drops.size());
  }

  private static BundleMeta bundle(ItemStack... inside) {
    BundleMeta meta = mock(BundleMeta.class);
    when(meta.getItems()).thenReturn(List.of(inside));
    return meta;
  }
}
