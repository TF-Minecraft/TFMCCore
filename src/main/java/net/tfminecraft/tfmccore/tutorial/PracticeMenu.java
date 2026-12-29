package net.tfminecraft.tfmccore.tutorial;

import java.util.*;
import com.google.common.collect.ImmutableMultimap;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import net.Indyuce.mmocore.MMOCore;
import net.Indyuce.mmocore.api.player.PlayerData;
import net.Indyuce.mmocore.api.player.profess.PlayerClass;
import net.kyori.adventure.text.Component;
import net.tfminecraft.tfmccore.Texts;

/** A read-only picker. The lower inventory supplies a piece without ever moving it. */
final class PracticeMenu implements InventoryHolder {
    final Training.Target target;
    private final Inventory inventory;
    private final Map<Integer, PlayerClass> choices = new LinkedHashMap<>();

    PracticeMenu(Training.Target target, Player player, List<String> classes) {
        this.target = target;
        inventory = player.getServer().createInventory(this, 54, Texts.part("tutorial.training"));
        button(0, Material.PLAYER_HEAD, Texts.part("tutorial.copy"), null);
        button(8, Material.BARRIER, Texts.part("tutorial.clear-build"), null);
        int index = 18;
        for (String id : classes) {
            PlayerClass type = MMOCore.plugin.classManager.get(id);
            if (type != null && index < inventory.getSize()) choices.put(index++, type);
        }
        draw();
        player.openInventory(inventory);
    }

    private static Component name(PlayerClass type) {
        return Component.text(org.bukkit.ChatColor.stripColor(type.getName()));
    }

    private static Component gearName(ItemStack item) {
        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasDisplayName() && meta.displayName() != null) return meta.displayName();
        }
        Material type = item.getType();
        if (type == null || type.name() == null) return Component.text("Gear");
        StringBuilder out = new StringBuilder();
        for (String word : type.name().toLowerCase(Locale.ROOT).split("_")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return Component.text(out.toString());
    }

    void draw() {
        var build = target.build;
        List<Component> summary = new ArrayList<>();
        if (build.gear.isEmpty()) {
            summary.add(Texts.part("tutorial.training-no-gear"));
        } else {
            for (EquipmentSlot slot : PracticeBuild.SLOTS) {
                ItemStack worn = build.gear.get(slot);
                if (worn != null) summary.add(gearName(worn));
            }
        }
        summary.add(Texts.part("tutorial.pick"));
        button(4, Material.ARMOR_STAND,
                build.profession == null ? Texts.part("tutorial.training-no-class") : name(build.profession), summary);
        for (int i = 0; i < PracticeBuild.SLOTS.length; i++) {
            var item = build.gear.get(PracticeBuild.SLOTS[i]);
            button(10 + i, item == null ? Material.GRAY_STAINED_GLASS_PANE : item.getType(),
                    item == null ? Texts.part("tutorial.pick") : gearName(item),
                    item == null ? null : List.of(Texts.part("tutorial.remove-piece")));
        }
        for (var entry : choices.entrySet()) {
            classButton(entry.getKey(), entry.getValue(), entry.getValue() == build.profession);
        }
    }

    private void classButton(int index, PlayerClass type, boolean selected) {
        ItemStack raw = type.getIcon();
        ItemStack button = raw != null && raw.getType() != null && raw.getType() != Material.AIR
                && raw.getType() != Material.CAVE_AIR && raw.getType() != Material.VOID_AIR
                ? raw.clone() : ItemStack.of(Material.BOOK);
        button.setAmount(1);
        button.editMeta(meta -> {
            meta.displayName(name(type));
            meta.lore(selected ? List.of(Texts.part("tutorial.training-selected")) : null);
            meta.setEnchantmentGlintOverride(selected ? Boolean.TRUE : null);
            meta.setAttributeModifiers(ImmutableMultimap.of());
            meta.addItemFlags(ItemFlag.values());
        });
        inventory.setItem(index, button);
    }

    private void button(int index, Material icon, Component title, List<Component> lore) {
        ItemStack button = ItemStack.of(icon);
        button.editMeta(meta -> {
            meta.displayName(title);
            meta.lore(lore);
            meta.setAttributeModifiers(ImmutableMultimap.of());
            meta.addItemFlags(ItemFlag.values());
        });
        inventory.setItem(index, button);
    }

    @Override public Inventory getInventory() {
        return inventory;
    }

    void select(InventoryClickEvent event) {
        Player visitor = (Player) event.getWhoClicked();
        if (!target.body.isValid() || target.body.getWorld() != visitor.getWorld()
                || target.body.getLocation().distanceSquared(visitor.getLocation()) > 36) return;
        int slot = event.getRawSlot();
        var data = PlayerData.get(visitor);
        var build = target.build.editingCopy();
        String feedbackKey;
        Object[] feedbackArgs = new Object[0];
        if (slot == 0) {
            build.copy(visitor, data);
            feedbackKey = "tutorial.training-copied";
        } else {
            if (slot == 8) {
                build = new PracticeBuild();
                feedbackKey = "tutorial.training-cleared";
            } else if (choices.containsKey(slot)) {
                PlayerClass chosen = choices.get(slot);
                if (build.profession == chosen) return;
                build.profession = chosen;
                feedbackKey = "tutorial.training-class-set";
                feedbackArgs = new Object[] {"class", org.bukkit.ChatColor.stripColor(chosen.getName())};
            } else if (slot >= 10 && slot < 10 + PracticeBuild.SLOTS.length) {
                ItemStack removed = build.gear.remove(PracticeBuild.SLOTS[slot - 10]);
                if (removed == null) return;
                feedbackKey = "tutorial.training-gear-removed";
                feedbackArgs = new Object[] {"item", gearName(removed)};
            } else if (slot >= inventory.getSize()) {
                ItemStack item = event.getCurrentItem();
                if (item == null || item.isEmpty()) return;
                EquipmentSlot part = item.getType().getEquipmentSlot();
                if (part == EquipmentSlot.HAND || !Arrays.asList(PracticeBuild.SLOTS).contains(part)) return;
                if (item.equals(build.gear.get(part))) return;
                ItemStack copy = item.clone();
                build.gear.put(part, copy);
                feedbackKey = "tutorial.training-gear-set";
                feedbackArgs = new Object[] {"item", gearName(copy)};
            } else return;
            build.calculate(data);
        }
        if (target.build.sameAs(build)) return;
        target.build = build;
        target.apply();
        target.refreshPickers();
        visitor.playSound(visitor.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 1f);
        Texts.send(visitor, feedbackKey, feedbackArgs);
    }
}
