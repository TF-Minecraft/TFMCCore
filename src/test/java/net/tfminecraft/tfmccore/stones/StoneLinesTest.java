package net.tfminecraft.tfmccore.stones;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.gson.Gson;
import io.lumine.mythic.lib.api.item.ItemTag;
import io.lumine.mythic.lib.api.item.NBTItem;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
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

  private static final String BUILT_JSON = new Gson().toJson(BUILT);
  private static final LegacyComponentSerializer LEGACY =
      LegacyComponentSerializer.builder().character('§').hexColors()
          .useUnusualXRepeatedCharacterHexFormat().build();

  /** Name, lore and stone count of one mocked item. */
  private static final class Look {
    Component name;
    List<Component> lore;
    Integer count;
    String text;
    String built;
    final ItemStack item = mock(ItemStack.class);
    final ItemMeta meta = mock(ItemMeta.class);
  }

  private MockedStatic<Bukkit> bukkit;
  private MockedStatic<NBTItem> nbt;
  private PluginManager plugins;
  private boolean mageWeapon;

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
    Look old = look(with(BUILT, "§cFor the king", "§x§f§f§8§8§0§0Second"), null);
    old.text = "§r§cFor the king\n§r§x§f§f§8§8§0§0Second";
    old.name = Component.text("Old Betsy");
    List<String> now = List.of("§7Longbow", "§fDamage: 3", "§fDurability: 90 / 100");
    Look rebuilt = look(now, 2);
    rebuilt.name = Component.text("Longbow");

    StoneLines.carryOver(old.item, rebuilt.item);

    assertEquals(old.name, rebuilt.name);
    assertEquals(with(now, "§cFor the king", "§x§f§f§8§8§0§0Second"), text(rebuilt));
    assertEquals(TextDecoration.State.FALSE, rebuilt.lore.getLast().decoration(TextDecoration.ITALIC));
    assertEquals(old.text, rebuilt.text);
    assertNull(rebuilt.count, "The text replaces the bare count");
    verify(rebuilt.item, atLeastOnce()).setItemMeta(rebuilt.meta);
  }

  @Test
  void linesAreFoundBelowAndAboveOtherPluginsText() {
    Look staff = look(with(BUILT, "§6Mine", "§7Resonance", "§7Aura"), null);
    staff.text = "§r§6Mine";
    assertEquals(List.of("§r§6Mine"), StoneLines.of(staff.item));
  }

  @Test
  void linesThatAreGoneAreNotBroughtBack() {
    Look old = look(BUILT, 1);
    old.text = "§rGone";
    Look rebuilt = look(BUILT, 1);
    rebuilt.built = BUILT_JSON;

    StoneLines.carryOver(old.item, rebuilt.item);

    assertEquals(BUILT, text(rebuilt));
    assertNull(rebuilt.text);
    assertEquals(List.of(), StoneLines.of(rebuilt.item));
    verify(rebuilt.meta, never()).displayName(any());
  }

  @Test
  void aLineLikeAStatLineIsKept() {
    Look old = look(with(BUILT, "§cDurability: 90 / 100"), null);
    old.text = "§r§cDurability: 90 / 100";
    Look rebuilt = look(BUILT, null);
    StoneLines.carryOver(old.item, rebuilt.item);
    assertEquals(4, rebuilt.lore.size());
    assertEquals(old.text, rebuilt.text);
  }

  @Test
  void aLineAnotherPluginReplacedIsAddedAgainWithoutRepeatingTheRest() {
    Look start = look(with(BUILT, "Mine", "Two"), null);
    start.text = "§rMine\n§rTwo";
    Look same = look(with(BUILT, "Mine", "Two"), null);
    same.text = start.text;
    assertSame(same.item, StoneLines.carryOverChanges(start.item, same.item));
    assertEquals(with(BUILT, "Mine", "Two"), text(same));

    Look changed = look(with(BUILT, "§7Tier II", "Two"), null);
    changed.text = start.text;
    StoneLines.carryOverChanges(start.item, changed.item);
    assertEquals(with(BUILT, "§7Tier II", "Two", "§5Mine"), text(changed));
    assertEquals(start.text, changed.text);
  }

  @Test
  void linesComeBackWhenOtherPluginsBuildTheItemOnceMore() {
    Look start = look(with(BUILT, "Mine"), null);
    start.text = "§rMine";
    Look rebuilt = look(BUILT, null);
    StoneLines.carryOverChanges(start.item, rebuilt.item);
    assertEquals(with(BUILT, "§5Mine"), text(rebuilt), "In vanilla's lore colour, which it had already");
    assertEquals(start.text, rebuilt.text);
  }

  @Test
  void otherPluginsChangingAnItemWithOnlyACountRepeatsNoLines() {
    Look start = look(with(BUILT, "a", "b"), 2);
    start.built = BUILT_JSON;
    start.name = Component.text("Old Betsy");
    Look changed = look(with(BUILT, "a", "b"), 2);
    changed.built = BUILT_JSON;
    StoneLines.carryOverChanges(start.item, changed.item);
    assertEquals(with(BUILT, "a", "b"), text(changed));
    assertEquals(2, changed.count);
    assertEquals(start.name, changed.name);
  }

  @Test
  void anItemWithoutLoreStillGetsTheLines() {
    Look old = look(with(BUILT, "Mine"), null);
    old.text = "§rMine";
    Look bare = look(null, null);
    StoneLines.carryOver(old.item, bare.item);
    assertEquals(List.of("§5Mine"), text(bare));
  }

  @Test
  void aBareCountNeverReachesIntoMagicsBlock() {
    mageWeapon = true;
    List<String> staff = with(BUILT, "§7Tier II", "§7Resonance", "§x§3§b§8§2§6§8Aura §7IV", "§bEmber §7-", "§5Rift §75%");
    assertEquals(List.of(), counted(staff, 2, BUILT_JSON), "The stone lines were lost earlier");
    assertEquals(List.of(), counted(staff, staff.size(), BUILT_JSON), "As many lines as counted");
    assertEquals(List.of("Chapter IV", "Two"), counted(with(staff, "Chapter IV", "Two"), 5, BUILT_JSON));
    assertEquals(List.of("Two"), counted(with(staff, "Mine", "Two"), 1, BUILT_JSON));
    assertEquals(List.of("Only this"), counted(List.of("Only this"), 1, BUILT_JSON), "After clear");
    List<String> broken = with(BUILT, "§7Unattuned", "§7Apply a charged charge at the station", "", "§5Damaged",
        "§7Missing parts: core", "§7Holding 1 loose rune", "§7Right-click an empty station to reclaim");
    assertEquals(List.of(), counted(broken, 1, BUILT_JSON));
    assertEquals(List.of("Mine"), counted(with(broken, "Mine"), 9, BUILT_JSON));
  }

  @Test
  void onOtherItemsALineLikeMagicsIsAPlayersLine() {
    assertEquals(List.of("Resonance", "§bAura §7IV"), counted(with(BUILT, "Resonance", "§bAura §7IV"), 2, BUILT_JSON));
  }

  @Test
  void linesAloneLeaveTheNameOfTheNewItem() {
    Look old = look(with(BUILT, "Mine"), null);
    old.text = "§rMine";
    old.name = Component.text("Longbow");
    Look updated = look(BUILT, null);
    updated.name = Component.text("Great Longbow");
    assertSame(updated.item, StoneLines.carryOverLines(old.item, updated.item));
    assertEquals(Component.text("Great Longbow"), updated.name);
    assertEquals(with(BUILT, "§5Mine"), text(updated));
    assertEquals(old.text, updated.text);
  }

  @Test
  void aBuildAddsTheLinesBelowItsOwnLore() {
    Look built = look(BUILT, null);
    StoneLines.append(built.item, List.of("§rMine", "§r§cTwo"));
    assertEquals(with(BUILT, "§5Mine", "§cTwo"), text(built));
    verify(built.item).setItemMeta(built.meta);
    assertEquals("§rMine\n§r§cTwo", StoneLines.textTag(List.of("§rMine", "§r§cTwo")).getValue());
  }

  @Test
  void aBareCountStandsForTheLastLines() {
    assertEquals(List.of("a", "b"), counted(with(BUILT, "a", "b"), 2, BUILT_JSON));
    assertEquals(List.of("New line"), counted(with(BUILT, "New line"), 3, BUILT_JSON), "Two were lost");
    assertEquals(List.of(), counted(BUILT, 1, BUILT_JSON), "All were lost");
    assertEquals(List.of(), counted(BUILT, 3, BUILT_JSON), "As many stat lines as counted lines");
    assertEquals(List.of("Only this"), counted(List.of("Only this"), 1, BUILT_JSON), "After clear");
    assertEquals(List.of(), counted(with(BUILT, "Keys 3/8"), null, BUILT_JSON), "Another plugin's line");
  }

  @Test
  void clearedLoreDoesNotComeBack() {
    Look old = look(null, null);
    Look rebuilt = look(BUILT, null);
    StoneLines.carryOver(old.item, rebuilt.item);
    assertEquals(BUILT, text(rebuilt));
    assertNull(rebuilt.text);
  }

  @Test
  void clearForgetsTheLines() {
    Look item = look(null, 2);
    item.text = "§rMine\n§rTwo";
    StoneLines.remember(item.item, List.of());
    assertNull(item.text);
    assertNull(item.count);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "{}", "[", "[null]"})
  void unreadableBuiltLoreFallsBackToTheCount(String json) {
    assertEquals(List.of("c"), counted(List.of("a", "b", "c"), 1, json));
  }

  @Test
  void onlyOtherSocketsOnTheSameItemAreAGemChange() {
    ItemStack bow = tagged("BOW", "LONG", "one");
    assertTrue(StoneLines.gemsChanged(bow, tagged("BOW", "LONG", "two")));
    assertFalse(StoneLines.gemsChanged(bow, tagged("BOW", "LONG", "one")));
    assertFalse(StoneLines.gemsChanged(bow, tagged("BOW", "SHORT", "two")));
    assertFalse(StoneLines.gemsChanged(bow, tagged("SWORD", "LONG", "two")));
    assertFalse(StoneLines.gemsChanged(tagged("", "", ""), bow));
    when(plugins.isPluginEnabled("MythicLib")).thenReturn(false);
    assertFalse(StoneLines.gemsChanged(bow, tagged("BOW", "LONG", "two")));
  }

  @Test
  void withoutMythicLibTheCountIsUsed() {
    when(plugins.isPluginEnabled("MythicLib")).thenReturn(false);
    Look item = look(List.of("a", "b"), 2);
    assertEquals(List.of("a", "b"), StoneLines.of(item.item));
    assertSame(item.item, StoneLines.remember(item.item, List.of("a", "b", "c")));
    assertEquals(3, item.count);
    StoneLines.remember(item.item, List.of());
    assertNull(item.count);
    nbt.verifyNoInteractions();
  }

  @Test
  void itemsWithoutMetaAreLeftAlone() {
    ItemStack bare = mock(ItemStack.class);
    Look item = look(BUILT, 1);
    assertEquals(List.of(), StoneLines.of(bare));
    StoneLines.carryOver(bare, item.item);
    StoneLines.carryOver(item.item, bare);
    verify(item.item, never()).setItemMeta(any());
    verify(bare, never()).setItemMeta(any());
  }

  private List<String> counted(List<String> lore, Integer count, String built) {
    Look look = look(lore, count);
    look.built = built;
    return StoneLines.of(look.item);
  }

  private ItemStack tagged(String type, String id, String sockets) {
    ItemStack item = mock(ItemStack.class);
    NBTItem tags = mock(NBTItem.class);
    when(tags.getString("MMOITEMS_ITEM_TYPE")).thenReturn(type);
    when(tags.getString("MMOITEMS_ITEM_ID")).thenReturn(id);
    when(tags.getString("MMOITEMS_GEM_STONES")).thenReturn(sockets);
    nbt.when(() -> NBTItem.get(item)).thenReturn(tags);
    return item;
  }

  private static List<String> with(List<String> lore, String... more) {
    List<String> all = new ArrayList<>(lore);
    all.addAll(List.of(more));
    return all;
  }

  private static List<String> text(Look look) {
    return look.lore.stream().map(LEGACY::serialize).toList();
  }

  private Look look(List<String> lore, Integer counted) {
    Look look = new Look();
    look.lore =
        lore == null
            ? null
            : new ArrayList<>(
                lore.stream()
                    .map(line -> (Component) LEGACY.deserialize(line))
                    .toList());
    look.count = counted;
    PersistentDataContainer data = mock(PersistentDataContainer.class);
    when(look.item.getItemMeta()).thenReturn(look.meta);
    when(data.has(new NamespacedKey("magic", "gear_archetype"))).thenReturn(mageWeapon);
    when(look.meta.getPersistentDataContainer()).thenReturn(data);
    when(look.meta.hasLore()).thenAnswer(call -> look.lore != null);
    when(look.meta.getLore()).thenAnswer(call -> text(look));
    when(look.meta.lore()).thenAnswer(call -> new ArrayList<>(look.lore));
    doAnswer(call -> look.lore = call.getArgument(0)).when(look.meta).lore(any());
    when(look.meta.hasDisplayName()).thenAnswer(call -> look.name != null);
    when(look.meta.displayName()).thenAnswer(call -> look.name);
    doAnswer(call -> look.name = call.getArgument(0)).when(look.meta).displayName(any());
    when(data.getOrDefault(eq(StoneLines.COUNT), eq(PersistentDataType.INTEGER), any()))
        .thenAnswer(call -> look.count == null ? call.getArgument(2) : look.count);
    doAnswer(call -> look.count = null).when(data).remove(StoneLines.COUNT);
    doAnswer(call -> look.count = call.getArgument(2))
        .when(data)
        .set(eq(StoneLines.COUNT), eq(PersistentDataType.INTEGER), any());
    NBTItem tags = mock(NBTItem.class);
    when(tags.getString(StoneLines.TEXT)).thenAnswer(call -> look.text);
    when(tags.getString("MMOITEMS_DYNAMIC_LORE")).thenAnswer(call -> look.built);
    doAnswer(
            call -> {
              ItemTag tag = ((ItemTag[]) call.getRawArguments()[0])[0];
              assertEquals(StoneLines.TEXT, tag.getPath());
              look.text = (String) tag.getValue();
              return tags;
            })
        .when(tags)
        .addTag(any(ItemTag.class));
    doAnswer(
            call -> {
              look.text = null;
              return tags;
            })
        .when(tags)
        .removeTag(StoneLines.TEXT);
    when(tags.toItem()).thenReturn(look.item);
    nbt.when(() -> NBTItem.get(look.item)).thenReturn(tags);
    return look;
  }
}
