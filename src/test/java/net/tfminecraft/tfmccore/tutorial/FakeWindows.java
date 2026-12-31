package net.tfminecraft.tfmccore.tutorial;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.mockito.MockedStatic;

/** The window a player has open, as text, and clicks in it. */
final class FakeWindows implements AutoCloseable {
  /** What each button says: its name, then the lines below it. */
  final TreeMap<Integer, String> buttons = new TreeMap<>();
  String title;
  /** The kinds of items that were made for buttons. */
  final List<Material> made = new ArrayList<>();
  private final Player player;
  private final MockedStatic<ItemStack> items = mockStatic(ItemStack.class);
  private Inventory open = mock(Inventory.class);

  FakeWindows(Server server, Player player) {
    this.player = player;
    items.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call -> {
      made.add(call.getArgument(0));
      ItemStack item = mock(ItemStack.class);
      ItemMeta meta = mock(ItemMeta.class);
      when(item.editMeta(any())).thenAnswer(edit -> {
        edit.<Consumer<ItemMeta>>getArgument(0).accept(meta);
        return true;
      });
      when(item.getItemMeta()).thenReturn(meta);
      return item;
    });
    when(server.createInventory(any(), anyInt(), any(Component.class))).thenAnswer(call -> {
      Inventory inventory = mock(Inventory.class);
      when(inventory.getHolder()).thenReturn(call.getArgument(0));
      buttons.clear();
      title = plain(call.getArgument(2));
      doAnswer(set -> {
        if (mockingDetails(set.<ItemStack>getArgument(1).getItemMeta()).getInvocations().stream().anyMatch(one -> one.getMethod().getName().equals("setHideTooltip"))) return null; // a line
        ItemMeta meta = set.<ItemStack>getArgument(1).getItemMeta();
        buttons.put(set.getArgument(0), mockingDetails(meta).getInvocations().stream()
            .filter(one -> one.getMethod().getName().matches("displayName|lore") && one.getArguments().length == 1 && one.getArgument(0) != null)
            .map(one -> one.getArgument(0) instanceof List<?> lines
                ? lines.stream().map(line -> plain((Component) line)).collect(Collectors.joining(" / ")) : plain(one.getArgument(0)))
            .collect(Collectors.joining(": ")));
        return null;
      }).when(inventory).setItem(anyInt(), any());
      return inventory;
    });
    when(player.getServer()).thenReturn(server);
    when(player.getLocation()).thenReturn(mock(Location.class));
    when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
      open = call.getArgument(0);
      return null;
    });
    doAnswer(call -> open = mock(Inventory.class)).when(player).closeInventory();
    InventoryView view = mock(InventoryView.class);
    when(view.getTopInventory()).thenAnswer(call -> open);
    when(player.getOpenInventory()).thenReturn(view);
  }

  boolean isOpen() {
    return open.getHolder() instanceof Window;
  }

  void click(int slot) {
    click(slot, true);
  }

  void click(int slot, boolean left) {
    InventoryClickEvent event = mock(InventoryClickEvent.class);
    when(event.getInventory()).thenReturn(open);
    when(event.getWhoClicked()).thenReturn(player);
    when(event.isLeftClick()).thenReturn(left);
    when(event.isRightClick()).thenReturn(!left);
    when(event.getRawSlot()).thenReturn(slot);
    new Window.Clicks().click(event);
    verify(event).setCancelled(true);
  }

  private static String plain(Component text) {
    return PlainTextComponentSerializer.plainText().serialize(text);
  }

  @Override
  public void close() {
    items.close();
  }
}
