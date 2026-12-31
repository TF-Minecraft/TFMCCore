package net.tfminecraft.tfmccore.tutorial;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a repair may put back while the server runs. Many plugins remember blocks: a lock on a chest, a project on a
 * table, crops, building stations. Putting such a block back or taking it away behind their back would leave them with
 * something that isn't there. Those places wait for the restart, which puts the plugins' data back too.
 */
final class Rules {
    enum Verdict { SAME, PUT, LEAVE }

    /** ItemsAdder's own blocks and hitboxes, crops, nodes, and the lights of vehicles. Never touched. */
    private static final Pattern OWNED = Pattern.compile(
            "barrier|light|note_block|.*mushroom_block|mushroom_stem|chorus_.*|tripwire|spawner|end_portal_frame");
    /** What a player may have put there and a plugin may know: locks, shops, projects, brews, songs, things inside. */
    private static final Pattern KEPT = Pattern.compile("(.*_)?(chest|barrel|hopper|dropper|dispenser|furnace|smoker|shulker_box"
            + "|brewing_stand|crafter|decorated_pot|sign|door|trapdoor|fence_gate|cauldron|lectern|jukebox|anvil"
            + "|smithing_table|bookshelf|farmland)");
    /** The same, when only their state or content differs. */
    private static final Set<String> USED = Set.of("cauldron", "water_cauldron", "lava_cauldron", "powder_snow_cauldron",
            "lectern", "jukebox");
    /** These change by themselves. */
    private static final Set<String> RESTLESS_STATES = Set.of("moisture", "distance", "occupied");
    private static final Set<String> RESTLESS_DATA = Set.of("id", "TransferCooldown", "BrewTime", "CookingTimes",
            "CookingTotalTimes", "cooking_time_spent", "cooking_total_time", "lit_time_remaining", "lit_total_time");

    private static final String FURNITURE = "itemsadder:placeable_entity_item";
    private static final String CROPS = "playbox_custom_crops:";
    /** What makes a hanging frame or painting the same one. */
    private static final List<String> HANGING = List.of("Item", "ItemRotation", "Fixed", "Invisible", "variant");

    private Rules() {}

    static Verdict verdict(Cells.Cell clean, Cells.Cell live) {
        String name = clean.name();
        boolean sameKind = name.equals(live.name());
        if (sameKind && without(Nbt.map(clean.state().get("Properties")), RESTLESS_STATES)
                .equals(without(Nbt.map(live.state().get("Properties")), RESTLESS_STATES))
                && without(clean.data(), RESTLESS_DATA).equals(without(live.data(), RESTLESS_DATA))) return Verdict.SAME;
        if (name.endsWith("air") && live.name().endsWith("air")) return Verdict.SAME;
        if (owned(clean) || owned(live)) return Verdict.LEAVE;
        return (sameKind ? USED.contains(name) : KEPT.matcher(live.name()).matches()) ? Verdict.LEAVE : Verdict.PUT;
    }

    static boolean owned(Cells.Cell cell) {
        return OWNED.matcher(cell.name()).matches() || RegionFiles.isTemporaryChest(cell.data());
    }

    private static Object without(Map<String, Object> values, Set<String> names) {
        Map<String, Object> rest = new LinkedHashMap<>(values);
        rest.keySet().removeAll(names);
        return plain(rest);
    }

    /** Old and new saves say the same in other words: nothing in a block, and a tooltip that is not hidden, may be left out. */
    private static Object plain(Object value) {
        if (value instanceof List<?> list) return list.stream().map(Rules::plain).toList();
        if (!(value instanceof Map<?, ?>)) return value;
        Map<String, Object> rest = new LinkedHashMap<>(Nbt.map(value));
        rest.remove("components", Map.of());
        rest.remove("hide_tooltip", (byte) 0);
        rest.replaceAll((name, inner) -> plain(inner));
        return rest;
    }

    /** Which piece of ItemsAdder furniture a saved entity is, or null. */
    static String furniture(Map<String, Object> entity) {
        Object id = Nbt.map(entity.get("BukkitValues")).get(FURNITURE);
        return id == null ? null : id.toString();
    }

    /**
     * Whether a missing entity can come back: hanging frames, paintings and ItemsAdder furniture carry all they need
     * with them. Crops and InteractibleFurniture have records elsewhere.
     */
    static boolean comesBack(Map<String, Object> entity) {
        String furniture = furniture(entity);
        if (furniture != null) return !furniture.startsWith(CROPS);
        return entity.get("id").toString().matches("minecraft:(item_frame|glow_item_frame|painting)");
    }

    /** Saved while it was falling apart: it is gone as soon as the server loads it. */
    static boolean dead(Map<String, Object> entity) {
        return entity.get("Health") instanceof Float health && health <= 0;
    }

    static boolean sameHanging(Map<String, Object> one, Map<String, Object> other) {
        return HANGING.stream().allMatch(name -> Objects.equals(plain(one.get(name)), plain(other.get(name))));
    }
}
