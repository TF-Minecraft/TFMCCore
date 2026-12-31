package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tfmccore.testsupport.Said;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;

class StorageTest {
  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final Player player = mock(Player.class);
  private final PlayerInventory bags = mock(PlayerInventory.class);
  private final Storage storage = new Storage(plugin);
  private final List<Runnable> later = new ArrayList<>();
  private final List<String> log = new ArrayList<>();
  private final ItemStack own = item(null), lent = item("shops/0");
  /** What is saved: the slots in use. The test writes it as text. */
  private byte[] kept;
  private ItemStack[] slots;
  private Inventory open = mock(Inventory.class);
  private MockedStatic<ItemStack> items;

  private static ItemStack item(String tag) {
    ItemStack item = mock(ItemStack.class);
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(item.getPersistentDataContainer()).thenReturn(data);
    when(data.get(any(), any())).thenReturn(tag);
    return item;
  }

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
    BukkitScheduler scheduler = mock(BukkitScheduler.class);
    when(server.getScheduler()).thenReturn(scheduler);
    when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
      later.add(call.getArgument(1));
      return null;
    });
    doReturn(List.of(player)).when(server).getOnlinePlayers();
    when(player.getName()).thenReturn("Visitor");
    when(player.getInventory()).thenReturn(bags);
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(player.getPersistentDataContainer()).thenReturn(data);
    when(data.get(any(), any())).thenAnswer(call -> kept);
    doAnswer(call -> kept = call.getArgument(2)).when(data).set(any(), any(), any());
    items = mockStatic(ItemStack.class);
    items.when(() -> ItemStack.serializeItemsAsBytes(any(ItemStack[].class))).thenAnswer(call -> {
      StringBuilder text = new StringBuilder();
      ItemStack[] all = call.getRawArguments()[0] instanceof ItemStack[] array ? array : null;
      for (int i = 0; i < all.length; i++) if (all[i] != null) text.append(all[i] == own ? "own" : "lent").append(i).append(' ');
      return text.toString().getBytes();
    });
    items.when(() -> ItemStack.deserializeItemsFromBytes(any())).thenAnswer(call -> {
      if (new String(call.<byte[]>getArgument(0)).equals("broken")) throw new IllegalArgumentException("broken");
      ItemStack[] all = new ItemStack[54];
      for (String one : new String(call.<byte[]>getArgument(0)).split(" ")) if (!one.isEmpty()) all[Integer.parseInt(one.substring(3))] = own;
      return all;
    });
    when(server.createInventory(any(), eq(54), any(Component.class))).thenAnswer(call -> {
      Inventory made = mock(Inventory.class);
      ItemStack[] inside = new ItemStack[54];
      when(made.getHolder(false)).thenReturn(call.<InventoryHolder>getArgument(0));
      when(made.getSize()).thenReturn(54);
      when(made.getItem(anyInt())).thenAnswer(get -> inside[get.<Integer>getArgument(0)]);
      doAnswer(set -> inside[set.<Integer>getArgument(0)] = set.getArgument(1)).when(made).setItem(anyInt(), any());
      when(made.getContents()).thenAnswer(get -> inside.clone());
      doAnswer(set -> {
        System.arraycopy((ItemStack[]) set.getRawArguments()[0], 0, inside, 0, 54);
        return null;
      }).when(made).setContents(any(ItemStack[].class));
      slots = inside;
      return made;
    });
    InventoryView view = mock(InventoryView.class);
    when(view.getTopInventory()).thenAnswer(call -> open);
    when(player.getOpenInventory()).thenReturn(view);
    when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
      open = call.getArgument(0);
      return view;
    });
    doAnswer(call -> {
      InventoryCloseEvent event = mock(InventoryCloseEvent.class);
      when(event.getInventory()).thenReturn(open);
      when(event.getPlayer()).thenReturn(player);
      storage.onClose(event);
      open = mock(Inventory.class);
      return null;
    }).when(player).closeInventory();
  }

  @AfterEach
  void tearDown() {
    items.close();
  }

  private String kept() {
    return kept == null ? null : new String(kept).strip();
  }

  /** Whether the click went through. {@code cursor}, {@code here} and the number key hold what the test put there. */
  private boolean click(ClickType how, int slot, ItemStack cursor, ItemStack here) {
    InventoryClickEvent event = mock(InventoryClickEvent.class);
    when(event.getInventory()).thenReturn(open);
    when(event.getWhoClicked()).thenReturn(player);
    when(event.getClick()).thenReturn(how);
    when(event.isShiftClick()).thenReturn(how.isShiftClick());
    when(event.getRawSlot()).thenReturn(slot);
    when(event.getHotbarButton()).thenReturn(3);
    when(event.getCursor()).thenReturn(cursor);
    when(event.getCurrentItem()).thenReturn(here);
    storage.onClick(event);
    return mockingDetails(event).getInvocations().stream().noneMatch(call -> call.getMethod().getName().equals("setCancelled"));
  }

  private boolean drag(ItemStack cursor, Integer... to) {
    InventoryDragEvent event = mock(InventoryDragEvent.class);
    when(event.getInventory()).thenReturn(open);
    when(event.getWhoClicked()).thenReturn(player);
    when(event.getOldCursor()).thenReturn(cursor);
    when(event.getRawSlots()).thenReturn(new java.util.TreeSet<>(Arrays.asList(to)));
    storage.onDrag(event);
    return mockingDetails(event).getInvocations().stream().noneMatch(call -> call.getMethod().getName().equals("setCancelled"));
  }

  private void nextTick() {
    List<Runnable> now = List.copyOf(later);
    later.clear();
    now.forEach(Runnable::run);
  }

  @Test
  void whatIsPutInIsWrittenAtTheNextTickAndComesBack() {
    storage.open(player);
    assertNull(kept());
    assertTrue(click(ClickType.LEFT, 5, own, null));
    slots[5] = own;
    nextTick();
    assertEquals("own5", kept());
    assertTrue(drag(own, 5, 6, 60));
    slots[6] = own;
    storage.open(player); // while it is open: the change of this moment is written first
    assertEquals("own5 own6", kept());
    assertSame(own, slots[6]);
    slots[5] = null;
    player.closeInventory();
    assertEquals("own6", kept());
    click(ClickType.LEFT, 5, own, null);
    nextTick(); // another window by now
    assertEquals("own6", kept());
  }

  @Test
  void whatWasLentCanNotGoInByAnyClick() {
    storage.open(player);
    when(bags.getItem(3)).thenReturn(lent);
    when(bags.getItemInOffHand()).thenReturn(lent);
    assertFalse(click(ClickType.LEFT, 0, lent, null));
    assertFalse(click(ClickType.RIGHT, 0, lent, null));
    assertFalse(click(ClickType.NUMBER_KEY, 0, null, null));
    assertFalse(click(ClickType.SWAP_OFFHAND, 0, null, null));
    assertFalse(click(ClickType.SHIFT_LEFT, 60, null, lent));
    assertFalse(drag(lent, 53, 54));
    assertEquals(List.of("This was lent to you and stays at its station."), said.only(player).stream().distinct().toList());
    // In their own bags they may do what they want
    assertTrue(click(ClickType.LEFT, 54, lent, null));
    assertTrue(click(ClickType.NUMBER_KEY, 60, null, lent));
    assertTrue(drag(lent, 54, 55));
    assertTrue(click(ClickType.SHIFT_LEFT, 0, null, own));
    said.nothing();
    slots[1] = lent; // and whatever way it came in, it does not stay
    slots[2] = own;
    player.closeInventory();
    assertEquals("own2", kept());
  }

  @Test
  void otherWindowsAreLeftAlone() {
    assertTrue(click(ClickType.LEFT, 0, lent, null));
    assertTrue(drag(lent, 0));
    player.closeInventory();
    assertNull(kept());
    assertEquals(List.of(), later);
  }

  @Test
  void aStorageThatCanNotBeReadIsNotWrittenOver() {
    kept = "broken".getBytes();
    storage.open(player);
    assertEquals(List.of("Your storage can't be opened right now. Please tell a helper."), said.only(player));
    assertEquals(List.of("The tutorial storage of Visitor could not be read"), log);
    player.closeInventory();
    assertEquals("broken", kept());
  }

  @Test
  void whenTheServerStopsAnOpenOneIsWritten() {
    storage.close();
    verify(player, never()).closeInventory();
    storage.open(player);
    slots[7] = own;
    storage.close();
    assertEquals("own7", kept());
    verify(player, times(2)).closeInventory();
  }

  @Test
  void aChestSaysHowLongItLastsAndThereIsOnlyOneInTheBags() {
    ItemStack chest = mock(ItemStack.class);
    ItemMeta meta = mock(ItemMeta.class);
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(meta.getPersistentDataContainer()).thenReturn(data);
    items.when(() -> ItemStack.of(Material.CHEST)).thenReturn(chest);
    when(chest.editMeta(any())).thenAnswer(edit -> {
      edit.<Consumer<ItemMeta>>getArgument(0).accept(meta);
      return true;
    });
    when(bags.getContents()).thenReturn(new ItemStack[] {null, own});
    when(bags.addItem(chest)).thenReturn(new java.util.HashMap<>());
    storage.giveChest(player);
    assertEquals(List.of("Here is a chest. It is gone with everything in it at the daily reset."), said.only(player));
    verify(meta).lore(argThat(lines -> lines.stream().map(line -> PlainTextComponentSerializer.plainText().serialize((Component) line))
        .toList().equals(List.of("Put it up anywhere. A station that repairs itself leaves it alone", "Gone with everything in it at the daily reset, 08:00 UTC"))));
    verify(data).set(any(), any(), eq(true));
    when(bags.addItem(chest)).thenReturn(new java.util.HashMap<>(java.util.Map.of(0, chest)));
    storage.giveChest(player);
    assertEquals(List.of("Your bags are full. Make room and try again."), said.only(player));
    when(own.getPersistentDataContainer().has(any())).thenReturn(true);
    storage.giveChest(player);
    assertEquals(List.of("You still have a chest in your bags. Put that one up first."), said.only(player));
  }

  @Test
  void slotChangeAndWorldSavePersistOpenStorageImmediately() {
    storage.open(player);
    slots[3] = own;
    var slotEvent = mock(io.papermc.paper.event.player.PlayerInventorySlotChangeEvent.class);
    when(slotEvent.getPlayer()).thenReturn(player);
    storage.onSlotChange(slotEvent);
    assertEquals("own3", kept());

    slots[4] = own;
    storage.onWorldSave(mock(org.bukkit.event.world.WorldSaveEvent.class));
    assertEquals("own3 own4", kept());
  }

  @Test
  void placingATemporaryChestMarksItsBlockEntity() {
    var place = mock(org.bukkit.event.block.BlockPlaceEvent.class);
    var block = mock(org.bukkit.block.Block.class);
    var chest = mock(org.bukkit.block.Chest.class);
    var chestInv = mock(Inventory.class);
    var loc = mock(org.bukkit.Location.class);
    var tileData = mock(PersistentDataContainer.class);
    when(place.getItemInHand()).thenReturn(own);
    when(own.getPersistentDataContainer().has(any())).thenReturn(true);
    when(place.getBlockPlaced()).thenReturn(block);
    when(block.getLocation()).thenReturn(loc);
    when(loc.getBlock()).thenReturn(block);
    when(block.getState()).thenReturn(chest);
    when(chest.getPersistentDataContainer()).thenReturn(tileData);
    when(tileData.has(any())).thenReturn(true);
    when(chest.getBlockInventory()).thenReturn(chestInv);

    storage.onPlace(place);
    verify(tileData).set(any(), any(), eq(true));
    verify(chest).update(false, false);

    storage.removeTemporaryChests();
    verify(chestInv).clear();
    verify(block).setType(Material.AIR, true);

    storage.onPlace(place);
    var brk = mock(org.bukkit.event.block.BlockBreakEvent.class);
    when(brk.getBlock()).thenReturn(block);
    storage.onBreak(brk);
    storage.removeTemporaryChests();
    verify(block, times(1)).setType(Material.AIR, true);
  }

  @Test
  void cursorDepositAndDragPersistSynchronouslyBeforeNextTick() {
    storage.open(player);
    ItemStack cursor = item(null);
    when(cursor.isEmpty()).thenReturn(false);
    when(cursor.getAmount()).thenReturn(2);
    when(cursor.clone()).thenReturn(cursor);
    ItemStack existing = item(null);
    when(existing.isEmpty()).thenReturn(false);
    when(existing.getAmount()).thenReturn(1);
    when(existing.getMaxStackSize()).thenReturn(64);
    when(existing.clone()).thenReturn(existing);

    for (var action : List.of(
        org.bukkit.event.inventory.InventoryAction.PLACE_ALL,
        org.bukkit.event.inventory.InventoryAction.PLACE_ONE,
        org.bukkit.event.inventory.InventoryAction.PLACE_SOME,
        org.bukkit.event.inventory.InventoryAction.SWAP_WITH_CURSOR)) {
      kept = null;
      slots[2] = action == org.bukkit.event.inventory.InventoryAction.PLACE_ALL ? null : existing;
      InventoryClickEvent click = mock(InventoryClickEvent.class);
      when(click.getInventory()).thenReturn(open);
      when(click.getWhoClicked()).thenReturn(player);
      when(click.getRawSlot()).thenReturn(2);
      when(click.getClick()).thenReturn(ClickType.LEFT);
      when(click.getAction()).thenReturn(action);
      when(click.getCursor()).thenReturn(cursor);
      storage.onClick(click);
      assertNotNull(kept(), action.name());
      assertTrue(kept().contains("2"), action.name());
    }

    InventoryDragEvent drag = mock(InventoryDragEvent.class);
    when(drag.getInventory()).thenReturn(open);
    when(drag.getWhoClicked()).thenReturn(player);
    when(drag.getRawSlots()).thenReturn(java.util.Set.of(5));
    when(drag.getOldCursor()).thenReturn(cursor);
    when(drag.getNewItems()).thenReturn(java.util.Map.of(5, cursor));
    storage.onDrag(drag);
    assertTrue(kept().contains("5"));
  }
}
