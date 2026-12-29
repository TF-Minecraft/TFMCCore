package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.google.common.io.ByteStreams;
import java.util.List;
import java.util.logging.Logger;
import net.tfminecraft.tfmccore.testsupport.Said;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;

class FullResetTest {
  @RegisterExtension final Said said = new Said();
  private final Plugin plugin = mock(Plugin.class);
  private final Server server = mock(Server.class);
  private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
  private final BukkitTask task = mock(BukkitTask.class);
  private final Player player = mock(Player.class);
  private FullReset reset;

  @BeforeEach
  void setUp() {
    Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    when(plugin.getLogger()).thenReturn(logger);
    when(plugin.getServer()).thenReturn(server);
    when(server.getMessenger()).thenReturn(mock(Messenger.class));
    when(server.getScheduler()).thenReturn(scheduler);
    when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), eq(0L), eq(20L))).thenReturn(task);
    doReturn(List.of(player)).when(server).getOnlinePlayers();
    when(player.getName()).thenReturn("Builder");
    reset = new FullReset(plugin, new Lobby(plugin, "hub"));
  }

  private Runnable started() {
    reset.start(player);
    ArgumentCaptor<Runnable> second = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler, atLeastOnce()).runTaskTimer(eq(plugin), second.capture(), eq(0L), eq(20L));
    return second.getValue();
  }

  private static void run(Runnable second, int times) {
    for (int i = 0; i < times; i++) second.run();
  }

  private static String in(int seconds) {
    return "The city is put back in order in " + seconds + " seconds. You go to the Lobby and can come back in a minute.";
  }

  @Test
  void everybodyIsWarnedMovedAndThenTheServerStops() {
    Runnable second = started();
    run(second, 60);
    assertEquals(List.of(in(60), in(30), in(10), in(5)), said.only(player));
    verify(player, never()).sendPluginMessage(any(), any(), any());
    run(second, 1);
    ArgumentCaptor<byte[]> message = ArgumentCaptor.forClass(byte[].class);
    verify(player).sendPluginMessage(eq(plugin), eq("BungeeCord"), message.capture());
    var read = ByteStreams.newDataInput(message.getValue());
    assertEquals("Connect", read.readUTF());
    assertEquals("hub", read.readUTF());
    reset.cancel(player);
    reset.start(player);
    assertEquals(List.of("There is no reset to cancel.",
        "The reset already starts in 0 seconds. /tutorial reset cancel stops it."), said.only(player));
    Player late = mock(Player.class);
    when(late.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
    doReturn(List.of(player, late)).when(server).getOnlinePlayers();
    run(second, 2);
    verify(server, never()).shutdown();
    run(second, 5);
    verify(server, times(1)).shutdown();
    for (Player each : List.of(player, late)) verify(each, times(1)).sendPluginMessage(any(), any(), any());
  }

  @Test
  void itCanBeCancelledAndStartedAgain() {
    reset.cancel(player);
    run(started(), 20);
    reset.start(player);
    reset.cancel(player);
    verify(task).cancel();
    assertEquals(List.of("There is no reset to cancel.", in(60), "The reset already starts in 41 seconds. /tutorial reset cancel stops it.",
        "The city stays open, no restart."), said.only(player));
    run(started(), 1);
    assertEquals(List.of(in(60)), said.only(player));
  }
}
