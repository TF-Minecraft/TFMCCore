package net.tfminecraft.tfmccore.tutorial;

import java.util.List;
import java.util.Map;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.tfminecraft.tfmccore.Texts;

/** Finding a station and going there, and what a visitor can do besides: hand the kit back, empty the bags. */
final class CityMenu {
    static final String SPAWN = "spawn";
    private static final JoinConfiguration COMMAS = JoinConfiguration.separator(Component.text(", ", NamedTextColor.GRAY));

    private final Plugin plugin;
    private final Course course;
    private final List<Shortcut> shortcuts;
    private final Map<String, Icon> icons;
    private final Kits kits;
    private final Visits visits;
    private final Storage storage;
    private final Lobby lobby;

    /** @param icons other looks for the buttons that are always there, by their name */
    CityMenu(Plugin plugin, Course course, List<Shortcut> shortcuts, Map<String, Icon> icons, Kits kits, Visits visits, Storage storage, Lobby lobby) {
        this.plugin = plugin;
        this.course = course;
        this.shortcuts = shortcuts;
        this.icons = icons;
        this.kits = kits;
        this.visits = visits;
        this.storage = storage;
        this.lobby = lobby;
    }

    Course course() {
        return course;
    }

    List<Shortcut> shortcuts() {
        return shortcuts;
    }

    Icon icon(String button, Material otherwise) {
        return icons.getOrDefault(button, new Icon("", otherwise));
    }

    Visits visits() {
        return visits;
    }

    Storage storage() {
        return storage;
    }

    void leave(Player player) {
        lobby.send(player);
    }

    void later(Runnable work) {
        plugin.getServer().getScheduler().runTask(plugin, work);
    }

    void open(Player player) {
        player.openInventory(new StationMenu(this, player).getInventory());
    }

    /** The same as text, for the console. */
    void list(CommandSender sender) {
        Texts.send(sender, "tutorial.menu");
        for (Course.Topic topic : course.topics()) {
            Texts.send(sender, "tutorial.menu-topic", "topic", topic.name(), "stations", names(topic.stations()));
        }
    }

    /** Says hello and shows the two ways in: the route, and the menu. */
    void welcome(Player player) {
        Texts.send(player, "tutorial.welcome", "player", player.getName());
        List<String> visited = visits.of(player);
        Station resume = course.resume(visited);
        Component look = button("tutorial.welcome-look", "/tutorial");
        if (resume == null) Texts.send(player, "tutorial.welcome-done", "look", look);
        else Texts.send(player, "tutorial.welcome-ways", "start", button(visited.isEmpty() ? "tutorial.welcome-start" : "tutorial.welcome-continue",
                "/tutorial go " + resume.id(), "station", resume.name()), "look", look);
    }

    /** Straight to the station these words mean, or a list to choose from. */
    void search(Player player, String words) {
        List<Station> found = course.find(words);
        if (found.size() == 1) go(player, found.getFirst());
        else if (found.isEmpty()) Texts.send(player, "tutorial.search-nothing", "words", words, "look", button("tutorial.search-all", "/tutorial"));
        else Texts.send(player, "tutorial.search-several", "stations", names(found));
    }

    private static Component names(List<Station> stations) {
        Component hover = Texts.part("tutorial.menu-go");
        return Component.join(COMMAS, stations.stream().map(station -> Component.text(station.name(), NamedTextColor.WHITE)
                .hoverEvent(hover).clickEvent(ClickEvent.runCommand("/tutorial go " + station.id()))).toList());
    }

    private static Component button(String key, String command, Object... values) {
        return Texts.part(key, values).clickEvent(ClickEvent.runCommand(command));
    }

    /** Straight to what a shortcut is about, or its command as if the player typed it. */
    void use(Player player, Shortcut shortcut) {
        for (Station station : course.all()) {
            if (station.id().equals(shortcut.go())) go(player, station, shortcut.place().isEmpty() ? station.place() : shortcut.place());
        }
        type(player, shortcut.run());
    }

    void type(Player player, String command) {
        if (!command.isEmpty()) player.chat("/" + command); // the kits listen for what players type
    }

    void go(Player player, Station station) {
        go(player, station, station.place());
    }

    private void go(Player player, Station station, List<Float> place) {
        World city = plugin.getServer().getWorld(MapData.WORLD);
        if (city == null) {
            Texts.send(player, "tutorial.no-way");
            return;
        }
        player.teleportAsync(new Location(city, place.get(0), place.get(1), place.get(2), place.get(3), place.get(4)))
                .exceptionally(failure -> false).thenAccept(there -> {
            Texts.send(player, there ? "tutorial.arrived" : "tutorial.no-way", "station", station.name());
            if (!there) return;
            visits.add(player, station);
            if (!station.guide().isEmpty()) Texts.send(player, "tutorial.arrived-guide", "topic", station.guide());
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
