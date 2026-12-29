package net.tfminecraft.tfmccore;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;

/**
 * The texts in {@code messages.yml}, which gives each one its type and with it the colour and the place on screen.
 * {@code /tcore reload} and {@code /tlibs messages reload} read the server's file again. Until {@link #load} the
 * copy in the jar is used.
 *
 * <p>Nothing here throws, whatever is wrong with a text or its values: it must not stop the plugin from starting,
 * a stone from being refunded or a joining player from getting the resource pack.
 */
public final class Texts {

    private static final Logger LOGGER = Logger.getLogger("TFMCCore");
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final TagResolver COLOURS = TagResolver.resolver(
            Stream.of("text", "val", "accent", "hint", "muted", "sep", "success", "error", "warning", "alarm", "working")
                    .map(name -> TagResolver.resolver(name, (arguments, context) -> {
                        TextColor colour = colour(name);
                        return Tag.styling(style -> style.color(colour));
                    })).toList());
    private static final PluginMessages BUNDLED = bundled(TFMCCore.class);
    // Guide lines are built on the search thread
    private static volatile PluginMessages messages = BUNDLED;

    private Texts() {}

    /** The texts in the jar, or null if they cannot be read: then nothing is shown, but the plugin still works. */
    static PluginMessages bundled(Class<?> owner) {
        try {
            return PluginMessages.bundled(owner);
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.log(Level.SEVERE, "Could not read the shipped messages.yml", failed);
            return null;
        }
    }

    static void load(Plugin plugin) {
        try {
            messages = PluginMessages.load(plugin);
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.log(Level.SEVERE, "Could not load messages.yml, using the shipped texts", failed);
        }
    }

    /** Reads the server's file again. A file that cannot be read keeps the texts it had. */
    public static void reload(Plugin plugin) {
        if (messages == BUNDLED) {
            load(plugin);
            return;
        }
        try {
            messages.reload();
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.log(Level.SEVERE, "Could not read messages.yml again, keeping the texts as they were", failed);
        }
    }

    /** Everything wrong with the server's file, for staff. */
    public static List<String> problems() {
        return messages == BUNDLED ? List.of("messages.yml could not be loaded, see the server log")
                : messages.problems();
    }

    /**
     * Sends a text, unless it is blank.
     *
     * @param values the placeholders: a name, its value, the next name and so on. Values are shown as plain text, except
     *     for components.
     */
    public static void send(CommandSender to, String key, Object... values) {
        try {
            Message message = messages.get(key, MessageType.INFO, args(values));
            if (!message.plain().isBlank()) {
                message.send(to);
            }
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.log(Level.WARNING, "Could not show message '" + key + "'", failed);
        }
    }

    /** The line on the pack screen of a joining player, or null for none. */
    public static Component packPrompt() {
        try {
            Message message = messages.get("pack.prompt", MessageType.INFO);
            return message.plain().isBlank() ? null : message.component();
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.log(Level.WARNING, "Could not build the resource pack prompt", failed);
            return null;
        }
    }

    /** A text to put into another one, such as a word to click on. */
    public static Component part(String key, Object... values) {
        return messages.get(key, MessageType.INFO, args(values)).component();
    }

    /** The name of an item in a menu, or one line below it. */
    public static Component item(String key, Object... values) {
        return messages.get(key, MessageType.INFO, args(values)).item();
    }

    /** The lines below an item in a menu. */
    public static List<Component> lore(String key, Object... values) {
        return messages.get(key, MessageType.INFO, args(values)).itemLines();
    }

    /** The title of a menu, which has a light background. */
    public static Component title(String key, Object... values) {
        return messages.get(key, MessageType.INFO, args(values)).onLightBackground().component();
    }

    private static Arg[] args(Object... values) {
        Arg[] args = new Arg[values.length / 2];
        for (int i = 0; i < args.length; i++) {
            String name = (String) values[2 * i];
            args[i] = values[2 * i + 1] instanceof Component part ? Arg.component(name, part) : Arg.text(name, values[2 * i + 1]);
        }
        return args;
    }

    /** A MiniMessage line from tfmc.yml, guide.yml or guide-search.yml, which may use the shared colours such as accent. */
    public static Component line(String text, TagResolver... fields) {
        return MINI.deserialize(text, COLOURS, TagResolver.resolver(fields));
    }

    /** A colour as TLibs has it now, the first one of a gradient; null when TLibs cannot say. */
    private static TextColor colour(String name) {
        try {
            Component part = messages.text("<" + name + ">x", MessageType.INFO).component();
            TextColor colour = part.color();
            while (!part.children().isEmpty()) {
                part = part.children().getFirst();
                colour = part.color() == null ? colour : part.color();
            }
            return colour;
        } catch (RuntimeException | LinkageError failed) {
            return null;
        }
    }
}
