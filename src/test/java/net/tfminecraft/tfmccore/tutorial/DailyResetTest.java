package net.tfminecraft.tfmccore.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class DailyResetTest {
  @TempDir Path directory;
  private FakeTutorial tutorial;
  private Map<String, String> clean;

  @BeforeEach
  void setUp() throws IOException {
    tutorial = new FakeTutorial(directory.resolve("server").toAbsolutePath()).saved();
    clean = tutorial.files();
  }

  private DailyReset.Report run() throws IOException {
    return tutorial.reset().run(true, false);
  }

  private void refuses(String why) throws IOException {
    refuses(why, false);
  }

  private void refuses(String why, boolean worldsLoaded) throws IOException {
    Map<String, String> before = tutorial.files();
    DailyReset.Report report = tutorial.reset().run(true, worldsLoaded);
    assertEquals(0, report.version());
    assertTrue(report.problem().contains(why), report.problem());
    assertEquals(before, tutorial.files(), "a failed lock must touch nothing");
    assertEquals(List.of(), days());
  }

  private List<Path> days() throws IOException {
    Path days = tutorial.server.resolve("tutorial-reset/days");
    if (!Files.exists(days)) return List.of();
    try (Stream<Path> found = Files.list(days)) {
      return found.sorted().toList();
    }
  }

  private Path version(int number) {
    return tutorial.server.resolve("tutorial-reset/versions/" + number + ".json");
  }

  private void edit(java.util.function.Consumer<JsonObject> change) throws IOException {
    JsonObject json = JsonParser.parseString(Files.readString(version(1))).getAsJsonObject();
    change.accept(json);
    Files.writeString(version(1), json.toString());
  }

  // ---- the reset ----

  @Test
  void aWreckedMapAndItsDataComeBackAndCharactersStay() throws IOException {
    tutorial.wreck();

    DailyReset.Report report = run();

    assertNull(report.problem());
    assertEquals(1, report.version());
    assertEquals(3, report.replaced());
    assertEquals(5, report.removed());
    assertEquals(("clean city" + "clean " + FakeTutorial.LEDGER + "site").length(), report.bytes());
    Map<String, String> want = new TreeMap<>(clean);
    want.put("plugins/RPCharacters/data/a.json", "character, a day later");
    assertEquals(want, tutorial.files());
    // yesterday's files are kept
    Path old = days().getFirst().resolve("old");
    assertEquals("wrecked city", Files.readString(old.resolve(MapData.CITY)));
    assertEquals("faction", Files.readString(old.resolve(FakeTutorial.FACTION)));
  }

  @Test
  void onlyWhatDiffersIsWritten() throws IOException {
    tutorial.wreck();
    Path edge = tutorial.server.resolve(FakeTutorial.EDGE);
    Files.setLastModifiedTime(edge, FileTime.fromMillis(1000));
    run();
    assertEquals(1000, Files.getLastModifiedTime(edge).toMillis());

    tutorial.now = tutorial.now.plusSeconds(60);
    int before = days().size();
    DailyReset.Report again = run();
    assertEquals(0, again.replaced() + again.removed() + again.bytes());
    assertEquals(before, days().size());
  }

  @Test
  void switchedOffItDoesNothing() throws IOException {
    tutorial.wreck();
    Map<String, String> before = tutorial.files();
    assertNull(tutorial.reset().run(false, false));
    assertEquals(before, tutorial.files());
  }

  @Test
  void oldDaysAreDeletedAfterThreeDaysAndNothingElse() throws IOException {
    tutorial.wreck();
    run();
    Path first = days().getFirst();
    Path foreign = first.resolveSibling("notes");
    Files.createDirectories(foreign);
    Path cutOff = Files.createDirectories(first.resolveSibling("20261227-070000"));
    Files.writeString(cutOff.resolve("half"), "x");

    tutorial.now = tutorial.now.plusSeconds(3 * 86400);
    run();
    assertEquals(List.of(first, foreign), days());

    tutorial.now = tutorial.now.plusSeconds(1);
    assertNull(run().problem());
    assertEquals(List.of(foreign), days());
  }

  @Test
  void aFailedCleanupDoesNotLookLikeAFailedReset() throws IOException {
    tutorial.wreck();
    Files.createDirectories(tutorial.server.resolve("tutorial-reset/days/99999999-999999"));
    DailyReset.Report report = run();
    assertEquals(1, report.version());
    assertTrue(report.problem().contains("old files could not be deleted"));
    assertEquals("clean city", tutorial.read(MapData.CITY));
  }

  // ---- the five locks (lock 1, tutorial.yml, is in TutorialServerTest) ----

  @Test
  void lock2RefusesADamagedOrIncompleteCleanCopy() throws IOException {
    tutorial.wreck();
    String sha = JsonParser.parseString(Files.readString(version(1))).getAsJsonObject().getAsJsonObject("files")
        .getAsJsonObject(MapData.CITY).get("sha256").getAsString();
    Path object = tutorial.reset().copies.object(sha);
    Files.writeString(object, "clean citY");
    refuses("damaged");
    Files.delete(object);
    refuses("damaged");
    Files.writeString(object, "clean city");
    String whole = Files.readString(version(1));
    edit(json -> json.getAsJsonObject("files").getAsJsonObject(MapData.CITY).addProperty("size", 4));
    refuses("damaged");
    for (String missing : List.of(FakeTutorial.LEDGER, MapData.CITY)) {
      Files.writeString(version(1), whole);
      edit(json -> json.getAsJsonObject("files").remove(missing));
      refuses("does not hold the whole map");
    }
    for (String list : List.of("folders", "absent")) {
      Files.writeString(version(1), whole);
      edit(json -> json.getAsJsonArray(list).remove(0));
      refuses("does not hold the whole map");
    }
    for (String outside : List.of("TFMC_S2/level.dat", "plugins/RPCharacters/data/a.json", "TFMC_S2/region/../level.dat")) {
      Files.writeString(version(1), whole);
      edit(json -> json.getAsJsonObject("files").add(outside, json.getAsJsonObject("files").get(MapData.CITY)));
      refuses("outside the map");
    }
    Files.writeString(version(1), "");
    refuses("is empty");
    Files.delete(version(1));
    refuses("there is no clean copy 1");
  }

  @Test
  void lock3RefusesAnotherWorldId() throws IOException {
    tutorial.wreck();
    byte[] id = Files.readAllBytes(tutorial.server.resolve("TFMC_S2/uid.dat"));
    Files.write(tutorial.server.resolve("TFMC_S2/uid.dat"), new byte[16]);
    refuses("another ID");
    Files.write(tutorial.server.resolve("TFMC_S2/uid.dat"), id);
    String whole = Files.readString(version(1));
    for (String key : List.of("world", "worldId")) {
      Files.writeString(version(1), whole);
      edit(json -> json.addProperty(key, "other"));
      refuses("belongs to another world");
    }
    Files.writeString(version(1), whole);
    edit(json -> json.addProperty("format", 1));
    refuses("belongs to another world");
  }

  @Test
  void lock4RefusesMainsWorldWhateverTheConfigSays() throws IOException {
    tutorial.wreck();
    for (String name : List.of("TFMC_Map", "tfmc_map")) {
      tutorial.world(name, 25567);
      refuses("this server has TFMC_Map");
    }
    tutorial.world("TFMC_S2", 25567);
    tutorial.write("TFMC_Map/level.dat", "main");
    refuses("this server has TFMC_Map");
    Files.delete(tutorial.server.resolve("TFMC_Map/level.dat"));
    Files.delete(tutorial.server.resolve("TFMC_Map"));
    tutorial.world("world", 25567);
    refuses("this server's world is world");
  }

  @Test
  void lock5NeedsTheMarkerOfThisServer() throws IOException {
    tutorial.wreck();
    tutorial.world("TFMC_S2", 25564);
    refuses("does not say port=25564");
    tutorial.world("TFMC_S2", 25567);
    Files.delete(tutorial.server.resolve("tutorial-server.txt"));
    refuses("tutorial-server.txt is missing");
  }

  @Test
  void refusesOnceTheWorldsAreLoaded() throws IOException {
    tutorial.wreck();
    refuses("already loaded", true);
  }

  @Test
  void refusesAFolderWhereAFileShouldBe() throws IOException {
    Files.delete(tutorial.server.resolve(FakeTutorial.LEDGER));
    Files.createDirectories(tutorial.server.resolve(FakeTutorial.LEDGER));
    refuses("is not what it should be");
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void refusesLinksAndFilesAnotherPluginHasOpen() throws IOException {
    tutorial.wreck();
    Path outside = Files.createDirectories(directory.resolve("outside"));
    Files.writeString(outside.resolve("keep"), "keep");
    Path link = Files.createSymbolicLink(tutorial.server.resolve("TFMC_S2/region/link"), outside);
    refuses("is a link");
    Files.delete(link);
    link = Files.createSymbolicLink(tutorial.server.resolve("TFMC_S2/poi"), outside);
    refuses("is a link");
    Files.delete(link);

    Path open = Files.createDirectories(directory.resolve("fd"));
    Files.writeString(open.resolve("0"), "closed meanwhile");
    Files.createSymbolicLink(open.resolve("1"), outside.resolve("keep"));
    Files.createSymbolicLink(open.resolve("2"), tutorial.server.resolve("server.properties"));
    assertEquals("[]", MapData.open(open, tutorial.server).toString());
    Files.createSymbolicLink(open.resolve("3"), tutorial.server.resolve(FakeTutorial.LEDGER));
    Files.createSymbolicLink(open.resolve("4"), tutorial.server.resolve(FakeTutorial.LEDGER + "-wal"));
    Map<String, String> before = tutorial.files();
    DailyReset.Report report = new DailyReset(tutorial.server, open, java.time.Clock.systemUTC(), 0).run(true, false);
    assertTrue(report.problem().contains("[plugins/DenarEconomy/ledger.db, plugins/DenarEconomy/ledger.db-wal]"), report.problem());
    assertEquals(before, tutorial.files());
    assertEquals("keep", Files.readString(outside.resolve("keep")));
  }

  @Test
  void refusesWithoutDiskSpace() throws IOException {
    tutorial.wreck();
    Map<String, String> before = tutorial.files();
    var full = new DailyReset(tutorial.server, directory, java.time.Clock.systemUTC(), Long.MAX_VALUE);
    assertTrue(full.run(true, false).problem().contains("not enough disk space"));
    assertEquals(before, tutorial.files());
  }

  @Test
  void refusesASecondResetInTheSameSecond() throws IOException {
    tutorial.wreck();
    run();
    tutorial.write(MapData.CITY, "wrecked again");
    assertTrue(run().problem().contains("already exists"));
    assertEquals("wrecked again", tutorial.read(MapData.CITY));
  }

  // ---- errors and crashes in the middle ----

  @Test
  void anErrorInTheMiddlePutsTheOldFilesBack() throws IOException {
    tutorial.wreck();
    tutorial.write("plugins/Games", "a file where a folder has to go, noticed only at the end");
    Map<String, String> before = tutorial.files();
    DailyReset.Report report = run();
    assertEquals(0, report.version());
    assertTrue(report.problem().contains("the old files are back"), report.problem());
    assertEquals(before, tutorial.files());

    Files.delete(tutorial.server.resolve("plugins/Games"));
    tutorial.now = tutorial.now.plusSeconds(60);
    report = run();
    assertNull(report.problem());
    assertFalse(report.repaired());
  }

  /** Cuts the reset off after every single rename. The next start has to finish or undo it. */
  @Test
  void aCrashAnywhereIsPutRightByTheNextStart() throws IOException {
    tutorial.wreck();
    Map<String, String> wrecked = tutorial.files();
    run();
    Map<String, String> reset = tutorial.files();
    Path day = days().getFirst();
    JsonObject journal = JsonParser.parseString(Files.readString(day.resolve("journal.json"))).getAsJsonObject();
    List<Path[]> renames = new ArrayList<>();
    journal.getAsJsonArray("moved").forEach(file -> renames.add(new Path[] {
        tutorial.server.resolve(file.getAsString()), day.resolve("old").resolve(file.getAsString())}));
    journal.getAsJsonArray("put").forEach(file -> renames.add(new Path[] {
        day.resolve("new").resolve(file.getAsString()), tutorial.server.resolve(file.getAsString())}));
    journal.addProperty("state", "started");
    // back to the moment before the first rename
    for (Path[] rename : renames.reversed()) move(rename[1], rename[0]);
    assertEquals(wrecked, tutorial.files());

    for (int done = 0; done <= renames.size(); done++) {
      for (Path[] rename : renames.subList(0, done)) move(rename[0], rename[1]);
      Files.writeString(day.resolve("journal.json"), journal.toString());

      // switched off meanwhile: only the old files go back
      DailyReset.Report report = tutorial.reset().run(false, false);
      assertTrue(report.repaired());
      assertEquals(wrecked, tutorial.files(), "cut off after " + done);

      // the undo itself can be cut off, and then the reset runs as usual
      Files.writeString(day.resolve("journal.json"), journal.toString());
      tutorial.now = tutorial.now.plusSeconds(1);
      report = run();
      assertNull(report.problem());
      assertTrue(report.repaired());
      assertEquals(reset, tutorial.files(), "cut off after " + done);
      Path second = days().getLast();
      assertNotEquals(day, second);
      for (Path[] rename : renames.reversed()) {
        // take this round back, and give the first day its files again
        if (Files.exists(rename[0].startsWith(day) ? rename[1] : second.resolve("old").resolve(tutorial.server.relativize(rename[0]))))
          move(rename[0].startsWith(day) ? rename[1] : second.resolve("old").resolve(tutorial.server.relativize(rename[0])), rename[0]);
      }
      assertEquals(wrecked, tutorial.files());
    }
  }

  private static void move(Path from, Path to) throws IOException {
    Files.createDirectories(to.getParent());
    Files.move(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
  }

  @Test
  void neverStartsOnAMixThatCannotBePutRight() throws IOException {
    Path day = tutorial.server.resolve("tutorial-reset/days/20261227-080012");
    Files.createDirectories(day);
    Files.writeString(day.resolve("journal.json"), "{\"state\":\"started\",\"moved\":[\"" + FakeTutorial.FACTION + "\"],\"put\":[]}");
    assertThrows(DailyReset.MixedFiles.class, this::run);
    Files.writeString(day.resolve("journal.json"), "not a journal");
    assertThrows(DailyReset.MixedFiles.class, this::run);
    // but on a server that isn't Tutorial even this touches and stops nothing
    tutorial.world("TFMC_Map", 25564);
    assertTrue(run().problem().contains("TFMC_Map"));
  }

  // ---- save and undo ----

  @Test
  void aSaveIsTakenBeforeTheResetAndUndoGoesBack() throws IOException {
    CleanCopies copies = tutorial.reset().copies;
    tutorial.wreck();
    copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T10:00:00"));
    DailyReset.Report report = run();
    assertNull(report.problem());
    assertEquals(2, report.version());
    assertEquals(0, report.replaced());
    assertEquals("wrecked city", tutorial.read(MapData.CITY));
    assertEquals("faction", tutorial.read(FakeTutorial.FACTION));
    // never saved: caches and database logs
    assertFalse(tutorial.files().containsKey("TFMC_S2/vss-lod/store.db"));
    assertFalse(tutorial.files().containsKey(FakeTutorial.LEDGER + "-shm"));
    assertNull(copies.request());
    CleanCopies.Version second = copies.version(2);
    assertEquals(1, second.parent());
    assertEquals("Builder", second.by());

    tutorial.now = tutorial.now.plusSeconds(60);
    copies.request(new CleanCopies.Request("undo", 2, "Builder", "2026-12-28T11:00:00"));
    assertEquals(1, run().version());
    assertEquals("clean city", tutorial.read(MapData.CITY));

    // a request that was already done, but not yet forgotten when the server crashed
    copies.request(new CleanCopies.Request("undo", 2, "Builder", "2026-12-28T11:00:00"));
    assertEquals(1, run().version());
    assertNull(copies.request());

    // a save after an undo gets a new number, and going back from it leads to the version in use then
    tutorial.now = tutorial.now.plusSeconds(60);
    tutorial.write(MapData.CITY, "third city");
    copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T12:00:00"));
    assertEquals(3, run().version());
    assertEquals(1, copies.version(3).parent());
  }

  @Test
  void savingAnUnchangedMapKeepsTheVersion() throws IOException {
    tutorial.reset().copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T10:00:00"));
    assertEquals(1, run().version());
    assertNull(tutorial.reset().copies.request());
  }

  @Test
  void aSaveThatCannotBeTakenKeepsTheWorkAndTheRequest() throws IOException {
    tutorial.wreck();
    tutorial.reset().copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T10:00:00"));
    tutorial.write(FakeTutorial.LEDGER + "-wal", "money that is not in the database yet");
    refuses("was not closed properly");
    assertNotNull(tutorial.reset().copies.request());

    tutorial.write(FakeTutorial.LEDGER + "-wal", "");
    Files.delete(tutorial.server.resolve("plugins/VFBuilders/data/stations.json"));
    refuses("does not hold the whole map");
    assertFalse(Files.exists(version(2)));
    assertNotNull(tutorial.reset().copies.request());
  }

  @Test
  void aCopyThatWentWrongIsNoticed() {
    Path from = tutorial.server.resolve(MapData.CITY);
    Path to = directory.resolve("copy");
    assertThrows(IOException.class, () -> CleanCopies.copy(from, to, "0".repeat(64)));
    assertFalse(Files.exists(to));
    assertThrows(RuntimeException.class, () -> CleanCopies.hashes(List.of("missing"), directory::resolve));
  }

  @Test
  void onlyTheMapAndItsDataAreAllowed() {
    for (String file : List.of("TFMC_S2/region/../level.dat", "/etc/passwd", "TFMC_S2//region/x", "TFMC_S2/region/",
        "TFMC_S2/region", "../TFMC_S2/region/x", "TFMC_Map/region/r.0.0.mca", "plugins/SimpleFactions/Data2/x",
        "./TFMC_S2/region/x", "TFMC_S2/region/a\\b", "TFMC_S2/session.lock", "TFMC_S2/datapacks/x",
        "plugins/LuckPerms/x", "plugins/SimpleFactions/config.yml", "banned-players.json")) {
      assertFalse(MapData.allowed(file), file);
    }
    assertTrue(MapData.allowed(MapData.CITY));
    assertTrue(MapData.allowed(FakeTutorial.LEDGER));
  }
}
