package net.tfminecraft.tfmccore;

import java.io.File;
import java.time.Clock;
import java.util.Set;
import java.util.Random;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

import net.tfminecraft.tlibs.database.SqliteProvider;
import net.tfminecraft.tfmccore.books.BookCopyUnblocker;
import net.tfminecraft.tfmccore.books.BookGlintHider;
import net.tfminecraft.tfmccore.books.BookGlintStamper;
import net.tfminecraft.tfmccore.commands.CoreCommands;
import net.tfminecraft.tfmccore.commands.CoreTabCompletion;
import net.tfminecraft.tfmccore.commands.SilentPermissionCommand;
import net.tfminecraft.tfmccore.golem.GolemListener;
import net.tfminecraft.tfmccore.guide.GuideChatListener;
import net.tfminecraft.tfmccore.guide.GuideCommand;
import net.tfminecraft.tfmccore.guide.GuideConfig;
import net.tfminecraft.tfmccore.guide.GuideHelpopListener;
import net.tfminecraft.tfmccore.guide.GuideSearch;
import net.tfminecraft.tfmccore.guide.GuideSearchConfig;
import net.tfminecraft.tfmccore.health.MaxHealthRounder;
import net.tfminecraft.tfmccore.health.WoundedHealing;
import net.tfminecraft.tfmccore.indicators.RealDamageIndicators;
import net.tfminecraft.tfmccore.movement.SoulSandStride;
import net.tfminecraft.tfmccore.loader.ConfigLoader;
import net.tfminecraft.tfmccore.loader.DropLoader;
import net.tfminecraft.tfmccore.loader.StationLoader;
import net.tfminecraft.tfmccore.manager.CoreManager;
import net.tfminecraft.tfmccore.manager.DropManager;
import net.tfminecraft.tfmccore.manager.PlacedLogTracker;
import net.tfminecraft.tfmccore.manager.StationManager;
import net.tfminecraft.tfmccore.stats.StatCategoryRegistry;
import net.tfminecraft.tfmccore.stats.StatManager;
import net.tfminecraft.tfmccore.stats.StatsConfig;
import net.tfminecraft.tfmccore.stats.categories.advancedcrafting.AdvancedCraftingStatCategory;
import net.tfminecraft.tfmccore.stats.categories.advancedcrafting.AdvancedCraftingStatConfig;
import net.tfminecraft.tfmccore.stats.categories.rpcharacters.RpCharactersStatCategory;
import net.tfminecraft.tfmccore.stats.categories.rpcharacters.RpCharactersStatConfig;
import net.tfminecraft.tfmccore.stats.categories.factions.FactionsStatCategory;
import net.tfminecraft.tfmccore.stats.categories.factions.FactionsStatConfig;
import net.tfminecraft.tfmccore.stats.categories.skills.SkillsStatCategory;
import net.tfminecraft.tfmccore.stats.categories.skills.SkillsStatConfig;
import net.tfminecraft.tfmccore.stats.categories.vehicles.VehiclesStatCategory;
import net.tfminecraft.tfmccore.stats.categories.vehicles.VehiclesStatConfig;
import net.tfminecraft.tfmccore.stones.LorestoneConfigLoader;
import net.tfminecraft.tfmccore.stones.StoneItems;
import net.tfminecraft.tfmccore.stones.ItemUpdateListener;
import net.tfminecraft.tfmccore.stones.StoneListener;
import net.tfminecraft.tfmccore.tfmc.BukkitTfmcActions;
import net.tfminecraft.tfmccore.tfmc.TfmcCommand;
import net.tfminecraft.tfmccore.tfmc.TfmcCreditsRoster;
import net.tfminecraft.tfmccore.tfmc.TfmcConfig;
import net.tfminecraft.tfmccore.tfmc.TfmcCooldowns;
import net.tfminecraft.tfmccore.tutorial.TutorialServer;
import net.tfminecraft.tfmccore.whistle.WhistleConfigLoader;
import net.tfminecraft.tfmccore.whistle.WhistleListener;
import net.tfminecraft.tfmccore.xaero.XaeroFairPlayListener;

public class TFMCCore extends JavaPlugin{
    private static TFMCCore plugin;

