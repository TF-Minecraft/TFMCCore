package net.tfminecraft.tfmccore.loader;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;

/** Paper writes the natural timers before firing each change event. Leave manual weather alone. */
public final class WeatherCycles implements Listener {
    private record Range(int min, int max) {
        static Range read(ConfigurationSection config, String key) {
            List<?> values = config.getList(key);
            if (values == null || values.size() != 2 || !(values.get(0) instanceof Integer lo)
                    || !(values.get(1) instanceof Integer hi) || lo < 1 || hi < lo || hi > Integer.MAX_VALUE / 1200) {
                throw new IllegalArgumentException(key + " requires [min, max] in positive whole minutes");
            }
            return new Range(lo * 1200, hi * 1200);
        }

        int ticks() {
            return ThreadLocalRandom.current().nextInt(min, max + 1);
        }
    }

    private record Cycle(boolean enabled, Range delay, Range duration) {
        static Cycle read(ConfigurationSection config, String key) {
            return new Cycle(config.getBoolean(key + ".enabled", true),
                    Range.read(config, key + ".delay"), Range.read(config, key + ".duration"));
        }
    }

    private List<String> worlds = List.of();
    private Cycle rain;
    private Cycle thunder;

    public void configure(ConfigurationSection config) {
        if (!config.getBoolean("weather.enabled")) {
            worlds = List.of();
            return;
        }
        List<String> targets = config.getStringList("weather.worlds");
        if (targets.isEmpty()) throw new IllegalArgumentException("weather.worlds needs at least one world");
        Cycle nextRain = Cycle.read(config, "weather.rain");
        Cycle nextThunder = Cycle.read(config, "weather.thunder");
        worlds = targets;
        rain = nextRain;
        thunder = nextThunder;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void rain(WeatherChangeEvent event) {
        if (event.getCause() != WeatherChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        boolean start = event.toWeatherState();
        if (start && !rain.enabled) event.setCancelled(true);
        event.getWorld().setWeatherDuration((start && rain.enabled ? rain.duration : rain.delay).ticks());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void thunder(ThunderChangeEvent event) {
        if (event.getCause() != ThunderChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        boolean start = event.toThunderState();
        if (start && !thunder.enabled) event.setCancelled(true);
        event.getWorld().setThunderDuration((start && thunder.enabled ? thunder.duration : thunder.delay).ticks());
    }
}
