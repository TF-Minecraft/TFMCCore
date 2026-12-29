package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.util.*;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.meta.ItemMeta;
import net.Indyuce.mmocore.MMOCore;
import net.Indyuce.mmocore.manager.ClassManager;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import io.lumine.mythic.lib.api.event.PlayerAttackEvent;
import io.lumine.mythic.lib.api.item.NBTItem;
import io.lumine.mythic.lib.damage.DamageMetadata;
import io.lumine.mythic.lib.damage.DamageType;
import io.lumine.mythic.lib.element.Element;
import io.lumine.mythic.lib.util.DefenseFormula;
import net.Indyuce.mmocore.api.player.PlayerData;
import net.Indyuce.mmocore.api.player.profess.PlayerClass;

class TrainingTest {
    final JavaPlugin plugin = mock(JavaPlugin.class);
    final Mannequin dummy = mock(Mannequin.class);
    final World world = mock(World.class);
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final Server server = mock(Server.class);
    final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    final List<Runnable> tasks = new ArrayList<>();
    final YamlConfiguration config = new YamlConfiguration();
    final Window.Clicks clicks = new Window.Clicks();
    final Training training;
    final Training.Target target;

    TrainingTest() {
        when(player.getUniqueId()).thenReturn(id);
        when(player.getServer()).thenReturn(server);
        when(server.getPlayer(id)).thenReturn(player);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            tasks.add(call.getArgument(1));
            return null;
        });
        when(dummy.getHealth()).thenReturn(1024d);
        when(dummy.getAttribute(any())).thenReturn(mock(AttributeInstance.class));
        when(dummy.getTrackedBy()).thenReturn(Set.of(player));
        config.set("one", List.of(10, 20, 30, 90));
        config.set("classes", List.of("WARRIOR"));
        training = new Training(plugin, config);
        target = training.places.values().iterator().next();
        target.body = dummy;
    }

    @Test void chunkAndRestart() {
        training.look(null);
        training.look(world);
        assertTrue(training.active.isEmpty());
        when(world.isChunkLoaded(0, 1)).thenReturn(true);
        when(world.spawn(any(), eq(Mannequin.class), org.mockito.ArgumentMatchers.<Consumer<Mannequin>>any())).thenAnswer(call -> {
            call.<Consumer<Mannequin>>getArgument(2).accept(dummy);
            return dummy;
        });
        when(dummy.isValid()).thenReturn(true);
        training.look(world);
        training.look(world);
        verify(dummy).setPersistent(false);
        verify(dummy).setImmovable(true);
        verify(dummy).setCanPickupItems(false);
        verify(player, atLeastOnce()).sendEquipmentChange(eq(dummy), anyMap());
        verify(dummy, atLeastOnce()).teleport(new Location(world, 10, 20, 30, 90, 0));
        training.close();
        verify(dummy).remove();
        assertTrue(training.active.isEmpty());
    }

    @Test void privateHitsAndSplitShots() {
        PlayerAttackEvent attack = mock(PlayerAttackEvent.class, RETURNS_DEEP_STUBS);
        when(attack.getEntity()).thenReturn(dummy);
        when(attack.getPlayer()).thenReturn(player);
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getEntity()).thenReturn(dummy);
        when(attack.toBukkit()).thenReturn(event);
        training.reduce(attack);
        training.damage(event);
        training.active.put(dummy, target);
        var indicator = mock(io.lumine.mythic.lib.api.event.IndicatorDisplayEvent.class);
        when(indicator.getEntity()).thenReturn(dummy);
        training.indicator(indicator);
        verify(indicator).setCancelled(true);
        training.damage(event);
        verify(event).setCancelled(true);
        when(event.getFinalDamage()).thenReturn(4d, 6d, 1024d);
        training.reduce(attack);
        training.damage(event);
        training.reduce(attack);
        training.damage(event);
        assertEquals(1, tasks.size());
        when(dummy.isValid()).thenReturn(true);
        tasks.getFirst().run();
        verify(dummy).setHealth(1024);
        var score = target.scores.get(id);
        assertEquals(10, score.total);
        assertEquals(1, score.hits);
        assertEquals(10, score.dps());
        target.hit(UUID.randomUUID(), 3);
        tasks.getLast().run();
        assertEquals(2, target.scores.size());
        training.reduce(attack);
        training.damage(event);
        verify(event).setDamage(EntityDamageEvent.DamageModifier.MAGIC, -1023);
        verify(event).setCancelled(true);
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        training.quit(quit);
        tasks.getLast().run();
        assertFalse(target.scores.containsKey(id));
        score.pending = 5;
        score.record(40);
        assertEquals(7.5, score.dps());
        score.pending = 3.125;
        score.record(241);
        assertEquals("3.13", Training.number(score.total));
        assertEquals(1, score.hits);
    }

    @Test void classGearAndCopy() {
        PlayerData data = mock(PlayerData.class, RETURNS_DEEP_STUBS);
        PlayerClass type = mock(PlayerClass.class);
        when(data.getProfess()).thenReturn(type);
        when(data.getLevel()).thenReturn(3);
        when(type.getStats()).thenReturn(Set.of("DAMAGE_REDUCTION"));
        when(type.calculateBaseStat("DAMAGE_REDUCTION", 3, data)).thenReturn(10d);
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var helmet = mock(ItemStack.class);
        var copy = mock(ItemStack.class);
        when(helmet.getType()).thenReturn(Material.IRON_HELMET);
        when(inventory.getItem(EquipmentSlot.HEAD)).thenReturn(helmet);
        when(helmet.clone()).thenReturn(copy);
        var armor = mock(AttributeInstance.class);
        when(player.getAttribute(any())).thenReturn(armor);
        when(armor.getValue()).thenReturn(9d);
        var build = target.build;
        build.copy(player, data);
        assertSame(copy, build.gear.get(EquipmentSlot.HEAD));
        assertEquals(9, build.stat("ARMOR"));
        try (var items = mockStatic(NBTItem.class)) {
            var nbt = mock(NBTItem.class);
            when(nbt.hasType()).thenReturn(true);
            items.when(() -> NBTItem.get(copy)).thenReturn(nbt);
            when(nbt.getStat("DAMAGE_REDUCTION")).thenReturn(4d);
            build.calculate(data);
            assertEquals(14, build.stat("DAMAGE_REDUCTION"));
            assertEquals(20, build.stat("MAX_HEALTH"));
            when(type.getName()).thenReturn("Warrior");
            when(nbt.getString("MMOITEMS_REQUIRED_CLASS")).thenReturn("Guardian,WARRIOR", "Archer");
            assertTrue(build.usable(nbt));
            assertFalse(build.usable(nbt));
        }
        verify(inventory, never()).setItem(any(EquipmentSlot.class), any());
    }

    @Test void damagePackets() {
        var attack = mock(PlayerAttackEvent.class, RETURNS_DEEP_STUBS);
        var damage = mock(DamageMetadata.class);
        when(attack.getDamage()).thenReturn(damage);
        when(attack.getAttacker().getStat("PVP_DAMAGE")).thenReturn(10d);
        when(attack.getAttacker().getStat("PVE_DAMAGE")).thenReturn(-100d);
        var build = target.build;
        build.stats.put("DAMAGE_REDUCTION", 20d);
        build.stats.put("PROJECTILE_DAMAGE_REDUCTION", 25d);
        build.stats.put("DEFENSE", 2d);
        when(damage.getDamage((Element) null)).thenReturn(8d);
        try (var formula = mockStatic(DefenseFormula.class)) {
            formula.when(() -> DefenseFormula.calculateDamage(false, 2, 8)).thenReturn(6d);
            build.mitigate(attack);
        }
        verify(damage).additiveModifier(1.1);
        verify(damage).multiplicativeModifier(.8);
        verify(damage).multiplicativeModifier(.75, DamageType.PROJECTILE);
        verify(damage).multiplicativeModifier(.75, (Element) null);
    }

    @Test void vanillaArmourAndToughness() {
        var item = mock(ItemStack.class);
        var nbt = mock(NBTItem.class);
        var material = mock(Material.class);
        var meta = mock(ItemMeta.class);
        when(nbt.getItem()).thenReturn(item);
        when(item.getType()).thenReturn(material);
        when(item.getItemMeta()).thenReturn(meta);
        when(material.getEquipmentSlot()).thenReturn(EquipmentSlot.CHEST);
        var armor = mock(org.bukkit.attribute.AttributeModifier.class);
        when(armor.getOperation()).thenReturn(org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER);
        when(armor.getAmount()).thenReturn(6.0);
        when(material.getDefaultAttributeModifiers(EquipmentSlot.CHEST)).thenReturn(
                com.google.common.collect.ImmutableMultimap.of(Attribute.ARMOR, armor));
        assertEquals(6, PracticeBuild.contribution(nbt, "ARMOR"));
        assertEquals(0, PracticeBuild.contribution(nbt, "ARMOR_TOUGHNESS"));
    }

    @Test void menuNeverTransfersItems() throws Exception {
        var interact = mock(PlayerInteractEntityEvent.class);
        when(interact.getPlayer()).thenReturn(player);
        when(interact.getRightClicked()).thenReturn(dummy);
        when(interact.getHand()).thenReturn(EquipmentSlot.HAND);
        training.menu(interact);
        verify(interact, never()).setCancelled(true);
        training.active.put(dummy, target);
        var inventory = mock(Inventory.class);
        var playerInventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(playerInventory);
        when(player.getAttribute(any())).thenReturn(mock(AttributeInstance.class));
        when(dummy.isValid()).thenReturn(true);
        when(dummy.getWorld()).thenReturn(world);
        when(player.getWorld()).thenReturn(world);
        when(dummy.getLocation()).thenReturn(new Location(world, 1, 2, 3));
        when(player.getLocation()).thenReturn(new Location(world, 2, 2, 3));
        when(inventory.getSize()).thenReturn(54);
        when(server.createInventory(any(), eq(54), any(net.kyori.adventure.text.Component.class))).thenAnswer(call -> {
            InventoryHolder holder = call.getArgument(0);
            when(inventory.getHolder()).thenReturn(holder);
            return inventory;
        });
        var click = mock(InventoryClickEvent.class);
        when(click.getInventory()).thenReturn(inventory);
        when(click.getWhoClicked()).thenReturn(player);
        var drag = mock(InventoryDragEvent.class);
        when(drag.getInventory()).thenReturn(inventory);
        var old = MMOCore.plugin;
        try (var items = mockStatic(ItemStack.class); var users = mockStatic(PlayerData.class);
             var tags = mockStatic(NBTItem.class)) {
            var icon = mock(ItemStack.class);
            items.when(() -> ItemStack.of(any(Material.class))).thenReturn(icon);
            when(icon.editMeta(any())).thenAnswer(call -> {
                call.<Consumer<ItemMeta>>getArgument(0).accept(mock(ItemMeta.class));
                return true;
            });
            var data = mock(PlayerData.class, RETURNS_DEEP_STUBS);
            users.when(() -> PlayerData.get(player)).thenReturn(data);
            MMOCore.plugin = mock(MMOCore.class);
            var classes = mock(ClassManager.class);
            var field = MMOCore.class.getField("classManager");
            field.setAccessible(true);
            field.set(MMOCore.plugin, classes);
            var warrior = mock(PlayerClass.class);
            when(warrior.getName()).thenReturn("Warrior");
            when(data.getProfess()).thenReturn(warrior);
            when(classes.get("WARRIOR")).thenReturn(warrior);
            training.menu(interact);
            verify(interact).setCancelled(true);
            var view = mock(InventoryView.class);
            when(view.getTopInventory()).thenReturn(inventory);
            when(player.getOpenInventory()).thenReturn(view);
            doReturn(List.of(player)).when(server).getOnlinePlayers();
            assertSame(inventory, inventory.getHolder().getInventory());
            clicks.drag(drag);
            verify(drag).setCancelled(true);
            clicks.click(click);
            verify(click).setCancelled(true);
            when(click.isLeftClick()).thenReturn(true);
            when(click.getRawSlot()).thenReturn(18, 54, 10, 8, 0, 3);
            clicks.click(click);
            assertSame(warrior, target.build.profession);
            var helmet = mock(ItemStack.class);
            var duplicate = mock(ItemStack.class);
            var material = mock(Material.class);
            when(material.getEquipmentSlot()).thenReturn(EquipmentSlot.HEAD);
            when(helmet.getType()).thenReturn(material);
            when(duplicate.getType()).thenReturn(material);
            when(helmet.clone()).thenReturn(duplicate);
            when(click.getCurrentItem()).thenReturn(helmet);
            var nbt = mock(NBTItem.class);
            when(nbt.hasType()).thenReturn(true);
            tags.when(() -> NBTItem.get(duplicate)).thenReturn(nbt);
            clicks.click(click);
            assertSame(duplicate, target.build.gear.get(EquipmentSlot.HEAD));
            clicks.click(click);
            assertTrue(target.build.gear.isEmpty());
            clicks.click(click);
            assertNull(target.build.profession);
            clicks.click(click);
            assertSame(warrior, target.build.profession);
            clicks.click(click);
            verify(click, never()).setCurrentItem(any());
            verify(inventory, never()).setItem(anyInt(), same(duplicate));
            target.scores.put(id, new Training.Score());
            when(click.getRawSlot()).thenReturn(0, 54);
            clicks.click(click);
            assertTrue(target.scores.containsKey(id));
            when(material.getEquipmentSlot()).thenReturn(EquipmentSlot.BODY);
            clicks.click(click);
            assertTrue(target.build.gear.isEmpty());
            Window.closeAll(server);
            verify(player).closeInventory();
        } finally {
            MMOCore.plugin = old;
        }
    }

    @Test void menuUsesClassIconsGlintSummaryAndFeedback() throws Exception {
        config.set("classes", List.of("WARRIOR", "MAGE"));
        var multi = new Training(plugin, config);
        var multiTarget = multi.places.values().iterator().next();
        multiTarget.body = dummy;
        multi.active.put(dummy, multiTarget);

        var interact = mock(PlayerInteractEntityEvent.class);
        when(interact.getPlayer()).thenReturn(player);
        when(interact.getRightClicked()).thenReturn(dummy);
        when(interact.getHand()).thenReturn(EquipmentSlot.HAND);
        var inventory = mock(Inventory.class);
        var playerInventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(playerInventory);
        when(player.getAttribute(any())).thenReturn(mock(AttributeInstance.class));
        when(dummy.isValid()).thenReturn(true);
        when(dummy.getWorld()).thenReturn(world);
        when(player.getWorld()).thenReturn(world);
        when(dummy.getLocation()).thenReturn(new Location(world, 1, 2, 3));
        when(player.getLocation()).thenReturn(new Location(world, 2, 2, 3));
        when(inventory.getSize()).thenReturn(54);
        Map<Integer, ItemStack> slots = new HashMap<>();
        doAnswer(call -> {
            slots.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(inventory).setItem(anyInt(), any());
        when(server.createInventory(any(), eq(54), any(net.kyori.adventure.text.Component.class))).thenAnswer(call -> {
            InventoryHolder holder = call.getArgument(0);
            when(inventory.getHolder()).thenReturn(holder);
            return inventory;
        });

        var old = MMOCore.plugin;
        try (var items = mockStatic(ItemStack.class); var users = mockStatic(PlayerData.class)) {
            Map<ItemStack, ItemMeta> metas = new IdentityHashMap<>();
            items.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call -> {
                ItemStack stack = mock(ItemStack.class);
                Material mat = call.getArgument(0);
                when(stack.getType()).thenReturn(mat);
                ItemMeta meta = mock(ItemMeta.class);
                metas.put(stack, meta);
                when(stack.editMeta(any())).thenAnswer(mc -> {
                    mc.<Consumer<ItemMeta>>getArgument(0).accept(meta);
                    return true;
                });
                return stack;
            });

            var rawIcon = mock(ItemStack.class);
            var clonedIcon = mock(ItemStack.class);
            var iconMeta = mock(ItemMeta.class);
            when(rawIcon.getType()).thenReturn(Material.IRON_SWORD);
            when(rawIcon.clone()).thenReturn(clonedIcon);
            when(clonedIcon.getType()).thenReturn(Material.IRON_SWORD);
            metas.put(clonedIcon, iconMeta);
            when(clonedIcon.editMeta(any())).thenAnswer(mc -> {
                mc.<Consumer<ItemMeta>>getArgument(0).accept(iconMeta);
                return true;
            });

            var data = mock(PlayerData.class, RETURNS_DEEP_STUBS);
            users.when(() -> PlayerData.get(player)).thenReturn(data);
            MMOCore.plugin = mock(MMOCore.class);
            var classes = mock(ClassManager.class);
            var field = MMOCore.class.getField("classManager");
            field.setAccessible(true);
            field.set(MMOCore.plugin, classes);
            var warrior = mock(PlayerClass.class);
            when(warrior.getName()).thenReturn("Warrior");
            when(warrior.getIcon()).thenReturn(rawIcon);
            var mage = mock(PlayerClass.class);
            when(mage.getName()).thenReturn("Mage");
            when(mage.getIcon()).thenReturn(null);
            when(classes.get("WARRIOR")).thenReturn(warrior);
            when(classes.get("MAGE")).thenReturn(mage);

            multi.menu(interact);
            var view = mock(InventoryView.class);
            when(view.getTopInventory()).thenReturn(inventory);
            when(player.getOpenInventory()).thenReturn(view);
            doReturn(List.of(player)).when(server).getOnlinePlayers();

            // Warrior uses cloned IRON_SWORD icon; Mage falls back to BOOK; neither selected yet
            assertSame(clonedIcon, slots.get(18));
            assertEquals(Material.BOOK, slots.get(19).getType());
            verify(iconMeta).addItemFlags(ItemFlag.values());
            verify(iconMeta).setEnchantmentGlintOverride(Boolean.FALSE);
            verify(iconMeta).lore(null);

            // Click Warrior -> glint + Selected lore + sound + feedback + summary updated
            var click = mock(InventoryClickEvent.class);
            when(click.getInventory()).thenReturn(inventory);
            when(click.getWhoClicked()).thenReturn(player);
            when(click.isLeftClick()).thenReturn(true);
            when(click.getRawSlot()).thenReturn(18);
            clicks.click(click);

            verify(iconMeta).setEnchantmentGlintOverride(Boolean.TRUE);
            verify(iconMeta).lore(argThat(list -> list != null && list.size() == 1));
            verify(player).playSound(any(Location.class), eq(Sound.UI_BUTTON_CLICK), eq(1f), eq(1f));
            assertEquals(Material.ARMOR_STAND, slots.get(4).getType());
            verify(metas.get(slots.get(4))).displayName(net.kyori.adventure.text.Component.text("Warrior"));

            // Equip a custom-named helmet and a plain iron chestplate to cover gearName branches & summary
            var helmMat = mock(Material.class);
            when(helmMat.getEquipmentSlot()).thenReturn(EquipmentSlot.HEAD);
            when(helmMat.name()).thenReturn("IRON_HELMET");
            var helm = mock(ItemStack.class);
            var helmCopy = mock(ItemStack.class);
            var helmMeta = mock(ItemMeta.class);
            when(helm.getType()).thenReturn(helmMat);
            when(helm.clone()).thenReturn(helmCopy);
            when(helmCopy.getType()).thenReturn(helmMat);
            when(helmCopy.hasItemMeta()).thenReturn(true);
            when(helmCopy.getItemMeta()).thenReturn(helmMeta);
            when(helmMeta.hasDisplayName()).thenReturn(true);
            when(helmMeta.displayName()).thenReturn(net.kyori.adventure.text.Component.text("Crown"));

            var chestMat = mock(Material.class);
            when(chestMat.getEquipmentSlot()).thenReturn(EquipmentSlot.CHEST);
            when(chestMat.name()).thenReturn("IRON_CHESTPLATE");
            var chest = mock(ItemStack.class);
            var chestCopy = mock(ItemStack.class);
            when(chest.getType()).thenReturn(chestMat);
            when(chest.clone()).thenReturn(chestCopy);
            when(chestCopy.getType()).thenReturn(chestMat);

            try (var tags = mockStatic(NBTItem.class)) {
                var nbt = mock(NBTItem.class);
                when(nbt.hasType()).thenReturn(true);
                tags.when(() -> NBTItem.get(any(ItemStack.class))).thenReturn(nbt);
                when(click.getRawSlot()).thenReturn(54);
                when(click.getCurrentItem()).thenReturn(helm);
                clicks.click(click);
                when(click.getCurrentItem()).thenReturn(chest);
                clicks.click(click);
            }
            verify(metas.get(slots.get(4))).lore(argThat(list -> list != null && list.size() == 3));
        } finally {
            MMOCore.plugin = old;
        }
    }
}
