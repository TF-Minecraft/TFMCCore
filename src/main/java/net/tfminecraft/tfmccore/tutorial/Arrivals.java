package net.tfminecraft.tfmccore.tutorial;

import java.util.function.Consumer;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import net.tfminecraft.rpcharacters.lifecycle.CharacterActivatedEvent;

/** Knows when somebody has chosen a character and stands in the city. Registered only when RPCharacters is there. */
final class Arrivals implements Listener {
    private final Consumer<Player> arrived;

    Arrivals(Consumer<Player> arrived) {
        this.arrived = arrived;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCharacter(CharacterActivatedEvent event) {
        if (event.getOwner() != null) arrived.accept(event.getOwner());
    }
}
