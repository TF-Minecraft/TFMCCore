package net.tfminecraft.tfmccore.guide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * Answers /guide &lt;words&gt; and questions in chat with links into the wiki. The server thread only
 * hands the text over: one background thread searches, and when its short queue is full the text is
 * dropped, so chat never waits for it.
 */
public final class GuideSearch implements AutoCloseable {

    static final int QUEUE = 64;
    private static final int RESULTS = 3;
    private static final int MAX_LENGTH = 256;
    /** The same question again this soon gets no second copy of the same link. */
    private static final long REPEAT_MILLIS = 60_000;
    private static final int REMEMBERED_PLAYERS = 500;
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private record Hint(String question, String path, long at) {}

    private final Plugin plugin;
    private final GuideConfig guide;
    private final GuideSearchConfig config;
    private final WikiIndexSource source;
    private final LongSupplier millis;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
            task -> WikiIndexSource.daemon(task, "TFMCCore guide search"));
    /** The last hint of each player. Worker thread only, as is the flag below. */
    private final Map<UUID, Hint> hints = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Hint> eldest) {
            return size() > REMEMBERED_PLAYERS;
        }
    };
    private boolean failed;

    public GuideSearch(Plugin plugin, GuideConfig guide, GuideSearchConfig config) {
        this(plugin, guide, config, new WikiIndexSource(() -> guide.baseUrl() + "/search-index.json",
                plugin.getDataFolder().toPath().resolve("wiki-search-index.json"), config, plugin.getLogger(),
                WikiIndexSource.Limits.DEFAULT), () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    GuideSearch(Plugin plugin, GuideConfig guide, GuideSearchConfig config, WikiIndexSource source, LongSupplier millis) {
        this.plugin = plugin;
        this.guide = guide;
        this.config = config;
        this.source = source;
        this.millis = millis;
    }

    public void start() {
        source.start();
    }

    /** Applies changed keywords; the index in use keeps answering until the new one is built. */
    public void reload() {
        source.reload();
    }

    @Override
    public void close() {
        worker.shutdownNow();
        source.close();
    }

    /** Privately links the player to the section that answers what they just asked in a chat channel, if one clearly does. */
    void hint(Player player, String channel, String message) {
        GuideSearchConfig.Settings settings = config.settings();
        WikiIndex index = source.index();
        if (index == null || !settings.hints() || !settings.channels().contains(channel.toLowerCase(Locale.ROOT))
                || !player.hasPermission(GuideCommand.PERMISSION)) {
            return;
        }
        UUID id = player.getUniqueId();
        submit(() -> index.answer(shortened(message))
                .filter(entry -> due(id, message, entry.path(), settings.cooldownMillis()))
                .ifPresent(entry -> send(player, List.of(line(settings, "hint", entry, "")))));
    }

    /** Sends the best sections for the words; false when it cannot search right now. */
    public boolean search(CommandSender sender, String words) {
        WikiIndex index = source.index();
        return index != null && submit(() -> send(sender, results(index, shortened(words))));
    }

    private List<Component> results(WikiIndex index, String words) {
        GuideSearchConfig.Settings settings = config.settings();
        List<WikiIndex.Entry> found = index.search(words, RESULTS);
        WikiIndex.Entry overview = new WikiIndex.Entry("", "");
        if (found.isEmpty()) {
            return List.of(line(settings, "no-results", overview, words));
        }
        List<Component> lines = new ArrayList<>();
        lines.add(line(settings, "results", overview, words));
        found.forEach(entry -> lines.add(line(settings, "result", entry, words)));
        return lines;
    }

    private boolean due(UUID player, String question, String path, long cooldown) {
        long now = millis.getAsLong();
        Hint last = hints.get(player);
        if (last != null) {
            boolean repeated = last.path.equals(path) && last.question.equalsIgnoreCase(question);
            if (now - last.at < (repeated ? Math.max(cooldown, REPEAT_MILLIS) : cooldown)) {
                return false;
            }
        }
        hints.remove(player);
        hints.put(player, new Hint(question, path, now));
        return true;
    }

    private boolean submit(Runnable search) {
        try {
            worker.execute(() -> {
                try {
                    search.run();
                } catch (RuntimeException problem) {
                    if (!failed && !worker.isShutdown()) {
                        plugin.getLogger().warning("A guide search failed; further failures are not logged: " + problem);
                    }
                    failed = true;
                }
            });
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        }
    }

    /** On the server thread a tick later, so a hint follows the chat line it is about. */
    private void send(CommandSender receiver, List<Component> lines) {
        plugin.getServer().getScheduler().runTask(plugin, () -> lines.forEach(receiver::sendMessage));
    }

    /** Titles and typed words are inserted as plain text, and links always start with the wiki's address. */
    private Component line(GuideSearchConfig.Settings settings, String key, WikiIndex.Entry entry, String query) {
        String url = guide.baseUrl() + entry.path();
        TagResolver fields = TagResolver.resolver(Placeholder.unparsed("title", entry.title()),
                Placeholder.unparsed("url", url), Placeholder.unparsed("query", query));
        return MINI.deserialize(settings.message(key), fields, TagResolver.resolver("open", Tag.styling(
                ClickEvent.openUrl(url), HoverEvent.showText(MINI.deserialize(settings.message("link-hover"), fields)))));
    }

    private static String shortened(String text) {
        return text.substring(0, Math.min(text.length(), MAX_LENGTH));
    }
}
