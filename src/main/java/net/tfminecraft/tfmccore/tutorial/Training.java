package net.tfminecraft.tfmccore.tutorial;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import io.lumine.mythic.lib.api.event.PlayerAttackEvent;
import io.lumine.mythic.lib.api.event.IndicatorDisplayEvent;
import net.tfminecraft.tfmccore.Texts;

/** Runtime targets only. Never load a chunk to keep a target alive. */
final class Training implements Listener {
    final JavaPlugin plugin;
    final Map<Location, Target> places = new LinkedHashMap<>();
    final Map<Entity, Target> active = new HashMap<>();
    final List<String> classes;

    Training(JavaPlugin plugin, ConfigurationSection config) {
        this.plugin = plugin;
        classes = config.getStringList("classes");
        for (String id : config.getKeys(false)) {
            List<Double> xyz = config.getDoubleList(id);
            if (xyz.size() == 4) places.put(new Location(null, xyz.get(0), xyz.get(1), xyz.get(2),
                    xyz.get(3).floatValue(), 0), new Target());
        }
    }

    void look(World world) {
        if (world == null) return;
        active.entrySet().removeIf(entry -> !entry.getKey().isValid());
        places.forEach((point, target) -> {
            if (!world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)) return;
            Location here = point.clone();
            here.setWorld(world);
            if (!active.containsKey(target.body)) {
                target.body = world.spawn(here, Mannequin.class, body -> {
                    body.setPersistent(false);
                    body.setImmovable(true);
                    body.setGravity(false);
                    // Paper also makes non-collidable entities untargetable by arrows.
                    body.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    body.setCanPickupItems(false);
                    body.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
                    body.setHealth(1024);
                    body.setDescription(Texts.part("tutorial.training"));
                });
                active.put(target.body, target);
                target.apply();
            }
            if (!here.equals(target.body.getLocation())) target.body.teleport(here);
            target.show();
        });
    }

    void close() {
        for (Player viewer : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            if (viewer.getOpenInventory().getTopInventory().getHolder() instanceof PracticeMenu) viewer.closeInventory();
        }
        active.keySet().forEach(Entity::remove);
        active.clear();
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof PracticeMenu menu) {
            event.setCancelled(true);
            if (event.isLeftClick() && !event.isShiftClick()) menu.select(event);
        }
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof PracticeMenu) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void menu(PlayerInteractEntityEvent event) {
        Target target = active.get(event.getRightClicked());
        if (target == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) new PracticeMenu(target, event.getPlayer(), classes);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void reduce(PlayerAttackEvent event) {
        Target target = active.get(event.getEntity());
        if (target == null) return;
        target.build.mitigate(event);
        target.shooter.put(event.toBukkit(), event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void indicator(IndicatorDisplayEvent event) {
        // The visitor's private action bar replaces public damage and health-restoration numbers.
        if (active.containsKey(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void damage(EntityDamageEvent event) {
        Target target = active.get(event.getEntity());
        if (target == null) return;
        UUID id = target.shooter.remove(event);
        if (id == null) event.setCancelled(true);
        if (event.isCancelled()) return;
        double loss = Math.max(0, event.getFinalDamage());
        // Let Paper apply its usual hit immunity, including between pellets. Never allow a lethal hit.
        if (loss >= target.body.getHealth()) {
            // Paper uses BASE for hit immunity. Absorb the excess after that calculation,
            // so an identical second pellet is still suppressed.
            target.body.setHealth(1024);
            var mitigation = EntityDamageEvent.DamageModifier.MAGIC;
            event.setDamage(mitigation, event.getDamage(mitigation) - loss + 1);
        }
        if (loss > 0) target.hit(id, loss);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        for (Target target : places.values()) target.scores.remove(event.getPlayer().getUniqueId());
    }

    final class Target {
        Mannequin body;
        PracticeBuild build = new PracticeBuild();
        final Map<EntityDamageEvent, UUID> shooter = new WeakHashMap<>();
        final Map<UUID, Score> scores = new HashMap<>();

        void refreshPickers() {
            for (Player viewer : plugin.getServer().getOnlinePlayers()) {
                if (viewer.getOpenInventory().getTopInventory().getHolder() instanceof PracticeMenu menu
                        && menu.target == this) menu.draw();
            }
        }

        void apply() {
            scores.clear();
            body.getAttribute(Attribute.ARMOR).setBaseValue(build.stat("ARMOR"));
            body.getAttribute(Attribute.ARMOR_TOUGHNESS).setBaseValue(build.stat("ARMOR_TOUGHNESS"));
            body.setMetadata("tfmccore_training_reduction", new FixedMetadataValue(plugin, build.stat("DAMAGE_REDUCTION")));
            show();
        }

        void show() {
            Map<EquipmentSlot, ItemStack> display = new EnumMap<>(EquipmentSlot.class);
            for (EquipmentSlot slot : PracticeBuild.SLOTS) display.put(slot, build.gear.get(slot));
            for (Player viewer : body.getTrackedBy()) viewer.sendEquipmentChange(body, display);
        }

        // Guns may deliver both a piercing and a normal component in the same tick.
        void hit(UUID id, double loss) {
            Score score = scores.computeIfAbsent(id, ignored -> new Score());
            score.pending += loss;
            if (score.pending == loss) plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (body.isValid()) body.setHealth(1024);
                Player player = plugin.getServer().getPlayer(id);
                if (player == null || scores.get(id) != score) return;
                score.record(plugin.getServer().getCurrentTick());
                double health = build.stats.getOrDefault("MAX_HEALTH", 20.0);
                Texts.send(player, "tutorial.result", "hit", number(score.last), "total", number(score.total),
                        "dps", number(score.dps()), "hits", (int) Math.ceil(health * score.hits / score.total));
            });
        }
    }

    static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    static final class Score {
        int start, end, hits;
        double total, pending, last;
        void record(int tick) {
            if (hits == 0 || tick - end > 200) {
                start = tick;
                hits = 0;
                total = 0;
            }
            end = tick;
            hits++;
            last = pending;
            pending = 0;
            total += last;
        }
        double dps() {
            return total * 20 / Math.max(20, end - start);
        }
    }
}