    private final ConfigLoader configLoader = new ConfigLoader();
    private final DropLoader dropLoader = new DropLoader();
    private final StationLoader stationLoader = new StationLoader();
    private final StatsConfig statsConfig = new StatsConfig();
    private final VehiclesStatConfig vehiclesStatConfig = new VehiclesStatConfig();
    private final RpCharactersStatConfig rpCharactersStatConfig = new RpCharactersStatConfig();
    private final AdvancedCraftingStatConfig advancedCraftingStatConfig = new AdvancedCraftingStatConfig();
    private final SkillsStatConfig skillsStatConfig = new SkillsStatConfig();
    private final FactionsStatConfig factionsStatConfig = new FactionsStatConfig();
    private final TfmcConfig tfmcConfig = new TfmcConfig();
    private final GuideConfig guideConfig = new GuideConfig();
    private final GuideSearchConfig guideSearchConfig = new GuideSearchConfig();
    private GuideSearch guideSearch;
    private TfmcCommand tfmcCommand;

    private final CoreManager coreManager = new CoreManager();
    private final StationManager stationManager = new StationManager();
    private final DropManager dropManager = new DropManager();

    private final CoreCommands commands = new CoreCommands();
    private final CoreTabCompletion tabCompletion = new CoreTabCompletion();
    private WhistleListener whistleListener;
    private StoneListener stoneListener;
    private StoneItems stoneItems;
    private net.tfminecraft.tfmccore.resourcepack.MultipartPackService multipartPacks;
    private net.tfminecraft.tfmccore.resourcepack.PackTextureGuard textureGuard;
    private net.tfminecraft.tfmccore.resourcepack.RequiredPackGate requiredPacks;
    private BookCopyUnblocker bookCopies;
    private MaxHealthRounder maxHealth;
    private SoulSandStride soulSand;
    private WoundedHealing wounded;
    private TutorialServer tutorial;

    /** Before the worlds and the other plugins open their files. Does nothing on a server without tutorial.yml. */
    @Override
    public void onLoad() {
        tutorial = TutorialServer.load(this);
    }

