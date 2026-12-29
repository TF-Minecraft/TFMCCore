package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Which stations somebody has seen, the last one at the end. It is kept with the player, so no reset touches it. */
final class Visits {
    private static final NamespacedKey KEY = new NamespacedKey("tfmccore", "tutorial_visited");
    /** This close to where a station begins counts as being there. */
    private static final double NEAR = 8;

    private final List<Station> stations;
    /** Who was where at the last look. */
    private Map<Player, Station> last = Map.of();

    Visits(List<Station> stations) {
        this.stations = stations;
    }

    List<String> of(Player player) {
        String visited = player.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
        return visited == null || visited.isEmpty() ? List.of() : List.of(visited.split(","));
    }

    void add(Player player, Station station) {
        List<String> visited = new ArrayList<>(of(player));
        if (station.lesson().topic().isEmpty() || !visited.isEmpty() && visited.getLast().equals(station.id())) return;
        visited.remove(station.id());
        visited.add(station.id());
        player.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, String.join(",", visited));
    }

    /** Call this every few seconds. On foot a station counts at the second look, so walking past it does not. */
    void look(Collection<? extends Player> players) {
        Map<Player, Station> now = new HashMap<>();
        for (Player player : players) {
            Station here = at(player.getLocation());
            if (here == null) continue;
            if (here == last.get(player)) add(player, here);
            now.put(player, here);
        }
        last = now;
    }

    private Station at(Location at) {
        if (!at.getWorld().getName().equals(MapData.WORLD)) return null;
        return stations.stream().filter(station -> away(station, at) <= NEAR * NEAR)
                .min(Comparator.comparingDouble(station -> away(station, at))).orElse(null);
    }

    private static double away(Station station, Location at) {
        double x = station.place().get(0) - at.getX(), y = station.place().get(1) - at.getY(), z = station.place().get(2) - at.getZ();
        return x * x + y * y + z * z;
    }
}
