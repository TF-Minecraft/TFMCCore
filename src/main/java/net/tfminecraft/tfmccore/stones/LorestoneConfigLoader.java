package net.tfminecraft.tfmccore.stones;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import net.tfminecraft.tfmccore.TFMCCore;

public final class LorestoneConfigLoader {

    private LorestoneConfigLoader() {}

    public static boolean load(File file) {
        FileConfiguration config = new YamlConfiguration();
        try {
            config.load(file);
        } catch (IOException | InvalidConfigurationException ex) {
            severe("[TFMCCore] Failed to load lorestones-config.yml: " + ex.getMessage());
            return false;
        }
        LorestoneConfig.lorestonePath = config.getString("items.lorestone", LorestoneConfig.lorestonePath);
        LorestoneConfig.namestonePath = config.getString("items.namestone", LorestoneConfig.namestonePath);
        if (config.contains("settings.blacklist")) {
            LorestoneConfig.blacklist = new ArrayList<>(config.getStringList("settings.blacklist"));
        }
        LorestoneConfig.maxLength = Math.max(1, Math.min(256,
                config.getInt("settings.max-length", LorestoneConfig.maxLength)));
        LorestoneConfig.promptTimeoutSeconds = Math.max(1, Math.min(600,
                config.getInt("settings.prompt-timeout-seconds", LorestoneConfig.promptTimeoutSeconds)));
        LorestoneConfig.maxLoreLines = Math.max(1, Math.min(64,
                config.getInt("settings.max-lore-lines", LorestoneConfig.maxLoreLines)));
        if (config.contains("messages")) {
            info("lorestones-config.yml: its messages section can be removed; these texts are now in messages.yml.");
        }
        return true;
    }

    private static void info(String message) {
        TFMCCore instance = TFMCCore.getInstance();
        if (instance != null) {
            instance.getLogger().info(message);
        }
    }

    private static void severe(String message) {
        TFMCCore instance = TFMCCore.getInstance();
        if (instance != null) {
            instance.getLogger().severe(message);
        }
    }
}
