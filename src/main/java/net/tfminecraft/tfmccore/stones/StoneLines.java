package net.tfminecraft.tfmccore.stones;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.kyori.adventure.text.Component;

// ====================================
// The text stones put on an item. MMOItems builds an item again from its own data when a gem
// goes in or comes out, and that data knows nothing about lorestone lines or a namestone name.
// ====================================
final class StoneLines {

    // Counts the lore lines stones have added, so the cap ignores lore the item already
    // had (MMOItems stat lines on weapons and armour).
    static final NamespacedKey KEY = new NamespacedKey("tfmccore", "lorestone_lines");

    // MMOItems: the lore it built the item with, as a JSON list.
    private static final String BUILT_LORE = "MMOITEMS_DYNAMIC_LORE";

    private StoneLines() {
    }

    // How many of the item's last lore lines came from stones. The stored count alone can be too
    // high: rebuilds used to keep it and drop the lines, which left stat lines at the end.
    @SuppressWarnings("deprecation")
    static int count(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasLore()) {
            return 0;
        }
        int counted = meta.getPersistentDataContainer().getOrDefault(KEY, PersistentDataType.INTEGER, 0);
        if (counted <= 0) {
            return 0;
        }
        List<String> lore = meta.getLore();
        List<String> built = builtLore(item);
        // Only stone lines are left after "clear", whatever MMOItems once built.
        int lines = lore.size() == counted ? counted
                : Math.min(counted, Math.max(0, lore.size() - built.size()));
        return lines > 0 && tail(lore, lines).equals(tail(built, lines)) ? 0 : lines;
    }

    // Puts the old item's name and stone lines on the rebuilt one.
    static void carryOver(ItemStack old, ItemStack rebuilt) {
        ItemMeta from = old.getItemMeta();
        ItemMeta to = rebuilt.getItemMeta();
        if (from == null || to == null) {
            return;
        }
        if (from.hasDisplayName()) {
            to.displayName(from.displayName());
        }
        int lines = count(old);
        if (lines > 0) {
            List<Component> before = from.lore();
            List<Component> lore = to.hasLore() ? new ArrayList<>(to.lore()) : new ArrayList<>();
            lore.addAll(before.subList(before.size() - lines, before.size()));
            to.lore(lore);
            to.getPersistentDataContainer().set(KEY, PersistentDataType.INTEGER, lines);
        } else {
            to.getPersistentDataContainer().remove(KEY);
        }
        rebuilt.setItemMeta(to);
    }

    @SuppressWarnings("deprecation")
    private static List<String> tail(List<String> lore, int lines) {
        return lore.subList(Math.max(0, lore.size() - lines), lore.size()).stream()
                .map(ChatColor::stripColor).toList();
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
