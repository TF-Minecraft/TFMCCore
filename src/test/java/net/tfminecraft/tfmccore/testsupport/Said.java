package net.tfminecraft.tfmccore.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import net.tfminecraft.tfmccore.Texts;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Catches the shared messages of a test, so it can check what each player was told, how often and in what order. */
public final class Said implements BeforeEachCallback, AfterEachCallback {
  private SentMessages sent;
  private int read;

  @Override
  public void beforeEach(ExtensionContext context) throws ReflectiveOperationException {
    // Every test starts with the texts in the jar, not with those an earlier test loaded.
    Field shipped = Texts.class.getDeclaredField("BUNDLED");
    Field current = Texts.class.getDeclaredField("messages");
    shipped.setAccessible(true);
    current.setAccessible(true);
    current.set(null, shipped.get(null));
    sent = SentMessages.record();
    read = 0;
  }

  @Override
  public void afterEach(ExtensionContext context) {
    sent.close();
  }

  /** What was sent since the last call. Fails when any of it went to somebody else. */
  public List<String> only(CommandSender to) {
    List<SentMessages.Sent> fresh = sent.all().subList(read, sent.all().size());
    read = sent.all().size();
    return texts(to, fresh);
  }

  /** Fails unless this text was sent exactly this often in the whole test, and nobody else was told anything. */
  public void times(int times, CommandSender to, String text) {
    List<String> all = texts(to, sent.all());
    assertEquals(times, Collections.frequency(all, text), () -> '"' + text + "\" in " + all);
  }

  /** {@link #times} for a text that is sent once. */
  public void once(CommandSender to, String text) {
    times(1, to, text);
  }

  /** Fails when anything was sent since the last {@link #only}. */
  public void nothing() {
    assertEquals(List.of(), sent.all().subList(read, sent.all().size()));
  }

  /** Lets messages reach the (mocked) players from here on. */
  public void stopCatching() {
    sent.close();
  }

  private static List<String> texts(CommandSender to, List<SentMessages.Sent> messages) {
    for (var one : messages) {
      if (one.to() != to) throw new AssertionError("Sent to the wrong player: " + one);
      if (one.message().plain().contains("{")) throw new AssertionError("Placeholder left empty: " + one);
    }
    return messages.stream().map(one -> one.message().plain()).toList();
  }
}
