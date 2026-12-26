package net.tfminecraft.tfmccore.tutorial;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;

import net.tfminecraft.tfmccore.Texts;

/** {@code /tutorial reset}: a minute's notice, everyone to the Lobby, then a restart, which puts the map back. */
final class FullReset {
    private static final String PROXY = "BungeeCord";
    private static final int NOTICE = 60;
    private static final Set<Integer> SAID = Set.of(60, 30, 10, 5);
    /** Seconds between the move to the Lobby and the stop. */
    private static final int MOVING = 3;

    private final Plugin plugin;
    private final String lobby;
    private BukkitTask running;
    private int left;
    /** Who was sent to the Lobby already. */
    private final Set<UUID> sent = new HashSet<>();

    FullReset(Plugin plugin, String lobby) {
        this.plugin = plugin;
        this.lobby = lobby;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, PROXY);
    }

    void start(CommandSender sender) {
        if (running != null) {
            Texts.send(sender, "tutorial.reset-running", "seconds", Math.max(0, left));
            return;
        }
        plugin.getLogger().info(sender.getName() + " asked for a full reset");
        left = NOTICE + 1;
        running = plugin.getServer().getScheduler().runTaskTimer(plugin, this::second, 0, 20);
    }

    void cancel(CommandSender sender) {
        if (running == null || left <= 0) {
            Texts.send(sender, "tutorial.reset-none");
            return;
        }
        running.cancel();
        running = null;
        plugin.getLogger().info(sender.getName() + " cancelled the full reset");
        everyone("tutorial.reset-cancelled");
    }

    private void second() {
        left--;
        if (SAID.contains(left)) everyone("tutorial.reset-in", "seconds", left);
        // also who joins in the last seconds
        if (left <= 0) plugin.getServer().getOnlinePlayers().forEach(this::toLobby);
        // AMP starts the server again when it stops by itself
        if (left == -MOVING) plugin.getServer().shutdown();
    }

    private void toLobby(Player player) {
        if (!sent.add(player.getUniqueId())) return;
        ByteArrayDataOutput connect = ByteStreams.newDataOutput();
        connect.writeUTF("Connect");
        connect.writeUTF(lobby);
        player.sendPluginMessage(plugin, PROXY, connect.toByteArray());
    }

    private void everyone(String key, Object... values) {
        plugin.getServer().getOnlinePlayers().forEach(player -> Texts.send(player, key, values));
    }
}
