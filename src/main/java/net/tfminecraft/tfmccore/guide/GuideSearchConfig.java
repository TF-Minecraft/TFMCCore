package net.tfminecraft.tfmccore.guide;

import java.io.File;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** The automatic hints, their messages and the words players use for each wiki section, read from guide-search.yml. */
public final class GuideSearchConfig {

    /** One read of the file; it never changes, so any thread can use it. */
    record Settings(boolean hints, Set<String> channels, long cooldownMillis, Map<String, String> messages,
            Map<String, List<String>> keywords, List<String> unanswered) {

        String message(String key) {
            return messages.getOrDefault(key, DEFAULT_MESSAGES.get(key));
        }
    }

    private static final Logger LOGGER = Logger.getLogger("TFMCCore");
    private static final Map<String, String> DEFAULT_MESSAGES = Map.of(
            "hint", "<#C9A24F><b>TIP:</b></#C9A24F> <#AAAAAA>The guide may answer that: <open><#C9A24F><u><title></u></#C9A24F></open>",
            "results", "<#C9A24F><b>Gameplay Guide</b></#C9A24F> <#555555>|</#555555> <#AAAAAA>Results for <#FFFFFF><query></#FFFFFF>",
            "result", "<#555555>■</#555555> <open><#C9A24F><u><title></u></#C9A24F></open>",
            "link-hover", "<#28ED70>Click to open</#28ED70> <#7A7A7A><url>",
            "no-results", "<#AAAAAA>Nothing in the guide matches <#FFFFFF><query></#FFFFFF>. <open><#C9A24F><u>Open the guide</u></#C9A24F></open>");

    private volatile Settings settings = parse(new YamlConfiguration());

    /** Reads the file; one that cannot be read changes nothing. */
    public boolean load(File file) {
        YamlConfiguration loaded = new YamlConfiguration();
        try {
            loaded.load(file);
        } catch (Exception e) {
            LOGGER.warning("Failed to load " + file.getName() + ": " + e.getMessage());
            return false;
        }
        settings = parse(loaded);
        return true;
    }

    void loadFromString(String yaml) throws InvalidConfigurationException {
        YamlConfiguration loaded = new YamlConfiguration();
        loaded.loadFromString(yaml);
        settings = parse(loaded);
    }

    Settings settings() {
        return settings;
    }

    private static Settings parse(YamlConfiguration loaded) {
        Set<String> channels = new HashSet<>();
        loaded.getStringList("hints.channels").forEach(channel -> channels.add(channel.toLowerCase(Locale.ROOT)));
        Map<String, String> messages = new LinkedHashMap<>();
        for (String key : DEFAULT_MESSAGES.keySet()) {
            String text = loaded.getString("messages." + key);
            if (text != null) {
                messages.put(key, text);
            }
        }
        Map<String, List<String>> keywords = new LinkedHashMap<>();
        ConfigurationSection section = loaded.getConfigurationSection("keywords");
        if (section != null) {
            section.getKeys(false).forEach(path -> keywords.put(path, section.getStringList(path)));
        }
        return new Settings(loaded.getBoolean("hints.enabled", false), channels,
                Math.max(0, loaded.getLong("hints.cooldown-seconds", 3)) * 1000, messages, keywords,
                loaded.getStringList("unanswered"));
    }
}
