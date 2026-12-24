package net.tfminecraft.tfmccore.stones;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.lumine.mythic.lib.MythicLib;
import io.lumine.mythic.lib.api.item.ItemTag;
import io.lumine.mythic.lib.api.item.NBTItem;
import io.papermc.paper.registry.RegistryKey;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.Indyuce.mmoitems.MMOItems;
import net.Indyuce.mmoitems.api.ReforgeOptions;
import net.Indyuce.mmoitems.api.event.GenerateLoreEvent;
import net.Indyuce.mmoitems.api.event.MMOItemReforgeFinishEvent;
import net.Indyuce.mmoitems.api.item.build.ItemStackBuilder;
import net.Indyuce.mmoitems.api.item.build.LoreBuilder;
import net.Indyuce.mmoitems.api.item.mmoitem.LiveMMOItem;
import net.Indyuce.mmoitems.api.item.mmoitem.MMOItem;
import net.Indyuce.mmoitems.api.util.MMOItemReforger;
import org.bukkit.Bukkit;
import org.bukkit.UnsafeValues;
import org.bukkit.attribute.Attribute;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

@SuppressWarnings("deprecation")
class ItemUpdateListenerTest {
  private final ItemUpdateListener listener = new ItemUpdateListener();
  private final ItemStack old = mock(ItemStack.class);
  private final ItemStack updated = mock(ItemStack.class);
  private final ItemStack result = mock(ItemStack.class);
  private MockedStatic<StoneLines> lines;
  private MMOItems oldMmo;
  private MythicLib oldLib;

  @BeforeEach
  void setup() throws Exception {
    // MMOItems' item builder reads both plugins when it is loaded.
    oldMmo = MMOItems.plugin;
    oldLib = MythicLib.plugin;
    MMOItems.plugin = mock(MMOItems.class, RETURNS_DEEP_STUBS);
    when(MMOItems.plugin.namespace()).thenReturn("mmoitems");
    MythicLib.plugin = mock(MythicLib.class, RETURNS_DEEP_STUBS);
    when(MythicLib.plugin.namespace()).thenReturn("mythiclib");
    UnsafeValues unsafe = mock(UnsafeValues.class);
    when(unsafe.get(eq(RegistryKey.ATTRIBUTE), any())).thenReturn(Attribute.ARMOR);
    try (var bukkit = mockStatic(Bukkit.class)) {
      bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
      Class.forName(ItemStackBuilder.class.getName());
    }
    lines = mockStatic(StoneLines.class);
  }

  @AfterEach
  void cleanup() {
    lines.close();
    MMOItems.plugin = oldMmo;
    MythicLib.plugin = oldLib;
  }

  @Test
  void anItemThatIsReadAndBuiltAgainKeepsItsLines() throws Exception {
    lines.when(() -> StoneLines.of(old)).thenReturn(List.of("§rMine"));
    ItemTag tag = new ItemTag(StoneLines.TEXT, "§rMine");
    lines.when(() -> StoneLines.textTag(List.of("§rMine"))).thenReturn(tag);
    ItemStackBuilder builder = build(read(old));

    verify(builder).addItemTag(tag);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Consumer<ItemStack>> later = ArgumentCaptor.forClass(Consumer.class);
    verify(builder).addFutureActionItemstack(later.capture());
    later.getValue().accept(updated);
    lines.verify(() -> StoneLines.append(updated, List.of("§rMine")));
  }

  @Test
  void otherBuildsAreLeftAlone() throws Exception {
    lines.when(() -> StoneLines.of(old)).thenReturn(List.of());
    for (MMOItem item : List.of(read(old), mock(MMOItem.class))) {
      ItemStackBuilder builder = build(item);
      verify(builder, never()).addItemTag(any(ItemTag.class));
      verify(builder, never()).addFutureActionItemstack(any());
    }
    listener.onBuild(new GenerateLoreEvent(mock(MMOItem.class), mock(LoreBuilder.class), List.of(), List.of()));
  }

