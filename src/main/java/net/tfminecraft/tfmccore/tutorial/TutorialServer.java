package net.tfminecraft.tfmccore.tutorial;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntConsumer;
import java.util.logging.Level;

import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.tfminecraft.tfmccore.Texts;

/**
 * What TFMCCore does only on the Tutorial server: the daily reset, stations that repair themselves and
 * {@code /tutorial}. It is switched on by
 * {@code tutorial.yml}, which no other server has. Without that file nothing here runs and nothing is registered.
 */
public final class TutorialServer implements Listener {
    static final String CONFIG = "tutorial.yml";
    private static final long SPARE = 5L << 30;
    private static final long LOOK_TICKS = 100;
    private static final long KIT_TICKS = 10;
    /** So often it is worked out who looks at the lines at the end of a station. */
    private static final long AIM_TICKS = 2;
    /** After choosing a character, so the other lines of a join come first. */
    private static final long WELCOME_TICKS = 40;

    private final JavaPlugin plugin;
    private final CleanCopies copies;
    private final boolean resets;
    private final DailyReset.Report report;
    private final Clock clock;
    private final Map<UUID, String> builders = new LinkedHashMap<>();
    private final Set<UUID> visitors = new HashSet<>();
    /** Who joined and was not welcomed yet. */
    private final Set<UUID> arriving = new HashSet<>();
    private final YamlConfiguration config;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            work -> Thread.ofPlatform().daemon().name("TFMCCore tutorial").unstarted(work));
    private StationKeeper stations;
    private FullReset fullReset;
    private Leftovers leftovers;
    private Kits kits;
    private CityMenu menu;
    private Visits visits;
    private Signs signs;
    private Storage storage;
    private WallMap wall;
    private Training training;
    private boolean choosesCharacter;
    private boolean safe;
    private boolean savePlanned;

    TutorialServer(JavaPlugin plugin, CleanCopies copies, YamlConfiguration config, boolean resets,
            DailyReset.Report report, Clock clock) {
        this.plugin = plugin;
        this.copies = copies;
        this.config = config;
        this.resets = resets;
        this.report = report;
        this.clock = clock;
    }

    /** Call this from {@code onLoad}, before the worlds. Returns null when this isn't the Tutorial server. */
    public static TutorialServer load(JavaPlugin plugin) {
        return load(plugin, Path.of("/proc/self/fd"), DailyReset.utc(), SPARE, Runtime.getRuntime()::halt);
    }

    static TutorialServer load(JavaPlugin plugin, Path openFiles, Clock clock, long spare, IntConsumer halt) {
        File file = new File(plugin.getDataFolder(), CONFIG);
        if (Files.notExists(file.toPath())) return null; // not being able to tell counts as a config that can't be read
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(file);
        } catch (IOException | InvalidConfigurationException broken) {
            // It counts as switched off, but a reset that was cut off is still put right
            plugin.getLogger().log(Level.SEVERE, CONFIG + " could not be read: the map is not reset and /tutorial is off", broken);
        }
        try {
            boolean enabled = config.getBoolean("enabled");
            // The files have to go by the names the system knows them by, or an open one would not be recognised
            Path server = plugin.getServer().getWorldContainer().toPath().toRealPath();
            DailyReset reset = new DailyReset(server, openFiles, clock, spare);
            boolean resets = enabled && config.getBoolean("daily-reset");
            DailyReset.Report report = reset.run(resets, !plugin.getServer().getWorlds().isEmpty());
            if (report != null) log(plugin, report);
            return enabled ? new TutorialServer(plugin, reset.copies, config, resets, report, clock) : null;
        } catch (DailyReset.MixedFiles mixed) {
            plugin.getLogger().log(Level.SEVERE, "The server stops now, so nobody plays on a broken map. Free the disk or fix"
                    + " the cause, then start again: the start puts the old files back first.", mixed);
            LockSupport.parkNanos(1_000_000_000L); // the log is written by another thread
            halt.accept(1);
        } catch (IOException | RuntimeException failed) {
            plugin.getLogger().log(Level.SEVERE, "The daily reset could not run: the map is not reset and /tutorial is off", failed);
        }
        return null;
    }

    private static void log(JavaPlugin plugin, DailyReset.Report report) {
        if (report.repaired()) plugin.getLogger().warning("The last map reset was cut off. The old files are back.");
        if (report.version() > 0) {
            plugin.getLogger().info(String.format(java.util.Locale.ROOT,
                    "Map reset to clean copy %d: %d files put back, %d removed, %.1f MB written, %.1f s (%.1f s to compare)",
                    report.version(), report.replaced(), report.removed(), report.bytes() / 1048576.0,
                    report.millis() / 1000.0, report.checkMillis() / 1000.0));
        }
        if (report.problem() != null) {
            plugin.getLogger().severe((report.version() > 0 ? "Map reset: " : "THE MAP WAS NOT RESET: ") + report.problem());
        }
    }

    /** Call this from {@code onEnable}. */
    public void enable() {
        startStations();
        TutorialCommand command = new TutorialCommand(this);
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(command.build(), TutorialCommand.DESCRIPTION));
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getPluginManager().registerEvents(kits, plugin);
        if (plugin.getServer().getPluginManager().getPlugin("ItemsAdder") != null) {
            plugin.getServer().getPluginManager().registerEvents(leftovers, plugin);
        }
        plugin.getServer().getPluginManager().registerEvents(signs, plugin);
        plugin.getServer().getPluginManager().registerEvents(storage, plugin);
        plugin.getServer().getPluginManager().registerEvents(new Warps(menu), plugin);
        plugin.getServer().getPluginManager().registerEvents(new Window.Clicks(), plugin);
        // Installed, not enabled: the server enables RPCharacters after this plugin
        choosesCharacter = plugin.getServer().getPluginManager().getPlugin("RPCharacters") != null;
        if (choosesCharacter) plugin.getServer().getPluginManager().registerEvents(new Arrivals(this::arrived), plugin);
        if (wall != null) plugin.getServer().getPluginManager().registerEvents(wall, plugin);
        if (config.isConfigurationSection("training")) {
            training = new Training(plugin, config.getConfigurationSection("training"));
            plugin.getServer().getPluginManager().registerEvents(training, plugin);
        }
    }

    public void close() {
        Window.closeAll(plugin.getServer());
        if (storage != null) {
            if (resets && savePlanned) storage.removeTemporaryChests();
            storage.close();
        }
        if (signs != null) signs.close();
        if (training != null) training.close();
    }

    void startStations() {
        Executor main = work -> plugin.getServer().getScheduler().runTask(plugin, work);
        readPlan();
        // Where a lock of the reset does not hold, this may not be Tutorial's map or its clean copy
        safe = report != null && report.version() > 0;
        List<Station> all = Station.all(config, plugin.getLogger());
        visits = new Visits(all);
        kits = new Kits(plugin, all, visits);
        Lobby lobby = new Lobby(plugin, config.getString("lobby", "lobby"));
        storage = new Storage(plugin);
        menu = new CityMenu(plugin, new Course(config.getConfigurationSection("topics"), all, plugin.getLogger()),
                Shortcut.all(config.getConfigurationSection("try")), icons(config.getConfigurationSection("buttons")), kits, visits, storage, lobby);
        signs = new Signs(plugin, menu);
        if (config.isConfigurationSection("wall-map")) wall = new WallMap(config.getConfigurationSection("wall-map"), all, menu::go);
        leftovers = new Leftovers(plugin, copies, safe ? all : List.of(), worker, main, builders.keySet());
        stations = new StationKeeper(plugin, safe ? all : List.of(),
                new StationRepair(plugin, copies, worker, main), leftovers, new Culprits(plugin.getServer()), worker, main, clock,
                () -> savePlanned, builders.keySet(), Duration.ofMinutes(config.getInt("repair-after-minutes", 10)));
        fullReset = new FullReset(plugin, lobby);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            stations.look();
            visits.look(plugin.getServer().getOnlinePlayers());
            signs.look(plugin.getServer().getWorld(MapData.WORLD));
            if (training != null) training.look(plugin.getServer().getWorld(config.getString("training.world", MapData.WORLD)));
            if (wall != null) wall.look(plugin.getServer().getWorld(MapData.WORLD));
        }, LOOK_TICKS, LOOK_TICKS);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            kits.look();
            stations.tidy();
        }, KIT_TICKS, KIT_TICKS);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> signs.follow(plugin.getServer().getOnlinePlayers()), AIM_TICKS, AIM_TICKS);
    }

    /** What the buttons that are always there look like; may be null. */
    private static Map<String, Icon> icons(ConfigurationSection buttons) {
        Map<String, Icon> icons = new HashMap<>();
        if (buttons != null) for (String name : buttons.getKeys(false)) {
            ConfigurationSection button = buttons.getConfigurationSection(name);
            if (button != null) icons.put(name, Icon.read(button, Material.STONE_BUTTON));
        }
        return icons;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        visitors.add(player.getUniqueId());
        if (builders.containsKey(player.getUniqueId())) remind(player);
        arriving.add(player.getUniqueId());
        if (!choosesCharacter) arrived(player);
    }

    /** Once per join, when the player stands in the city: changing the character later is no new visit. */
    void arrived(Player player) {
        if (!arriving.remove(player.getUniqueId())) return;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) menu.welcome(player);
        }, WELCOME_TICKS);
    }

    // ---- the commands ----

    /** Edit mode on or off. It reminds a builder that unsaved work is gone after the restart. */
    void edit(Player player) {
        if (builders.remove(player.getUniqueId()) == null) {
            builders.put(player.getUniqueId(), player.getName());
            stations.look();
            Texts.send(player, "tutorial.edit-on");
        } else {
            stations.editDone(player.getUniqueId());
            Texts.send(player, "tutorial.edit-off");
            remind(player);
        }
    }

    private void remind(Player player) {
        if (!savePlanned) Texts.send(player, "tutorial.unsaved");
    }

    private void readPlan() {
        try {
            CleanCopies.Request planned = copies.request();
            savePlanned = planned != null && planned.action().equals(CleanCopies.Request.SAVE);
        } catch (IOException | RuntimeException unreadable) {
            plugin.getLogger().log(Level.WARNING, "What is planned for the restart could not be read", unreadable);
            savePlanned = true;
        }
    }

    /** Repairs, saves of a station and the full reset need a reset that worked. Says so when there was none. */
    boolean ready(CommandSender sender) {
        if (!safe) Texts.send(sender, "tutorial.not-reset");
        return safe;
    }

    StationKeeper stations() {
        return stations;
    }

    CityMenu menu() {
        return menu;
    }

    void fixHere(Player player) {
        Station here = stations.at(player.getLocation());
        if (here == null) Texts.send(player, "tutorial.no-station");
        else stations.fix(player, List.of(here));
    }

    void saveStation(CommandSender sender, Station station) {
        stations.save(sender, station, now(), SPARE);
    }

    void reset(CommandSender sender) {
        fullReset.start(sender);
    }

    void cancelReset(CommandSender sender) {
        fullReset.cancel(sender);
    }

    void save(CommandSender sender, boolean confirmed) {
        if (!confirmed) {
            Texts.send(sender, "tutorial.save-warning", "count", visitors.size());
            return;
        }
        attempt(sender, () -> {
            plan(sender, CleanCopies.Request.SAVE);
            Texts.send(sender, "tutorial.save-planned");
        });
    }

    /** Forgets what is planned for the next restart, or plans to go back to the clean copy before this one. */
    void undo(CommandSender sender) {
        attempt(sender, () -> {
            if (copies.request() != null) {
                try {
                    copies.request(null);
                } finally {
                    readPlan(); // it may be gone even if this failed
                }
                plugin.getLogger().info(sender.getName() + " cancelled the planned save or undo");
                Texts.send(sender, "tutorial.plan-cancelled");
                return;
            }
            int current = copies.current();
            int before = current == 0 ? 0 : copies.version(current).parent();
            if (before == 0) {
                Texts.send(sender, "tutorial.undo-nothing");
                return;
            }
            plan(sender, CleanCopies.Request.UNDO);
            Texts.send(sender, "tutorial.undo-planned", "version", before);
        });
    }

    private void plan(CommandSender sender, String action) throws IOException {
        if (!resets) throw new Refused("the daily reset is switched off, and only it saves or goes back");
        try {
            copies.plan(action, sender.getName(), now());
        } finally {
            readPlan(); // it may be planned even if this failed
        }
        plugin.getLogger().info(sender.getName() + " planned for the next restart: " + action);
    }

    void status(CommandSender sender) {
        attempt(sender, () -> {
            Texts.send(sender, "tutorial.status-header");
            if (report == null) {
                Texts.send(sender, "tutorial.status-off");
            } else if (report.version() == 0) {
                Texts.send(sender, "tutorial.status-failed", "time", time(report.at()), "reason", report.problem());
            } else {
                Texts.send(sender, "tutorial.status-reset", "time", time(report.at()), "version", report.version(),
                        "files", report.replaced() + report.removed());
            }
            int current = copies.current();
            if (current > 0) {
                CleanCopies.Version copy = copies.version(current);
                Texts.send(sender, "tutorial.status-copy", "version", current, "time", time(copy.created()), "player", copy.by());
            }
            CleanCopies.Request planned = copies.request();
            if (planned != null) {
                Texts.send(sender, planned.action().equals(CleanCopies.Request.SAVE) ? "tutorial.status-save" : "tutorial.status-undo",
                        "player", planned.by());
            }
            Texts.send(sender, "tutorial.status-visitors", "count", visitors.size());
            if (!builders.isEmpty()) {
                Texts.send(sender, "tutorial.status-builders", "players", String.join(", ", builders.values()));
            }
            stations.status(sender);
        });
    }

    private interface Step {
        void run() throws IOException;
    }

    private void attempt(CommandSender sender, Step step) {
        try {
            step.run();
        } catch (IOException | RuntimeException failed) {
            plugin.getLogger().log(Level.WARNING, "/tutorial failed", failed);
            Texts.send(sender, "tutorial.failed", "reason", failed.getMessage());
        }
    }

    /** What went wrong at the bottom of it, for the one who asked. */
    static String reason(Throwable failed) {
        Throwable cause = failed;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    private String now() {
        return LocalDateTime.now(clock).withNano(0).toString();
    }

    /** 2026-12-27T08:00:12 as 2026-12-27 08:00. */
    private static String time(String at) {
        return at.substring(0, 16).replace('T', ' ');
    }
}
