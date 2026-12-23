package net.tfminecraft.tfmccore.guide;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import net.tfminecraft.rpcharacters.chat.CharacterChatEvent;

/** Passes chat lines on for a guide hint. Registered only when RPCharacters is there; it changes nothing about the line. */
public final class GuideChatListener implements Listener {

    private final GuideSearch search;

    public GuideChatListener(GuideSearch search) {
        this.search = search;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(CharacterChatEvent event) {
        search.hint(event.getSender(), event.getChannel(), event.getMessage());
    }
}
