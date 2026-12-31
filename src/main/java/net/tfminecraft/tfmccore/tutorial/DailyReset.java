package net.tfminecraft.tfmccore.tutorial;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

import com.google.common.collect.Sets;

/**
 * Puts the clean Tutorial map and its plugin data back while the server starts, before any world or plugin opens them.
 *
 * <p>Five locks stand before it. If one fails, nothing is touched and the server starts with the files it has:
 * <ol>
 * <li>{@code tutorial.yml} exists and switches the reset on ({@link TutorialServer})
 * <li>every file of the clean copy matches its checksum
 * <li>the world has the ID the clean copy was made from
 * <li>the server has no {@code TFMC_Map}, Main's world. This is fixed here and in no config
 * <li>{@code tutorial-server.txt} in the server folder names this server's port. It is outside {@code plugins/}, so no
 * sync copies it
 * </ol>
 *
 * <p>Only files that differ are replaced. The clean ones are first written next to the map, then everything changes place
 * by renaming, so nothing is copied twice and the moment in which a crash matters is short. A crash or an error in it is
 * undone from {@code journal.json}, at once or at the next start. If that can't be done, not even because a lock fails,
 * the server does not start: a failed lock lets it run only while the files belong together.
 */
final class DailyReset {
    /** Main's world. Never put this into a config. */
    private static final String MAIN_WORLD = "TFMC_Map";
    static final String FOLDER = "tutorial-reset";
    static final String MARKER = "tutorial-server.txt";
    private static final Duration KEEP = Duration.ofDays(3);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final String PREPARING = "preparing";
    private static final String STARTED = "started";
    private static final String DONE = "done";
    private static final String UNDONE = "undone";

    /**
     * What a start did.
     *
     * @param version the clean copy the map now matches, 0 when it was not reset
     * @param repaired a reset that was cut off has been undone first
     * @param problem null when all went well
     */
    record Report(String at, int version, int replaced, int removed, long bytes, long checkMillis, long millis,
            boolean repaired, String problem) {}

    private record Journal(String state, Set<String> moved, Set<String> put) {}

    /** The files are a mix of yesterday's and clean ones and could not be put right: the server must not run on them. */
    static final class MixedFiles extends IOException {
        private static final long serialVersionUID = 1L;

        MixedFiles(Path day, Throwable cause) {
            super("The map is half reset and could not be put back. Old files: " + day, cause);
        }
    }

    private final Path server;
    private final Path openFiles;
    private final Clock clock;
    private final long spare;
    final CleanCopies copies;
    private final Path days;

    /**
     * @param openFiles the list of files this process has open, {@code /proc/self/fd}
     * @param spare bytes that must stay free on the disk
     */
    DailyReset(Path server, Path openFiles, Clock clock, long spare) {
        this.server = server;
        this.openFiles = openFiles;
        this.clock = clock;
        this.spare = spare;
        this.copies = new CleanCopies(server.resolve(FOLDER));
        this.days = server.resolve(FOLDER).resolve("days");
    }

    /**
     * Puts a half-done reset right, then resets when it is switched on.
     *
     * @return what happened, or null when there was nothing to do
     * @throws MixedFiles when the server must not start
     */
    Report run(boolean on, boolean worldsLoaded) throws MixedFiles {
        long began = System.nanoTime();
        String at = LocalDateTime.now(clock).withNano(0).toString();
        try {
            if (!on && Files.notExists(days)) return null;
            notMain();
            if (worldsLoaded) throw new Refused("the worlds are already loaded; only a restart can reset the map");
            boolean repaired = repair();
            if (!on) {
                return repaired ? new Report(at, 0, 0, 0, 0, 0, millis(began), true, "the daily reset is switched off") : null;
            }
            String worldId = rightServer();
            MapData.noLinks(server, FOLDER);
            for (String own : List.of("objects", "versions")) MapData.noLinks(server, FOLDER + "/" + own);
            String problem = planned(worldId, at);
            CleanCopies.Version clean = copies.version(copies.current());
            copies.check(clean, worldId);
            return replace(clean, at, began, repaired, problem);
        } catch (MixedFiles mixed) {
            throw mixed;
        } catch (IOException | RuntimeException failed) {
            String why = failed instanceof Refused ? failed.getMessage() : failed.toString();
            return new Report(at, 0, 0, 0, 0, 0, millis(began), false, why);
        }
    }

    /** Lock 4. It comes before everything else, so nothing here can ever change or stop Main. */
    private void notMain() throws Refused {
        // Not being able to tell counts as there
        boolean main = !Files.notExists(server.resolve(MAIN_WORLD));
        try {
            main |= properties().getProperty("level-name", "").equalsIgnoreCase(MAIN_WORLD);
        } catch (IOException | RuntimeException unreadable) {
            // rightServer() refuses for the same reason, but a half-done reset must be looked for first
        }
        if (main) throw new Refused("this server has " + MAIN_WORLD);
    }

