package net.tfminecraft.tfmccore.tutorial;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Function;

import com.google.common.hash.Hashing;
import com.google.common.hash.HashingOutputStream;
import com.google.common.io.MoreFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * The saved versions of the clean map, in {@code tutorial-reset/} in the server folder.
 *
 * <p>Each version is a list of files with their checksums. The contents are in {@code objects/}, named by checksum, so a
 * new version only writes what changed, and going back only changes the number in {@code current}. Versions and contents
 * are never changed or deleted.
 */
final class CleanCopies {
    static final int FORMAT = 2;

    record Entry(long size, String sha256) {}

    record Version(int format, int version, int parent, String world, String worldId, String created, String by,
            Set<String> folders, Set<String> absent, SortedMap<String, Entry> files) {}

    /** What the next reset does first. {@code from} is the version it was asked at, so it never happens twice. */
    record Request(String action, int from, String by, String at) {
        static final String SAVE = "save";
        static final String UNDO = "undo";
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path folder;
    private Version used;

    CleanCopies(Path folder) {
        this.folder = folder;
    }

    /** The number of the version in use, 0 when nothing was saved yet. */
    int current() throws IOException {
        Path file = folder.resolve("current");
        return Files.exists(file) ? Integer.parseInt(Files.readString(file).strip()) : 0;
    }

    Version version(int number) throws IOException {
        Path file = folder.resolve("versions/" + number + ".json");
        if (!Files.isRegularFile(file)) throw new Refused("there is no clean copy " + number);
        Version version = read(file, Version.class);
        if (version.version() != number) throw new Refused("clean copy " + number + " says it is " + version.version());
        return version;
    }

    void use(int number) throws IOException {
        version(number);
        write(folder.resolve("current"), number + "\n");
    }

    Request request() throws IOException {
        Path file = folder.resolve("request.json");
        return Files.exists(file) ? read(file, Request.class) : null;
    }

    /** Plans this for the version in use. A station that is being saved can't change the version meanwhile. */
    synchronized void plan(String action, String by, String at) throws IOException {
        request(new Request(action, current(), by, at));
    }

    /** Plans what happens at the next reset; null forgets it. */
    void request(Request request) throws IOException {
        Path file = folder.resolve("request.json");
        if (request != null) write(file, GSON.toJson(request));
        else if (Files.deleteIfExists(file)) syncFolder(folder); // or a power failure could bring it back
    }

    Path object(String sha256) {
        return folder.resolve("objects").resolve(sha256.substring(0, 2)).resolve(sha256);
    }

    /** Lock 2 and 3: the version is complete, belongs to this world, and every file in it is unchanged. */
    void check(Version copy, String worldId) throws IOException {
        if (copy.format() != FORMAT || !MapData.WORLD.equals(copy.world()) || !worldId.equals(copy.worldId()))
            throw new Refused("the clean copy belongs to another world");
        // All or nothing: SimpleFactions stops itself when its days and the denar ledger come from different moments.
        if (!MapData.whole(copy.folders()) || !MapData.ABSENT.equals(copy.absent())
                || !copy.files().keySet().containsAll(MapData.FILES) || !copy.files().containsKey(MapData.CITY))
            throw new Refused("the clean copy does not hold the whole map and its data");
        for (String file : copy.files().keySet()) {
            if (!MapData.allowed(file)) throw new Refused("the clean copy has a file outside the map and its data: " + file);
        }
        String damaged = damaged(copy.files().values());
        if (damaged != null) throw new Refused("the clean copy is damaged: " + damaged);
    }

    private String damaged(Collection<Entry> entries) throws IOException {
        Map<String, String> found = hashes(entries.stream().map(Entry::sha256).distinct()
                .filter(sha -> Files.isRegularFile(object(sha))).toList(), this::object);
        for (Entry entry : entries) {
            if (!entry.sha256().equals(found.get(entry.sha256())) || Files.size(object(entry.sha256())) != entry.size())
                return entry.sha256();
        }
        return null;
    }

