package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import net.kyori.adventure.text.Component;
import net.tfminecraft.tfmccore.Texts;

/** /tutorial as a window: first the topics and what to try, then the stations of one topic. */
final class StationMenu extends Window {
    /** Three by three, below the button that starts. */
    private static final int[] TOPICS = {12, 13, 14, 21, 22, 23, 30, 31, 32};
    private static final int START = 4, TRY = 36, RETURN = 45, SPAWN = 49, EMPTY = 53, ROW = 9;

    private final CityMenu city;
    private final Map<Integer, Consumer<Player>> actions = new HashMap<>(), undo = new HashMap<>();

    /** The topics. */
    StationMenu(CityMenu city, Player player) {
        super(player, 6 * ROW, Texts.title("tutorial.window"));
        this.city = city;
        List<String> visited = city.visits().of(player);
        Station resume = city.course().resume(visited);
        if (resume != null) {
            add(START, Material.COMPASS, visited.isEmpty() ? Texts.item("tutorial.window-start")
                    : Texts.item("tutorial.window-continue", "station", resume.name()),
                    Texts.lore(visited.isEmpty() ? "tutorial.window-start-info" : "tutorial.window-continue-info"), closing(who -> city.go(who, resume)));
        }
        List<Course.Topic> topics = city.course().topics();
        for (int i = 0; i < Math.min(topics.size(), TOPICS.length); i++) {
            Course.Topic topic = topics.get(i);
            List<Component> lore = new ArrayList<>();
            for (Station station : topic.stations()) {
                lore.add(Texts.item(visited.contains(station.id()) ? "tutorial.window-seen" : "tutorial.window-new", "station", station.name()));
            }
            lore.add(Texts.item("tutorial.window-open"));
            add(TOPICS[i], topic.icon(), Texts.item("tutorial.window-name", "name", topic.name()), lore,
                    who -> who.openInventory(new StationMenu(city, who, topic).getInventory()));
        }
        List<Shortcut> shortcuts = city.shortcuts();
        for (int i = 0; i < Math.min(shortcuts.size(), ROW); i++) {
            Shortcut shortcut = shortcuts.get(i);
            Component name = Texts.item("tutorial.window-try", "name", shortcut.name());
            if (shortcut.page().isEmpty()) offer(TRY + i, shortcut, name, closing(who -> city.use(who, shortcut)));
            else offer(TRY + i, shortcut, name, who -> who.openInventory(new StationMenu(city, who, shortcut).getInventory()));
        }
        add(RETURN, Material.SOUL_LANTERN, Texts.item("tutorial.window-return"), Texts.lore("tutorial.window-return-info"), closing(city::giveBack));
        for (Station station : city.course().all()) {
            if (station.id().equals(CityMenu.SPAWN))
                add(SPAWN, Material.FILLED_MAP, Texts.item("tutorial.window-spawn"), Texts.lore("tutorial.window-spawn-info"),
                        closing(who -> city.go(who, station)));
        }
        add(EMPTY, Material.LAVA_BUCKET, Texts.item("tutorial.window-empty"), Texts.lore("tutorial.window-empty-info"), closing(who -> city.empty(who, false)));
    }

    /** The stations of one topic. */
    private StationMenu(CityMenu city, Player player, Course.Topic topic) {
        super(player, size(topic), Texts.title("tutorial.window-topic", "topic", topic.name()));
        this.city = city;
        List<String> visited = city.visits().of(player);
        int count = topic.stations().size();
        int first = ROW + Math.max(0, (ROW - count) / 2);
        for (int i = 0; i < count; i++) {
            Station station = topic.stations().get(i);
            List<Component> lore = new ArrayList<>(Texts.lore("tutorial.window-station", "learn", station.lesson().learn(), "do", station.lesson().make()));
            if (visited.contains(station.id())) lore.add(Texts.item("tutorial.window-visited"));
            lore.add(Texts.item("tutorial.menu-go"));
            add(first + i, station.lesson().icon(), Texts.item("tutorial.window-name", "name", station.name()), lore, closing(who -> city.go(who, station)));
        }
        add(size(topic) - ROW / 2 - 1, Material.ARROW, Texts.item("tutorial.window-back"), null, city::open);
    }

    /** What is behind a shortcut. A click leads back to the topics, so the next choice is one click away. */
    private StationMenu(CityMenu city, Player player, Shortcut page) {
        super(player, 3 * ROW, Texts.title("tutorial.window-topic", "topic", page.name()));
        this.city = city;
        int count = Math.min(page.page().size(), ROW);
        for (int i = 0; i < count; i++) {
            Shortcut shortcut = page.page().get(i);
            int slot = ROW + (ROW - count) / 2 + i;
            offer(slot, shortcut, Texts.item("tutorial.window-name", "name", shortcut.name()), who -> {
                city.use(who, shortcut);
                city.open(who);
            });
            if (!shortcut.undo().isEmpty()) undo.put(slot, who -> city.type(who, shortcut.undo()));
        }
        add(3 * ROW - ROW / 2 - 1, Material.ARROW, Texts.item("tutorial.window-back"), null, city::open);
    }

    private void offer(int slot, Shortcut shortcut, Component name, Consumer<Player> action) {
        List<Component> lore = new ArrayList<>(Texts.lore("tutorial.window-about", "about", shortcut.about()));
        lore.add(Texts.item(!shortcut.page().isEmpty() ? "tutorial.window-open" : shortcut.go().isEmpty() ? "tutorial.window-use" : "tutorial.menu-go"));
        if (!shortcut.undo().isEmpty()) lore.add(Texts.item("tutorial.window-undo"));
        add(slot, shortcut.icon(), name, lore, action);
    }

    /** An empty row, the stations, and a row to go back. */
    private static int size(Course.Topic topic) {
        return ROW * (2 + (topic.stations().size() + ROW - 1) / ROW);
    }

    /** For what doesn't open another window. */
    private static Consumer<Player> closing(Consumer<Player> action) {
        return player -> {
            player.closeInventory();
            action.accept(player);
        };
    }

    private void add(int slot, Material icon, Component name, List<Component> lore, Consumer<Player> action) {
        button(slot, icon, name, lore);
        actions.put(slot, action);
    }

    @Override
    void select(InventoryClickEvent event) {
        Consumer<Player> action = (event.isLeftClick() ? actions : undo).get(event.getRawSlot());
        if (action == null) return;
        Player player = (Player) event.getWhoClicked();
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 1f);
        // A window must not be closed or changed for another one while its click is handled
        city.later(() -> {
            if (player.getOpenInventory().getTopInventory().getHolder() != this) return;
            action.accept(player);
        });
    }
}
