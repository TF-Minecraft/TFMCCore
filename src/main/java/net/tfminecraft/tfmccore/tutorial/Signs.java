package net.tfminecraft.tfmccore.tutorial;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

import net.kyori.adventure.text.Component;
import net.tfminecraft.tfmccore.Texts;

/**
 * Where a station ends, two lines to right-click: the next station, and all tutorials. At the end of a topic only the
 * second, and where the first topic ends also the way back to the Lobby. They are never saved, and never load a chunk
 * to be there.
 */
final class Signs implements Listener {
    /** About 13 blocks: nobody needs them from another station. */
    private static final float RANGE = 0.2f;
    private static final float WIDTH = 1.6f;
    /** Two lines of text, and one. */
    private static final float HIGH = 0.55f, LOW = 0.3f;

    private final CityMenu city;
    private final Map<Station, List<Entity>> placed = new LinkedHashMap<>();
    private final Map<Entity, Consumer<Player>> clicks = new HashMap<>();

    Signs(CityMenu city) {
        this.city = city;
        for (Station station : city.course().all()) if (!station.lesson().end().isEmpty()) placed.put(station, List.of());
    }

    /** Call this every few seconds: they are gone when their chunk was. */
    void look(World world) {
        if (world == null) return;
        placed.replaceAll((station, parts) -> {
            List<Double> end = station.lesson().end();
            Location at = new Location(world, end.get(0), end.get(1), end.get(2));
            if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                    || !parts.isEmpty() && parts.stream().allMatch(Entity::isValid)) return parts;
            remove(parts);
            return place(world, station, at);
        });
    }

    private List<Entity> place(World world, Station station, Location at) {
        Station next = city.course().next(station);
        if (city.course().endsRoute(station)) {
            Location above = at.clone().add(0, LOW, 0);
            return List.of(text(world, above, Texts.part("tutorial.sign-enough")), box(world, station, above, HIGH, city::open),
                    text(world, at, Texts.part("tutorial.sign-lobby")), box(world, station, at, LOW, city::leave));
        }
        if (next == null) {
            return List.of(text(world, at, Texts.part("tutorial.sign-topics")), box(world, station, at, HIGH, city::open));
        }
        Location above = at.clone().add(0, LOW, 0);
        return List.of(text(world, above, Texts.part("tutorial.sign-next", "station", next.name())),
                box(world, station, above, HIGH, player -> city.go(player, next)), text(world, at, Texts.part("tutorial.sign-all")), box(world, station, at, LOW, city::open));
    }

    private static Entity text(World world, Location at, Component text) {
        return world.spawn(at, TextDisplay.class, line -> {
            line.setPersistent(false);
            line.setBillboard(Display.Billboard.CENTER);
            line.setViewRange(RANGE);
            line.text(text);
        });
    }

    /** Whoever came here on foot was here too, so every click counts the station as visited. */
    private Entity box(World world, Station station, Location at, float height, Consumer<Player> click) {
        Entity box = world.spawn(at, Interaction.class, area -> {
            area.setPersistent(false);
            area.setInteractionWidth(WIDTH);
            area.setInteractionHeight(height);
            area.setResponsive(true);
        });
        clicks.put(box, player -> {
            city.visits().add(player, station);
            click.accept(player);
        });
        return box;
    }

    @EventHandler
    public void onClick(PlayerInteractEntityEvent event) {
        Consumer<Player> click = clicks.get(event.getRightClicked());
        if (click == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) click.accept(event.getPlayer());
    }

    private void remove(List<Entity> parts) {
        parts.forEach(part -> {
            clicks.remove(part);
            part.remove();
        });
    }

    void close() {
        placed.replaceAll((station, parts) -> {
            remove(parts);
            return List.of();
        });
    }
}
