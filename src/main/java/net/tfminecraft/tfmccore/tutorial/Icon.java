package net.tfminecraft.tfmccore.tutorial;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import net.tfminecraft.tlibs.TLibs;

/**
 * What a button looks like.
 *
 * @param item an item of another plugin, as TLibs names it, such as {@code m.guns.musket} or {@code ia.tfmc:pet_house};
 *     may be empty
 * @param plain what to show without it
 */
record Icon(String item, Material plain) {

    /** From {@code item} and {@code icon}. Without a known icon it is this one. */
    static Icon read(ConfigurationSection config, Material otherwise) {
        Material plain = Material.matchMaterial(config.getString("icon", ""));
        return new Icon(config.getString("item", ""), plain == null ? otherwise : plain);
    }

    /** A new item that only looks like the real one: nothing of what the real one can do comes along. */
    ItemStack stack() {
        try {
            // TLibs hands out dirt for an item it can't find
            ItemStack real = item.isEmpty() ? null : TLibs.getItemAPI().getCreator().getItemFromPath(item);
            if (real != null && real.getType() != Material.DIRT) return look(real);
        } catch (RuntimeException | LinkageError missing) {
            // Its plugin is not there, or has no such item
        }
        return ItemStack.of(plain);
    }

    private static ItemStack look(ItemStack real) {
        ItemStack look = ItemStack.of(real.getType());
        ItemMeta from = real.getItemMeta();
        look.editMeta(meta -> {
            if (from.hasCustomModelDataComponent()) meta.setCustomModelDataComponent(from.getCustomModelDataComponent());
            if (from.hasItemModel()) meta.setItemModel(from.getItemModel());
        });
        return look;
    }
}
