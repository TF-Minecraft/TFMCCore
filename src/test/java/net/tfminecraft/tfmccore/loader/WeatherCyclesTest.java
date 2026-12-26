package net.tfminecraft.tfmccore.loader;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.tfminecraft.tfmccore.cache.Cache;
import org.bukkit.Material;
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

    private void dispatchRain(WeatherChangeEvent event) {
        if (!event.isCancelled()) cycles.cancelDisabledRain(event);
        if (!event.isCancelled()) cycles.rain(event);
    }

    private void dispatchThunder(ThunderChangeEvent event) {
        if (!event.isCancelled()) cycles.cancelDisabledThunder(event);
        if (!event.isCancelled()) cycles.thunder(event);
    }

    @Test void naturalTimersAndDisabledTypes() {
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.configure(config);
        var wet = new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL);
        var storm = new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL);
        dispatchRain(wet);
        dispatchThunder(storm);
        verify(world).setWeatherDuration(intThat(t -> t >= 12000 && t <= 24000));
        verify(world).setThunderDuration(intThat(t -> t >= 3600 && t <= 15600));
        assertFalse(wet.isCancelled());
        assertFalse(storm.isCancelled());
        dispatchRain(new WeatherChangeEvent(world, false, WeatherChangeEvent.Cause.NATURAL));
        dispatchThunder(new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.NATURAL));
        verify(world).setWeatherDuration(intThat(t -> t >= 72000 && t <= 216000));
        verify(world).setThunderDuration(intThat(t -> t >= 144000 && t <= 288000));
        for (String type : List.of("rain", "thunder")) {
            config.set("weather." + type + ".enabled", false);
            config.set("weather." + type + ".delay", List.of(1, 1));
        }
        cycles.configure(config);
        dispatchRain(wet);
        dispatchThunder(storm);
        assertTrue(wet.isCancelled());
        assertTrue(storm.isCancelled());
        var dryAfterManual = new WeatherChangeEvent(world, false, WeatherChangeEvent.Cause.NATURAL);
        var calmAfterManual = new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.NATURAL);
        dispatchRain(dryAfterManual);
        dispatchThunder(calmAfterManual);
        assertFalse(dryAfterManual.isCancelled());
        assertFalse(calmAfterManual.isCancelled());
        verify(world, times(2)).setWeatherDuration(1200);
        verify(world, times(2)).setThunderDuration(1200);
    }

    @Test void preservesEarlierDurationOverridesAndLaterCancellations() {
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.configure(config);

        // Earlier plugin already set a positive duration -> do not overwrite.
        when(world.getWeatherDuration()).thenReturn(9999);
        when(world.getThunderDuration()).thenReturn(8888);
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        dispatchThunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL));

        // Disabled rain/thunder also preserves an earlier positive duration override.
        config.set("weather.rain.enabled", false);
        config.set("weather.thunder.enabled", false);
        cycles.configure(config);
        var disabledRain = new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL);
        var disabledThunder = new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL);
        dispatchRain(disabledRain);
        dispatchThunder(disabledThunder);
        assertTrue(disabledRain.isCancelled());
        assertTrue(disabledThunder.isCancelled());

        // A later HIGHEST listener cancels after cancelDisabled* runs -> MONITOR does not run.
        config.set("weather.rain.enabled", true);
        config.set("weather.thunder.enabled", true);
        cycles.configure(config);
        when(world.getWeatherDuration()).thenReturn(0);
        when(world.getThunderDuration()).thenReturn(0);
        var cancelledRain = new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL);
        var cancelledThunder = new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL);
        cycles.cancelDisabledRain(cancelledRain);
        cycles.cancelDisabledThunder(cancelledThunder);
        cancelledRain.setCancelled(true);
        cancelledThunder.setCancelled(true);
        // MONITOR has ignoreCancelled = true so it is not invoked when cancelled.
        assertTrue(cancelledRain.isCancelled());
        assertTrue(cancelledThunder.isCancelled());

        verify(world, never()).setWeatherDuration(anyInt());
        verify(world, never()).setThunderDuration(anyInt());
    }

    @Test void manualChangesOtherWorldsAndOptOutAreIgnored() {
        cycles.configure(config);
        when(world.getName()).thenReturn("TFMC_Map");
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.COMMAND));
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.PLUGIN));
        dispatchThunder(new ThunderChangeEvent(world, false, ThunderChangeEvent.Cause.SLEEP));
        dispatchThunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.PLUGIN));
        when(world.getName()).thenReturn("other");
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        dispatchThunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL));
        cycles.configure(new YamlConfiguration());
        when(world.getName()).thenReturn("TFMC_Map");
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        dispatchThunder(new ThunderChangeEvent(world, true, ThunderChangeEvent.Cause.NATURAL));
        verify(world, never()).setWeatherDuration(anyInt());
        verify(world, never()).setThunderDuration(anyInt());
    }

    @Test void invalidWeatherFailsConfigReloadButStillLoadsCoreSettings(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        Cache.blockedCrafts.clear();
        Cache.allowBoneMeal = true;
        config.set("weather.rain.duration", List.of(-1, 0));
        var file = dir.resolve("config.yml").toFile();
        config.save(file);
        var loader = new ConfigLoader();
        assertNotNull(loader.weather());
        assertFalse(loader.loadConfig(file));
        assertFalse(Cache.allowBoneMeal);
        assertTrue(Cache.blockedCrafts.contains(Material.TURTLE_HELMET));
    }

    @Test void rejectBadRangesAndNonBooleansWithoutChangingLiveTimers() {
        when(world.getName()).thenReturn("TFMC_Map");
        cycles.configure(config);
        config.set("weather.rain.enabled", false);
        for (Object bad : new Object[]{null, List.of(1), List.of("2", 3), List.of(1, "2"),
                List.of(0, 5), List.of(5, 1), List.of(1, Integer.MAX_VALUE)}) {
            config.set("weather.thunder.duration", bad);
            assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        }
        config.set("weather.thunder.duration", List.of(3, 13));
        config.set("weather.rain.enabled", "false");
        assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        config.set("weather.rain.enabled", true);
        config.set("weather.enabled", "true");
        assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        config.set("weather.enabled", true);
        config.set("weather.worlds", List.of());
        assertThrows(IllegalArgumentException.class, () -> cycles.configure(config));
        dispatchRain(new WeatherChangeEvent(world, true, WeatherChangeEvent.Cause.NATURAL));
        verify(world).setWeatherDuration(intThat(t -> t >= 12000 && t <= 24000));
    }
}
