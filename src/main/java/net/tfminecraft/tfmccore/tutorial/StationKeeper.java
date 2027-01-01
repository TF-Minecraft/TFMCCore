package net.tfminecraft.tfmccore.tutorial;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import net.tfminecraft.tfmccore.Texts;

/**
 * Knows who is in which station, and puts a station back once it has been empty for a while. Runs on the server thread;
 * only {@link StationRepair} and {@link Culprits} work elsewhere.
 */
final class StationKeeper {
    /** A builder this close to a station may be working on it. */
    private static final int REACH = 8;
    private static final Pattern FEATURE = Pattern.compile("\\d+\\.\\d+");

    private record PutBack(int count, int left, Set<String> names, LocalTime at, boolean stopped) {}

    private final Plugin plugin;
    private final List<Station> stations;
    private final StationRepair repair;
    private final Leftovers leftovers;
    private final Culprits culprits;
    private final Executor worker;
    private final Executor main;
    private final Clock clock;
    private final BooleanSupplier savePlanned;
    /** Who is in edit mode now. */
    private final Set<UUID> builders;
    private final Instant started;
    /** How long a station must be empty before it repairs itself. */
    private final Duration empty;
    /** When somebody was last seen in a station that was not checked since. */
    private final Map<Station, Instant> visited = new LinkedHashMap<>();
    /** Stations somebody is in, or left just now. */
    private final Set<Station> used = new HashSet<>();
    /** Stations that builders in edit mode came near. */
    private final Map<Station, Set<UUID>> edited = new LinkedHashMap<>();
    /** All stations builders in edit mode came near since the start. */
    private final Set<Station> built = new HashSet<>();
    private final Map<Station, PutBack> putBack = new LinkedHashMap<>();
    private final Set<Station> busy = new HashSet<>();

    StationKeeper(Plugin plugin, List<Station> stations, StationRepair repair, Leftovers leftovers, Culprits culprits, Executor worker,
            Executor main, Clock clock, BooleanSupplier savePlanned, Set<UUID> builders, Duration empty) {
        this.plugin = plugin;
        this.stations = stations;
        this.repair = repair;
        this.leftovers = leftovers;
        this.culprits = culprits;
        this.worker = worker;
        this.main = main;
        this.clock = clock;
        this.savePlanned = savePlanned;
        this.builders = builders;
        this.empty = empty;
        this.started = clock.instant();
    }

    List<Station> all() {
        return stations;
    }

    /** Where borders overlap, the station that comes first in the file counts. */
    Station at(Location place) {
        if (!place.getWorld().getName().equals(MapData.WORLD)) return null;
        return stations.stream().filter(station -> station.contains(place.getX(), place.getY(), place.getZ()))
                .findFirst().orElse(null);
    }

