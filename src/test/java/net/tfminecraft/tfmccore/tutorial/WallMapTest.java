package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

/** The stations drawn over the maps at spawn, on a wall of two by two frames. */
class WallMapTest {
  private static final Color GOLD = new Color(201, 162, 79);
  private final World world = mock(World.class);
  private final Player player = mock(Player.class);
  private final List<String> went = new ArrayList<>();
  private final WallMap wall = wall(station("forge", "Forge", "Castle", 200, 200), station("guns", "Guns", "Castle", 206, 200),
      station("farm", "Farm", "Fields", 60, 220), station("dig", "Dig", "Fields", 254, 254));

  private static Station station(String id, String name, String area, float x, float z) {
    return new Station(id, name, area, List.of(x, 1f, z, 0f, 0f), new Box(0, 0, 0, 1, 1, 1), List.of(), Map.of(), Set.of(), List.of(), "", "");
  }

  private WallMap wall(Station... stations) {
    YamlConfiguration config = new YamlConfiguration();
    config.set("frames", "140 -36 76 141 -35 76");
    config.set("corner", List.of(0, 0));
    when(world.getName()).thenReturn(MapData.WORLD);
    return new WallMap(config, List.of(stations), (who, station) -> went.add(station.id()));
  }

  @Test
  void everyStationHasItsMarkerAndItsNameBesideIt() {
    Color forge = new Color(wall.image().getRGB(200, 200), true);
    assertEquals(GOLD, forge);
    assertEquals(GOLD.getRGB(), wall.image().getRGB(60, 220));
    assertEquals(0, wall.image().getRGB(150, 60));
    assertEquals("forge", wall.at(200, 200).id());
    assertEquals("guns", wall.at(208, 200).id());
    assertEquals("farm", wall.at(75, 220).id());
    assertEquals("dig", wall.at(252, 254).id());
    assertNull(wall.at(150, 60));
    // no top-left area legend
    assertEquals(0, wall.image().getRGB(12, 12));
  }

  @Test
  void negativeCornerOffsetsMarkersToTileOrigin() {
    YamlConfiguration config = new YamlConfiguration();
    config.set("frames", "140 -36 76 141 -35 76");
    config.set("corner", List.of(-64, -64));
    WallMap shifted = new WallMap(config, List.of(station("spawn", "Spawn", "Harbour road", 142, 79)),
        (who, station) -> went.add(station.id()));
    assertEquals(GOLD, new Color(shifted.image().getRGB(142 + 64, 79 + 64), true));
    assertEquals("spawn", shifted.at(142 + 64, 79 + 64).id());
    assertNull(shifted.at(142, 79));
  }

  @Test
  void oversizedNamesAreClippedAndTheVisibleNameWins() {
    String longName = "Wide".repeat(50);
    WallMap crowded = wall(station("first", longName, longName, 100, 100), station("last", longName, longName, 100, 100));
    assertEquals("last", crowded.at(50, 100).id());
  }

  @Test
  void aNameWithoutAnyFreePlaceIsStillShown() {
    Station[] crowd = new Station[120];
    for (int i = 0; i < crowd.length; i++) crowd[i] = station("s" + i, "Station " + i, "Town", 100, 100);
    assertNotNull(wall(crowd).at(112, 100));
    for (int i = 0; i < crowd.length; i++) crowd[i] = station("s" + i, "Station " + i, "Town", 254, 254); // in the corner
    assertNotNull(wall(crowd).at(250, 248));
  }

  private ItemFrame frame(int x, int y, MapView view) {
    ItemFrame frame = mock(ItemFrame.class);
    when(frame.getLocation()).thenReturn(new Location(world, x + 0.5, y + 0.5, 76.03125));
    ItemStack item = mock(ItemStack.class);
    when(frame.getItem()).thenReturn(item);
    if (view == null) return frame;
    MapMeta meta = mock(MapMeta.class);
    when(item.getItemMeta()).thenReturn(meta);
    when(meta.getMapView()).thenReturn(view);
    List<MapRenderer> renderers = new ArrayList<>();
    when(view.getRenderers()).thenReturn(renderers);
    doAnswer(call -> renderers.add(call.getArgument(0))).when(view).addRenderer(any());
    doAnswer(call -> renderers.remove(call.getArgument(0))).when(view).removeRenderer(any());
    return frame;
  }

  @Test
  void eachFrameGetsItsPartOnce() {
    wall.look(null);
    wall.look(world);
    verify(world, never()).getNearbyEntities(any(BoundingBox.class), any());
    when(world.isChunkLoaded(8, 4)).thenReturn(true);
    MapView lowerRight = mock(MapView.class);
    MapRenderer vanilla = mock(MapRenderer.class);
    MapView unset = mock(MapView.class);
    ItemFrame lost = frame(140, -36, unset);
    MapMeta noMap = (MapMeta) lost.getItem().getItemMeta();
    when(noMap.getMapView()).thenReturn(null);
    ItemFrame target = frame(141, -36, lowerRight);
    lowerRight.getRenderers().add(vanilla);
    List<Entity> frames = List.of(target, frame(140, -35, null), lost);
    when(world.getNearbyEntities(any(BoundingBox.class), any())).thenReturn(frames);
    wall.look(world);
    wall.look(world);
    assertEquals(2, lowerRight.getRenderers().size());
    verify(lowerRight).setTrackingPosition(false);
    verify(lowerRight).setUnlimitedTracking(false);

    MapCanvas baseCanvas = mock(MapCanvas.class);
    lowerRight.getRenderers().getFirst().render(lowerRight, baseCanvas, player);
    verify(vanilla).render(lowerRight, baseCanvas, player);
    verify(baseCanvas).setCursors(argThat(cursors -> cursors != null && cursors.size() == 0));

    MapCanvas canvas = mock(MapCanvas.class);
    lowerRight.getRenderers().getLast().render(lowerRight, canvas, player);
    verify(canvas).setPixelColor(200 - 128, 200 - 128, GOLD);
    clearInvocations(canvas);
    lowerRight.getRenderers().getLast().render(lowerRight, canvas, player);
    verifyNoInteractions(canvas);
  }

  private boolean click(Entity entity, Vector look) {
    Location eye = new Location(world, 141, -35, 79.03125);
    eye.setDirection(look);
    when(player.getEyeLocation()).thenReturn(eye);
    PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(player, entity);
    wall.onClick(event);
    return event.isCancelled();
  }

  @Test
  void aClickGoesToTheStationUnderIt() {
    // The forge is 200 pixels from the left and from the top: 1.5625 blocks
    Vector forge = new Vector(141.5625 - 141, -34 - 1.5625 + 35, -3);
    assertTrue(click(frame(141, -36, null), forge));
    assertEquals(List.of("forge"), went);
    assertTrue(click(frame(141, -35, null), new Vector(0, 0.5, -3)));
    assertFalse(click(frame(150, -36, null), forge));
    assertFalse(click(player(), forge));
    when(world.getName()).thenReturn("TFMC_Map");
    assertFalse(click(frame(141, -36, null), forge));
    assertEquals(List.of("forge"), went);
  }

  private Player player() {
    Player other = mock(Player.class);
    when(other.getLocation()).thenReturn(new Location(world, 141, -36, 76));
    return other;
  }
}
