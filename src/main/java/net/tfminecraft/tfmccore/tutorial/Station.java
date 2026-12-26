package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;

/**
 * One tutorial in the city, from {@code tutorial.yml}.
 *
 * @param place where visitors arrive: x, y, z, yaw and pitch
 * @param leave parts of the station that only the restart puts back
 * @param checked the plugins it teaches, with the version its texts were last checked against
 */
record Station(String id, String name, String area, List<Float> place, Box borders, List<Box> leave,
        Map<String, String> checked) {

    static List<Station> all(ConfigurationSection config, Logger logger) {
        List<Station> stations = new ArrayList<>();
        ConfigurationSection all = config.getConfigurationSection("stations");
        if (all == null) return stations;
        for (String id : all.getKeys(false)) {
            try {
                stations.add(read(id, all.getConfigurationSection(id)));
            } catch (RuntimeException wrong) {
                logger.warning(TutorialServer.CONFIG + ": station " + id + " is left out: " + wrong.getMessage());
            }
        }
        return stations;
    }

    private static Station read(String id, ConfigurationSection config) {
        List<Float> place = config.getFloatList("place");
        if (place.size() != 5) throw new IllegalArgumentException("place needs x, y, z, yaw and pitch");
        Map<String, String> checked = new LinkedHashMap<>();
        ConfigurationSection plugins = config.getConfigurationSection("checked");
        if (plugins != null) for (String plugin : plugins.getKeys(false)) checked.put(plugin, plugins.getString(plugin));
        return new Station(id, config.getString("name", id), config.getString("area", ""), place,
                Box.parse(config.getString("borders", "")), config.getStringList("leave").stream().map(Box::parse).toList(),
                checked);
    }

    boolean contains(double x, double y, double z) {
        return borders.contains(x, y, z);
    }

    boolean leaves(int x, int y, int z) {
        return leave.stream().anyMatch(box -> box.contains(x, y, z));
    }
}
