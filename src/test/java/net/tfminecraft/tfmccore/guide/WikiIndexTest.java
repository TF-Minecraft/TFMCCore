package net.tfminecraft.tfmccore.guide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.Gson;

/** Hints and searches against a small made-up wiki, with the keywords the plugin ships. */
class WikiIndexTest {

    static final String FORGE = "Arrow Forester Station Crafting time: 5 s 1 Stick → Arrow 4 "
            + "Rope Ladder Forester Station Requires level 3 2 String → Rope Ladder 1 "
            + "Oak Plank Forester Station Crafting time: 2 s 1 Log → Oak Plank 4 "
            + "Odd Forester Station Requires nothing → Something Else 1";

    private WikiIndex wiki;

    static String json() {
        List<Map<String, Object>> rows = new ArrayList<>();
        row(rows, "/wiki", "Gameplay Guide", null, "Everything about the server");
        row(rows, "/wiki/characters", "Characters", null, "Choose and create characters");
        row(rows, "/wiki/characters#injuries", "Characters", "Injuries", "A wound or a broken leg heals with surgery bandage");
        row(rows, "/wiki/characters#persona", "Characters", "Customising your character", "alias name colour");
        row(rows, "/wiki/classes", "Classes", null, "Pick a class");
        row(rows, "/wiki/classes#skills", "Classes", "Skill slots and points", "spend a skill point in the menu");
        row(rows, "/wiki/professions", "Professions & Perks", null, "Crafter Forager Herborist");
        row(rows, "/wiki/professions#points", "Professions & Perks", "Levels and points", "profession perk point remove reset");
        row(rows, "/wiki/professions#perks", "Professions & Perks", "All perks", "perk");
        row(rows, "/wiki/furniture#candles", "Furniture", "Candles", "candle string honeycomb");
        row(rows, "/wiki/war", "War & Mercenaries", null, "war declare battle");
        row(rows, "/wiki/war#battles", "War & Mercenaries", "Battle days", "battle capture point siege");
        row(rows, "/wiki/animal-husbandry", "Animal Husbandry", null, "horses and cows");
        row(rows, "/wiki/animal-husbandry#breeding", "Animal Husbandry", "Breeding and growth", "breed horse cow sheep mare");
        row(rows, "/wiki/vehicles#repair", "Vehicles & Construction", "Repair and repaint", "repair your windrider ship hull");
        row(rows, "/wiki/vehicles/windrider", "Windrider", null, "a small flying boat");
        row(rows, "/wiki/materials/steel-ingot", "Steel Ingot", null, "metal");
        row(rows, "/wiki/materials/steel-ingot#acquisition", "Steel Ingot", "Acquisition", "smelt it in the crucible");
        row(rows, "/wiki/items/pet-house", "Pet House", null, "a house");
        row(rows, "/wiki/stations/forester-station", "Forester Station", null, "wood");
        row(rows, "/wiki/stations/forester-station#recipes", "Forester Station", "Recipes", FORGE);
        row(rows, "/wiki/factions", "Factions", null, "claim provinces");
        row(rows, "/wiki/factions#overview", "Factions", "Overview", "claim provinces");
        row(rows, "/wiki/guilds#overview", "Guilds", "Overview", "trade");
        row(rows, "/wiki/zeppelins", "Zeppelins", null, "balloons");
        row(rows, "/wiki/how-to", "How to", null, "help");
        // Never linked: other sites, scripts, and rows without a title
        row(rows, "https://example.com/wiki", "Elsewhere", null, "elsewhere");
        row(rows, "/wiki/\"><script>", "Script", null, "script");
        row(rows, "/wiki/untitled", null, null, "untitled");
        return new Gson().toJson(rows);
    }

