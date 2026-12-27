package net.tfminecraft.tfmccore.tutorial;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    private static final int MARKER = 4;
    private static final int REACH = 9;
    private static final Color BOX = new Color(24, 24, 32);
    /** Colours that stand out on sea, sand and grass, one per area. */
    private static final List<Color> AREAS = List.of(new Color(230, 60, 60), new Color(80, 200, 255), new Color(255, 170, 40),
            new Color(200, 90, 230), new Color(250, 230, 60), new Color(255, 130, 170), new Color(90, 230, 120));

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
        Map<String, Color> areas = new LinkedHashMap<>();
        for (String area : new LinkedHashSet<>(stations.stream().map(Station::area).toList())) {
            areas.put(area, AREAS.get(areas.size() % AREAS.size()));
        }
        Graphics2D pen = image.createGraphics();
        List<Rectangle> taken = new ArrayList<>();
        taken.add(legend(pen, areas));
        for (Station station : stations) {
            Point at = new Point(Math.round(station.place().get(0)) - west, Math.round(station.place().get(2)) - north);
            taken.add(new Rectangle(at.x - MARKER, at.y - MARKER, 2 * MARKER + 1, 2 * MARKER + 1));
            labels.add(new Label(station, at, new Rectangle()));
        }
        for (Label label : labels) {
            label.name().setBounds(free(label.marker(), width(label.station().name()) + 5, taken));
            taken.add(new Rectangle(label.name()));
            pen.setColor(areas.get(label.station().area()));
            pen.drawLine(label.marker().x, label.marker().y, (int) label.name().getCenterX(), (int) label.name().getCenterY());
        }
        for (Label label : labels) {
            Color colour = areas.get(label.station().area());
            pen.setColor(Color.WHITE);
            pen.fillOval(label.marker().x - MARKER, label.marker().y - MARKER, 2 * MARKER + 1, 2 * MARKER + 1);
            pen.setColor(colour);
            pen.fillOval(label.marker().x - MARKER + 1, label.marker().y - MARKER + 1, 2 * MARKER - 1, 2 * MARKER - 1);
            sign(pen, label.name(), label.station().name(), colour);
        }
        pen.dispose();
    }

    private Rectangle legend(Graphics2D pen, Map<String, Color> areas) {
        int width = areas.keySet().stream().mapToInt(WallMap::width).max().orElse(0) + 20;
        Rectangle box = new Rectangle(6, 6, width, 12 * areas.size() + 5);
        pen.setColor(BOX);
        pen.fill(box);
        int y = box.y + 4;
        for (Map.Entry<String, Color> area : areas.entrySet()) {
            pen.setColor(area.getValue());
            pen.fillRect(box.x + 4, y, 8, 8);
            text(area.getKey(), box.x + 16, y);
            y += 12;
        }
        return box;
    }

    /** The nearest place around a marker where a name covers no other name or marker. */
    private Rectangle free(Point at, int width, List<Rectangle> taken) {
        int height = 12;
        Rectangle whole = new Rectangle(2, 2, image.getWidth() - 4, image.getHeight() - 4);
        for (int away = MARKER + 3; away < 60; away += 4) {
            for (int side : new int[] {0, 180, 90, 270, 45, 135, 225, 315}) {
                double x = Math.cos(Math.toRadians(side));
                double y = Math.sin(Math.toRadians(side));
                Rectangle name = new Rectangle((int) Math.round(at.x + x * (away + width / 2.0) - width / 2.0),
                        (int) Math.round(at.y + y * (away + height / 2.0) - height / 2.0), width, height);
                if (whole.contains(name) && taken.stream().noneMatch(name::intersects)) return name;
            }
        }
        return new Rectangle(Math.max(whole.x, Math.min(at.x + MARKER + 3, whole.x + whole.width - width)),
                Math.max(whole.y, Math.min(at.y - height / 2, whole.y + whole.height - height)), width, height);
    }

    private void sign(Graphics2D pen, Rectangle box, String name, Color colour) {
        pen.setColor(BOX);
        pen.fill(box);
        pen.setColor(colour);
        pen.drawRect(box.x, box.y, box.width - 1, box.height - 1);
        text(name, box.x + 3, box.y + 2);
    }

    private static int width(String text) {
        return MinecraftFont.Font.getWidth(text) + text.length() - 1;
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
            map.getMapView().addRenderer(new Tile(image.getSubimage((at.getBlockX() - frames.x0()) * TILE,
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
