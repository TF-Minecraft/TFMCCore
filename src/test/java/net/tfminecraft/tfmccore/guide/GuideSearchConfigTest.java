package net.tfminecraft.tfmccore.guide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuideSearchConfigTest {

    @TempDir
    Path folder;

    static String bundledText() throws Exception {
        try (var in = GuideSearchConfig.class.getResourceAsStream("/guide-search.yml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theShippedFileReadsOutOfCharacterChannelsOnly() throws Exception {
        GuideSearchConfig.Settings settings = WikiIndexTest.bundled();

        assertTrue(settings.hints());
        assertEquals(Set.of("ooc", "looc", "fooc", "gooc", "helpop"), settings.channels());
        assertEquals(3000, settings.cooldownMillis());
        assertTrue(settings.keywords().get("/characters#injuries").contains("wound"));
        assertTrue(settings.unanswered().contains("reset profession"));
        GuideSearchConfig empty = new GuideSearchConfig();
        for (String key : List.of("hint", "results", "result", "link-hover", "no-results")) {
            assertEquals(empty.settings().message(key), settings.message(key), key);
        }
    }

    @Test
    void withoutAFileNothingIsHinted() {
        GuideSearchConfig.Settings settings = new GuideSearchConfig().settings();

        assertFalse(settings.hints());
        assertEquals(Set.of(), settings.channels());
        assertTrue(settings.keywords().isEmpty());
    }

    @Test
    void aBrokenFileKeepsWhatWasLoaded() throws Exception {
        GuideSearchConfig config = new GuideSearchConfig();
        Path file = folder.resolve("guide-search.yml");
        Files.writeString(file, "hints:\n  enabled: true\n  channels: [OOC]\n  cooldown-seconds: -4\nmessages:\n  hint: 'Look: <title>'\n");
        assertTrue(config.load(file.toFile()));
        Files.writeString(file, "hints: [");

        assertFalse(config.load(file.toFile()));
        assertFalse(config.load(folder.resolve("absent.yml").toFile()));

        assertEquals(Set.of("ooc"), config.settings().channels());
        assertEquals(0, config.settings().cooldownMillis());
        assertEquals("Look: <title>", config.settings().message("hint"));
    }
}
