package net.tfminecraft.tfmccore.tutorial;

import java.util.EnumMap;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import io.lumine.mythic.lib.api.event.PlayerAttackEvent;
import io.lumine.mythic.lib.api.item.NBTItem;
import io.lumine.mythic.lib.damage.DamageType;
import io.lumine.mythic.lib.element.Element;
import io.lumine.mythic.lib.util.DefenseFormula;
import net.Indyuce.mmocore.api.player.PlayerData;
import net.Indyuce.mmocore.api.player.profess.PlayerClass;
import net.tfminecraft.tfmccore.health.ExactMaxHealth;

/** Equipment is only sent to clients. No copy ever enters a server inventory. */
final class PracticeBuild {
    static final EquipmentSlot[] SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.OFF_HAND, EquipmentSlot.HAND };
    final Map<EquipmentSlot, ItemStack> gear = new EnumMap<>(EquipmentSlot.class);
    final Map<String, Double> stats = new HashMap<>();
    PlayerClass profession;

    PracticeBuild editingCopy() {
        PracticeBuild next = new PracticeBuild();
        next.profession = profession;
        next.gear.putAll(gear);
        return next;
    }

    boolean sameAs(PracticeBuild other) {
        return profession == other.profession && gear.equals(other.gear) && stats.equals(other.stats);
    }

    double stat(String key) {
        return stats.getOrDefault(key, 0.0);
    }

    void copy(Player visitor, PlayerData data) {
        profession = data.getProfess();
        gear.clear();
        for (EquipmentSlot slot : SLOTS) {
            ItemStack item = visitor.getInventory().getItem(slot);
            if (item != null && !item.isEmpty()) gear.put(slot, item.clone());
        }
        // Snapshot the effective stats, including socketed gems and vanilla equipment.
        read(key -> data.getMMOPlayerData().getStatMap().getStat(key));
        stats.put("ARMOR", visitor.getAttribute(Attribute.ARMOR).getValue());
        stats.put("ARMOR_TOUGHNESS", visitor.getAttribute(Attribute.ARMOR_TOUGHNESS).getValue());
        stats.put("MAX_HEALTH", visitor.getAttribute(Attribute.MAX_HEALTH).getValue());
    }

    void calculate(PlayerData data) {
        var items = gear.values().stream().map(NBTItem::get).filter(this::usable).toList();
        read(key -> {
            double base = profession != null && profession.getStats().contains(key)
                    ? profession.calculateBaseStat(key, data.getLevel(), data) : key.equals("MAX_HEALTH") ? 20 : 0;
            return base + items.stream().mapToDouble(item -> contribution(item, key)).sum();
        });
        stats.computeIfPresent("MAX_HEALTH", (key, health) -> ExactMaxHealth.round(health));
    }

    static double contribution(NBTItem nbt, String key) {
        if (nbt.hasType() || !(key.equals("ARMOR") || key.equals("ARMOR_TOUGHNESS"))) return nbt.getStat(key);
        ItemStack item = nbt.getItem();
        EquipmentSlot slot = item.getType().getEquipmentSlot();
        var meta = item.getItemMeta();
        var modifiers = meta.hasAttributeModifiers() ? meta.getAttributeModifiers(slot)
                : item.getType().getDefaultAttributeModifiers(slot);
        Attribute attribute = key.equals("ARMOR") ? Attribute.ARMOR : Attribute.ARMOR_TOUGHNESS;
        return modifiers.get(attribute).stream()
                .filter(m -> m.getOperation() == org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER)
                .mapToDouble(org.bukkit.attribute.AttributeModifier::getAmount).sum();
    }

    // MMOItems RequiredClass compares the comma-separated class names without formatting.
    boolean usable(NBTItem item) {
        String required = item.getString("MMOITEMS_REQUIRED_CLASS");
        return required == null || required.isEmpty() || profession != null && Arrays.stream(required.split(","))
                .anyMatch(org.bukkit.ChatColor.stripColor(profession.getName())::equalsIgnoreCase);
    }

    private void read(ToDoubleFunction<String> source) {
        for (String key : new String[]{"MAX_HEALTH", "ARMOR", "ARMOR_TOUGHNESS", "DEFENSE",
                "DAMAGE_REDUCTION", "PVP_DAMAGE_REDUCTION"}) stats.put(key, source.applyAsDouble(key));
        for (DamageType type : DamageType.values()) {
            String key = type + "_DAMAGE_REDUCTION";
            stats.put(key, source.applyAsDouble(key));
        }
    }

    /** MythicLib 1.7.1 LegacyAttackEffects classifies a mannequin as PvE. Its DamageReduction
     * skips non-players entirely. Correct the additive bonus and use its packet and defence APIs. */
    void mitigate(PlayerAttackEvent event) {
        var hit = event.getDamage();
        var attacker = event.getAttacker();
        hit.additiveModifier((attacker.getStat("PVP_DAMAGE") - attacker.getStat("PVE_DAMAGE")) / 100);
        hit.multiplicativeModifier(factor("DAMAGE_REDUCTION"));
        hit.multiplicativeModifier(factor("PVP_DAMAGE_REDUCTION"));
        for (DamageType type : DamageType.values()) hit.multiplicativeModifier(factor(type + "_DAMAGE_REDUCTION"), type);
        double defense = stat("DEFENSE");
        double natural = hit.getDamage((Element) null);
        if (Math.abs(defense) > 1e-6 && natural > 0) {
            hit.multiplicativeModifier(DefenseFormula.calculateDamage(false, defense, natural) / natural, (Element) null);
        }
    }

    private double factor(String key) {
        return Math.max(0, 1 - stat(key) / 100);
    }
}