    private static void row(List<Map<String, Object>> rows, String href, String page, String section, String text) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 7);
        row.put("href", href);
        if (page != null) {
            row.put("pageTitle", page);
        }
        if (section != null) {
            row.put("sectionTitle", section);
        }
        row.put("text", text);
        rows.add(row);
    }

    static GuideSearchConfig.Settings bundled() throws Exception {
        GuideSearchConfig config = new GuideSearchConfig();
        config.loadFromString(GuideSearchConfigTest.bundledText());
        return config.settings();
    }

    @BeforeEach
    void read() throws Exception {
        GuideSearchConfig.Settings settings = bundled();
        wiki = WikiIndex.read(new StringReader(json()), settings.keywords(), settings.unanswered());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            how do i heal a broken leg?                           | /characters#injuries
            does anyone know how to heal a wound                  | /characters#injuries
            idk how to set an alias                               | /characters#persona
            how do i delete my aliases                            | /characters#persona
            how do I change the colour of my name                 | /characters#persona
            right. how do i repair my windrider             | /vehicles#repair
            how the hell do you repair a windrider then           | /vehicles#repair
            how do i craft steel ingots                           | /materials/steel-ingot
            how do i make a steel ignot                          | /materials/steel-ingot
            where can i get steel ingots because i need some      | /materials/steel-ingot
            where to find a steel ingot                           | /materials/steel-ingot
            anyone know where i can get steel ingots              | /materials/steel-ingot
            how to make a wind rider                              | /vehicles/windrider
            how do i make arrows                                  | /stations/forester-station#recipes
            whats the battle days                                 | /war#battles
            what are battle days                                  | /war#battles
            what do i need for a steel ingot                      | /materials/steel-ingot
            is there a way to breed horses                        | /animal-husbandry#breeding
            anyone know a way to breed horses                     | /animal-husbandry#breeding
            can someone explain how to breed horses               | /animal-husbandry#breeding
            is there anyone that can explain how to breed horses? | /animal-husbandry#breeding
            explain how to breed horses                           | /animal-husbandry#breeding
            i wonder if there is a way to breed horses            | /animal-husbandry#breeding
            is it possible to breed horses                        | /animal-husbandry#breeding
            can i breed horses?                                   | /animal-husbandry#breeding
            do i need to breed horses?                            | /animal-husbandry#breeding
            anyone know if you breed horses                       | /animal-husbandry#breeding
            howd you breed horses                                 | -
            how doi breed horses                                  | /animal-husbandry#breeding
            how i breed horses?                                   | /animal-husbandry#breeding
            can someone tell me how to breed horses               | /animal-husbandry#breeding
            how long does it take to heal a broken leg            | /characters#injuries
            how much does a steel ingot cost                      | /materials/steel-ingot
            i have a skill point, how do i spend it               | /classes#skills
            how do i breed horses if i have a mare                | /animal-husbandry#breeding
            how do i make steel ingots mister                     | /materials/steel-ingot
            how do i reset my profession?                         | /professions#points
            can i remove a perk?                                  | /professions#points
            what do perks do                                      | /professions#perks
            how do i make candles                                 | /furniture#candles
            """)
    void aQuestionTheWikiAnswersGetsItsSection(String line, String path) {
        assertEquals(path.equals("-") ? "" : path, wiki.answer(line).map(WikiIndex.Entry::path).orElse(""), line);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "...", "hello there", "i broke my leg lol", "steel ingots for sale", "he knows how to breed horses", "i know how to breed horses", "ik how to breed horses",
            "you dont know how to breed horses", "i will tell you how to breed horses", "they forgot how to breed horses",
            "how does he breed horses", "how do you live", "how are you", "how", "where", "what", "way", "can", "where are the horses",
            "how many horses do you have", "how long have you been breeding horses", "what do you think of horses", "what does he breed",
            "what is this", "what is my alias", "what is going on", "can you breed horses?", "can i have a windrider?", "can i breed horses",
            "do i need horses?", "what is your steel ingot", "how do i make a soup warmer?",
            "how do i arrow", "how do i use arrows", "how do i overview", "how do i zeppelins", "can i factions?", "what is love", "how do i make dragons",
            "that is the way", "possible", "it is possible to breed horses", "there is a way to breed horses", "i do know a way to breed horses",
            "let me explain a way to breed horses", "i can explain how to breed horses", "is he sure it is a way to breed horses",
            "where can i find your horse?", "where do i breed your horses", "do you know if", "how to",
            "how do i breed horses with a crucible"})
    void everythingElseGetsNothing(String line) {
        assertEquals("", wiki.answer(line).map(WikiIndex.Entry::path).orElse(""), line);
    }

    @Test
    void searchingNeedsNoQuestionAndGivesTheBestSectionPerPage() {
        assertEquals(List.of("/war#battles"), paths(wiki.search("war battles", 3)));
        assertEquals("/characters#injuries", paths(wiki.search("broken leg", 3)).getFirst());
        assertEquals("/stations/forester-station#recipes", paths(wiki.search("rope ladder", 3)).getFirst());
        assertEquals("/characters#persona", paths(wiki.search("alias", 3)).getFirst());
        assertEquals(1, wiki.search("steel ingot", 1).size());
        assertTrue(wiki.search("steel", 3).size() <= 3);
        assertEquals(List.of(), wiki.search("dragons", 3));
        assertEquals(List.of(), wiki.search("how to", 3));
        assertEquals(List.of(), wiki.search("", 3));
        assertEquals("/professions#points", paths(wiki.search("reset profession", 3)).getFirst());
        assertEquals(List.of(), wiki.search("soup warmer", 3));
    }

    @Test
    void aTitleNamesThePageAndTheSectionExceptOnItemPages() {
        assertEquals("Characters: Injuries", wiki.search("broken leg", 1).getFirst().title());
        assertEquals("Steel Ingot", wiki.answer("how do i make steel ingots").orElseThrow().title());
    }

    @Test
    void onlyOurOwnPagesAreKeptAndUnknownKeywordPathsAreNamed() {
        assertEquals(26, wiki.size());
        assertEquals(List.of("/nowhere"), wiki.missing(List.of("/war", "/nowhere")));
    }

    @Test
    void titlesLoseFormattingCodesAndLineBreaks() throws Exception {
        WikiIndex odd = WikiIndex.read(new StringReader(
                "[{\"href\":\"/wiki/odd\",\"pageTitle\":\"§cOdd\\n page \",\"text\":\"odd\"}]"), Map.of(), List.of());
        assertEquals("cOdd page", odd.search("odd", 1).getFirst().title());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>", "{}", "[]", "[{\"href\":[]}]", "[{\"href\":\"/wiki\"", "[{\"href\":\"/elsewhere\",\"pageTitle\":\"A\"}]"})
    void anythingButAWikiIndexIsRefused(String text) {
        assertThrows(IOException.class, () -> WikiIndex.read(new StringReader(text), Map.of(), List.of()));
    }

    @Test
    void anIndexWithTooManyEntriesIsRefused() {
        String row = "{\"href\":\"/wiki/a\",\"pageTitle\":\"A\"}";
        String text = "[" + (row + ",").repeat(WikiIndex.MAX_ENTRIES) + row + "]";
        assertThrows(IOException.class, () -> WikiIndex.read(new StringReader(text), Map.of(), List.of()));
    }

    private static List<String> paths(List<WikiIndex.Entry> entries) {
        return entries.stream().map(WikiIndex.Entry::path).toList();
    }
}
