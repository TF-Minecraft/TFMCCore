package net.tfminecraft.tfmccore.tutorial;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import net.Indyuce.mmocore.MMOCore;
import net.Indyuce.mmocore.api.player.PlayerData;
import net.Indyuce.mmocore.api.player.profess.PlayerClass;
import net.kyori.adventure.text.Component;
import net.tfminecraft.tfmccore.Texts;

/** A read-only picker. The lower inventory supplies a piece without ever moving it. */
final class PracticeMenu implements InventoryHolder {
    final Training.Target target;
    private final Inventory inventory;
    private final Map<Integer, PlayerClass> choices = new HashMap<>();

    PracticeMenu(Training.Target target, Player player, List<String> classes) {
        this.target = target;
        inventory = player.getServer().createInventory(this, 54, Texts.part("tutorial.training"));
        button(0, Material.PLAYER_HEAD, Texts.part("tutorial.copy"));
        button(8, Material.BARRIER, Texts.part("tutorial.clear-build"));
        int index = 18;
        for (String id : classes) {
            PlayerClass type = MMOCore.plugin.classManager.get(id);
            if (type != null && index < inventory.getSize()) {
                choices.put(index, type);
                button(index++, Material.BOOK, name(type));
            }
        }
        draw();
        player.openInventory(inventory);
    }

    private static Component name(PlayerClass type) {
        return Component.text(org.bukkit.ChatColor.stripColor(type.getName()));
    }

    void draw() {
        var build = target.build;
        button(4, Material.ARMOR_STAND, build.profession == null ? Texts.part("tutorial.pick") : name(build.profession));
        for (int i = 0; i < PracticeBuild.SLOTS.length; i++) {
            var item = build.gear.get(PracticeBuild.SLOTS[i]);
            button(10 + i, item == null ? Material.GRAY_STAINED_GLASS_PANE : item.getType(),
                    Texts.part(item == null ? "tutorial.pick" : "tutorial.remove-piece"));
        }
    }

    private void button(int index, Material icon, Component title) {
        ItemStack button = ItemStack.of(icon);
        button.editMeta(meta -> meta.displayName(title));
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
        if (slot == 0) {
            build.copy(visitor, data);
        } else {
            if (slot == 8) build = new PracticeBuild();
            else if (choices.containsKey(slot)) {
                if (build.profession == choices.get(slot)) return;
                build.profession = choices.get(slot);
            } else if (slot >= 10 && slot < 10 + PracticeBuild.SLOTS.length) {
                if (build.gear.remove(PracticeBuild.SLOTS[slot - 10]) == null) return;
            }
            else if (slot >= inventory.getSize()) {
                ItemStack item = event.getCurrentItem();
                if (item == null || item.isEmpty()) return;
                EquipmentSlot part = item.getType().getEquipmentSlot();
                if (part == EquipmentSlot.HAND || !Arrays.asList(PracticeBuild.SLOTS).contains(part)) return;
                if (item.equals(build.gear.get(part))) return;
                build.gear.put(part, item.clone());
            } else return;
            build.calculate(data);
        }
        if (target.build.sameAs(build)) return;
        target.build = build;
        target.apply();
        target.refreshPickers();
    }
}
