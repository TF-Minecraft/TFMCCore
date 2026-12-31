package net.tfminecraft.tfmccore.tutorial;

import java.util.List;

import com.google.common.collect.ImmutableMultimap;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import net.kyori.adventure.text.Component;

/** A chest screen with buttons. Nothing can be taken out of it or put into it. */
abstract class Window implements InventoryHolder {
    private final Inventory inventory;

    Window(Player player, int size, Component title) {
        inventory = player.getServer().createInventory(this, size, title);
    }

    /** A plain left or right click, also one in the player's own inventory below. */
    abstract void select(InventoryClickEvent event);

    final void button(int slot, Material icon, Component title, List<Component> lore) {
        button(slot, ItemStack.of(icon), title, lore, null);
    }

    /** Panes without a name in these slots, to keep one kind of buttons apart from the next. */
    final void line(int from, int to) {
        for (int slot = from; slot < to; slot++) {
            ItemStack pane = ItemStack.of(Material.GRAY_STAINED_GLASS_PANE);
            pane.editMeta(meta -> meta.setHideTooltip(true));
            inventory.setItem(slot, pane);
        }
    }

    final void button(int slot, ItemStack button, Component title, List<Component> lore, Boolean glint) {
        button.editMeta(meta -> {
            meta.displayName(title);
            meta.lore(lore);
            if (glint != null) meta.setEnchantmentGlintOverride(glint);
            meta.setAttributeModifiers(ImmutableMultimap.of());
            meta.addItemFlags(ItemFlag.values());
        });
        inventory.setItem(slot, button);
    }

    @Override
    public final Inventory getInventory() {
        return inventory;
    }

    static void closeAll(Server server) {
        for (Player viewer : List.copyOf(server.getOnlinePlayers())) {
            if (viewer.getOpenInventory().getTopInventory().getHolder() instanceof Window) viewer.closeInventory();
        }
    }

    /** One listener for all of them. */
    static final class Clicks implements Listener {
        @EventHandler
        public void click(InventoryClickEvent event) {
            if (event.getInventory().getHolder() instanceof Window window) {
                event.setCancelled(true);
                if ((event.isLeftClick() || event.isRightClick()) && !event.isShiftClick()) window.select(event);
            }
        }

        @EventHandler
        public void drag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof Window) event.setCancelled(true);
        }
    }
}
