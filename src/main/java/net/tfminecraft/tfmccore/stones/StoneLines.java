package net.tfminecraft.tfmccore.stones;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

// ====================================
// The text stones put on an item. MMOItems builds an item again from its own data when a gem
// goes in or comes out, and that data knows nothing about lorestone lines or a namestone name.
// ====================================
final class StoneLines {

    // The lines stones have added, joined with line breaks (chat text cannot hold one).
    static final NamespacedKey TEXT = new NamespacedKey("tfmccore", "lorestone_text");
    // What 3.14.1 and 3.15.0 stored instead: only how many lines there are.
    static final NamespacedKey COUNT = new NamespacedKey("tfmccore", "lorestone_lines");

    // MMOItems tags: type, id, sockets with their gems, and the lore it built (a JSON list).
    private static final String TYPE = "MMOITEMS_ITEM_TYPE";
    private static final String ID = "MMOITEMS_ITEM_ID";
    private static final String SOCKETS = "MMOITEMS_GEM_STONES";
    private static final String BUILT_LORE = "MMOITEMS_DYNAMIC_LORE";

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
        PersistentDataContainer data = meta.getPersistentDataContainer();
        String text = data.get(TEXT, PersistentDataType.STRING);
        if (text == null) {
            int lines = counted(item, lore, data.getOrDefault(COUNT, PersistentDataType.INTEGER, 0));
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

    static void remember(ItemMeta meta, List<String> lines) {
        PersistentDataContainer data = meta.getPersistentDataContainer();
        data.remove(COUNT);
        if (lines.isEmpty()) {
            data.remove(TEXT);
        } else {
            data.set(TEXT, PersistentDataType.STRING, String.join("\n", lines));
        }
    }

    // Whether a gem went in or came out: the same MMOItem, with other sockets.
    static boolean gemsChanged(ItemStack before, ItemStack after) {
        if (!Bukkit.getPluginManager().isPluginEnabled("MythicLib")) {
            return false;
        }
        NBTItem old = NBTItem.get(before);
        NBTItem now = NBTItem.get(after);
        return !old.getString(SOCKETS).isEmpty()
                && !old.getString(SOCKETS).equals(now.getString(SOCKETS))
                && old.getString(TYPE).equals(now.getString(TYPE))
                && old.getString(ID).equals(now.getString(ID));
    }

    // Puts the old item's name and stone lines on the rebuilt one. A fresh item came straight
    // from MMOItems and cannot have the lines yet; any other one only gets them when missing.
    @SuppressWarnings("deprecation")
    static void carryOver(ItemStack old, ItemStack rebuilt, boolean fresh) {
        ItemMeta from = old.getItemMeta();
        ItemMeta to = rebuilt.getItemMeta();
        if (from == null || to == null) {
            return;
        }
        if (from.hasDisplayName()) {
            to.displayName(from.displayName());
        }
        List<String> lines = of(old);
        boolean missing = fresh || !to.hasLore()
                || Collections.indexOfSubList(plain(to.getLore()), plain(lines)) < 0;
        if (!lines.isEmpty() && missing) {
            List<Component> lore = to.hasLore() ? new ArrayList<>(to.lore()) : new ArrayList<>();
            for (String line : lines) {
                // Upright like the original line, not in vanilla's italic lore default.
                lore.add(Component.empty().decoration(TextDecoration.ITALIC, false)
                        .append(LEGACY.deserialize(line)));
            }
            to.lore(lore);
        }
        remember(to, lines);
        rebuilt.setItemMeta(to);
    }

    // How many of the last lore lines a bare count stands for. Rebuilds used to keep the count and
    // drop the lines, so it can be higher than what is left after the lore MMOItems built.
    private static int counted(ItemStack item, List<String> lore, int count) {
        if (count <= 0) {
            return 0;
        }
        List<String> built = builtLore(item);
        // After "clear" only stone lines are left.
        if (lore.size() == count && !plain(lore).equals(plain(built))) {
            return count;
        }
        return Math.min(count, Math.max(0, lore.size() - built.size()));
    }

    @SuppressWarnings("deprecation")
    private static List<String> plain(List<String> lore) {
        List<String> plain = new ArrayList<>();
        lore.forEach(line -> plain.add(ChatColor.stripColor(line)));
        return plain;
    }

    private static List<String> builtLore(ItemStack item) {
        List<String> built = new ArrayList<>();
        if (!Bukkit.getPluginManager().isPluginEnabled("MythicLib")) {
            return built;
        }
        String json = NBTItem.get(item).getString(BUILT_LORE);
        if (json == null || json.isEmpty()) {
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
