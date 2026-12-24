package net.tfminecraft.tfmccore.stones;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import io.lumine.mythic.lib.api.item.ItemTag;
import io.lumine.mythic.lib.api.item.NBTItem;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

// ====================================
// The text stones put on an item. MMOItems builds an item again from its own data when a gem goes
// in or comes out or its values change, and that data knows nothing about lorestone lines or a
// namestone name.
// ====================================
final class StoneLines {

    // The lines stones have added, joined with line breaks (chat text cannot hold one). A plain
    // item tag on purpose: MMOItems drops it whenever it builds the item again, which tells that
    // the lines are gone, and TLibs never copies it to another item like persistent data.
    static final String TEXT = "TFMCCORE_STONE_TEXT";
    // What 3.14.1 and 3.15.0 stored instead: only how many lines there are. Still used without
    // MythicLib, which means no MMOItems and nothing that builds items again.
    static final NamespacedKey COUNT = new NamespacedKey("tfmccore", "lorestone_lines");

    // MMOItems tags: type, id, sockets with their gems, and the lore it built (a JSON list).
    private static final String TYPE = "MMOITEMS_ITEM_TYPE";
    private static final String ID = "MMOITEMS_ITEM_ID";
    private static final String SOCKETS = "MMOITEMS_GEM_STONES";
    private static final String BUILT_LORE = "MMOITEMS_DYNAMIC_LORE";

    // Magic writes a block below the lore MMOItems built for its weapons, and stone lines come below
    // that. The weapon's key, the label the block always has, and the lines that can follow it: an
    // element with its tier in another colour, or one of the texts (Magic: WeaponLore).
    private static final NamespacedKey MAGIC_WEAPON = new NamespacedKey("magic", "gear_archetype");
    private static final Pattern MAGIC_LABEL = Pattern.compile("Resonance|Unattuned");
    private static final Pattern MAGIC_ELEMENT = Pattern.compile(".+ (§.)+(-|[IVXLCDM]+)");
    private static final Pattern MAGIC_LINE = Pattern.compile("|Rift \\d+%|Damaged"
            + "|Apply a charged charge at the station|Missing parts: .+|Holding \\d+ loose runes?"
            + "|Right-click an empty station to reclaim");

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private StoneLines() {
    }

