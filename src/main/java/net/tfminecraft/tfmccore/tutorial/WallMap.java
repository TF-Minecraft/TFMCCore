package net.tfminecraft.tfmccore.tutorial;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiConsumer;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapFont;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.map.MinecraftFont;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * The map of the city on the wall at spawn. The frames hold ordinary maps of the land; this draws the stations over
 * them, from the same list everything else uses. A click on a station goes there. One block of the city is one pixel.
 */
final class WallMap implements Listener {
    private static final int TILE = 128;
    private static final int MARKER = 3;
    private static final int HEIGHT = 12;
    private static final int ROUNDS = 30;
    private static final int ORDERS = 12;
    private static final int REACH = 9;
    private static final Color BOX = new Color(24, 24, 32);
    /** Uniform TFMC gold for all markers, connector lines and label borders. */
    private static final Color GOLD = new Color(201, 162, 79);

    private record Label(Station station, Point marker, Rectangle name) {}

    /** Draws one frame's part, once: a map keeps what was drawn on it. */
    private static final class Tile extends MapRenderer {
        private final BufferedImage part;
        private boolean drawn;

        Tile(BufferedImage part) {
            this.part = part;
        }

        @Override
        public void render(MapView map, MapCanvas canvas, Player player) {
            if (drawn) return;
            drawn = true;
            for (int x = 0; x < TILE; x++) {
                for (int y = 0; y < TILE; y++) {
                    int colour = part.getRGB(x, y);
                    if (colour != 0) canvas.setPixelColor(x, y, new Color(colour));
                }
            }
        }
    }

    private final Box frames;
    private final int west;
    private final int north;
    private final BufferedImage image;
    private final List<Label> labels = new ArrayList<>();
    private final BiConsumer<Player, Station> go;

    /** @param config {@code frames}: the wall's frames, lower corner then upper corner, facing south; {@code corner}: x and z of the map's top left corner */
    WallMap(ConfigurationSection config, List<Station> stations, BiConsumer<Player, Station> go) {
        this.frames = Box.parse(config.getString("frames", ""));
        this.west = config.getIntegerList("corner").getFirst();
        this.north = config.getIntegerList("corner").getLast();
        this.go = go;
        this.image = new BufferedImage(frames.width() * TILE, frames.height() * TILE, BufferedImage.TYPE_INT_ARGB);
        draw(stations);
    }

    BufferedImage image() {
        return image;
    }

    // ---- drawing ----

    private void draw(List<Station> stations) {
        Graphics2D pen = image.createGraphics();
        for (Station station : stations) {
            Point at = new Point(Math.round(station.place().get(0)) - west, Math.round(station.place().get(2)) - north);
            labels.add(new Label(station, at, new Rectangle()));
        }
        arrange();
        for (Color colour : List.of(BOX, GOLD)) {
            pen.setColor(colour);
            pen.setStroke(new BasicStroke(colour == BOX ? 3 : 1)); // a dark edge, so the line shows on any ground
            for (Label label : labels) {
                Point end = end(label.marker(), label.name());
                pen.drawLine(label.marker().x, label.marker().y, end.x, end.y);
            }
        }
        for (Label label : labels) {
            pen.setColor(Color.WHITE);
            pen.fillOval(label.marker().x - MARKER, label.marker().y - MARKER, 2 * MARKER + 1, 2 * MARKER + 1);
            pen.setColor(GOLD);
            pen.fillOval(label.marker().x - MARKER + 1, label.marker().y - MARKER + 1, 2 * MARKER - 1, 2 * MARKER - 1);
        }
        for (Label label : labels) sign(pen, label.name(), label.station().name());
        pen.dispose();
    }