    /**
     * Makes the live map a new version and uses it. Only safe while no world and no plugin has the files open.
     * What lies on the ground stays out of it, or every reset would put it back.
     *
     * @return the new version, or the old one when nothing differs
     */
    Version save(Path server, String worldId, String by, String at, long spare) throws IOException {
        for (String database : MapData.DATABASES) {
            for (String end : List.of("-wal", "-journal")) {
                Path log = server.resolve(database + end);
                if (Files.exists(log) && Files.size(log) > 0)
                    throw new Refused(database + " was not closed properly; the next normal restart saves the map");
            }
        }
        SortedMap<String, Long> live = MapData.live(server);
        live.keySet().removeIf(file -> !MapData.allowed(file) || file.startsWith(MapData.DISTANT_VIEW + "/"));
        needSpace(0, spare);
        int before = current();
        Version old = before == 0 ? null : version(before);
        Files.createDirectories(folder);
        Path swept = Files.createTempDirectory(folder, "swept-");
        List<Path> created = new ArrayList<>();
        SortedMap<String, Path> from = new TreeMap<>();
        try {
            for (Map.Entry<String, Long> file : live.entrySet()) {
                Path source = server.resolve(file.getKey());
                String key = file.getKey();
                boolean entities = key.startsWith(MapData.ENTITIES);
                boolean regions = key.startsWith(MapData.REGIONS);
                if ((entities || regions) && (key.endsWith(".mca") || key.endsWith(".mcc"))) {
                    // Unchanged terrain regions already match the previous clean copy: skip unpacking them.
                    boolean unchangedRegion = regions && unchanged(old, key, file.getValue(), source);
                    if (!unchangedRegion) {
                        Path without = swept.resolve(from.size() + (key.endsWith(".mcc") ? ".mcc" : ".mca"));
                        created.add(without);
                        boolean changed = key.endsWith(".mcc")
                                ? RegionFiles.sweepExternal(source, without, entities)
                                : entities ? RegionFiles.sweep(source, without) : RegionFiles.sweepTemporaryChests(source, without);
                        if (changed) {
                            source = without;
                            file.setValue(Files.size(without));
                        }
                    }
                }
                from.put(key, source);
            }
            return save(from, live, worldId, by, at, spare);
        } finally {
            for (Path file : created) Files.deleteIfExists(file);
            Files.deleteIfExists(swept);
        }
    }

    private static boolean unchanged(Version old, String key, long size, Path source) throws IOException {
        Entry prev = old == null ? null : old.files().get(key);
        return prev != null && prev.size() == size && prev.sha256().equals(sha256(source));
    }

    /** @param from where each file of the new version is now */
    private Version save(SortedMap<String, Path> from, SortedMap<String, Long> live, String worldId, String by, String at, long spare)
            throws IOException {
        Map<String, String> hashes = hashes(live.keySet(), from::get);
        SortedMap<String, Entry> files = new TreeMap<>();
        live.forEach((file, size) -> files.put(file, new Entry(size, hashes.get(file))));

        int before = current();
        Version old = before == 0 ? null : version(before);
        if (old != null && files.equals(old.files())) return old;
        Version next = next(before, worldId, by, at, files);
        long needed = 0;
        for (Entry entry : new HashSet<>(files.values())) if (!Files.exists(object(entry.sha256()))) needed += entry.size();
        needSpace(needed, spare);
        for (var file : files.entrySet()) {
            Path object = object(file.getValue().sha256());
            if (!Files.exists(object)) copy(from.get(file.getKey()), object, file.getValue().sha256());
        }
        for (Entry entry : files.values()) syncFolder(object(entry.sha256()).getParent());
        syncFolder(folder.resolve("objects"));
        check(next, worldId);
        add(next);
        return next;
    }

    /** A file of the version in use, or null. Only for the worker. */
    Path file(String name) throws IOException {
        int current = current();
        if (used == null || used.version() != current) used = version(current);
        Entry entry = used.files().get(name);
        return entry == null ? null : object(entry.sha256());
    }