    @Override
    public void onEnable() {
        plugin = this;
        createConfigs();
        Texts.load(this);
        loadConfigs();
        initWhistle();
        initStones();
        initStats();
        registerListeners();
        getServer().getPluginManager().registerEvents(configLoader.weather(), this);
        if (getServer().getPluginManager().isPluginEnabled("ItemsAdder")) {
            int maxTextureSize = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                    new File(getDataFolder(), "config.yml")).getInt("resource-pack.max-texture-size", 16384);
            if (maxTextureSize > 0) {
                textureGuard = new net.tfminecraft.tfmccore.resourcepack.PackTextureGuard(this, new File(
                        getServer().getPluginManager().getPlugin("ItemsAdder").getDataFolder(), "output/generated.zip").toPath(),
                        maxTextureSize);
            }
            try {
                // The event precedes ItemsAdder's modern-atlas finalizer. Revalidate
                // its ordering before enabling this transformation on a new version.
                if (!getServer().getPluginManager().getPlugin("ItemsAdder").getDescription().getVersion().equals("4.0.18")) {
                    throw new IllegalStateException("Overlay compaction requires verified ItemsAdder 4.0.18");
                }
                Class.forName("dev.lone.itemsadder.api.Events.ItemsAdderPackCompressedEvent")
                        .getMethod("getEntries");
                getServer().getPluginManager().registerEvents(
                        new net.tfminecraft.tfmccore.resourcepack.ResourcePackListener(getLogger()), this);
                var multipart = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(getDataFolder(), "config.yml"));
                if (multipart.getBoolean("resource-pack.multipart.enabled", false)) {
                    var itemsAdder = getServer().getPluginManager().getPlugin("ItemsAdder");
                    var iaConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                            new File(itemsAdder.getDataFolder(), "config.yml"));
                    if (!iaConfig.getBoolean("resource-pack.allow_other_plugins_resourcepacks", false)) {
                        throw new IllegalStateException("Multipart delivery requires ItemsAdder allow_other_plugins_resourcepacks: true");
                    }
                    // IA 4.0.18 locks once per ACCEPTED callback but unlocks only
                    // once per player. Multiple packs leave equipment hidden even
                    // after success (and duplicate entries can survive reconnects).
                    if (iaConfig.getBoolean("resource-pack.protect-player.lock-player", true)) {
                        throw new IllegalStateException("Multipart delivery requires ItemsAdder resource-pack.protect-player.lock-player: false; restart to clear existing equipment locks");
                    }
                    try {
                        multipartPacks = new net.tfminecraft.tfmccore.resourcepack.MultipartPackService(this,
                                itemsAdder.getDataFolder().toPath(), new java.net.InetSocketAddress(multipart.getInt("resource-pack.multipart.port", 9981)),
                                multipart.getString("resource-pack.multipart.public-url", ""));
                        getServer().getPluginManager().registerEvents(multipartPacks, this);
                    } catch (java.io.IOException | IllegalArgumentException error) {
                        getLogger().warning("Multipart delivery disabled; using ItemsAdder: " + error.getMessage());
                    }
                }
            } catch (ReflectiveOperationException | LinkageError | IllegalStateException unavailable) {
                getLogger().warning("ItemsAdder integration unavailable: " + unavailable.getMessage());
            }
        }
        if (org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(), "config.yml"))
                .getBoolean("resource-pack.require-on-join", false)) {
            var itemsAdder = getServer().getPluginManager().isPluginEnabled("ItemsAdder")
                    ? getServer().getPluginManager().getPlugin("ItemsAdder").getDataFolder().toPath() : null;
            requiredPacks = net.tfminecraft.tfmccore.resourcepack.RequiredPackGate.create(this, multipartPacks, itemsAdder);
            if (multipartPacks != null) multipartPacks.gate(requiredPacks::loading);
            getServer().getPluginManager().registerEvents(requiredPacks, this);
        }
        getCommand(commands.cmd1).setExecutor(commands);
        getCommand(commands.cmd1).setTabCompleter(tabCompletion);
        SilentPermissionCommand silentPermission = new SilentPermissionCommand();
        getCommand("silentpermission").setExecutor(silentPermission);
        getCommand("silentpermission").setTabCompleter(silentPermission);
        startGuideSearch();
        registerTfmcCommand();
        if (tutorial != null) tutorial.enable();
    }

    private void startGuideSearch() {
        guideSearch = new GuideSearch(this, guideConfig, guideSearchConfig);
        guideSearch.start();
        getServer().getPluginManager().registerEvents(new GuideHelpopListener(guideSearch), this);
        // Installed, not enabled: the server enables RPCharacters after this plugin
        if (getServer().getPluginManager().getPlugin("RPCharacters") != null) {
            getServer().getPluginManager().registerEvents(new GuideChatListener(guideSearch), this);
        }
    }

    private void registerTfmcCommand() {
        TfmcCooldowns cooldowns = new TfmcCooldowns(new File(getDataFolder(), "tfmc-cooldowns.yml"),
                Set.of(TfmcCommand.BOOSTER_COOLDOWN), System::currentTimeMillis);
        if (cooldowns.exists()) {
            cooldowns.load();
        } else {
            // First start after the move from ConditionalEvents: keep running booster cooldowns
            String event = tfmcConfig.string("booster.import-conditionalevents-event");
            File players = new File(getDataFolder().getParentFile(), "ConditionalEvents/players");
            if (!event.isEmpty() && players.isDirectory()) {
                int imported = cooldowns.importConditionalEvents(players, event, TfmcCommand.BOOSTER_COOLDOWN);
                getLogger().info("Imported " + imported + " booster cooldowns from ConditionalEvents");
            }
            cooldowns.save();
        }
        TfmcCommand tfmc = tfmcCommand = new TfmcCommand(tfmcConfig, cooldowns, new BukkitTfmcActions(this),
                Clock.systemDefaultZone(), new Random(), task -> getServer().getScheduler().runTask(this, task),
                new TfmcCreditsRoster(new File(getDataFolder(), "credits-roster.yml")));
        GuideCommand guide = new GuideCommand(guideConfig, guideSearch::search);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(tfmc.build(), "TFMC player commands");
            event.registrar().register(guide.build(), GuideCommand.DESCRIPTION);
        });
        getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onQuit(PlayerQuitEvent event) {
                tfmc.onQuit(event.getPlayer());
            }

            // /tfmc credits is kept out of the command tree so nobody is shown it; answer it here
            // HIGH so other plugins' command gates (login, jail and the like) refuse it first
            @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
            public void onCredits(PlayerCommandPreprocessEvent event) {
                if (TfmcCommand.isCredits(event.getMessage())) {
                    event.setCancelled(true);
                    tfmc.credits(event.getPlayer());
                }
            }
        }, this);
    }

    @Override
    public void onDisable() {
        if (tutorial != null) tutorial.close();
        if (guideSearch != null) guideSearch.close();
        if (tfmcCommand != null) tfmcCommand.shutdown();
        if (requiredPacks != null) requiredPacks.close();
        if (multipartPacks != null) multipartPacks.close();
        if (textureGuard != null) textureGuard.close();
        if (bookCopies != null) bookCopies.unwrap();
        if (maxHealth != null) maxHealth.close();
        if (soulSand != null) soulSand.close();
        if (wounded != null) wounded.close();
        if (stoneListener != null) {
            stoneListener.refundAll();
        }
        if (StatManager.isInitialized()) {
            StatManager.getInstance().shutdown();
        }
    }

    public void sendResourcePack(org.bukkit.entity.Player player) {
        // The join gate's required request, fallback included, must not be replaced.
        if (requiredPacks != null && requiredPacks.loading(player.getUniqueId()))
            Texts.send(player, "pack.already-loading");
        else if (multipartPacks != null) multipartPacks.send(player);
        else if (getServer().getPluginManager().isPluginEnabled("ItemsAdder"))
            dev.lone.itemsadder.api.ItemsAdder.applyResourcepack(player);
        else Texts.send(player, "pack.unavailable");
    }

    /** Retries the required pack only for an online player whose current attempt failed. */
    public boolean retryRequiredPack(org.bukkit.entity.Player player) {
        return requiredPacks != null && requiredPacks.retry(player);
    }

    public static TFMCCore getInstance() {
        return plugin;
    }

    public static StatManager getStatManager() {
        return StatManager.getInstance();
    }

    public boolean loadConfigs() {
        boolean ok = true;
        ok &= configLoader.loadConfig(new File(getDataFolder(), "config.yml"));
        ok &= dropLoader.load(new File(getDataFolder(), "drops.yml"));
        ok &= stationLoader.load(new File(getDataFolder(), "stations.yml"));
        ok &= reloadWhistleConfig();
        ok &= reloadStonesConfig();
        ok &= reloadStatsConfigs();
        ok &= reloadTfmcConfig();
        ok &= reloadGuideConfig();
        return ok;
    }

    public boolean reloadTfmcConfig() {
        boolean ok = tfmcConfig.load(new File(getDataFolder(), "tfmc.yml"));
        if (ok) {
            // Permissions are read live; resend the tree so clients see the change
            getServer().getOnlinePlayers().forEach(org.bukkit.entity.Player::updateCommands);
        }
        return ok;
    }

    /** Topics are read on every use, so a reload needs no command tree resend. */
    public boolean reloadGuideConfig() {
        boolean ok = guideConfig.load(new File(getDataFolder(), "guide.yml"));
        ok &= guideSearchConfig.load(new File(getDataFolder(), "guide-search.yml"));
        if (guideSearch != null) guideSearch.reload();
        return ok;
    }

    public boolean reloadAll() {
        return loadConfigs();
    }

    public boolean reloadConfigFile() {
        return configLoader.loadConfig(new File(getDataFolder(), "config.yml"));
    }

    public boolean reloadDrops() {
        return dropLoader.load(new File(getDataFolder(), "drops.yml"));
    }

    public boolean reloadStations() {
        return stationLoader.load(new File(getDataFolder(), "stations.yml"));
    }

    public boolean reloadWhistleConfig() {
        boolean ok = WhistleConfigLoader.load(new File(getDataFolder(), "animal-whistle-config.yml"));
        if (ok && whistleListener != null) {
            whistleListener.invalidateSound();
        }
        return ok;
    }

    private void initWhistle() {
        whistleListener = new WhistleListener();
        getServer().getPluginManager().registerEvents(whistleListener, this);
    }

    public boolean reloadStonesConfig() {
        return LorestoneConfigLoader.load(new File(getDataFolder(), "lorestones-config.yml"));
    }

    private void initStones() {
        stoneItems = new StoneItems();
        stoneListener = new StoneListener(stoneItems);
        getServer().getPluginManager().registerEvents(stoneListener, this);
        // Installed is enough: our servers enable MMOItems after TFMCCore, soft dependency or not.
        if (getServer().getPluginManager().getPlugin("MMOItems") != null) {
            getServer().getPluginManager().registerEvents(new ItemUpdateListener(), this);
        }
    }

    public static StoneItems getStoneItems() {
        return plugin == null ? null : plugin.stoneItems;
    }

    public static StoneListener getStoneListener() {
        return plugin == null ? null : plugin.stoneListener;
    }

    public boolean reloadStatsConfigs() {
        boolean ok = statsConfig.loadChecked(new File(getDataFolder(), "stats.yml"));
        ok &= vehiclesStatConfig.loadChecked(new File(getDataFolder(), "vehiclestats.yml"));
        ok &= rpCharactersStatConfig.loadChecked(new File(getDataFolder(), "rpcharactersstats.yml"));
        ok &= advancedCraftingStatConfig.loadChecked(new File(getDataFolder(), "advancedcraftingstats.yml"));
        ok &= skillsStatConfig.loadChecked(new File(getDataFolder(), "skillsstats.yml"));
        ok &= factionsStatConfig.loadChecked(new File(getDataFolder(), "factionsstats.yml"));
        return ok;
    }

    private void initStats() {
        if (!statsConfig.isEnabled()) {
            return;
        }
        if (!SqliteProvider.isAvailable()) {
            getLogger().warning("SQLite unavailable; stats disabled");
            return;
        }

        StatManager.init(this, statsConfig);
        if (getServer().getPluginManager().getPlugin("VehicleFramework") != null) {
            StatCategoryRegistry.register(new VehiclesStatCategory(vehiclesStatConfig));
        }
        if (getServer().getPluginManager().getPlugin("RPCharacters") != null) {
            StatCategoryRegistry.register(new RpCharactersStatCategory(rpCharactersStatConfig));
        }
        if (getServer().getPluginManager().getPlugin("AdvancedCrafting") != null) {
            StatCategoryRegistry.register(new AdvancedCraftingStatCategory(advancedCraftingStatConfig));
        }
        if (getServer().getPluginManager().getPlugin("MythicLib") != null) {
            StatCategoryRegistry.register(new SkillsStatCategory(skillsStatConfig));
        }
        if (getServer().getPluginManager().getPlugin("SimpleFactions") != null) {
            StatCategoryRegistry.register(new FactionsStatCategory(factionsStatConfig));
        }
        StatCategoryRegistry.registerAll(this);
        getLogger().info("stats enabled, db ready");
    }

    public void registerListeners() {
        getServer().getPluginManager().registerEvents(dropManager, this);
        getServer().getPluginManager().registerEvents(new PlacedLogTracker(), this);
        getServer().getPluginManager().registerEvents(stationManager, this);
        getServer().getPluginManager().registerEvents(coreManager, this);
        getServer().getPluginManager().registerEvents(new GolemListener(), this);
        getServer().getPluginManager().registerEvents(new XaeroFairPlayListener(this), this);
        // Covers a plugin reload; on a normal start nobody is online yet
        getServer().getOnlinePlayers().forEach(XaeroFairPlayListener::send);
        BookGlintStamper.register(this);
        BookGlintHider.register(this);
        bookCopies = BookCopyUnblocker.register(this);
        soulSand = SoulSandStride.register(this);
        // MythicLib is a soft dependency, and the rounder's class implements a MythicLib interface
        if (getServer().getPluginManager().isPluginEnabled("MythicLib")) {
            maxHealth = MaxHealthRounder.register(this);
            RealDamageIndicators.register(this, new File(
                    getServer().getPluginManager().getPlugin("MythicLib").getDataFolder(), "indicators.yml"));
        }
        // The Wounded status is a MythicMobs aura; the regeneration cut is a MythicLib stat modifier
        if (getServer().getPluginManager().isPluginEnabled("MythicMobs")
                && getServer().getPluginManager().isPluginEnabled("MythicLib")) {
            wounded = WoundedHealing.register(this);
        }
    }

    public void createConfigs() {
        String[] files = {
                "config.yml",
                "drops.yml",
                "stations.yml",
                "stats.yml",
                "vehiclestats.yml",
                "rpcharactersstats.yml",
                "advancedcraftingstats.yml",
                "skillsstats.yml",
                "factionsstats.yml",
                "animal-whistle-config.yml",
                "lorestones-config.yml",
                "tfmc.yml",
                "guide.yml",
                "guide-search.yml"
        };

        for (String s : files) {
            File newConfigFile = new File(getDataFolder(), s);
            if (!newConfigFile.exists()) {
                newConfigFile.getParentFile().mkdirs();
                saveResource(s, false);
            }
        }
    }
}