    private Properties properties() throws IOException {
        Properties properties = new Properties();
        try (var in = Files.newBufferedReader(server.resolve("server.properties"))) {
            properties.load(in);
        }
        return properties;
    }

    /** Undoes what was cut off. The files are a mix until then, so not being allowed to is no way out. */
    private boolean repair() throws MixedFiles {
        try {
            MapData.noLinks(server, FOLDER + "/days");
            List<Path> unfinished = days().reversed().stream().filter(day -> STARTED.equals(state(day))).toList();
            if (!unfinished.isEmpty()) rightServer();
            for (Path day : unfinished) undo(day);
            return !unfinished.isEmpty();
        } catch (MixedFiles mixed) {
            throw mixed;
        } catch (IOException | RuntimeException failed) {
            throw new MixedFiles(days, failed);
        }
    }

    /** Locks 3 and 5, and that nothing uses the files yet. Returns the world's ID. */
    private String rightServer() throws IOException {
        Properties properties = properties();
        String world = properties.getProperty("level-name", "");
        if (!world.equals(MapData.WORLD)) throw new Refused("this server's world is " + world);
        Path marker = server.resolve(MARKER);
        if (!Files.isRegularFile(marker)) throw new Refused(MARKER + " is missing in the server folder");
        String port = "port=" + properties.getProperty("server-port");
        if (!Files.readString(marker).strip().equals(port)) throw new Refused(MARKER + " does not say " + port);
        ByteBuffer id = ByteBuffer.wrap(Files.readAllBytes(server.resolve(MapData.WORLD + "/uid.dat")));
        String worldId = new UUID(id.getLong(), id.getLong()).toString();
        if (!worldId.equals(MapData.WORLD_ID)) throw new Refused("the world has another ID than Tutorial's");
        Set<String> open = MapData.open(openFiles, server);
        if (!open.isEmpty()) throw new Refused("another plugin already has these files open: " + open);
        return worldId;
    }

    /** Takes a planned save, or goes back a version. Returns what went wrong, if the reset can go on without it. */
    private String planned(String worldId, String at) throws IOException {
        CleanCopies.Request request = copies.request();
        if (request == null) return null;
        String problem = null;
        // After a crash between the change and this point the version is already another one: don't do it twice.
        if (request.from() == copies.current()) {
            if (request.action().equals(CleanCopies.Request.SAVE)) {
                copies.save(server, worldId, request.by(), at, spare);
            } else {
                try {
                    int before = copies.version(request.from()).parent();
                    copies.check(copies.version(before), worldId);
                    copies.use(before);
                } catch (Refused damaged) {
                    problem = "the undo was cancelled, the clean copy stays the same: " + damaged.getMessage();
                }
            }
        }
        copies.request(null);
        return problem;
    }

    // ---- the reset ----

    private Report replace(CleanCopies.Version clean, String at, long began, boolean repaired, String problem) throws IOException {
        SortedMap<String, Long> live = MapData.live(server);
        List<String> sameSize = clean.files().entrySet().stream()
                .filter(file -> Long.valueOf(file.getValue().size()).equals(live.get(file.getKey())))
                .map(Map.Entry::getKey).toList();
        Map<String, String> hashes = CleanCopies.hashes(sameSize, server::resolve);
        Set<String> put = new TreeSet<>();
        long bytes = 0;
        for (var file : clean.files().entrySet()) {
            if (file.getValue().sha256().equals(hashes.get(file.getKey()))) continue;
            put.add(file.getKey());
            bytes += file.getValue().size();
        }
        Set<String> moved = new TreeSet<>(live.keySet());
        moved.removeIf(file -> clean.files().containsKey(file) && !put.contains(file));
        long checked = millis(began);
        if (!put.isEmpty() || !moved.isEmpty()) {
            copies.needSpace(bytes, spare);
            Path day = days.resolve(DAY.format(LocalDateTime.now(clock)));
            if (Files.exists(day)) throw new Refused(day + " already exists");
            journal(day, new Journal(PREPARING, moved, put));
            for (String file : put) {
                String sha256 = clean.files().get(file).sha256();
                CleanCopies.copy(copies.object(sha256), day.resolve("new").resolve(file), sha256);
            }
            sync(Stream.concat(put.stream().map(file -> day.resolve("new").resolve(file)), Stream.of(day.resolve("journal.json"))));
            swap(day, new Journal(STARTED, moved, put), clean);
        }
        try {
            removeOldDays();
        } catch (IOException | RuntimeException failed) {
            problem = "the map was reset, but old files could not be deleted: " + failed;
        }
        return new Report(at, clean.version(), put.size(), (int) moved.stream().filter(file -> !put.contains(file)).count(),
                bytes, checked, millis(began), repaired, problem);
    }