    /** Call this every few seconds. */
    void look() {
        Instant now = clock.instant();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Location at = player.getLocation();
            if (!at.getWorld().getName().equals(MapData.WORLD)) continue;
            for (Station station : stations) {
                if (station.contains(at.getX(), at.getY(), at.getZ())) visited.put(station, now);
                if (buildsAt(player, station)) {
                    edited.computeIfAbsent(station, near -> new HashSet<>()).add(player.getUniqueId());
                    built.add(station);
                }
            }
        }
        for (Map.Entry<Station, Instant> visit : List.copyOf(visited.entrySet())) {
            Station station = visit.getKey();
            if (visit.getValue().plus(empty).isAfter(now) || busy.contains(station) || !mayRepair(station, true)) continue;
            putBack(station, true).exceptionally(failed -> {
                visited.remove(station); // not again every few seconds: the next visitor starts it again
                return null;
            });
        }
    }

    /** Call this a few times per second: the next visitor may come right after the last one left. */
    void tidy() {
        Set<Station> now = new HashSet<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Location at = player.getLocation();
            if (!at.getWorld().getName().equals(MapData.WORLD)) continue;
            for (Station station : stations) if (station.contains(at.getX(), at.getY(), at.getZ())) now.add(station);
        }
        for (Station station : List.copyOf(used)) {
            if (now.contains(station) || !mayRepair(station, true)) continue;
            used.remove(station);
            leftovers.clear(station, () -> mayRepair(station, true)).thenAccept(asked -> {
                if (!asked) used.add(station); // somebody came near meanwhile: again when they are gone
            });
        }
        used.addAll(now);
    }

    /** Leaving edit mode: the stations around this builder are looked after again. */
    void editDone(UUID builder) {
        edited.values().forEach(builders -> builders.remove(builder));
        edited.values().removeIf(Set::isEmpty);
    }

    private boolean buildsAt(Player player, Station station) {
        Location at = player.getLocation();
        return builders.contains(player.getUniqueId()) && at.getWorld().getName().equals(MapData.WORLD)
                && station.borders().grown(REACH).contains(at.getX(), at.getY(), at.getZ());
    }

    private boolean nobodyIn(Station station, CommandSender except) {
        return plugin.getServer().getOnlinePlayers().stream().filter(player -> player != except).map(Player::getLocation).noneMatch(at ->
                at.getWorld().getName().equals(MapData.WORLD) && station.contains(at.getX(), at.getY(), at.getZ()));
    }

    /** What a builder made must not be taken away while they are there, or before the planned save took it. */
    private boolean mayRepair(Station station, boolean alone) {
        if (edited.containsKey(station)
                || plugin.getServer().getOnlinePlayers().stream().anyMatch(player -> buildsAt(player, station))) return false;
        return savePlanned.getAsBoolean() ? !alone && !built.contains(station) : !alone || nobodyIn(station, null);
    }

    /** Puts a station back and remembers who had changed it. On its own it stops when somebody comes in. */
    private CompletableFuture<PutBack> putBack(Station station, boolean alone) {
        Instant seen = visited.get(station);
        busy.add(station);
        World world = plugin.getServer().getWorld(MapData.WORLD);
        return repair.repair(station, () -> mayRepair(station, alone))
                .thenApplyAsync(damage -> new PutBack(damage.changed().size(), damage.left(), who(world, station, damage),
                        LocalTime.now(clock), damage.stopped()), worker)
                .whenCompleteAsync((done, failed) -> {
                    busy.remove(station);
                    if (failed != null) {
                        plugin.getLogger().log(Level.WARNING, "Station " + station.id() + " could not be put back", failed);
                        return;
                    }
                    if (seen != null && !done.stopped()) visited.remove(station, seen); // unless somebody came in meanwhile
                    if (done.count() == 0) return;
                    putBack.merge(station, done, (before, now) -> {
                        Set<String> names = new TreeSet<>(before.names());
                        names.addAll(now.names());
                        return new PutBack(before.count() + now.count(), now.left(), names, now.at(), now.stopped());
                    });
                    plugin.getLogger().info("Station " + station.id() + " put back: " + done.count() + " places, " + done.left()
                            + " left for the restart, changed by " + names(done.names()));
                }, main);
    }

    private Set<String> who(World world, Station station, StationRepair.Damage damage) {
        if (damage.changed().isEmpty()) return Set.of();
        try {
            return culprits.of(world, station.borders(), damage.changed(), (int) Duration.between(started, clock.instant()).toSeconds() + 1);
        } catch (RuntimeException | LinkageError failed) {
            plugin.getLogger().log(Level.WARNING, "CoreProtect could not be asked", failed);
            return Set.of();
        }
    }

    // ---- the commands ----

    /**
     * A helper asked, so it doesn't matter who stands there; but what other visitors are working on stays.
     * Only a station that is being built on, or whose new parts wait for the save at the restart, is left alone.
     */
    void fix(CommandSender sender, List<Station> wanted) {
        CompletableFuture<?> all = CompletableFuture.completedFuture(null);
        for (Station station : wanted) {
            if (!mayRepair(station, false)) {
                Texts.send(sender, "tutorial.fix-edited", "station", station.name());
                continue;
            }
            // One after the other: what a visitor put in the place of a missing piece must be gone before the repair looks
            all = all.thenCompose(next -> leftovers.clear(station, () -> mayRepair(station, false) && nobodyIn(station, sender)))
                    .thenComposeAsync(cleared -> putBack(station, false), main).handleAsync((done, failed) -> {
                if (failed != null) Texts.send(sender, "tutorial.failed", "reason", station.name() + ", see the log");
                else if (done.count() + done.left() > 0) Texts.send(sender, "tutorial.fix-station", "station", station.name(),
                        "count", done.count(), "left", done.left());
                return null;
            }, main);
        }
        all.thenRun(() -> Texts.send(sender, "tutorial.fix-done"));
    }

    void save(CommandSender sender, Station station, String at, long spare) {
        repair.save(station, sender.getName(), at, spare).whenCompleteAsync((saved, failed) -> {
            if (failed != null) {
                plugin.getLogger().log(Level.WARNING, "Station " + station.id() + " could not be saved", failed);
                Texts.send(sender, "tutorial.failed", "reason", TutorialServer.reason(failed));
                return;
            }
            plugin.getLogger().info(sender.getName() + " saved station " + station.id() + ": " + saved.changed().size()
                    + " places, " + saved.left() + " not saved");
            Texts.send(sender, "tutorial.saved-station", "station", station.name(), "count", saved.changed().size());
            if (saved.left() > 0) Texts.send(sender, "tutorial.saved-left", "count", saved.left());
        }, main);
    }

    /** The station part of the status. Stations nobody was in since their last repair can't be damaged. */
    void status(CommandSender sender) {
        putBack.forEach((station, done) -> Texts.send(sender, "tutorial.status-put-back", "station", station.name(),
                "count", done.count(), "time", done.at().toString().substring(0, 5), "players", names(done.names())));
        if (!edited.isEmpty()) {
            Texts.send(sender, "tutorial.status-edited", "stations", String.join(", ", edited.keySet().stream().map(Station::name).toList()));
        }
        for (Station station : stations) {
            List<String> old = new ArrayList<>();
            station.checked().forEach((name, version) -> {
                Plugin installed = plugin.getServer().getPluginManager().getPlugin(name);
                String now = installed == null ? "" : installed.getPluginMeta().getVersion();
                if (!feature(now).equals(feature(version))) old.add(name + " " + version + " > " + (now.isEmpty() ? "-" : now));
            });
            if (!old.isEmpty()) Texts.send(sender, "tutorial.status-check", "station", station.name(), "plugins", String.join(", ", old));
        }
        World world = plugin.getServer().getWorld(MapData.WORLD);
        for (Station station : List.copyOf(visited.keySet())) {
            repair.look(station).thenApplyAsync(damage -> Map.entry(damage, who(world, station, damage)), worker).thenAcceptAsync(found -> {
                StationRepair.Damage damage = found.getKey();
                if (damage.changed().size() + damage.left() > 0) Texts.send(sender, "tutorial.status-damaged", "station", station.name(),
                        "count", damage.changed().size(), "left", damage.left(), "players", names(found.getValue()));
            }, main);
        }
    }

    private static String names(Set<String> names) {
        return names.isEmpty() ? "unknown" : String.join(", ", names);
    }

    /** 2.11 of 2.11.0: a new patch version teaches nothing new. */
    private static String feature(String version) {
        Matcher number = FEATURE.matcher(version);
        return number.find() ? number.group() : version;
    }
}
