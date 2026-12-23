package net.tfminecraft.tfmccore.guide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.rpcharacters.chat.CharacterChatEvent;

class GuideSearchTest {

    private static final String WIKI = "https://www.tfminecraft.net/wiki";
    private static final String QUESTION = "how do i heal a broken leg?";
    private static final String HINT = "TIP: The guide may answer that: Characters: Injuries";

    @TempDir
    Path folder;
    private final Plugin plugin = mock(Plugin.class);
    private final Logger logger = mock(Logger.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final WikiIndexSource source = mock(WikiIndexSource.class);
    private final GuideConfig guide = new GuideConfig();
    private final GuideSearchConfig config = new GuideSearchConfig();
    private final AtomicLong clock = new AtomicLong();
    private final List<Component> sent = new CopyOnWriteArrayList<>();
    private final Player player = player();
    private GuideSearch search;

    @BeforeEach
    void setUp() throws Exception {
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        });
        config.loadFromString(GuideSearchConfigTest.bundledText());
        when(source.index()).thenReturn(index());
        search = new GuideSearch(plugin, guide, config, source, clock::get);
    }

    @AfterEach
    void close() {
        search.close();
    }

    private WikiIndex index() throws Exception {
        return WikiIndex.read(new StringReader(WikiIndexTest.json()), config.settings().keywords(), config.settings().unanswered());
    }

    private Player player() {
        Player created = mock(Player.class);
        when(created.getUniqueId()).thenReturn(UUID.randomUUID());
        when(created.hasPermission("tfmccore.guide")).thenReturn(true);
        doAnswer(call -> sent.add(call.getArgument(0))).when(created).sendMessage(any(Component.class));
        return created;
    }

    /** What was sent since the last call, once everything asked so far has been searched for. */
    private List<String> sent() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ConsoleCommandSender last = mock(ConsoleCommandSender.class);
        doAnswer(call -> {
            done.countDown();
            return null;
        }).when(last).sendMessage(any(Component.class));
        assertTrue(search.search(last, "dragons"));
        assertTrue(done.await(20, TimeUnit.SECONDS));
        List<String> plain = sent.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        sent.clear();
        return plain;
    }

    @Test
    void aQuestionInAListedChannelGetsAPrivateLinkAndNothingElseDoes() throws Exception {
        search.hint(player, "OOC", QUESTION);
        CountDownLatch arrived = new CountDownLatch(1);
        while (sent.isEmpty()) {
            arrived.await(5, TimeUnit.MILLISECONDS);
        }
        assertTrue(GuideCommandTest.clicks(sent.getFirst()).contains(ClickEvent.openUrl(WIKI + "/characters#injuries")));
        assertEquals(List.of("Click to open " + WIKI + "/characters#injuries"), GuideCommandTest.hovers(sent.getFirst()));
        assertEquals(List.of(HINT), sent());

        Player other = player();
        search.hint(other, "rp", QUESTION);
        search.hint(other, "ooc", "i broke my leg");
        when(other.hasPermission("tfmccore.guide")).thenReturn(false);
        search.hint(other, "ooc", QUESTION);
        assertEquals(List.of(), sent());
    }

    @Test
    void hintsCanBeSwitchedOffWithoutTheSearch() throws Exception {
        config.loadFromString("hints:\n  enabled: false\n  channels: [ooc]\n");
        search.hint(player, "ooc", QUESTION);
        assertEquals(List.of(), sent());

        assertTrue(search.search(player, "broken leg"));
        assertEquals("Gameplay Guide | Results for broken leg", sent().getFirst());
    }

    @Test
    void everyQuestionGetsItsHintExceptWithinSecondsOrWhenRepeated() throws Exception {
        search.hint(player, "ooc", QUESTION);
        search.hint(player, "ooc", "how do i breed horses");
        assertEquals(List.of(HINT), sent(), "The second question came at once");

        clock.set(3000);
        search.hint(player, "ooc", QUESTION.toUpperCase());
        assertEquals(List.of(), sent(), "The same question got this link already");

        search.hint(player, "ooc", "how do i heal my broken arm");
        assertEquals(List.of(HINT), sent(), "Another question may have the same answer");
        clock.set(6000);
        search.hint(player, "looc", "how do i breed horses");
        assertEquals(1, sent().size());
        clock.set(9000);
        search.hint(player, "looc", QUESTION);
        assertEquals(List.of(HINT), sent());
        clock.set(69_000);
        search.hint(player, "looc", QUESTION);
        assertEquals(List.of(HINT), sent(), "Still asking a minute later");
    }

    @Test
    void oldPlayersAreForgotten() throws Exception {
        search.hint(player, "ooc", QUESTION);
        assertEquals(1, sent().size());
        for (int i = 0; i < 500; i++) {
            search.hint(player(), "ooc", QUESTION);
            if (i % 20 == 0) {
                sent();
            }
        }
        sent();
        search.hint(player, "ooc", QUESTION);
        assertEquals(List.of(HINT), sent());
    }

    @Test
    void searchingListsUpToThreeSectionsAndTreatsTheWordsAsPlainText() throws Exception {
        assertTrue(search.search(player, "steel ingot"));
        List<String> lines = sent();
        assertEquals("Gameplay Guide | Results for steel ingot", lines.getFirst());
        assertEquals("■ Steel Ingot", lines.get(1));
        assertTrue(lines.size() <= 4);

        assertTrue(search.search(player, "<red>dragons</red>" + "x".repeat(400)));
        List<String> none = sent();
        assertEquals(1, none.size());
        assertTrue(none.getFirst().startsWith("Nothing in the guide matches <red>dragons</red>xxx"));
        assertTrue(none.getFirst().endsWith("x. Open the guide"));
        assertTrue(none.getFirst().length() < 320);
    }

    @Test
    void withoutAnIndexNothingIsSearched() throws Exception {
        when(source.index()).thenReturn(null);
        search.hint(player, "ooc", QUESTION);
        assertFalse(search.search(player, "broken leg"));
        when(source.index()).thenReturn(index());
        assertEquals(List.of(), sent());
    }

    @Test
    void aFloodIsDroppedWithoutWaiting() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(20, TimeUnit.SECONDS));
            return null;
        });
        assertTrue(search.search(player, "steel"));
        assertTrue(started.await(20, TimeUnit.SECONDS));
        for (int i = 0; i < GuideSearch.QUEUE; i++) {
            assertTrue(search.search(player, "steel"));
        }

        assertFalse(search.search(player, "steel"));
        search.hint(player, "ooc", QUESTION);
        release.countDown();
    }

    @Test
    void aFailureIsLoggedOnceAndTheNextSearchStillRuns() throws Exception {
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenThrow(new IllegalStateException("no scheduler"));
        search.hint(player, "ooc", QUESTION);
        search.hint(player(), "ooc", QUESTION);
        search.hint(player(), "ooc", QUESTION);
        verify(logger, org.mockito.Mockito.timeout(20_000)).warning(contains("no scheduler"));
        verify(scheduler, org.mockito.Mockito.timeout(20_000).times(3)).runTask(eq(plugin), any(Runnable.class));
        verify(logger, times(1)).warning(any(String.class));
    }

    @Test
    void closingStopsBothThreadsAndLaterTextIsIgnored() {
        search.start();
        verify(source).start();
        search.reload();
        verify(source).reload();
        search.close();
        verify(source).close();

        search.hint(player, "ooc", QUESTION);
        assertFalse(search.search(player, "steel"));
        verify(scheduler, never()).runTask(any(), any(Runnable.class));
    }

    @Test
    void thePublicConstructorKeepsItsCopyInThePluginFolderAndUsesTheConfiguredWiki() throws Exception {
        guide.loadFromString("base-url: 'http://localhost:1/wiki/'\n");
        java.nio.file.Files.writeString(folder.resolve("wiki-search-index.json"), WikiIndexTest.json());
        try (GuideSearch real = new GuideSearch(plugin, guide, config)) {
            assertFalse(real.search(player, "steel"));
            real.start();
            verify(logger, org.mockito.Mockito.timeout(20_000)).warning(contains("could not be updated"));
            real.hint(player, "ooc", QUESTION);
            for (int i = 0; i < 2000 && sent.isEmpty(); i++) {
                Thread.sleep(5);
            }
            assertTrue(GuideCommandTest.clicks(sent.getFirst()).contains(ClickEvent.openUrl("http://localhost:1/wiki/characters#injuries")));
        }
    }

    @Test
    void chatLinesAndHelpopArePassedOnUnchanged() {
        GuideSearch receiver = mock(GuideSearch.class);
        CharacterChatEvent line = mock(CharacterChatEvent.class);
        when(line.getSender()).thenReturn(player);
        when(line.getChannel()).thenReturn("ooc");
        when(line.getMessage()).thenReturn(QUESTION);
        new GuideChatListener(receiver).onChat(line);
        verify(receiver).hint(player, "ooc", QUESTION);
        verify(line, never()).setMessage(any());
        verify(line, never()).setCancelled(true);

        GuideHelpopListener helpop = new GuideHelpopListener(receiver);
        for (String typed : List.of("/helpop where", "/essentials:HelpOp where", "/eamsg where: now", "/msg Somebody where",
                "/helpop", "/helpopx where", "/tell helpop: where", "/ where", "/: where")) {
            helpop.onCommand(new PlayerCommandPreprocessEvent(player, typed, new java.util.HashSet<>()));
        }
        verify(receiver, times(2)).hint(player, "helpop", "where");
        verify(receiver).hint(player, "helpop", "where: now");
        org.mockito.Mockito.verifyNoMoreInteractions(receiver);
    }
}
