package net.tfminecraft.tfmccore.tutorial;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

/** /warp does the same as /tutorial. Essentials keeps its warps for the console and for staff who send somebody. */
final class Warps implements Listener {
    private static final Pattern WARP = Pattern.compile("/(?:essentials:)?e?warp(s?)(?:\\s+(.*))?", Pattern.CASE_INSENSITIVE);
    private static final String OTHERS = "essentials.warp.otherplayers";

    private final CityMenu city;

    Warps(CityMenu city) {
        this.city = city;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Matcher typed = WARP.matcher(event.getMessage().strip());
        if (!typed.matches()) return;
        Player player = event.getPlayer();
        String words = typed.group(2) == null || !typed.group(1).isEmpty() ? "" : typed.group(2).strip();
        String last = words.substring(words.lastIndexOf(' ') + 1);
        if (!last.equals(words) && player.hasPermission(OTHERS) && player.getServer().getPlayerExact(last) != null) return;
        event.setCancelled(true);
        if (words.isEmpty()) city.open(player);
        else city.search(player, words);
    }
}