    /**
     * Gives every name a place of its own: near its marker, with a line that crosses no other line, name or marker. Each
     * name in turn takes the best place the others leave it, until nobody moves any more. Who goes first matters in the
     * crowded parts, so a few orders are tried, the same ones at every start, and the best result stays.
     */
    private void arrange() {
        Map<Label, List<Rectangle>> places = new IdentityHashMap<>();
        for (Label label : labels) places.put(label, places(label.marker(), width(label.station().name()) + 5));
        List<Label> order = new ArrayList<>(labels);
        List<Rectangle> best = List.of();
        double least = Double.MAX_VALUE;
        Random random = new Random(1);
        for (int i = 0; i < ORDERS; i++) {
            settle(order, places);
            double trouble = labels.stream().mapToDouble(label -> trouble(label, label.name())).sum();
            if (trouble < least) {
                least = trouble;
                best = labels.stream().map(label -> label.name().getBounds()).toList();
            }
            Collections.shuffle(order, random);
        }
        for (int i = 0; i < labels.size(); i++) labels.get(i).name().setBounds(best.get(i));
    }

    private void settle(List<Label> order, Map<Label, List<Rectangle>> places) {
        for (Label label : order) label.name().setBounds(places.get(label).getFirst());
        boolean moved = true;
        for (int round = 0; moved && round < ROUNDS; round++) {
            moved = false;
            for (Label label : order) {
                Rectangle best = label.name().getBounds();
                double least = trouble(label, best);
                for (Rectangle place : places.get(label)) {
                    if (label.marker().distance(end(label.marker(), place)) >= least) continue; // the distance alone is worse
                    double trouble = trouble(label, place);
                    if (trouble < least) {
                        least = trouble;
                        best = place;
                    }
                }
                moved |= !best.equals(label.name());
                label.name().setBounds(best);
            }
        }
    }

    /** The places around a marker inside the map, the nearest ones first. */
    private List<Rectangle> places(Point at, int width) {
        Rectangle whole = new Rectangle(2, 2, image.getWidth() - 4, image.getHeight() - 4);
        List<Rectangle> places = new ArrayList<>();
        for (int away = MARKER + 3; away < 100; away += 4) {
            for (int side = 0; side < 360; side += 15) {
                double x = Math.cos(Math.toRadians(side));
                double y = Math.sin(Math.toRadians(side));
                Rectangle name = new Rectangle((int) Math.round(at.x + x * (away + width / 2.0) - width / 2.0),
                        (int) Math.round(at.y + y * (away + HEIGHT / 2.0) - HEIGHT / 2.0), width, HEIGHT);
                if (whole.contains(name)) places.add(name);
            }
        }
        if (places.isEmpty()) places.add(new Rectangle(Math.max(whole.x, Math.min(at.x + MARKER + 3, whole.x + whole.width - width)),
                Math.max(whole.y, Math.min(at.y - HEIGHT / 2, whole.y + whole.height - HEIGHT)), width, HEIGHT));
        return places;
    }

    /** How bad this place is for a name: its distance, and much more for everything it gets mixed up with. */
    private double trouble(Label label, Rectangle place) {
        Point from = label.marker(), to = end(from, place);
        Rectangle room = new Rectangle(place.x - 1, place.y - 1, place.width + 2, place.height + 2);
        double trouble = from.distance(to) + from.distanceSq(to) / 10;
        for (Label other : labels) {
            Point marker = other.marker();
            if (room.intersects(marker.x - MARKER, marker.y - MARKER, 2 * MARKER + 1, 2 * MARKER + 1)) trouble += 400;
            if (other == label) continue;
            Point end = end(marker, other.name());
            if (room.intersects(other.name())) trouble += 1000;
            if (other.name().intersectsLine(from.x, from.y, to.x, to.y)) trouble += 300;
            if (room.intersectsLine(marker.x, marker.y, end.x, end.y)) trouble += 300;
            if (Line2D.linesIntersect(from.x, from.y, to.x, to.y, marker.x, marker.y, end.x, end.y)) trouble += 200;
            if (Line2D.ptSegDist(from.x, from.y, to.x, to.y, marker.x, marker.y) <= MARKER + 2) trouble += 200;
            if (Line2D.ptSegDist(marker.x, marker.y, end.x, end.y, from.x, from.y) <= MARKER + 2) trouble += 200;
        }
        return trouble;
    }

