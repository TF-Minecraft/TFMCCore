package net.tfminecraft.tfmccore;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tfmccore.testsupport.Said;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

class TextsTest {
  private static final Set<String> SETTINGS =
      Set.of("text", "subtitle", "type", "theme", "prefix", "channel", "sound");
  private static final Set<String> ACTION_BAR =
      Set.of("consume.blocked", "whistle.no-animals", "whistle.cooldown");

  @RegisterExtension final Said said = new Said();
  @TempDir Path directory;
  private final Plugin plugin = mock(Plugin.class);
  private final Player player = mock(Player.class);

  @BeforeEach
  void setUp() throws IOException {
    when(plugin.getName()).thenReturn("TFMCCore");
    when(plugin.getDataFolder()).thenReturn(directory.toFile());
    when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
    when(plugin.getResource(anyString()))
        .thenAnswer(call -> TextsTest.class.getResourceAsStream("/" + call.getArgument(0)));
    load("");
  }

  private void load(String live) throws IOException {
    Files.writeString(directory.resolve("messages.yml"), live);
    Texts.load(plugin);
  }

  private void reload(String live) throws IOException {
    Files.writeString(directory.resolve("messages.yml"), live);
    Texts.reload(plugin);
  }

  private static YamlConfiguration shipped() {
    return YamlConfiguration.loadConfiguration(
        new InputStreamReader(TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
  }

  private static Set<String> keys() {
    YamlConfiguration yaml = shipped();
    Set<String> keys = new TreeSet<>();
    for (String group : yaml.getKeys(false))
      for (String key : yaml.getConfigurationSection(group).getKeys(false)) keys.add(group + "." + key);
    return keys;
  }

  private static String plain(Component text) {
    return PlainTextComponentSerializer.plainText().serialize(text);
  }

  @Test
  void everyKeyInCodeExistsAndEveryKeyInTheFileIsUsed() throws IOException {
    Pattern literal =
        Pattern.compile("\"((?:" + String.join("|", shipped().getKeys(false)) + ")\\.[a-z-]+)\"");
    Set<String> used = new TreeSet<>();
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
        Matcher key = literal.matcher(Files.readString(file));
        while (key.find()) used.add(key.group(1));
      }
    }
    // File names, a permission and a setting that look like keys.
    used.removeAll(Set.of(
        "pack.loading", "pack.mcmeta", "pack.png", "stats.db", "stats.yml", "tfmc.helper", "tfmc.yml",
        "tutorial.yml"));
    assertEquals(keys(), used);
    assertEquals(List.of(), Texts.problems());
  }

  @Test
  void noTextIsNamedLikeASetting() {
    YamlConfiguration yaml = shipped();
    for (String key : yaml.getKeys(true)) {
      ConfigurationSection section = yaml.getConfigurationSection(key);
      if (section != null && !section.isSet("text"))
        assertTrue(Collections.disjoint(SETTINGS, section.getKeys(false)), key);
    }
  }

  @Test
  void typesChannelsAndSoundsFitTheMoment() {
    YamlConfiguration yaml = shipped();
    PluginMessages messages = PluginMessages.bundled(TFMCCore.class);
    for (String key : keys()) {
      Message message = messages.get(key, MessageType.INFO);
      boolean result = key.equals("tutorial.result");
      boolean bar = ACTION_BAR.contains(key) || result;
      assertTrue(yaml.isSet(key + ".type"), key);
      assertEquals(Set.of(bar ? Channel.ACTION_BAR : Channel.CHAT), message.channels(), key);
      assertEquals(ACTION_BAR.contains(key), message.type() == MessageType.DENIED, key);
      assertEquals(result, message.type() == MessageType.PROGRESS, key);
      // None of these texts ever had a sound.
      if (message.type() == MessageType.ERROR) assertEquals("none", yaml.getString(key + ".sound"), key);
      boolean countdown = key.equals("tutorial.reset-in") || key.equals("tutorial.reset-cancelled");
      assertEquals(countdown, message.type() == MessageType.BROADCAST, key);
      boolean visitors = key.matches("tutorial\\.(welcome|search|sign|window|menu|kit|arrived|empt|no-way|training|storage|chest).*") || result
          || Set.of("tutorial.copy", "tutorial.clear-build", "tutorial.pick",
              "tutorial.remove-piece").contains(key);
      boolean staff = key.startsWith("staff.") || key.startsWith("tutorial.") && !countdown && !visitors || key.equals("pack.oversized");
      assertEquals(staff, message.type() == MessageType.STAFF, key);
      assertFalse(message.plain().contains("TFMCCore"), key);
    }
  }

  @Test
  void commandArgumentsAreShownAsTheyAreTyped() {
    Texts.send(player, "command.usage-stones");
    Texts.send(player, "command.usage-packretry");
    Texts.send(player, "command.usage-reload", "targets", "all|config");
    Texts.send(player, "stones.pick-colour", "hex", "#ff8800");
    assertEquals(
        List.of(
            "Usage: /tcore stones give <lorestone|namestone> [player] [amount]",
            "Usage: /tcore packretry <player>",
            "Usage: /tcore reload [all|config]",
            "Click a colour above, or type one in chat (gold, #ff8800). Type cancel to abort."),
        said.only(player));
  }

  @Test
  void everyTextCanBeSilenced() throws IOException {
    for (String blank : List.of("", " ")) {
      YamlConfiguration live = new YamlConfiguration();
      for (String key : keys()) live.set(key, blank);
      load(live.saveToString());
      for (String key : keys()) Texts.send(player, key);
      said.nothing();
      assertNull(Texts.packPrompt());
    }
  }