    // The stone lines that are on the item now, so lost ones never count or come back.
    @SuppressWarnings("deprecation")
    static List<String> of(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasLore()) {
            return List.of();
        }
        List<String> lore = meta.getLore();
        String text = tag(item, TEXT);
        if (text.isEmpty()) {
            int lines = counted(item, lore, meta.getPersistentDataContainer()
                    .getOrDefault(COUNT, PersistentDataType.INTEGER, 0));
            return lore.subList(lore.size() - lines, lore.size());
        }
        List<String> left = plain(lore);
        List<String> found = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (left.remove(ChatColor.stripColor(line))) {
                found.add(line);
            }
        }
        return found;
    }

    // Returns the item to use from here on.
    static ItemStack remember(ItemStack item, List<String> lines) {
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().remove(COUNT);
        if (!mythicLib()) {
            if (!lines.isEmpty()) {
                meta.getPersistentDataContainer().set(COUNT, PersistentDataType.INTEGER, lines.size());
            }
            item.setItemMeta(meta);
            return item;
        }
        item.setItemMeta(meta);
        NBTItem nbt = NBTItem.get(item);
        if (lines.isEmpty()) {
            nbt.removeTag(TEXT);
        } else {
            nbt.addTag(textTag(lines));
        }
        return nbt.toItem();
    }

    static ItemTag textTag(List<String> lines) {
        return new ItemTag(TEXT, String.join("\n", lines));
    }

    // Adds the lines below the lore the item has.
    static void append(ItemStack item, List<String> lines) {
        ItemMeta meta = item.getItemMeta();
        append(meta, lines);
        item.setItemMeta(meta);
    }

    // Upright and, without a colour of its own, in vanilla's lore colour, like the original line. That
    // colour is written out because plugins that read and write lore as plain text lose the upright.
    private static void append(ItemMeta meta, List<String> lines) {
        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        for (String line : lines) {
            // style-ok: vanilla's own lore colour, so the line looks the same
            lore.add(Component.empty().color(NamedTextColor.DARK_PURPLE)
                    .decoration(TextDecoration.ITALIC, false).append(LEGACY.deserialize(line)));
        }
        meta.lore(lore);
    }

    // Whether a gem went in or came out: the same MMOItem, with other sockets.
    static boolean gemsChanged(ItemStack before, ItemStack after) {
        String sockets = tag(before, SOCKETS);
        return !sockets.isEmpty() && !sockets.equals(tag(after, SOCKETS))
                && tag(before, TYPE).equals(tag(after, TYPE))
                && tag(before, ID).equals(tag(after, ID));
    }

    // Puts the old item's name and stone lines on the rebuilt one and returns it. An item that
    // still has the text tag was not built again since, so it only gets lines that were replaced.
    static ItemStack carryOver(ItemStack old, ItemStack rebuilt) {
        return carryOver(old, rebuilt, of(old), true);
    }

    // The same without touching the name of the rebuilt item.
    static ItemStack carryOverLines(ItemStack old, ItemStack rebuilt) {
        return carryOver(old, rebuilt, of(old), false);
    }

    // The same for an item other plugins changed, which may not have been built again at all. With
    // only a count there is no telling, and its lines could end up on it twice.
    static ItemStack carryOverChanges(ItemStack before, ItemStack after) {
        return carryOver(before, after, tag(before, TEXT).isEmpty() ? List.of() : of(before), true);
    }

    private static ItemStack carryOver(ItemStack old, ItemStack rebuilt, List<String> lines, boolean name) {
        ItemMeta from = old.getItemMeta();
        ItemMeta to = rebuilt.getItemMeta();
        if (from == null || to == null) {
            return rebuilt;
        }
        if (name && from.hasDisplayName()) {
            to.displayName(from.displayName());
        }
        List<String> missing = new ArrayList<>(lines);
        if (!tag(rebuilt, TEXT).isEmpty()) {
            of(rebuilt).forEach(missing::remove);
        }
        if (!missing.isEmpty()) {
            append(to, missing);
        }
        rebuilt.setItemMeta(to);
        return missing.isEmpty() ? rebuilt : remember(rebuilt, lines);
    }

    // How many of the last lore lines a bare count stands for. Rebuilds used to keep the count and
    // drop the lines, so it can be higher than what is left after the lore MMOItems built.
    private static int counted(ItemStack item, List<String> lore, int count) {
        if (count <= 0) {
            return 0;
        }
        List<String> built = builtLore(item);
        int magic = item.getItemMeta().getPersistentDataContainer().has(MAGIC_WEAPON) ? magicEnd(lore) : 0;
        // After "clear" only stone lines are left.
        if (magic == 0 && lore.size() == count && !plain(lore).equals(plain(built))) {
            return count;
        }
        return Math.min(count, Math.max(0, lore.size() - Math.max(built.size(), magic)));
    }

    // The line after Magic's block, or 0 without one.
    private static int magicEnd(List<String> lore) {
        List<String> plain = plain(lore);
        int end = lore.size();
        while (end > 0 && !MAGIC_LABEL.matcher(plain.get(end - 1)).matches()) {
            end--;
        }
        while (end > 0 && end < lore.size() && (MAGIC_LINE.matcher(plain.get(end)).matches()
                || MAGIC_ELEMENT.matcher(lore.get(end)).matches())) {
            end++;
        }
        return end;
    }

    @SuppressWarnings("deprecation")
    private static List<String> plain(List<String> lore) {
        List<String> plain = new ArrayList<>();
        lore.forEach(line -> plain.add(ChatColor.stripColor(line)));
        return plain;
    }

    private static boolean mythicLib() {
        return Bukkit.getPluginManager().isPluginEnabled("MythicLib");
    }

    private static String tag(ItemStack item, String name) {
        String value = mythicLib() ? NBTItem.get(item).getString(name) : null;
        return value == null ? "" : value;
    }

    private static List<String> builtLore(ItemStack item) {
        List<String> built = new ArrayList<>();
        String json = tag(item, BUILT_LORE);
        if (json.isEmpty()) {
            return built;
        }
        try {
            for (JsonElement line : JsonParser.parseString(json).getAsJsonArray()) {
                built.add(line.getAsString());
            }
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException ex) {
            built.clear();
        }
        return built;
    }
}
