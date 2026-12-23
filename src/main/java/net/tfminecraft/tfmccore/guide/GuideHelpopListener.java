package net.tfminecraft.tfmccore.guide;

import java.util.Locale;
import java.util.Set;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

/** Passes /helpop questions on for a guide hint, under the channel name helpop. No other command is read. */
public final class GuideHelpopListener implements Listener {

    private static final Set<String> COMMANDS = Set.of("helpop", "ehelpop", "amsg", "eamsg");

    private final GuideSearch search;

    public GuideHelpopListener(GuideSearch search) {
        this.search = search;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String typed = event.getMessage();
        int space = typed.indexOf(' ');
        if (space > 0 && COMMANDS.contains(typed.substring(typed.indexOf(':') < space ? Math.max(1, typed.indexOf(':') + 1) : 1, space).toLowerCase(Locale.ROOT))) {
            search.hint(event.getPlayer(), "helpop", typed.substring(space + 1));
        }
    }
}