    /** From the first rename to the note that all is done, the files are a mix. Any trouble puts the old ones back. */
    private void swap(Path day, Journal journal, CleanCopies.Version clean) throws IOException {
        journal(day, journal);
        try {
            for (String file : journal.moved()) rename(server.resolve(file), day.resolve("old").resolve(file));
            for (String file : journal.put()) rename(day.resolve("new").resolve(file), server.resolve(file));
            for (String folder : MapData.FOLDERS) Files.createDirectories(server.resolve(folder));
            SortedMap<String, Long> now = MapData.live(server);
            if (!now.keySet().equals(clean.files().keySet())) throw new IOException("the files are not the clean ones");
            sync(touched(day, journal));
            journal(day, new Journal(DONE, journal.moved(), journal.put()));
        } catch (Throwable failed) {
            undo(day);
            throw new IOException("the reset failed and the old files are back: " + failed, failed);
        }
    }

    /** Puts the files of a half-done reset back. Can be cut off and repeated. */
    private void undo(Path day) throws MixedFiles {
        try {
            Journal journal = CleanCopies.read(day.resolve("journal.json"), Journal.class);
            if (!STARTED.equals(journal.state())) throw new IOException("unknown state " + journal.state());
            for (String file : Sets.union(journal.moved(), journal.put())) {
                if (!MapData.allowed(file) && !MapData.ABSENT.contains(file)) throw new IOException("not a file of the map: " + file);
                MapData.noLinks(server, file);
                MapData.noLinks(day, "old/" + file);
            }
            for (String file : journal.moved()) {
                Path old = day.resolve("old").resolve(file);
                if (Files.exists(old)) rename(old, server.resolve(file));
                else if (!Files.exists(server.resolve(file))) throw new IOException(file + " is gone");
            }
            for (String file : journal.put()) {
                if (!journal.moved().contains(file)) Files.deleteIfExists(server.resolve(file));
            }
            sync(touched(day, journal));
            journal(day, new Journal(UNDONE, journal.moved(), journal.put()));
        } catch (IOException | RuntimeException failed) {
            throw new MixedFiles(day, failed);
        }
    }

    /** Fails instead of copying when the two places are on different disks. */
    private static void rename(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }

    private Stream<Path> touched(Path day, Journal journal) {
        return Stream.concat(Stream.concat(journal.moved().stream(), journal.put().stream()).map(server::resolve),
                journal.moved().stream().map(file -> day.resolve("old").resolve(file)));
    }

    /** The journal may say that files changed place only after the disk knows it: this covers all folders above them. */
    private void sync(Stream<Path> files) throws IOException {
        Set<Path> folders = new TreeSet<>();
        files.forEach(file -> {
            for (Path folder = file.getParent(); folder.startsWith(server); folder = folder.getParent()) folders.add(folder);
        });
        for (Path folder : folders) if (Files.exists(folder)) CleanCopies.syncFolder(folder);
    }

    // ---- the kept days ----

    private void journal(Path day, Journal journal) throws IOException {
        CleanCopies.write(day.resolve("journal.json"), CleanCopies.json(journal));
    }

    private List<Path> days() throws IOException {
        if (Files.notExists(days)) return List.of();
        List<Path> folders = new ArrayList<>();
        try (Stream<Path> found = Files.list(days)) {
            for (Path day : found.filter(day -> day.getFileName().toString().matches("\\d{8}-\\d{6}")).sorted().toList()) {
                // Fails when it can't tell, unlike Files.isDirectory: a half-done reset must not be overlooked
                if (Files.readAttributes(day, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isDirectory()) folders.add(day);
            }
        }
        return folders;
    }

    /** A journal that says nothing known counts as started: {@link #undo} then stops the server. Without one it is none of ours. */
    private static String state(Path day) {
        Path journal = day.resolve("journal.json");
        if (Files.notExists(journal)) return "";
        try {
            String state = CleanCopies.read(journal, Journal.class).state();
            return Set.of(PREPARING, DONE, UNDONE).contains(state) ? state : STARTED;
        } catch (IOException | RuntimeException unreadable) {
            return STARTED;
        }
    }

    /** Whether a reset made this folder, and nobody put anything next to its files. */
    private static boolean ours(Path day) throws IOException {
        if (state(day).isEmpty()) return false;
        try (Stream<Path> inside = Files.list(day)) {
            return inside.allMatch(file -> file.getFileName().toString().matches("new|old|journal\\.json(\\.part)?"));
        }
    }

    /** Deletes what never touched the map, and the old files of more than 3 days ago. Nothing outside {@link #days}. */
    private void removeOldDays() throws IOException {
        LocalDateTime oldest = LocalDateTime.now(clock).minus(KEEP);
        for (Path day : days()) {
            boolean old = LocalDateTime.parse(day.getFileName().toString(), DAY).isBefore(oldest);
            if ((old || PREPARING.equals(state(day))) && ours(day)) delete(day);
        }
    }

    private static void delete(Path day) throws IOException {
        Files.walkFileTree(day, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes about) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException failed) throws IOException {
                Files.delete(folder);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static Clock utc() {
        return Clock.system(ZoneOffset.UTC);
    }

    private static long millis(long since) {
        return (System.nanoTime() - since) / 1_000_000;
    }
}
