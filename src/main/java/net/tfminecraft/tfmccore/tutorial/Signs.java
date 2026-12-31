package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.bukkit.FluidCollisionMode;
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
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tfmccore.Texts;

/**
 * Where a station ends, what to right-click there: the next station, and all tutorials. At the end of a topic only the
 * second, and where the first topic ends also the way back to the Lobby. They are never saved, and never load a chunk
 * to be there.
 *
 * <p>All choices of a station are one text, which every client turns towards its own player. So a click is only as good
 * as the line somebody looks at: what is under the crosshair is worked out from where they stand and look. The entity
 * that takes the clicks is only there for a player who looks at the text, or it would keep them from using what is
 * around it.
 */
final class Signs implements Listener {
    /** From here on the texts of the stations show too. A distance for the client would depend on each player's settings. */
    static final double RANGE = 12;
    /** Nobody clicks from further away. */
    private static final double REACH = 7;
    /** How high a line of text is, and at most how wide one letter: bold ones are wider. */
    private static final double LINE = 0.25, LETTER = 0.16;
    /** This far beside the text still counts. */
    private static final double SPARE = 0.15;

    private record Choice(Component text, Consumer<Player> click) {}

    /** {@code choices} from the top down, with an empty line in between. */
    private record Board(Station station, Location at, List<Choice> choices, TextDisplay text, Interaction area) {
        boolean stands() {
            return text.isValid() && area.isValid();
        }

        void remove() {
            text.remove();
            area.remove();
        }
    }

    private final Plugin plugin;
    private final CityMenu city;
    /** No board while the chunk is not loaded. */
    private final Map<Station, Board> boards = new LinkedHashMap<>();

    Signs(Plugin plugin, CityMenu city) {
        this.plugin = plugin;
        this.city = city;
        for (Station station : city.course().all()) if (!station.lesson().end().isEmpty()) boards.put(station, null);
    }

    /** Call this every few seconds: they are gone when their chunk was. */
    void look(World world) {
        if (world == null) return;
        boards.replaceAll((station, board) -> {
            List<Double> end = station.lesson().end();
            Location at = new Location(world, end.get(0), end.get(1), end.get(2));
            if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4) || board != null && board.stands()) return board;
            if (board != null) board.remove();
            return place(world, station, at);
        });
    }

    private Board place(World world, Station station, Location at) {
        List<Choice> choices = choices(station);
        Component text = Component.join(JoinConfiguration.separator(Component.text("\n\n")),
                choices.stream().map(Choice::text).toList());
        double width = choices.stream().mapToDouble(choice -> width(choice.text())).max().orElseThrow();
        return new Board(station, at, choices, world.spawn(at, TextDisplay.class, lines -> {
            hide(lines);
            lines.setBillboard(Display.Billboard.CENTER);
            lines.setLineWidth(1000);
            lines.text(text);
        }), world.spawn(at.clone().subtract(0, SPARE, 0), Interaction.class, area -> {
            hide(area);
            area.setInteractionWidth((float) (width + 2 * SPARE));
            area.setInteractionHeight((float) (rows(choices) * LINE + 2 * SPARE));
            area.setResponsive(true);
        }));
    }

    private static void hide(Entity entity) {
        entity.setPersistent(false);
        entity.setVisibleByDefault(false);
    }

    private List<Choice> choices(Station station) {
        Station next = city.course().next(station);
        if (city.course().endsRoute(station)) return List.of(new Choice(Texts.part("tutorial.sign-enough"), city::open),
                new Choice(Texts.part("tutorial.sign-lobby"), city::leave));
        if (next == null) return List.of(new Choice(Texts.part("tutorial.sign-topics"), city::open));
        return List.of(new Choice(Texts.part("tutorial.sign-next", "station", next.name()), player -> city.go(player, next)),
                new Choice(Texts.part("tutorial.sign-all"), city::open));
    }

    /** Call this several times per second. */
    void follow(Collection<? extends Player> players) {
        List<Board> standing = boards.values().stream().filter(board -> board != null && board.stands()).toList();
        for (Player player : players) {
            Location at = player.getLocation();
            for (Board board : standing) {
                double away = at.getWorld().equals(board.at().getWorld()) ? at.distance(board.at()) : Double.MAX_VALUE;
                show(player, board.text(), away <= RANGE);
                show(player, board.area(), away <= REACH && aimed(player, board) != null && inSight(player, board));
            }
        }
    }

    private void show(Player player, Entity entity, boolean visible) {
        if (player.canSee(entity) == visible) return;
        if (visible) player.showEntity(plugin, entity);
        else player.hideEntity(plugin, entity);
    }

    /** What stands in front of the text is what they mean to click. */
    private static boolean inSight(Player player, Board board) {
        Location eye = player.getEyeLocation();
        Vector look = eye.getDirection();
        double away = board.at().toVector().subtract(eye.toVector()).dot(look);
        return away > 0 && board.at().getWorld().rayTraceBlocks(eye, look, away, FluidCollisionMode.NEVER, true) == null;
    }

    /** The choice under the crosshair, or null when it is beside the text. */
    private static Choice aimed(Player player, Board board) {
        Location eye = player.getEyeLocation();
        Vector look = eye.getDirection();
        // The client turns the text parallel to the screen, around the middle of its lower edge
        double yaw = Math.toRadians(eye.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector up = right.getCrossProduct(look);
        Vector way = board.at().toVector().subtract(eye.toVector());
        double away = way.dot(look);
        if (away <= 0) return null;
        Vector hit = look.clone().multiply(away).subtract(way);
        List<Choice> choices = board.choices();
        double height = hit.dot(up), top = rows(choices) * LINE;
        if (height < -SPARE || height > top + SPARE) return null;
        for (int i = choices.size() - 1; i > 0; i--) {
            height -= (lines(choices.get(i).text()) + 0.5) * LINE;
            if (height < 0) return beside(hit.dot(right), choices.get(i));
            height -= 0.5 * LINE;
        }
        return beside(hit.dot(right), choices.getFirst());
    }

    private static Choice beside(double middle, Choice choice) {
        return Math.abs(middle) <= width(choice.text()) / 2 + SPARE ? choice : null;
    }

    private static int rows(List<Choice> choices) {
        return choices.stream().mapToInt(choice -> lines(choice.text())).sum() + choices.size() - 1;
    }

    private static int lines(Component text) {
        return plain(text).split("\n", -1).length;
    }

    private static double width(Component text) {
        return List.of(plain(text).split("\n", -1)).stream().mapToInt(String::length).max().orElseThrow() * LETTER;
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    @EventHandler
    public void onClick(PlayerInteractEntityEvent event) {
        for (Board board : new ArrayList<>(boards.values())) {
            if (board == null || !event.getRightClicked().equals(board.area())) continue;
            event.setCancelled(true);
            if (event.getHand() != EquipmentSlot.HAND) return;
            Player player = event.getPlayer();
            Choice choice = aimed(player, board);
            if (choice == null) return;
            // Whoever came here on foot was here too
            city.visits().add(player, board.station());
            choice.click().accept(player);
            return;
        }
    }

    void close() {
        boards.replaceAll((station, board) -> {
            if (board != null) board.remove();
            return null;
        });
    }
}
