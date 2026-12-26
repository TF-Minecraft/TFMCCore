package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;

import net.tfminecraft.coreprotect.CoreProtect;
import net.tfminecraft.coreprotect.CoreProtectAPI;
import net.tfminecraft.coreprotect.api.LookupOptions;

/** Who changed something, from CoreProtect. It reads its database, so only the worker may ask. */
final class Culprits {
    private static final int LINES = 2000;

    private final Server server;

    Culprits(Server server) {
        this.server = server;
    }

    /** The players who broke, placed or moved something in exactly these places in the last seconds. */
    Set<String> of(Box box, Set<StationRepair.Spot> spots, int seconds) {
        Set<String> names = new TreeSet<>();
        if (!(server.getPluginManager().getPlugin("CoreProtect") instanceof CoreProtect plugin)) return names;
        CoreProtectAPI api = plugin.getAPI();
        World world = server.getWorld(MapData.WORLD);
        Location middle = new Location(world, (box.x0() + box.x1()) / 2, box.y0(), (box.z0() + box.z1()) / 2);
        int radius = Math.max(box.width(), box.depth()) / 2 + 1;
        List<String[]> blocks = api.performLookup(seconds, null, null, null, null, List.of(0, 1), radius, middle);
        for (String[] line : blocks == null ? new ArrayList<String[]>() : blocks) {
            CoreProtectAPI.ParseResult result = api.parseResult(line);
            add(names, result.getPlayer(), spots, result.getX(), result.getY(), result.getZ());
        }
        var moved = api.containerLookup(LookupOptions.builder().time(seconds).radius(middle, radius).limit(0, LINES).build());
        if (moved != null) moved.forEach(result -> add(names, result.getPlayer(), spots, result.getX(), result.getY(), result.getZ()));
        return names;
    }

    /** Names that start with # are not players but water, fire and the like. */
    private static void add(Set<String> names, String name, Set<StationRepair.Spot> spots, int x, int y, int z) {
        if (!name.startsWith("#") && spots.contains(new StationRepair.Spot(x, y, z))) names.add(name);
    }
}