  @Test
  void withAnotherMmoItemsVersionBuildsStayAsTheyAre() throws Exception {
    LoreBuilder lore = mock(LoreBuilder.class);
    ItemUpdateListener unsupported;
    try (var bukkit = mockStatic(Bukkit.class)) {
      Logger log = mock(Logger.class);
      bukkit.when(Bukkit::getLogger).thenReturn(log);
      unsupported = new ItemUpdateListener("renamed");
      verify(log).warning(contains("MMOItems"));
    }
    unsupported.onBuild(new GenerateLoreEvent(mock(MMOItem.class), lore, List.of(), List.of()));
    verifyNoInteractions(lore);
    lines.verifyNoInteractions();
  }

  @Test
  void aNewRevisionKeepsTheLinesAndOnlyANameThePlayerGave() {
    lines.when(() -> StoneLines.carryOver(old, updated)).thenReturn(result);
    assertSame(result, revise("§6Old Betsy", "§fLongbow"), "Renamed");

    lines.when(() -> StoneLines.carryOverLines(old, updated)).thenReturn(result);
    lines.when(() -> StoneLines.carryOver(old, updated)).thenThrow(new AssertionError("own name"));
    assertSame(result, revise("§fLongbow", "§fLongbow"), "Not renamed");
    assertSame(result, revise(null, "§fLongbow"), "No name");
  }

  private ItemStackBuilder build(MMOItem item) throws Exception {
    ItemStackBuilder builder = mock(ItemStackBuilder.class);
    when(builder.getMMOItem()).thenReturn(item);
    LoreBuilder lore = mock(LoreBuilder.class);
    var parent = LoreBuilder.class.getDeclaredField("parent");
    parent.setAccessible(true);
    parent.set(lore, builder);
    listener.onBuild(new GenerateLoreEvent(mock(MMOItem.class), lore, List.of(), List.of()));
    return builder;
  }

  private static LiveMMOItem read(ItemStack item) {
    LiveMMOItem read = mock(LiveMMOItem.class);
    NBTItem nbt = mock(NBTItem.class);
    when(read.getNBT()).thenReturn(nbt);
    when(nbt.getItem()).thenReturn(item);
    return read;
  }

  // The item after its revision went up, showing one name while its data gives it another.
  private ItemStack revise(String shown, String own) {
    ItemStack unnamed = mock(ItemStack.class);
    ItemStack built = named(own);
    ItemMeta meta = named(shown).getItemMeta();
    when(old.getItemMeta()).thenReturn(meta);
    when(old.clone()).thenReturn(unnamed);
    MMOItemReforger reforger = mock(MMOItemReforger.class);
    when(reforger.getStack()).thenReturn(old);
    var event = new MMOItemReforgeFinishEvent(updated, reforger, mock(ReforgeOptions.class));
    try (var nbt = mockStatic(NBTItem.class);
        var items =
            mockConstruction(
                LiveMMOItem.class,
                (item, call) -> {
                  ItemStackBuilder builder = mock(ItemStackBuilder.class);
                  when(item.newBuilder()).thenReturn(builder);
                  when(builder.buildSilently()).thenReturn(built);
                })) {
      listener.onRevision(event);
      if (shown != null) {
        verify(meta).displayName(null);
        verify(unnamed).setItemMeta(meta);
        nbt.verify(() -> NBTItem.get(unnamed));
      }
    }
    verify(old, never()).setItemMeta(any());
    return event.getFinishedItem();
  }

  private static ItemStack named(String name) {
    ItemStack item = mock(ItemStack.class);
    ItemMeta meta = mock(ItemMeta.class);
    when(item.getItemMeta()).thenReturn(meta);
    when(meta.hasDisplayName()).thenReturn(name != null);
    when(meta.getDisplayName()).thenReturn(name == null ? "" : name);
    return item;
  }
}
