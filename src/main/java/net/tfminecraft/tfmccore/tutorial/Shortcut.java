package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/**
 * One way to try something without a lesson, from {@code try} in {@code tutorial.yml}.
 *
 * @param about one line about it
 * @param go the station it leads to, may be empty
 * @param place where to arrive there instead of where the station begins, may be empty
 * @param run what the player says or types on a click, may be empty
 * @param undo the same for a right-click, may be empty
 * @param page more of them behind this one, instead of all that
 */
record Shortcut(String name, Icon icon, String about, String go, List<Float> place, String run, String undo, List<Shortcut> page) {

    /** @param config a name for each; may be null */
    static List<Shortcut> all(ConfigurationSection config) {
        List<Shortcut> all = new ArrayList<>();
        if (config == null) return all;
        for (String id : config.getKeys(false)) {
            ConfigurationSection one = config.getConfigurationSection(id);
            if (one == null) continue;
            List<Float> place = one.getFloatList("place");
            all.add(new Shortcut(one.getString("name", id), Icon.read(one, Material.BOOK), one.getString("about", ""), one.getString("go", ""),
                    place.size() == 5 ? place : List.of(), one.getString("run", ""), one.getString("undo", ""),
                    all(one.getConfigurationSection("page"))));
        }
        return all;
    }
}
