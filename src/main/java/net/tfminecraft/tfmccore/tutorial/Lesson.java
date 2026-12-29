package net.tfminecraft.tfmccore.tutorial;

import java.util.List;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/**
 * How visitors find a station and what they see of it before they go.
 *
 * @param topic the topic it is listed under; without one only /tutorial go and the search know it
 * @param learn what it teaches, one line
 * @param make what visitors do or make there, one line
 * @param search more words to find it by
 * @param end x, y and z of the lines to click at its last step; empty for none
 */
record Lesson(String topic, Material icon, String learn, String make, List<String> search, List<Double> end) {
    static final Lesson NONE = new Lesson("", Material.BOOK, "", "", List.of(), List.of());

    static Lesson read(ConfigurationSection config) {
        List<Double> end = config.getDoubleList("end");
        if (!end.isEmpty() && end.size() != 3) throw new IllegalArgumentException("end needs x, y and z");
        return new Lesson(config.getString("topic", ""), icon(config), config.getString("learn", ""), config.getString("do", ""),
                config.getStringList("search"), end);
    }

    static Material icon(ConfigurationSection config) {
        Material icon = Material.matchMaterial(config.getString("icon", ""));
        return icon == null ? Material.BOOK : icon;
    }
}
