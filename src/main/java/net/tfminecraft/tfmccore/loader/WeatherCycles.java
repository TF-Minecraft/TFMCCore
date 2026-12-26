package net.tfminecraft.tfmccore.loader;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;

/** Paper writes natural timers (0) before firing each change event. Leave manual/plugin weather alone. */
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
            return new Cycle(readBoolean(config, key + ".enabled", true),
                    Range.read(config, key + ".delay"), Range.read(config, key + ".duration"));
        }
    }

    private static boolean readBoolean(ConfigurationSection config, String key, boolean defaultValue) {
        if (!config.contains(key)) return defaultValue;
        Object value = config.get(key);
        if (value instanceof Boolean b) return b;
        throw new IllegalArgumentException(key + " must be a boolean");
    }

    private Set<String> worlds = Set.of();
    private Cycle rain;
    private Cycle thunder;

    public void configure(ConfigurationSection config) {
        if (!readBoolean(config, "weather.enabled", false)) {
            worlds = Set.of();
            return;
        }
        List<String> targets = config.getStringList("weather.worlds");
        if (targets.isEmpty()) throw new IllegalArgumentException("weather.worlds needs at least one world");
        Cycle nextRain = Cycle.read(config, "weather.rain");
        Cycle nextThunder = Cycle.read(config, "weather.thunder");
        worlds = Set.copyOf(targets);
        rain = nextRain;
        thunder = nextThunder;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelDisabledRain(WeatherChangeEvent event) {
        if (event.getCause() != WeatherChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        if (event.toWeatherState() && !rain.enabled) {
            event.setCancelled(true);
            if (event.getWorld().getWeatherDuration() <= 0) {
                event.getWorld().setWeatherDuration(rain.delay.ticks());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void rain(WeatherChangeEvent event) {
        if (event.getCause() != WeatherChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        if (event.getWorld().getWeatherDuration() > 0) return;
        event.getWorld().setWeatherDuration((event.toWeatherState() ? rain.duration : rain.delay).ticks());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelDisabledThunder(ThunderChangeEvent event) {
        if (event.getCause() != ThunderChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        if (event.toThunderState() && !thunder.enabled) {
            event.setCancelled(true);
            if (event.getWorld().getThunderDuration() <= 0) {
                event.getWorld().setThunderDuration(thunder.delay.ticks());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void thunder(ThunderChangeEvent event) {
        if (event.getCause() != ThunderChangeEvent.Cause.NATURAL || !worlds.contains(event.getWorld().getName())) return;
        if (event.getWorld().getThunderDuration() > 0) return;
        event.getWorld().setThunderDuration((event.toThunderState() ? thunder.duration : thunder.delay).ticks());
    }
}