    /**
     * Makes a new version that differs only in some chunks of some map files, and uses it. Nothing is read from the
     * running world's files, so this is safe while the server runs.
     *
     * @param changes per map file the chunks to replace, by their place in it
     */
    Version change(Map<String, Map<Integer, Map<String, Object>>> changes, String by, String at, long spare) throws IOException {
        nothingPlanned();
        Version old = version(current());
        SortedMap<String, Entry> files = new TreeMap<>(old.files());
        for (var change : changes.entrySet()) {
            Path from = file(change.getKey());
            needSpace(from == null ? 0 : 2 * Files.size(from), spare);
            Path made = folder.resolve("changed.part");
            RegionFiles.replace(from, made, change.getValue());
            Entry entry = new Entry(Files.size(made), sha256(made));
            Path object = object(entry.sha256());
            if (!Files.exists(object)) copy(made, object, entry.sha256());
            syncFolder(object.getParent());
            files.put(change.getKey(), entry);
            Files.delete(made);
        }
        syncFolder(folder.resolve("objects"));
        synchronized (this) {
            nothingPlanned();
            Version next = next(old.version(), old.worldId(), by, at, files);
            add(next);
            return next;
        }
    }

    /** What is planned was asked for the version in use, and would be forgotten with another one. */
    void nothingPlanned() throws IOException {
        Request planned = request();
        if (planned == null) return;
        throw new Refused(planned.action().equals(Request.SAVE) ? "the whole map is saved at the next restart, this station too"
                : "going back to the clean copy before this one is planned; cancel that first");
    }

    private Version next(int before, String worldId, String by, String at, SortedMap<String, Entry> files) {
        int number = before + 1;
        while (Files.exists(folder.resolve("versions/" + number + ".json"))) number++;
        return new Version(FORMAT, number, before, MapData.WORLD, worldId, at, by, MapData.FOLDERS, MapData.ABSENT, files);
    }

    private void add(Version version) throws IOException {
        write(folder.resolve("versions/" + version.version() + ".json"), GSON.toJson(version));
        use(version.version());
    }

    void needSpace(long bytes, long spare) throws IOException {
        Files.createDirectories(folder);
        if (Files.getFileStore(folder).getUsableSpace() - bytes < spare)
            throw new Refused("not enough disk space for " + (bytes >> 20) + " MB");
    }

    // ---- files ----

    /** Copies a file, checks what was read and puts it on disk before the target gets its name. */
    static void copy(Path from, Path to, String sha256) throws IOException {
        Files.createDirectories(to.getParent());
        Path part = to.resolveSibling(to.getFileName() + ".part");
        Files.deleteIfExists(part);
        try (HashingOutputStream out = new HashingOutputStream(Hashing.sha256(),
                Files.newOutputStream(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
            Files.copy(from, out);
            if (!out.hash().toString().equals(sha256)) throw new IOException(from + " changed while it was copied");
        }
        sync(part, StandardOpenOption.WRITE);
        Files.move(part, to, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Replaces a small file in one step, so a crash leaves the old or the new one. */
    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling(file.getFileName() + ".part");
        // Always a new file: a link with this name must not be written through
        Files.deleteIfExists(part);
        Files.writeString(part, text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        sync(part, StandardOpenOption.WRITE);
        Files.move(part, file, StandardCopyOption.ATOMIC_MOVE);
        syncFolder(file.getParent());
    }

    /** New, renamed and deleted names in a folder are on disk only after this. Windows can't, and only tests run there. */
    static void syncFolder(Path folder) throws IOException {
        if (File.separatorChar == '/') sync(folder, StandardOpenOption.READ);
    }

    private static void sync(Path file, StandardOpenOption how) throws IOException {
        try (FileChannel channel = FileChannel.open(file, how)) {
            channel.force(true);
        }
    }

    static <T> T read(Path file, Class<T> type) throws IOException {
        T value = GSON.fromJson(Files.readString(file), type);
        if (value == null) throw new IOException(file + " is empty");
        return value;
    }

    static String json(Object value) {
        return GSON.toJson(value);
    }

    /** Checksums, four files at a time: Main starts at the same moment and needs the disk too. */
    static Map<String, String> hashes(Collection<String> names, Function<String, Path> path) {
        Map<String, String> hashes = new ConcurrentHashMap<>();
        try (ForkJoinPool pool = new ForkJoinPool(4)) {
            pool.submit(() -> names.parallelStream().forEach(name -> hashes.put(name, sha256(path.apply(name))))).join();
        }
        return hashes;
    }

    private static String sha256(Path file) {
        try {
            return MoreFiles.asByteSource(file).hash(Hashing.sha256()).toString();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