  @Test
  void theServersWordingWinsAndABrokenFileKeepsIt() throws IOException {
    reload("stones: {cancelled: 'Back to you.'}");
    Texts.send(player, "stones.cancelled");
    assertEquals(List.of("Back to you."), said.only(player));
    reload("stones: {cancelled: 'Back");
    assertEquals(1, Texts.problems().size());
    Texts.send(player, "stones.cancelled");
    Texts.send(player, "stones.applied-lore");
    assertEquals(List.of("Back to you.", "Lore added."), said.only(player));
  }

  @Test
  void aReloadThatFailsKeepsTheTexts() throws IOException {
    load("stones: {cancelled: 'Back to you.'}");
    when(plugin.getResource(anyString())).thenThrow(new IllegalStateException("zip file closed"));
    assertDoesNotThrow(() -> reload("stones: {cancelled: 'New.'}"));
    Texts.send(player, "stones.cancelled");
    assertEquals(List.of("Back to you."), said.only(player));
  }

  @Test
  void whatAPlayerTypesNeverBecomesATagOrALink() {
    said.stopCatching();
    String typed = "<click:run_command:/op><red>&a{name}";
    Texts.send(player, "tfmc.unknown-poster", "name", typed);
    var shown = org.mockito.ArgumentCaptor.forClass(Component.class);
    verify(player).sendMessage(shown.capture());
    assertEquals("There is no poster called " + typed + ".", plain(shown.getValue()));
    walk(shown.getValue(), part -> assertNull(part.clickEvent()));
  }

  @Test
  void theDrinksLinkOpensTheSamePage() {
    said.stopCatching();
    Texts.send(player, "tfmc.drinks");
    var shown = org.mockito.ArgumentCaptor.forClass(Component.class);
    verify(player).sendMessage(shown.capture());
    assertEquals(
        "Design your custom drinks on the website: tfminecraft.net/profile (Drinks tab).",
        plain(shown.getValue()));
    Set<ClickEvent> links = new java.util.HashSet<>();
    walk(shown.getValue(), part -> {
      if (part.clickEvent() != null) links.add(part.clickEvent());
    });
    assertEquals(Set.of(ClickEvent.openUrl("https://www.tfminecraft.net/profile?tab=drinks")), links);
  }

  private static void walk(Component text, java.util.function.Consumer<Component> visitor) {
    visitor.accept(text);
    text.children().forEach(child -> walk(child, visitor));
  }

  @Test
  void contentLinesTakeTheSharedColoursAndTheirOwnFields() {
    for (String name : List.of("text", "val", "accent", "hint", "muted", "sep", "success", "error", "warning", "alarm", "working"))
      assertNotNull(Texts.line("<" + name + ">x").color(), name);
    TextColor accent = Texts.line("<accent>x").color();
    Component line = Texts.line("<accent><name></accent>", Placeholder.unparsed("name", "<red>Ada"));
    assertEquals("<red>Ada", plain(line));
    assertEquals(accent, line.color());
    // A tag a field brings along wins over the colour of the same name.
    assertEquals("mine", plain(Texts.line("<text>", Placeholder.unparsed("text", "mine"))));
  }

  @Test
  void aSharedColourThatIsAGradientGivesItsFirstColour() throws Exception {
    var current = Texts.class.getDeclaredField("messages");
    current.setAccessible(true);
    PluginMessages gradient = mock(PluginMessages.class);
    Message text = mock(Message.class);
    when(text.component()).thenReturn(Component.text().append(Component.text("x", NamedTextColor.RED)).build());
    when(gradient.text(anyString(), any())).thenReturn(text);
    current.set(null, gradient);
    assertEquals(NamedTextColor.RED, Texts.line("<accent>x").color());
  }

  @Test
  void aSharedColourTLibsCannotNameLeavesTheLineReadable() throws Exception {
    var current = Texts.class.getDeclaredField("messages");
    current.setAccessible(true);
    current.set(null, null);
    Component line = Texts.line("<accent>Guide</accent> page");
    assertEquals("Guide page", plain(line));
    // Without any texts nothing is shown, and nothing fails.
    assertNull(Texts.packPrompt());
    Texts.send(player, "stones.cancelled");
    said.nothing();
  }

  @Test
  void aReloadLoadsTheServersFileWhenTheStartCouldNot() throws Exception {
    var current = Texts.class.getDeclaredField("messages");
    var bundled = Texts.class.getDeclaredField("BUNDLED");
    current.setAccessible(true);
    bundled.setAccessible(true);
    current.set(null, bundled.get(null));
    assertEquals(List.of("messages.yml could not be loaded, see the server log"), Texts.problems());
    Texts.send(player, "stones.cancelled");
    reload("stones: {cancelled: 'Back to you.'}");
    assertEquals(List.of(), Texts.problems());
    Texts.send(player, "stones.cancelled");
    assertEquals(List.of("Cancelled, stone refunded.", "Back to you."), said.only(player));
  }

  @Test
  void unreadableShippedTextsLeaveThePluginRunning() {
    try (var broken = mockStatic(PluginMessages.class)) {
      broken.when(() -> PluginMessages.bundled(TFMCCore.class)).thenThrow(new IllegalStateException("broken jar"));
      assertNull(Texts.bundled(TFMCCore.class));
      broken.when(() -> PluginMessages.load(plugin)).thenThrow(new IllegalStateException("broken jar"));
      assertDoesNotThrow(() -> Texts.load(plugin));
    }
  }
}