    /** Where the line from a marker meets its name. */
    private static Point end(Point marker, Rectangle name) {
        return new Point(Math.max(name.x, Math.min(marker.x, name.x + name.width - 1)), Math.max(name.y, Math.min(marker.y, name.y + name.height - 1)));
    }

    private void sign(Graphics2D pen, Rectangle box, String name) {
        pen.setColor(BOX);
        pen.fill(box);
        pen.setColor(GOLD);
        pen.drawRect(box.x, box.y, box.width - 1, box.height - 1);
        text(name, box.x + 3, box.y + 2);
    }

    private static int width(String text) {
        return MinecraftFont.Font.getWidth(text); // with the gaps between the letters
    }

    /** The game's own letters: a server has no fonts installed. */
    private void text(String text, int x, int y) {
        for (char letter : text.toCharArray()) {
            MapFont.CharacterSprite sprite = MinecraftFont.Font.getChar(letter);
            for (int row = 0; row < sprite.getHeight(); row++) {
                for (int column = 0; column < sprite.getWidth(); column++) {
                    int px = x + column, py = y + row;
                    if (px >= 0 && py >= 0 && px < image.getWidth() && py < image.getHeight() && sprite.get(row, column))
                        image.setRGB(px, py, Color.WHITE.getRGB());
                }
            }
            x += sprite.getWidth() + 1;
        }
    }

    // ---- the wall ----

    /** Call this every few seconds: frames come and go with their chunk. */
    void look(World world) {
        if (world == null || !world.isChunkLoaded(frames.x0() >> 4, frames.z0() >> 4)) return;
        BoundingBox wall = new BoundingBox(frames.x0(), frames.y0(), frames.z0(), frames.x1() + 1, frames.y1() + 1, frames.z1() + 1);
        for (Entity entity : world.getNearbyEntities(wall, ItemFrame.class::isInstance)) {
            Location at = entity.getLocation();
            if (!(((ItemFrame) entity).getItem().getItemMeta() instanceof MapMeta map) || map.getMapView() == null
                    || map.getMapView().getRenderers().stream().anyMatch(Tile.class::isInstance)) continue;
            MapView view = map.getMapView();
            for (MapRenderer existing : List.copyOf(view.getRenderers())) {
                view.removeRenderer(existing);
                view.addRenderer(new MapRenderer(existing.isContextual()) {
                    @Override
                    public void render(MapView m, MapCanvas canvas, Player player) {
                        existing.render(m, canvas, player);
                        canvas.setCursors(new MapCursorCollection());
                    }
                });
            }
            view.setTrackingPosition(false);
            view.setUnlimitedTracking(false);
            view.addRenderer(new Tile(image.getSubimage((at.getBlockX() - frames.x0()) * TILE,
                    (frames.y1() - at.getBlockY()) * TILE, TILE, TILE)));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEntityEvent event) {
        Location frame = event.getRightClicked().getLocation();
        if (!(event.getRightClicked() instanceof ItemFrame) || !frame.getWorld().getName().equals(MapData.WORLD)
                || !frames.contains(frame.getX(), frame.getY(), frame.getZ())) return;
        event.setCancelled(true);
        Location eye = event.getPlayer().getEyeLocation();
        Vector look = eye.getDirection();
        double far = (frame.getZ() - eye.getZ()) / look.getZ();
        Station station = at((int) ((eye.getX() + look.getX() * far - frames.x0()) * TILE),
                (int) ((frames.y1() + 1 - eye.getY() - look.getY() * far) * TILE));
        if (station != null) go.accept(event.getPlayer(), station);
    }

    /** The station whose name or marker is at this pixel, or null. */
    Station at(int x, int y) {
        for (Label label : labels.reversed()) if (label.name().contains(x, y)) return label.station();
        return labels.stream().filter(label -> label.marker().distance(x, y) <= REACH)
                .min((one, other) -> Double.compare(one.marker().distance(x, y), other.marker().distance(x, y)))
                .map(Label::station).orElse(null);
    }
}
