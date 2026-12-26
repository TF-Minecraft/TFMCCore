package net.tfminecraft.tfmccore.loader;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.junit.jupiter.api.Test;

class WeatherCyclesTest {
    private final WeatherCycles cycles = new WeatherCycles();
    private final World world = mock(World.class);
    private final YamlConfiguration config = YamlConfiguration.loadConfiguration(
            new InputStreamReader(getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));

    @Test void naturalTimersAndDisabledTypes() {
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.configure(config);
        var wet = new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL);
        var storm = new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL);
        cycles.rain(wet);
        cycles.thunder(storm);
        verify(world).setWeatherDuration(intThat(t -> t >= 12000 && t <= 24000));
        verify(world).setThunderDuration(intThat(t -> t >= 3600 && t <= 15600));
        assertFalse(wet.isCancelled());
        assertFalse(storm.isCancelled());
        cycles.rain(new WeatherChangeEvent(world, false, WeatherChangeEvent.Cause.NATURAL));
        cycles.thunder(new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.NATURAL));
        verify(world).setWeatherDuration(intThat(t -> t >= 72000 && t <= 216000));
        verify(world).setThunderDuration(intThat(t -> t >= 144000 && t <= 288000));
        for (String type : List.of("rain", "thunder")) {
            config.set("weather." + type + ".enabled", false);
            config.set("weather." + type + ".delay", List.of(1, 1));
        }
        cycles.configure(config);
        cycles.rain(wet);
        cycles.thunder(storm);
        assertTrue(wet.isCancelled());
        assertTrue(storm.isCancelled());
        var dryAfterManual = new WeatherChangeEvent(world, false, WeatherChangeEvent.Cause.NATURAL);
        var calmAfterManual = new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.NATURAL);
        cycles.rain(dryAfterManual);
        cycles.thunder(calmAfterManual);
        assertFalse(dryAfterManual.isCancelled());
        assertFalse(calmAfterManual.isCancelled());
        verify(world, times(2)).setWeatherDuration(1200);
        verify(world, times(2)).setThunderDuration(1200);
    }

    @Test void manualChangesOtherWorldsAndOptOutAreIgnored() {
        cycles.configure(config);
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.rain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.COMMAND));
        cycles.rain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.PLUGIN));
        cycles.thunder(new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.SLEEP));
        cycles.thunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.PLUGIN));
        when(world.getName()).thenReturn("other");
        cycles.rain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        cycles.thunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL));
        cycles.configure(new YamlConfiguration());
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.rain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        verify(world, never()).setWeatherDuration(anyInt());
        verify(world, never()).setThunderDuration(anyInt());
    }

    @Test void invalidWeatherFailsConfigReload(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        config.set("weather.rain.duration", List.of(-1, 0));
        var file = dir.resolve("config.yml").toFile();
        config.save(file);
        var loader = new ConfigLoader();
        assertNotNull(loader.weather());
        assertFalse(loader.loadConfig(file));
    }

    @Test void rejectBadRangesWithoutChangingLiveTimers() {
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.configure(config);
        config.set("weather.rain.enabled", false);
        for (Object bad : new Object[]{null, List.of(1), List.of("2", 3), List.of(1, "2"),
                List.of(0, 5), List.of(5, 1), List.of(1, Integer.MAX_VALUE)}) {
            config.set("weather.thunder.duration", bad);
            assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        }
        config.set("weather.worlds", List.of());
        assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        cycles.rain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        verify(world).setWeatherDuration(intThat(t -> t >= 12000 && t <= 24000));
    }
}
