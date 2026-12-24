package net.tfminecraft.tfmccore.stones;

import java.lang.reflect.Field;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.Indyuce.mmoitems.api.event.GenerateLoreEvent;
import net.Indyuce.mmoitems.api.event.MMOItemReforgeFinishEvent;
import net.Indyuce.mmoitems.api.item.build.ItemStackBuilder;
import net.Indyuce.mmoitems.api.item.build.LoreBuilder;
import net.Indyuce.mmoitems.api.item.mmoitem.LiveMMOItem;
import net.Indyuce.mmoitems.api.item.mmoitem.ReadMMOItem;

// ====================================
// Keeps stone text when an item is updated to new values. Only registered with MMOItems.
// AdvancedCrafting and Magic read the item and let MMOItems build it again (onBuild), MMOItems
// makes a new one from the template when the item revision was raised (onRevision).
// ====================================
public final class ItemUpdateListener implements Listener {

    // MMOItems offers no way from the event to the item that is read, only through this field.
    private final Field builderField;

    public ItemUpdateListener() {
        this("parent");
    }

    ItemUpdateListener(String builderField) {
        this.builderField = field(builderField);
    }

    // The stone lines and their tag become part of the build, so whoever asked for it gets them.
    // The event is the only one that tells which item is being built again.
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBuild(GenerateLoreEvent event) throws IllegalAccessException {
        ItemStackBuilder builder = builderField == null
                ? null : (ItemStackBuilder) builderField.get(event.getBuilder());
        if (builder == null || !(builder.getMMOItem() instanceof ReadMMOItem read)) {
            return;
        }
        List<String> lines = List.copyOf(StoneLines.of(read.getNBT().getItem()));
        if (lines.isEmpty()) {
            return;
        }
        builder.addItemTag(StoneLines.textTag(lines));
        builder.addFutureActionItemstack(item -> StoneLines.append(item, lines));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRevision(MMOItemReforgeFinishEvent event) {
        ItemStack old = event.getReforger().getStack();
        ItemStack updated = event.getFinishedItem();
        event.setFinishedItem(renamed(old)
                ? StoneLines.carryOver(old, updated) : StoneLines.carryOverLines(old, updated));
    }

    // Whether the item shows another name than its MMOItems data gives it. Without a name of its
    // own it takes the new one, so a name changed in the template still reaches existing items.
    @SuppressWarnings("deprecation")
    private static boolean renamed(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (!meta.hasDisplayName()) {
            return false;
        }
        String shown = meta.getDisplayName();
        ItemStack unnamed = item.clone();
        meta.displayName(null);
        unnamed.setItemMeta(meta);
        ItemStack built = new LiveMMOItem(NBTItem.get(unnamed)).newBuilder().buildSilently();
        return !shown.equals(built.getItemMeta().getDisplayName());
    }

    private static Field field(String name) {
        try {
            Field field = LoreBuilder.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ex) {
            Bukkit.getLogger().warning("[TFMCCore] This MMOItems version is not supported:"
                    + " refreshed items lose their lorestone lines");
            return null;
        }
    }
}
