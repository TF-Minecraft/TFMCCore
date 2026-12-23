package net.tfminecraft.tfmccore.guide;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Keeps the wiki's search index in memory. Its own thread reads the copy saved on disk, then asks the
 * website now and then whether there is a newer one. Whatever goes wrong, the last good index stays.
 */
final class WikiIndexSource implements AutoCloseable {

    /** How long the website may take, how much it may send, and how often it is asked. */
    record Limits(int waitMillis, int downloadMillis, int maxBytes, Duration refresh, Duration retry) {
        static final Limits DEFAULT = new Limits(10_000, 60_000, 8 << 20, Duration.ofHours(6), Duration.ofMinutes(10));
    }

    private final Supplier<String> address;
    private final Path copy;
    private final GuideSearchConfig config;
    private final Logger logger;
    private final Limits limits;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> daemon(task, "TFMCCore wiki index"));

    private volatile WikiIndex index;
    private volatile boolean closed;
    /** When the website says the saved index was made; 0 asks for it in full. Worker thread only, as are the three below. */
    private long modified;
    /** Where that index came from: a date from one website says nothing about another. */
    private String origin;
    private boolean failing;
    private List<String> missing = List.of();

    WikiIndexSource(Supplier<String> address, Path copy, GuideSearchConfig config, Logger logger, Limits limits) {
        this.address = address;
        this.copy = copy;
        this.config = config;
        this.logger = logger;
        this.limits = limits;
    }

    static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    }

    void start() {
        worker.execute(this::readCopy);
        worker.execute(this::keepFresh);
    }

    /** Builds the index again with the current keywords and address. */
    void reload() {
        worker.execute(this::readCopy);
        worker.execute(this::refresh);
    }

    /** The latest index, or null until one has loaded. */
    WikiIndex index() {
        return index;
    }

    @Override
    public void close() {
        closed = true;
        worker.shutdownNow();
    }

    private void keepFresh() {
        Duration wait = limits.retry;
        try {
            if (refresh()) {
                wait = limits.refresh;
            }
        } finally {
            if (!closed) {
                worker.schedule(this::keepFresh, wait.toMillis(), TimeUnit.MILLISECONDS);
            }
        }
    }

    private void readCopy() {
        try {
            if (Files.isRegularFile(copy) && Files.size(copy) <= limits.maxBytes) {
                use(Files.readAllBytes(copy));
                modified = Files.getLastModifiedTime(copy).toMillis();
                origin = origin == null ? address.get() : origin;
            }
        } catch (IOException | RuntimeException unreadable) {
            logger.warning("The saved wiki search index cannot be used: " + unreadable);
        }
    }

    private boolean refresh() {
        try {
            download();
            failing = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            if (!failing && !closed) {
                logger.warning("The wiki search index could not be updated (" + failure + "). "
                        + (index == null ? "/guide search and hints are off" : "The last one stays in use") + "; trying again until it works.");
            }
            failing = true;
            return false;
        }
    }

    private void download() throws IOException {
        String from = address.get();
        HttpURLConnection connection = (HttpURLConnection) URI.create(from).toURL().openConnection();
        try {
            connection.setConnectTimeout(limits.waitMillis);
            connection.setReadTimeout(limits.waitMillis);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "TFMCCore");
            connection.setIfModifiedSince(from.equals(origin) ? modified : 0);
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED && index != null) {
                return;
            }
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + status);
            }
            byte[] json = body(connection);
            use(json);
            if (!closed) {
                save(json, connection.getLastModified());
                // Only now, so a copy that could not be saved is downloaded again
                modified = connection.getLastModified();
                origin = from;
            }
        } finally {
            connection.disconnect();
        }
    }

    private byte[] body(HttpURLConnection connection) throws IOException {
        long started = System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream(1 << 20);
        byte[] part = new byte[1 << 14];
        try (InputStream in = connection.getInputStream()) {
            for (int read = in.read(part); read >= 0; read = in.read(part)) {
                body.write(part, 0, read);
                if (body.size() > limits.maxBytes) {
                    throw new IOException("larger than " + limits.maxBytes + " bytes");
                }
                if (System.nanoTime() - started > TimeUnit.MILLISECONDS.toNanos(limits.downloadMillis)) {
                    throw new IOException("took longer than " + limits.downloadMillis + " ms");
                }
            }
        }
        return body.toByteArray();
    }

    private void use(byte[] json) throws IOException {
        GuideSearchConfig.Settings settings = config.settings();
        WikiIndex built = WikiIndex.read(new InputStreamReader(new ByteArrayInputStream(json), StandardCharsets.UTF_8),
                settings.keywords(), settings.unanswered());
        if (closed) {
            return;
        }
        index = built;
        logger.info("Wiki search index ready: " + built.size() + " sections.");
        List<String> gone = built.missing(settings.keywords().keySet());
        if (!gone.isEmpty() && !gone.equals(missing)) {
            logger.warning("guide-search.yml has keywords for pages the wiki does not have: " + String.join(", ", gone));
        }
        missing = gone;
    }

    private void save(byte[] json, long madeAt) throws IOException {
        Path written = copy.resolveSibling(copy.getFileName() + ".tmp");
        Files.write(written, json);
        Files.setLastModifiedTime(written, FileTime.fromMillis(madeAt));
        Files.move(written, copy, StandardCopyOption.REPLACE_EXISTING);
    }
}
