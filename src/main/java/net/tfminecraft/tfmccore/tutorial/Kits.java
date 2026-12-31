package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.CommandException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import net.tfminecraft.tfmccore.Texts;

/**
 * A station's lantern lends everything its lesson needs. Each of these items carries a hidden tag with the station and
 * the line of the kit it came from. One rule keeps them where they belong: outside their station they disappear from
 * whoever carries them, wherever they got them.
 */
final class Kits implements Listener {
    private static final NamespacedKey LENT = new NamespacedKey("tfmccore", "tutorial_kit");
    private static final long PAUSE_MILLIS = 1000;

    private final Plugin plugin;
    private final List<Station> stations;
    private final Visits visits;
    private final Map<Player, Long> last = new HashMap<>();

    Kits(Plugin plugin, List<Station> stations, Visits visits) {
        this.plugin = plugin;
        this.stations = stations;
        this.visits = visits;
    }

    // Before the plugins that open or light things
    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || !block.getWorld().getName().equals(MapData.WORLD)) return;
        StationRepair.Spot spot = new StationRepair.Spot(block.getX(), block.getY(), block.getZ());
        for (Station station : stations) {
            if (!station.lanterns().contains(spot)) continue;
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND) lend(event.getPlayer(), station);
            return;
        }
    }

    /** The whole kit, or what is missing of it. */
    private void lend(Player player, Station station) {
        long now = System.currentTimeMillis();
        if (now - last.getOrDefault(player, 0L) < PAUSE_MILLIS) return;
        last.put(player, now);
        visits.add(player, station);
        takeBack(player, lent -> !lent.startsWith(station.id() + "/"));
        record Grant(String line, Material material) {}
        Map<Grant, Integer> has = new HashMap<>();
        for (ItemStack item : player.getInventory().getContents()) {
            if (lent(item) != null) has.merge(new Grant(lent(item), item.getType()), item.getAmount(), Integer::sum);
        }
        List<ItemStack> missing = new ArrayList<>();
        boolean failed = false;
        for (int line = 0; line < station.kit().size(); line++) {
            List<ItemStack> outputs;
            String command = station.kit().get(line);
            try {
                outputs = given(player, command);
            } catch (CommandException ex) {
                plugin.getLogger().log(Level.WARNING, "A tutorial kit could not be given: " + command, ex);
                failed = true;
                continue;
            }
            // Cooking can split the same amount of grain differently on every click.
            String tag = station.id() + "/" + line;
            for (ItemStack item : outputs) {
                Grant grant = new Grant(tag, item.getType());
                int spare = has.getOrDefault(grant, 0);
                int already = Math.min(spare, item.getAmount());
                has.put(grant, spare - already);
                if (already == item.getAmount()) continue;
                item.setAmount(item.getAmount() - already);
                item.editPersistentDataContainer(data -> data.set(LENT, PersistentDataType.STRING, tag));
                missing.add(item);
            }
        }
        boolean full = !player.getInventory().addItem(missing.toArray(ItemStack[]::new)).isEmpty();
        // A grant can send slot updates while the player's own inventory is set aside.
        player.updateInventory();
        Texts.send(player, full ? "tutorial.kit-no-room" : failed ? "tutorial.kit-failed"
                : missing.isEmpty() ? "tutorial.kit-complete" : "tutorial.kit-lent");
        if (!station.note().isEmpty()) player.sendMessage(Texts.line(station.note()));
    }

    /**
     * What a console command gives this player. The items of a dozen plugins come this way, and only those commands know
     * how to make them. The player's own things are put aside meanwhile, so nothing of theirs can be mistaken for them.
     */
    private List<ItemStack> given(Player player, String command) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] own = inventory.getContents();
        List<ItemStack> given = new ArrayList<>();
        inventory.clear();
        try {
            if (!plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), command.replace("%player%", player.getName())))
                throw new CommandException("Command was not handled");
            for (ItemStack item : inventory.getContents()) {
                if (item == null) continue;
                // Returning a portable container would also take any personal belongings put inside it.
                String type = item.getType().name();
                if (type.endsWith("BUNDLE") || type.endsWith("SHULKER_BOX"))
                    throw new CommandException("Cannot lend a portable container");
                given.add(item.clone());
            }
        } finally {
            inventory.setContents(own);
        }
        return given;
    }

    /** The station and line an item was lent for, or null. */
    private static String lent(ItemStack item) {
        return item == null || item.isEmpty() ? null : item.getPersistentDataContainer().get(LENT, PersistentDataType.STRING);
    }

    /** Whether any of it was lent, also something inside a box or bundle. */
    static boolean holdsLent(ItemStack item) {
        return strip(item, lent -> true) != item;
    }

    static void takeLent(Inventory inventory) {
        strip(inventory, lent -> true);
    }

    /** Call this a few times per second: lent items outside their station disappear. */
    void look() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Location at = player.getLocation();
            boolean city = at.getWorld().getName().equals(MapData.WORLD);
            if (takeBack(player, lent -> !city || stations.stream().noneMatch(station -> lent.startsWith(station.id() + "/")
                    && station.contains(at.getX(), at.getY(), at.getZ())))) Texts.send(player, "tutorial.kit-back");
        }
    }

    /** Takes lent items out of everything a player carries. Says whether there were any. */
    boolean takeBack(Player player, Predicate<String> which) {
        boolean found = strip(player.getInventory(), which);
        // The two by two crafting field. Other open windows belong to a block or a plugin
        Inventory open = player.getOpenInventory().getTopInventory();
        if (open.getHolder() == player) found |= strip(open, which);
        ItemStack cursor = player.getItemOnCursor();
        ItemStack kept = strip(cursor, which);
        if (kept != cursor) player.setItemOnCursor(kept);
        return found || kept != cursor;
    }

    private static boolean strip(Inventory inventory, Predicate<String> which) {
        boolean found = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            ItemStack kept = strip(item, which);
            if (kept == item) continue;
            inventory.setItem(slot, kept);
            found = true;
        }
        return found;
    }

    /** The same item when there is nothing to take, else what is left of it: null, or a box or bundle with less in it. */
    private static ItemStack strip(ItemStack item, Predicate<String> which) {
        String lent = lent(item);
        if (lent != null) return which.test(lent) ? null : item;
        if (item == null || !item.hasItemMeta()) return item;
        // By the name first: this runs for every slot, and reading the data of an item is slow
        String type = item.getType().name();
        if (type.endsWith("BUNDLE") && item.getItemMeta() instanceof BundleMeta bundle) {
            List<ItemStack> inside = new ArrayList<>(bundle.getItems());
            if (!strip(inside, which)) return item;
            bundle.setItems(inside);
            return with(item, bundle);
        }
        if (type.endsWith("SHULKER_BOX")
                && item.getItemMeta() instanceof BlockStateMeta box && box.getBlockState() instanceof Container container) {
            if (!strip(container.getInventory(), which)) return item;
            box.setBlockState(container);
            return with(item, box);
        }
        return item;
    }

    private static boolean strip(List<ItemStack> items, Predicate<String> which) {
        boolean found = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            ItemStack item = items.get(i);
            ItemStack kept = strip(item, which);
            if (kept == item) continue;
            if (kept == null) items.remove(i);
            else items.set(i, kept);
            found = true;
        }
        return found;
    }

    private static ItemStack with(ItemStack item, ItemMeta meta) {
        ItemStack changed = item.clone();
        changed.setItemMeta(meta);
        return changed;
    }

    /** Also when they change the server. Before anything saves what they carry. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        takeBack(event.getPlayer(), lent -> true);
        last.remove(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent event) {
        strip(event.getDrops(), lent -> true);
    }
}
