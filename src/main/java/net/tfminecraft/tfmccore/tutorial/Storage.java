package net.tfminecraft.tfmccore.tutorial;

import java.util.List;
import java.util.logging.Level;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import net.tfminecraft.tfmccore.Texts;

/**
 * A place of their own for what visitors want to keep, and a chest to put up for a day.
 *
 * <p>The storage is saved with the player, in the same file as their bags. So whatever moment a crash takes them back
 * to, an item is in one of the two and never in both. It is written after every change, not only when it is closed.
 */
final class Storage implements Listener {
    private static final NamespacedKey KEPT = new NamespacedKey("tfmccore", "tutorial_storage");
    private static final NamespacedKey CHEST = new NamespacedKey("tfmccore", "tutorial_chest");
    private static final int SIZE = 54;

    private static final class Shelf implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final Plugin plugin;

    Storage(Plugin plugin) {
        this.plugin = plugin;
    }

    void open(Player player) {
        player.closeInventory(); // first of all: it may be this storage, with changes that are not written yet
        byte[] kept = player.getPersistentDataContainer().get(KEPT, PersistentDataType.BYTE_ARRAY);
        Shelf shelf = new Shelf();
        shelf.inventory = plugin.getServer().createInventory(shelf, SIZE, Texts.title("tutorial.storage-title"));
        try {
            if (kept != null) shelf.inventory.setContents(ItemStack.deserializeItemsFromBytes(kept));
        } catch (RuntimeException broken) {
            // Not opened, so nothing is written over it
            plugin.getLogger().log(Level.SEVERE, "The tutorial storage of " + player.getName() + " could not be read", broken);
            Texts.send(player, "tutorial.storage-broken");
            return;
        }
        player.openInventory(shelf.inventory);
    }

    private static void save(Player player, Inventory storage) {
        Kits.takeLent(storage); // whatever way it came in
        player.getPersistentDataContainer().set(KEPT, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(storage.getContents()));
    }

    private static boolean isStorage(Inventory inventory) {
        return inventory.getHolder(false) instanceof Shelf;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!isStorage(event.getInventory())) return;
        Player player = (Player) event.getWhoClicked();
        ItemStack goesIn = null;
        if (event.getRawSlot() >= SIZE) {
            if (event.isShiftClick()) goesIn = event.getCurrentItem();
        } else if (event.getClick() == ClickType.NUMBER_KEY) {
            goesIn = player.getInventory().getItem(event.getHotbarButton());
        } else {
            goesIn = event.getClick() == ClickType.SWAP_OFFHAND ? player.getInventory().getItemInOffHand() : event.getCursor();
        }
        if (Kits.holdsLent(goesIn)) refuse(event, player);
        else saveNextTick(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!isStorage(event.getInventory()) || event.getRawSlots().stream().allMatch(slot -> slot >= SIZE)) return;
        Player player = (Player) event.getWhoClicked();
        if (Kits.holdsLent(event.getOldCursor())) refuse(event, player);
        else saveNextTick(player);
    }

    private static void refuse(Cancellable event, Player player) {
        event.setCancelled(true);
        Texts.send(player, "tutorial.storage-lent");
    }

    /** The click is done only after its event. */
    private void saveNextTick(Player player) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Inventory open = player.getOpenInventory().getTopInventory();
            if (isStorage(open)) save(player, open);
        });
    }

    /** Synchronous persistence when an item moves between player bags and storage, closing the same-tick autosave gap. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        Player player = event.getPlayer();
        Inventory open = player.getOpenInventory().getTopInventory();
        if (isStorage(open)) save(player, open);
    }

    /** Flush open storages whenever a world saves. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldSave(WorldSaveEvent event) {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            Inventory open = player.getOpenInventory().getTopInventory();
            if (isStorage(open)) save(player, open);
        }
    }

    /** Also when they leave the server, before anything saves them. */
    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (isStorage(event.getInventory())) save((Player) event.getPlayer(), event.getInventory());
    }

    /** Call this when the plugin stops: it hears no events from then on. */
    void close() {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            Inventory open = player.getOpenInventory().getTopInventory();
            if (!isStorage(open)) continue;
            save(player, open);
            player.closeInventory();
        }
    }

    /** Mark placed temporary chests on their block entity so clean-copy saves never capture their contents. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!event.getItemInHand().getPersistentDataContainer().has(CHEST)) return;
        if (event.getBlockPlaced().getState() instanceof TileState tile) {
            tile.getPersistentDataContainer().set(CHEST, PersistentDataType.BOOLEAN, true);
            tile.update(false, false);
        }
    }

    // ---- a chest for a day ----

    /** A plain chest that says how long it lasts. A repair of a station leaves chests alone, the daily reset does not. */
    void giveChest(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getPersistentDataContainer().has(CHEST)) {
                Texts.send(player, "tutorial.chest-carried");
                return;
            }
        }
        ItemStack chest = ItemStack.of(Material.CHEST);
        chest.editMeta(meta -> {
            meta.itemName(Texts.item("tutorial.chest-name"));
            meta.lore(Texts.lore("tutorial.chest-info"));
            meta.getPersistentDataContainer().set(CHEST, PersistentDataType.BOOLEAN, true);
        });
        Texts.send(player, player.getInventory().addItem(chest).isEmpty() ? "tutorial.chest-given" : "tutorial.kit-no-room");
    }
}
