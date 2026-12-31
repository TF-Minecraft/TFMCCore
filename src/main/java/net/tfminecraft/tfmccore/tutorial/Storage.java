package net.tfminecraft.tfmccore.tutorial;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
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
    private final Set<Location> placedChests = new HashSet<>();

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
        player.openInventory(shelf.getInventory());
    }

    private static void save(Player player, Inventory storage) {
        Kits.takeLent(storage); // whatever way it came in
        saveContents(player, storage.getContents());
    }

    private static void saveContents(Player player, ItemStack[] contents) {
        player.getPersistentDataContainer().set(KEPT, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(contents));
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
        if (Kits.holdsLent(goesIn)) {
            refuse(event, player);
            return;
        }
        persistCursorDeposit(event, player);
        saveNextTick(player);
    }

    /** Persists cursor-to-storage deposits synchronously so a same-tick autosave cannot lose the item. */
    private static void persistCursorDeposit(InventoryClickEvent event, Player player) {
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= SIZE) return;
        InventoryAction action = event.getAction();
        ItemStack cursor = event.getCursor();
        if (cursor == null || cursor.isEmpty()) return;
        ItemStack[] snapshot = event.getInventory().getContents().clone();
        ItemStack current = snapshot[slot];
        if (action == InventoryAction.PLACE_ALL) {
            ItemStack placed = cursor.clone();
            if (current != null && !current.isEmpty()) placed.setAmount(current.getAmount() + cursor.getAmount());
            snapshot[slot] = placed;
        } else if (action == InventoryAction.PLACE_ONE) {
            ItemStack placed = cursor.clone();
            placed.setAmount((current == null || current.isEmpty() ? 0 : current.getAmount()) + 1);
            snapshot[slot] = placed;
        } else if (action == InventoryAction.PLACE_SOME && current != null) {
            ItemStack placed = current.clone();
            placed.setAmount(current.getMaxStackSize());
            snapshot[slot] = placed;
        } else if (action == InventoryAction.SWAP_WITH_CURSOR) {
            snapshot[slot] = cursor.clone();
        } else {
            return;
        }
        saveContents(player, snapshot);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!isStorage(event.getInventory()) || event.getRawSlots().stream().allMatch(slot -> slot >= SIZE)) return;
        Player player = (Player) event.getWhoClicked();
        if (Kits.holdsLent(event.getOldCursor())) {
            refuse(event, player);
            return;
        }
        ItemStack[] snapshot = event.getInventory().getContents().clone();
        for (Map.Entry<Integer, ItemStack> entry : event.getNewItems().entrySet()) {
            if (entry.getKey() >= 0 && entry.getKey() < SIZE) snapshot[entry.getKey()] = entry.getValue();
        }
        saveContents(player, snapshot);
        saveNextTick(player);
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

    /** Mark placed temporary chests on their block entity and track them so clean-copy saves remove them completely. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!event.getItemInHand().getPersistentDataContainer().has(CHEST)) return;
        Block block = event.getBlockPlaced();
        if (block.getState() instanceof TileState tile) {
            tile.getPersistentDataContainer().set(CHEST, PersistentDataType.BOOLEAN, true);
            tile.update(false, false);
            placedChests.add(block.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        placedChests.remove(event.getBlock().getLocation());
    }

    /** Removes all placed temporary chests (and their contents) before a planned clean-copy save. */
    void removeTemporaryChests() {
        for (Location loc : List.copyOf(placedChests)) {
            Block block = loc.getBlock();
            if (block.getState() instanceof TileState tile && tile.getPersistentDataContainer().has(CHEST)) {
                if (tile instanceof Container container) container.getInventory().clear();
                block.setType(Material.AIR, false);
            }
        }
        placedChests.clear();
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
