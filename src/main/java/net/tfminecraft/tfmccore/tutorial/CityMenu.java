package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.tfminecraft.tfmccore.Texts;

/** The list of stations in chat, by area, and what a visitor can do besides: go there, hand the kit back, empty the bags. */
final class CityMenu {
    private final Server server;
    private final List<Station> stations;
    private final Kits kits;

    CityMenu(Server server, List<Station> stations, Kits kits) {
        this.server = server;
        this.stations = stations;
        this.kits = kits;
    }

    List<Station> all() {
        return stations;
    }

    void show(CommandSender sender) {
        Component hover = Texts.part("tutorial.menu-go");
        Map<String, List<Component>> areas = new LinkedHashMap<>();
        for (Station station : stations) {
            Component name = Component.text(station.name(), NamedTextColor.WHITE).hoverEvent(hover)
                    .clickEvent(ClickEvent.runCommand("/tutorial go " + station.id()));
            areas.computeIfAbsent(station.area(), area -> new ArrayList<>()).add(name);
        }
        Texts.send(sender, "tutorial.menu");
        JoinConfiguration commas = JoinConfiguration.separator(Component.text(", ", NamedTextColor.GRAY));
        areas.forEach((area, names) -> Texts.send(sender, "tutorial.menu-area", "area", area, "stations", Component.join(commas, names)));
        Texts.send(sender, "tutorial.menu-bags", "return", button("tutorial.menu-return", "/tutorial return"),
                "empty", button("tutorial.menu-empty", "/tutorial empty"));
    }

    private static Component button(String key, String command) {
        return Texts.part(key).clickEvent(ClickEvent.runCommand(command));
    }

    void go(Player player, Station station) {
        World city = server.getWorld(MapData.WORLD);
        if (city == null) {
            Texts.send(player, "tutorial.no-way");
            return;
        }
        List<Float> place = station.place();
        player.teleportAsync(new Location(city, place.get(0), place.get(1), place.get(2), place.get(3), place.get(4)))
                .exceptionally(failure -> false).thenAccept(there -> {
            Texts.send(player, there ? "tutorial.arrived" : "tutorial.no-way", "station", station.name());
            if (there && !station.guide().isEmpty()) Texts.send(player, "tutorial.arrived-guide", "topic", station.guide());
        });
    }

    void giveBack(Player player) {
        Texts.send(player, kits.takeBack(player, lent -> true) ? "tutorial.kit-back" : "tutorial.kit-nothing");
    }

    void empty(Player player, boolean confirmed) {
        if (!confirmed) {
            Texts.send(player, "tutorial.empty-confirm", "confirm", button("tutorial.empty-yes", "/tutorial empty confirm"));
            return;
        }
        player.getInventory().clear();
        Inventory open = player.getOpenInventory().getTopInventory();
        if (open instanceof CraftingInventory grid && grid.getHolder() == player && grid.getMatrix().length == 4) open.clear();
        player.setItemOnCursor(null);
        Texts.send(player, "tutorial.emptied");
    }
}
