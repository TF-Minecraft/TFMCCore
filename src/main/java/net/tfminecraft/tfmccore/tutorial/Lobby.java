package net.tfminecraft.tfmccore.tutorial;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;

/** The way back to the Lobby, through the proxy. */
final class Lobby {
    private static final String PROXY = "BungeeCord";

    private final Plugin plugin;
    private final String server;

    /** @param server what the proxy calls the Lobby */
    Lobby(Plugin plugin, String server) {
        this.plugin = plugin;
        this.server = server;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, PROXY);
    }

    void send(Player player) {
        ByteArrayDataOutput connect = ByteStreams.newDataOutput();
        connect.writeUTF("Connect");
        connect.writeUTF(server);
        player.sendPluginMessage(plugin, PROXY, connect.toByteArray());
    }
}
