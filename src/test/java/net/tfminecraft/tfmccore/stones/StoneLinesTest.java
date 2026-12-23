package net.tfminecraft.tfmccore.stones;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.gson.Gson;
import io.lumine.mythic.lib.api.item.NBTItem;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

@SuppressWarnings("deprecation")
class StoneLinesTest {
  private static final List<String> BUILT = List.of("§7Longbow", "§fDamage: 5", "§fDurability: 90 / 100");

  /** Name, lore and stone count of one mocked item. */
  private static final class Look {
    Component name;
    List<Component> lore;
    Integer count;
    final ItemStack item = mock(ItemStack.class);
    final ItemMeta meta = mock(ItemMeta.class);
  }

  private MockedStatic<Bukkit> bukkit;
  private MockedStatic<NBTItem> nbt;
  private PluginManager plugins;

  @BeforeEach
  void setup() {
    plugins = mock(PluginManager.class);
    when(plugins.isPluginEnabled("MythicLib")).thenReturn(true);
    bukkit = mockStatic(Bukkit.class);
    bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
    nbt = mockStatic(NBTItem.class);
  }

  @AfterEach
  void cleanup() {
    nbt.close();
    bukkit.close();
  }

  @Test
  void aRebuiltItemGetsItsNameAndStoneLinesBack() {
    Look old = look(with(BUILT, "§cFor the king", "§6Second"), 2, new Gson().toJson(BUILT));
    old.name = Component.text("Old Betsy");
    Look rebuilt = look(List.of("§7Longbow", "§fDamage: 3", "§fDurability: 90 / 100"), 2, null);
    rebuilt.name = Component.text("Longbow");

    StoneLines.carryOver(old.item, rebuilt.item);

    assertEquals(old.name, rebuilt.name);
    assertEquals(
        List.of("§7Longbow", "§fDamage: 3", "§fDurability: 90 / 100", "§cFor the king", "§6Second"),
        text(rebuilt));
    assertEquals(2, rebuilt.count);
    verify(rebuilt.item).setItemMeta(rebuilt.meta);
  }

  @Test
  void linesLostInAnEarlierRebuildAreNotReplacedByStatLines() {
    Look old = look(BUILT, 1, new Gson().toJson(BUILT));
    Look rebuilt = look(BUILT, 1, null);

    StoneLines.carryOver(old.item, rebuilt.item);

    assertEquals(BUILT, text(rebuilt));
    assertNull(rebuilt.count, "The stale count goes too");
    verify(rebuilt.meta, never()).displayName(any());
  }

  @Test
  void aLineAddedAfterALossIsTheOnlyOneKept() {
    assertEquals(1, count(with(BUILT, "New line"), 3, new Gson().toJson(BUILT)));
  }

  @Test
  void asManyStatLinesAsCountedStoneLinesAreStillStatLines() {
    assertEquals(0, count(BUILT, 3, new Gson().toJson(BUILT)));
  }

  @Test
  void aLineAnotherPluginPutOnTopIsNotAStoneLine() {
    assertEquals(0, count(List.of("§7Tier II", "§7Longbow", "§fDamage: 5", "§fDurability: 90 / 100"), 1,
        new Gson().toJson(BUILT)));
  }

  @Test
  void afterClearOnlyTheNewLinesAreLeft() {
    assertEquals(1, count(List.of("Only this"), 1, new Gson().toJson(BUILT)));
    Look old = look(List.of("Only this"), 1, new Gson().toJson(BUILT));
    Look rebuilt = look(null, null, null);
    StoneLines.carryOver(old.item, rebuilt.item);
    assertEquals(List.of("Only this"), text(rebuilt));
  }

  @Test
  void clearedLoreDoesNotComeBack() {
    Look old = look(null, null, new Gson().toJson(BUILT));
    Look rebuilt = look(BUILT, null, null);
    StoneLines.carryOver(old.item, rebuilt.item);
    assertEquals(BUILT, text(rebuilt));
    assertNull(rebuilt.count);
  }

  @Test
  void linesFromBeforeTheCountExistedAreLeftAlone() {
    assertEquals(0, count(with(BUILT, "Keys 3/8"), null, new Gson().toJson(BUILT)));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "{}", "[", "[null]"})
  void unreadableBuiltLoreFallsBackToTheCount(String json) {
    assertEquals(1, count(List.of("a", "b", "c"), 1, json));
  }

  @Test
  void withoutMythicLibTheCountIsUsed() {
    when(plugins.isPluginEnabled("MythicLib")).thenReturn(false);
    assertEquals(2, count(List.of("a", "b"), 2, null));
    nbt.verifyNoInteractions();
  }

  @Test
  void itemsWithoutMetaAreLeftAlone() {
    ItemStack bare = mock(ItemStack.class);
    Look item = look(BUILT, 1, null);
    assertEquals(0, StoneLines.count(bare));
    StoneLines.carryOver(bare, item.item);
    StoneLines.carryOver(item.item, bare);
    verify(item.item, never()).setItemMeta(any());
    verify(bare, never()).setItemMeta(any());
  }

  private int count(List<String> lore, Integer counted, String built) {
    return StoneLines.count(look(lore, counted, built).item);
  }

  private static List<String> with(List<String> lore, String... more) {
    List<String> all = new ArrayList<>(lore);
    all.addAll(List.of(more));
    return all;
  }

  private static List<String> text(Look look) {
    return look.lore.stream().map(LegacyComponentSerializer.legacySection()::serialize).toList();
  }

  private Look look(List<String> lore, Integer counted, String built) {
    Look look = new Look();
    look.lore =
        lore == null
            ? null
            : new ArrayList<>(
                lore.stream()
                    .map(line -> (Component) LegacyComponentSerializer.legacySection().deserialize(line))
                    .toList());
    look.count = counted;
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(look.item.getItemMeta()).thenReturn(look.meta);
    when(look.meta.getPersistentDataContainer()).thenReturn(data);
    when(look.meta.hasLore()).thenAnswer(call -> look.lore != null);
    when(look.meta.getLore()).thenAnswer(call -> text(look));
    when(look.meta.lore()).thenAnswer(call -> new ArrayList<>(look.lore));
    doAnswer(call -> look.lore = call.getArgument(0)).when(look.meta).lore(any());
    when(look.meta.hasDisplayName()).thenAnswer(call -> look.name != null);
    when(look.meta.displayName()).thenAnswer(call -> look.name);
    doAnswer(call -> look.name = call.getArgument(0)).when(look.meta).displayName(any());
    when(data.getOrDefault(eq(StoneLines.KEY), eq(PersistentDataType.INTEGER), any()))
        .thenAnswer(call -> look.count == null ? call.getArgument(2) : look.count);
    doAnswer(call -> look.count = call.getArgument(2))
        .when(data)
        .set(eq(StoneLines.KEY), eq(PersistentDataType.INTEGER), any());
    doAnswer(call -> look.count = null).when(data).remove(StoneLines.KEY);
    NBTItem tags = mock(NBTItem.class);
    when(tags.getString("MMOITEMS_DYNAMIC_LORE")).thenReturn(built);
    nbt.when(() -> NBTItem.get(look.item)).thenReturn(tags);
    return look;
  }
}
