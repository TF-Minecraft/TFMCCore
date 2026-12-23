package net.tfminecraft.tfmccore.guide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** The background download against a local web server. */
class WikiIndexSourceTest {

    private static final String MADE = "Wed, 02 Dec 2026 10:00:00 GMT";
    private static final long MADE_AT = 1_796_205_600_000L;
    private static final Duration LONG = Duration.ofHours(1);

    @TempDir
    Path folder;
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private final GuideSearchConfig config = new GuideSearchConfig();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile String mode = "ok";
    private HttpServer website;
    private WikiIndexSource source;

    @BeforeEach
    void startWebsite() throws Exception {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord entry) {
                logged.add(entry.getMessage());
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        });
        website = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        website.createContext("/", this::answer);
        website.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        source.close();
        website.stop(0);
    }

    private void answer(HttpExchange request) throws java.io.IOException {
        String since = request.getRequestHeaders().getFirst("If-Modified-Since");
        String how = mode;
        asked.add(how + " " + since);
        byte[] body = WikiIndexTest.json().getBytes(StandardCharsets.UTF_8);
        try (request) {
            switch (how) {
                case "down" -> request.sendResponseHeaders(503, -1);
                case "moved" -> {
                    request.getResponseHeaders().set("Location", "/elsewhere");
                    request.sendResponseHeaders(302, -1);
                }
                case "garbage" -> {
                    request.sendResponseHeaders(200, 0);
                    request.getResponseBody().write("<html>".getBytes(StandardCharsets.UTF_8));
                }
                case "slow" -> {
                    request.sendResponseHeaders(200, 0);
                    for (int i = 0; i < 200 && release.getCount() > 0; i++) {
                        request.getResponseBody().write(' ');
                        request.getResponseBody().flush();
                        pause(20);
                    }
                }
                case "stuck" -> {
                    pause(5000);
                    request.sendResponseHeaders(503, -1);
                }
                default -> {
                    if (MADE.equals(since)) {
                        request.sendResponseHeaders(304, -1);
                        return;
                    }
                    if (!how.equals("undated")) {
                        request.getResponseHeaders().set("Last-Modified", MADE);
                    }
                    request.sendResponseHeaders(200, body.length);
                    request.getResponseBody().write(body);
                }
            }
        }
    }

    private void pause(long millis) {
        try {
            release.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private Path copy() {
        return folder.resolve("wiki-search-index.json");
    }

    private WikiIndexSource source(WikiIndexSource.Limits limits) {
        source = new WikiIndexSource(() -> "http://localhost:" + website.getAddress().getPort() + "/search-index.json",
                copy(), config, logger, limits);
        return source;
    }

    private static WikiIndexSource.Limits limits(Duration refresh, Duration retry) {
        return new WikiIndexSource.Limits(3000, 3000, 1 << 20, refresh, retry);
    }

    private static void until(BooleanSupplier done) throws InterruptedException {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); !done.getAsBoolean(); Thread.sleep(5)) {
            assertTrue(System.nanoTime() < end, "Timed out");
        }
    }

    @Test
    void theIndexIsDownloadedSavedAndOnlyFetchedAgainWhenItChanged() throws Exception {
        source(limits(Duration.ofMillis(20), LONG)).start();
        until(() -> asked.size() >= 4);

        assertEquals("ok null", asked.getFirst());
        assertEquals("ok " + MADE, asked.get(1), "Later requests are conditional");
        assertEquals(22, source.index().size());
        assertEquals(WikiIndexTest.json(), Files.readString(copy()));
        assertEquals(MADE_AT, Files.getLastModifiedTime(copy()).toMillis());
        assertEquals(List.of("Wiki search index ready: 22 sections."), logged);
    }

    @Test
    void aSavedCopyAnswersWhileTheWebsiteIsDownAndTheOutageIsLoggedOnce() throws Exception {
        mode = "down";
        Files.writeString(copy(), WikiIndexTest.json());
        Files.setLastModifiedTime(copy(), FileTime.fromMillis(MADE_AT));
        source(limits(Duration.ofMillis(20), Duration.ofMillis(20))).start();
        until(() -> asked.size() >= 4);

        assertEquals("down " + MADE, asked.getFirst());
        assertEquals(22, source.index().size());
        assertEquals(2, logged.size(), logged::toString);
        assertTrue(logged.get(1).contains("HTTP 503") && logged.get(1).contains("The last one stays in use"), logged::toString);

        mode = "ok";
        until(() -> asked.stream().filter(("ok " + MADE)::equals).count() > 1);
        mode = "down";
        until(() -> logged.size() == 3);
        assertTrue(logged.getLast().contains("HTTP 503"), "A new outage is logged again");
    }

    @Test
    void aWrongAnswerIsNeverUsed() throws Exception {
        for (String wrong : List.of("moved", "garbage", "down")) {
            mode = wrong;
            asked.clear();
            logged.clear();
            source(limits(LONG, LONG)).start();
            until(() -> !logged.isEmpty());

            assertNull(source.index(), wrong);
            assertTrue(logged.getFirst().contains("/guide search and hints are off"), logged::toString);
            assertEquals(1, asked.size(), "Redirects are not followed");
            assertFalse(Files.exists(copy()), wrong);
            source.close();
        }
    }

    @Test
    void aDownloadThatIsTooLargeTooSlowOrSilentIsGivenUp() throws Exception {
        source(new WikiIndexSource.Limits(3000, 3000, 100, LONG, LONG)).start();
        until(() -> !logged.isEmpty());
        assertTrue(logged.getFirst().contains("larger than 100 bytes"), logged::toString);
        source.close();

        logged.clear();
        mode = "slow";
        source(new WikiIndexSource.Limits(3000, 100, 1 << 20, LONG, LONG)).start();
        until(() -> !logged.isEmpty());
        assertTrue(logged.getFirst().contains("took longer than 100 ms"), logged::toString);
        source.close();

        logged.clear();
        mode = "stuck";
        source(new WikiIndexSource.Limits(100, 3000, 1 << 20, LONG, LONG)).start();
        until(() -> !logged.isEmpty());
        assertTrue(logged.getFirst().contains("SocketTimeoutException"), logged::toString);
        assertNull(source.index());
    }

    @Test
    void aDamagedOrOversizedCopyIsReplacedByTheDownload() throws Exception {
        Files.writeString(copy(), "[{");
        source(limits(LONG, LONG)).start();
        until(() -> source.index() != null);
        assertTrue(logged.getFirst().startsWith("The saved wiki search index cannot be used"), logged::toString);
        assertEquals("ok null", asked.getFirst());
        source.close();

        until(() -> length() > 10);
        asked.clear();
        mode = "down";
        source(new WikiIndexSource.Limits(3000, 3000, 10, LONG, LONG)).start();
        until(() -> !asked.isEmpty());
        assertNull(source.index());
    }

    private long length() {
        try {
            return Files.size(copy());
        } catch (java.io.IOException replaced) {
            return 0;
        }
    }

    @Test
    void withoutADateEveryRefreshAsksForTheWholeIndex() throws Exception {
        mode = "undated";
        source(limits(Duration.ofMillis(20), LONG)).start();
        until(() -> asked.size() >= 3);

        assertEquals(List.of("undated null", "undated null", "undated null"), asked.subList(0, 3));
    }

    @Test
    void aReloadAppliesNewKeywordsAndNamesOutdatedOnesOnce() throws Exception {
        source(limits(LONG, LONG)).start();
        until(() -> source.index() != null && Files.exists(copy()));
        WikiIndex before = source.index();
        assertTrue(before.answer("how do i use the flumph?").isEmpty());

        config.loadFromString("keywords:\n  /war: [flumph]\n  /nowhere: [nothing]\n");
        source.reload();
        source.reload();
        until(() -> logged.stream().filter(line -> line.startsWith("Wiki search index ready")).count() == 3);

        assertNotSame(before, source.index());
        assertEquals("/war", source.index().answer("how do i use the flumph?").orElseThrow().path());
        until(() -> asked.size() == 3);
        assertEquals(List.of("guide-search.yml has keywords for pages the wiki does not have: /nowhere"),
                logged.stream().filter(line -> line.startsWith("guide-search")).toList());
    }

    @Test
    void aCopyThatCannotBeSavedIsTriedAgainAndTheIndexStillWorks() throws Exception {
        Files.createDirectories(copy().resolve("in-the-way"));
        source(limits(LONG, Duration.ofMillis(20))).start();
        until(() -> asked.size() >= 3);
        assertEquals(22, source.index().size());
        assertEquals(List.of("ok null", "ok null", "ok null"), asked.subList(0, 3));

        Files.delete(copy().resolve("in-the-way"));
        until(() -> Files.isRegularFile(copy()));
    }

    @Test
    void anotherAddressIsAskedForItsWholeIndex() throws Exception {
        java.util.concurrent.atomic.AtomicReference<String> host = new java.util.concurrent.atomic.AtomicReference<>("localhost");
        source = new WikiIndexSource(() -> "http://" + host.get() + ":" + website.getAddress().getPort() + "/search-index.json",
                copy(), config, logger, limits(LONG, LONG));
        source.start();
        until(() -> Files.exists(copy()));
        source.reload();
        until(() -> asked.size() == 2);
        host.set("127.0.0.1");
        source.reload();
        until(() -> asked.size() == 3);

        assertEquals(List.of("ok null", "ok " + MADE, "ok null"), asked);
    }

    @Test
    void anIndexThatArrivesAfterClosingIsThrownAway() throws Exception {
        CountDownLatch building = new CountDownLatch(1);
        source = new WikiIndexSource(() -> {
            building.countDown();
            com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly(release);
            Thread.interrupted();
            return "http://localhost:" + website.getAddress().getPort() + "/";
        }, copy(), config, logger, limits(LONG, LONG));
        source.start();
        assertTrue(building.await(20, TimeUnit.SECONDS));

        source.close();
        release.countDown();
        Thread.sleep(300);

        assertNull(source.index());
        assertFalse(Files.exists(copy()));
        assertEquals(List.of(), logged);
    }
}
