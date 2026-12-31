package net.tfminecraft.tfmccore.tutorial;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collection;
import java.util.Set;
import java.util.SortedMap;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The only files the daily reset may touch: the Tutorial map and the plugin data tied to it. They go back together,
 * because the plugins compare them with each other. {@code tutorial-map-restore.py} on the host has the same lists:
 * change both together.
 */
final class MapData {
    static final String WORLD = "TFMC_S2";
    /** Tutorial's own world. Main, Dev and the Lobby have other IDs. */
    static final String WORLD_ID = "60223e1e-5c82-4a98-a184-91624bc75e47";
    static final String CITY = WORLD + "/region/r.0.0.mca";
    static final String REGIONS = WORLD + "/region/";
    static final String ENTITIES = WORLD + "/entities/";
    /** The distant view. It is never part of a clean copy: the server fills it again. */
    static final String DISTANT_VIEW = WORLD + "/vss-lod";

    /** The folders the first clean copies name. */
    private static final Set<String> FIRST_FOLDERS = union(
            in(WORLD, "region", "entities", "poi", "customcrops", "bookshelf", "itemsadder", "vss-lod"),
            in("plugins", "Archaeo/sites", "BarterShops/Data", "BarterShops/trades", "Dowsing/Nodes",
                    "Games/Data/tables", "Games/Data/wager-intents", "GemInfusion/data/goldsmith-stations",
                    "InteractibleFurniture/data/chunks", "MarketBlock/pending-sales", "Research/data/stations",
                    "Thievery/data", "Thievery/door-data", "Thievery/entities", "Thievery/pouch-payments",
                    "Woodworking/data/stations"),
            in("plugins/SimpleFactions", "BattleStats", "Battles", "Data", "Notices", "WarHistory", "Warbands", "Wars",
                    "day-preparation", "deaths", "economy", "external-income", "settlements", "vehicle-payments"));

    /** Today's list. In the folders that joined later, a clean copy with the first list has nothing. */
    static final Set<String> FOLDERS = union(FIRST_FOLDERS,
            in("plugins", "AdvancedCrafting/data/stations", "VehicleFramework/data/tracks"));

    static final Set<String> DATABASES = in("plugins", "BreweryX/brewery-data.db", "Cooking/Data/crops.db",
            "Cooking/Data/husbandry.db", "DenarEconomy/ledger.db", "Images/images.db", "VehicleFramework/data/vehicles.db");

    static final Set<String> FILES = union(DATABASES,
            in("plugins", "Archaeo/sites-index.yml", "CompanionPets/pets.yml", "Dowsing/guild_capacity.json",
                    "Magic/data/gear-stations.yml", "MarketBlock/data/demand.yml", "VFBuilders/data/stations.json"),
            in("plugins/SimpleFactions", "Cache/coalitions.json", "Cache/data.json", "Cache/inactivity.json",
                    "Cache/vehicle_fees.json", "Cache/vehicle_maintenance.json", "Cache/vehicles_registry.json",
                    "identity/vehicle-payers.json"));

    /** Files a clean copy may lack: then there is none after a reset either. */
    static final Set<String> OPTIONAL_FILES = in("plugins", "VehicleFramework/docks.yml");

    /** Files that must be gone: an old write-ahead log would be replayed into the clean database. */
    static final Set<String> ABSENT = union(
            in(WORLD, "data/lss-timestamps.bin"),
            in("plugins", "CompanionPets/pets.yml.bak", "SimpleFactions/Cache/truces.json"),
            DATABASES.stream().flatMap(file -> Stream.of("-wal", "-shm", "-journal").map(end -> file + end))
                    .collect(Collectors.toSet()));

    private MapData() {}

    private static Set<String> in(String parent, String... names) {
        return Stream.of(names).map(name -> parent + "/" + name).collect(Collectors.toUnmodifiableSet());
    }

    @SafeVarargs
    private static Set<String> union(Set<String>... parts) {
        return Stream.of(parts).flatMap(Collection::stream).collect(Collectors.toUnmodifiableSet());
    }

    /** Whether a clean copy that names these folders covers the whole map. */
    static boolean whole(Set<String> folders) {
        return FOLDERS.equals(folders) || FIRST_FOLDERS.equals(folders);
    }

    /** Whether a clean copy may hold this file. Anything odd in the path is refused. */
    static boolean allowed(String file) {
        for (String part : file.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.contains("\\")) return false;
        }
        return FILES.contains(file) || OPTIONAL_FILES.contains(file)
                || FOLDERS.stream().anyMatch(folder -> file.startsWith(folder + "/"));
    }

    /** The live files the reset is about, with their sizes. A link anywhere refuses: it could lead out of the server. */
    static SortedMap<String, Long> live(Path server) throws IOException {
        SortedMap<String, Long> found = new TreeMap<>();
        for (String name : new TreeSet<>(union(FOLDERS, FILES, OPTIONAL_FILES, ABSENT))) {
            Path path = noLinks(server, name);
            if (!Files.exists(path)) continue;
            if (Files.isDirectory(path) != FOLDERS.contains(name)) throw new Refused(path + " is not what it should be");
            Files.walkFileTree(path, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes about) throws IOException {
                    if (!about.isRegularFile()) throw new Refused(file + " is a link");
                    found.put(name(server, file), about.size());
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return found;
    }

    /** Refuses when the file or a folder above it, up to the given one, is a link: it could lead out of there. */
    static Path noLinks(Path folder, String name) throws Refused {
        Path path = folder;
        for (String part : name.split("/")) {
            path = path.resolve(part);
            if (Files.isSymbolicLink(path)) throw new Refused(path + " is a link");
        }
        return path;
    }

    private static String name(Path server, Path file) throws Refused {
        StringJoiner name = new StringJoiner("/");
        for (Path part : server.relativize(file)) name.add(part.toString());
        // Linux allows a backslash in a name, and then this is no path that means the same everywhere
        if (name.toString().contains("\\")) throw new Refused(file + " has a backslash in its name");
        return name.toString();
    }

    /** The reset's files that this server already has open, from its list of open files. Replacing them would break it. */
    static Set<String> open(Path openFiles, Path server) throws IOException {
        Set<String> open = new TreeSet<>();
        if (!Files.isDirectory(openFiles, LinkOption.NOFOLLOW_LINKS)) return open;
        try (Stream<Path> links = Files.list(openFiles)) {
            for (Path link : links.toList()) {
                try {
                    Path file = Files.readSymbolicLink(link);
                    if (!file.startsWith(server)) continue;
                    String name = server.relativize(file).toString();
                    if (allowed(name) || ABSENT.contains(name)) open.add(name);
                } catch (IOException closedMeanwhile) {
                    continue;
                }
            }
        }
        return open;
    }
}
