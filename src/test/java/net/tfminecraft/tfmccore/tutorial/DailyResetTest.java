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
    Files.createDirectories(cutOff.resolve("new"));
    Files.writeString(cutOff.resolve("new/half"), "x");
    Files.writeString(cutOff.resolve("journal.json"), "{\"state\":\"preparing\"}");
    Path noJournal = Files.createDirectories(first.resolveSibling("20200101-060000/old/photos")).getParent().getParent();
    Path notOurs = Files.createDirectories(first.resolveSibling("20200101-070000"));
    Files.writeString(notOurs.resolve("photo.png"), "x");
    Files.writeString(notOurs.resolve("journal.json"), "{\"state\":\"done\"}");

    tutorial.now = tutorial.now.plusSeconds(3 * 86400);
    run();
    assertEquals(List.of(noJournal, notOurs, first, foreign), days());

    tutorial.now = tutorial.now.plusSeconds(1);
    assertNull(run().problem());
    assertEquals(List.of(noJournal, notOurs, foreign), days());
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

  /** Cuts the reset off after every single rename, and its undo after every single step. The next start puts it right. */
  @Test
  void aCrashAnywhereIsPutRightByTheNextStart() throws IOException {
    tutorial.wreck();
    Map<String, String> wrecked = tutorial.files();
    run();
    Map<String, String> reset = tutorial.files();
    Path day = days().getFirst();
    JsonObject journal = JsonParser.parseString(Files.readString(day.resolve("journal.json"))).getAsJsonObject();
    journal.addProperty("state", "started");
    List<Path[]> renames = new ArrayList<>();
    List<String> moved = new ArrayList<>();
    List<String> added = new ArrayList<>();
    journal.getAsJsonArray("moved").forEach(file -> moved.add(file.getAsString()));
    journal.getAsJsonArray("put").forEach(file -> added.add(file.getAsString()));
    for (String file : moved) renames.add(new Path[] {tutorial.server.resolve(file), day.resolve("old").resolve(file)});
    for (String file : added) renames.add(new Path[] {day.resolve("new").resolve(file), tutorial.server.resolve(file)});
    added.removeAll(moved);
    assertFalse(added.isEmpty());
    // back to the moment before the first rename
    for (Path[] rename : renames.reversed()) move(rename[1], rename[0]);
    assertEquals(wrecked, tutorial.files());
    Map<Path, byte[]> start = everything();

    for (int done = 0; done <= renames.size(); done++) {
      for (int undone = 0; undone <= moved.size() + added.size(); undone++) {
        for (Path file : everything().keySet()) Files.delete(file);
        for (var file : start.entrySet()) {
          Files.createDirectories(file.getKey().getParent());
          Files.write(file.getKey(), file.getValue());
        }
        for (Path[] rename : renames.subList(0, done)) move(rename[0], rename[1]);
        for (String file : moved.subList(0, Math.min(undone, moved.size()))) {
          if (Files.exists(day.resolve("old").resolve(file))) move(day.resolve("old").resolve(file), tutorial.server.resolve(file));
        }
        for (String file : added.subList(0, Math.max(0, undone - moved.size()))) Files.deleteIfExists(tutorial.server.resolve(file));
        Files.writeString(day.resolve("journal.json"), journal.toString());
        String when = "cut off after " + done + ", its undo after " + undone;

        // switched off meanwhile: only the old files go back
        assertTrue(tutorial.reset().run(false, false).repaired(), when);
        assertEquals(wrecked, tutorial.files(), when);
        assertNull(tutorial.reset().run(false, false), when);

        tutorial.now = tutorial.now.plusSeconds(1);
        assertNull(run().problem(), when);
        assertEquals(reset, tutorial.files(), when);
      }
    }
  }

  /** Every file but the clean copies. */
  private Map<Path, byte[]> everything() throws IOException {
    Map<Path, byte[]> files = new java.util.HashMap<>();
    try (var all = Files.walk(tutorial.server)) {
      for (Path file : all.filter(Files::isRegularFile).toList()) {
        String name = tutorial.server.relativize(file).toString().replace('\\', '/');
        if (!name.startsWith("tutorial-reset/") || name.startsWith("tutorial-reset/days/")) files.put(file, Files.readAllBytes(file));
      }
    }
    return files;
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
    for (String broken : List.of("not a journal", "{}", "{\"state\":\"dnoe\",\"moved\":[],\"put\":[]}")) {
      Files.writeString(day.resolve("journal.json"), broken);
      assertThrows(DailyReset.MixedFiles.class, this::run, broken);
    }
    // but on Main even this touches and stops nothing
    tutorial.world("TFMC_Map", 25564);
    assertTrue(run().problem().contains("TFMC_Map"));
  }

  @Test
  void aFailedLockDoesNotLetTheServerStartOnAMix() throws IOException {
    halfReset("[]", "[\"" + FakeTutorial.FACTION + "\"]");
    tutorial.write(FakeTutorial.FACTION, "half");
    Files.delete(tutorial.server.resolve("tutorial-server.txt"));
    Map<String, String> before = tutorial.files();
    for (boolean on : new boolean[] {true, false}) {
      var stop = assertThrows(DailyReset.MixedFiles.class, () -> tutorial.reset().run(on, false));
      assertTrue(stop.getCause().getMessage().contains("tutorial-server.txt is missing"));
    }
    Files.writeString(tutorial.server.resolve("server.properties"), "level-name=\\u00zz");
    assertThrows(DailyReset.MixedFiles.class, this::run);
    Files.delete(tutorial.server.resolve("server.properties"));
    assertThrows(DailyReset.MixedFiles.class, this::run);
    before.remove("server.properties");
    assertEquals(before, tutorial.files());
    // a server that already runs is not stopped
    assertTrue(tutorial.reset().run(true, true).problem().contains("already loaded"));
  }

  private Path halfReset(String moved, String put) throws IOException {
    Path day = Files.createDirectories(tutorial.server.resolve("tutorial-reset/days/20261227-080012"));
    Files.writeString(day.resolve("journal.json"), "{\"state\":\"started\",\"moved\":" + moved + ",\"put\":" + put + "}");
    return day;
  }

  @Test
  void aJournalCannotReachAnythingButTheMap() throws IOException {
    Files.writeString(directory.resolve("outside"), "keep");
    Map<String, String> before = tutorial.files();
    for (String file : List.of("../outside", "TFMC_S2/level.dat", "plugins/RPCharacters/data/a.json", "TFMC_S2/region/../level.dat")) {
      halfReset("[]", "[\"" + file + "\"]");
      assertThrows(DailyReset.MixedFiles.class, this::run, file);
      halfReset("[\"" + file + "\"]", "[]");
      assertThrows(DailyReset.MixedFiles.class, this::run, file);
    }
    assertEquals(before, tutorial.files());
    assertEquals("keep", Files.readString(directory.resolve("outside")));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void linksAndOddNamesLeadNowhere() throws IOException {
    Path outside = Files.createDirectories(directory.resolve("outside/20200101-000000"));
    Files.writeString(outside.resolve("journal.json"), "{\"state\":\"preparing\"}");
    Path days = tutorial.server.resolve("tutorial-reset/days");
    Files.createSymbolicLink(days, outside.getParent());
    tutorial.wreck();
    // whether a reset was cut off cannot be told then
    assertTrue(assertThrows(DailyReset.MixedFiles.class, this::run).getCause().getMessage().contains("days is a link"));
    assertEquals("wrecked city", tutorial.read(MapData.CITY));
    Files.delete(days);
    tutorial.write("TFMC_S2/region/..\\..\\level.dat", "x");
    refuses("has a backslash in its name");
    Files.delete(tutorial.server.resolve("TFMC_S2/region/..\\..\\level.dat"));
    Files.createDirectories(days);
    Files.createSymbolicLink(days.resolve("20200101-000000"), outside);
    assertNull(run().problem());
    assertTrue(Files.exists(outside.resolve("journal.json")));

    // the folder became a link after the crash
    Path day = halfReset("[]", "[\"TFMC_S2/poi/journal.json\"]");
    Files.createSymbolicLink(tutorial.server.resolve("TFMC_S2/poi2"), outside);
    Files.deleteIfExists(tutorial.server.resolve("TFMC_S2/poi"));
    Files.move(tutorial.server.resolve("TFMC_S2/poi2"), tutorial.server.resolve("TFMC_S2/poi"));
    assertThrows(DailyReset.MixedFiles.class, this::run);
    assertTrue(Files.exists(outside.resolve("journal.json")));
    assertTrue(Files.exists(day.resolve("journal.json")));
    Files.delete(tutorial.server.resolve("TFMC_S2/poi"));

    // a folder that may be listed but not entered hides nothing either
    halfReset("[]", "[\"" + FakeTutorial.FACTION + "\"]");
    Files.setPosixFilePermissions(days, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
    try {
      assertThrows(DailyReset.MixedFiles.class, this::run);
    } finally {
      Files.setPosixFilePermissions(days, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
    }

    // links in the reset's own folder: a half-done reset is undone without writing through them, then nothing goes on
    halfReset("[]", "[\"" + FakeTutorial.FACTION + "\"]");
    tutorial.write(FakeTutorial.FACTION, "half");
    Files.writeString(outside.resolve("keep"), "keep");
    Files.createSymbolicLink(day.resolve("journal.json.part"), outside.resolve("keep"));
    Path objects = tutorial.server.resolve("tutorial-reset/objects");
    Files.move(objects, objects.resolveSibling("moved"));
    Files.createSymbolicLink(objects, objects.resolveSibling("moved"));
    assertTrue(run().problem().contains("objects is a link"));
    assertFalse(Files.exists(tutorial.server.resolve(FakeTutorial.FACTION)));
    assertEquals("keep", Files.readString(outside.resolve("keep")));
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
  void anUndoToADamagedCopyIsCancelledAndTheResetGoesOn() throws IOException {
    CleanCopies copies = tutorial.reset().copies;
    String first = copies.version(1).files().get(MapData.CITY).sha256();
    tutorial.write(MapData.CITY, "second city");
    copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T10:00:00"));
    assertEquals(2, run().version());
    tutorial.now = tutorial.now.plusSeconds(60);
    Files.writeString(copies.object(first), "damaged");
    tutorial.write(MapData.CITY, "wrecked city");
    copies.request(new CleanCopies.Request("undo", 2, "Builder", "2026-12-28T11:00:00"));
    DailyReset.Report report = run();
    assertEquals(2, report.version());
    assertTrue(report.problem().startsWith("the undo was cancelled"), report.problem());
    assertEquals("second city", tutorial.read(MapData.CITY));
    assertNull(copies.request());
    assertNull(run().problem());
  }

  @Test
  void aVersionThatSaysItIsAnotherIsRefused() throws IOException {
    tutorial.wreck();
    Files.copy(version(1), version(2));
    Files.writeString(tutorial.server.resolve("tutorial-reset/current"), "2");
    refuses("clean copy 2 says it is 1");
  }

  @Test
  void theSpaceCheckCountsEqualFilesOnce() throws IOException {
    CleanCopies copies = tutorial.reset().copies;
    String big = "x".repeat(4 << 20);
    for (int i = 0; i < 8; i++) tutorial.write("TFMC_S2/region/r.9." + i + ".mca", big);
    // 24 MB are free above the reserve: enough for the 4 MB that are stored, not for 8 times 4 MB
    long spare = Files.getFileStore(directory).getUsableSpace() - (24 << 20);
    assertEquals(2, copies.save(tutorial.server, MapData.WORLD_ID, "Builder", "2026-12-28T10:00:00", spare).version());
  }

  @Test
  void whatLaysOnTheGroundAtASaveNeverComesBack() throws IOException {
    java.nio.file.Path file = tutorial.server.resolve("TFMC_S2/entities/r.0.0.mca");
    Files.createDirectories(file.getParent());
    java.util.Map<String, Object> frame = java.util.Map.of("id", "minecraft:item_frame"), sign = java.util.Map.of("id", "minecraft:item");
    RegionFiles.replace(null, file, java.util.Map.of(5, java.util.Map.of("Entities", java.util.List.of(frame, sign))));
    tutorial.write("TFMC_S2/entities/r.0.1.mca", "");
    java.nio.file.Path ext = tutorial.server.resolve("TFMC_S2/entities/c.0.0.mcc");
    try (var out = new java.io.DataOutputStream(new java.util.zip.DeflaterOutputStream(Files.newOutputStream(ext)))) {
      Nbt.write(out, java.util.Map.of("Entities", java.util.List.of(frame, sign)));
    }
    tutorial.reset().copies.request(new CleanCopies.Request("save", 1, "Builder", "2026-12-28T10:00:00"));
    DailyReset.Report report = run();
    assertNull(report.problem());
    assertEquals(2, report.version());
    assertEquals(java.util.Map.of("Entities", java.util.List.of(frame)), RegionFiles.chunk(file, 5));
    assertEquals("", tutorial.read("TFMC_S2/entities/r.0.1.mca"));
    try (var entries = Files.list(tutorial.server.resolve("tutorial-reset"))) {
      assertTrue(entries.noneMatch(p -> p.getFileName().toString().startsWith("swept-")));
    }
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

  // ---- the places that joined the list after the first clean copies ----

  private static final String TRACK = "plugins/VehicleFramework/data/tracks/one.json";
  private static final String DOCKS = "plugins/VehicleFramework/docks.yml";
  private static final String PROJECT = "plugins/AdvancedCrafting/data/stations/one.json";

  private void withFirstList() throws IOException {
    edit(json -> {
      var folders = json.getAsJsonArray("folders");
      int all = folders.size();
      for (String later : List.of("plugins/AdvancedCrafting/data/stations", "plugins/VehicleFramework/data/tracks"))
        folders.remove(new com.google.gson.JsonPrimitive(later));
      assertEquals(all - 2, folders.size());
    });
  }

  private void buildInTheLaterPlaces(String text) throws IOException {
    for (String file : List.of(TRACK, DOCKS, PROJECT)) tutorial.write(file, text);
  }

  @Test
  void aCopyWithTheFirstListHasNothingInTheLaterPlaces() throws IOException {
    withFirstList();
    for (int day = 0; day < 2; day++) {
      buildInTheLaterPlaces("a visitor's");
      DailyReset.Report report = run();
      assertNull(report.problem());
      assertEquals(1, report.version());
      assertEquals(0, report.replaced());
      assertEquals(3, report.removed());
      assertEquals(clean, tutorial.files());
      assertEquals("a visitor's", Files.readString(days().getLast().resolve("old").resolve(TRACK)));
      tutorial.now = tutorial.now.plusSeconds(86400);
    }
  }

  @Test
  void aNewCopyKeepsTheLaterPlacesAndUndoGoesBackToTheFirstList() throws IOException {
    withFirstList();
    buildInTheLaterPlaces("staff's");
    tutorial.saved();
    assertEquals(2, tutorial.reset().copies.current());
    Map<String, String> built = tutorial.files();
    buildInTheLaterPlaces("a visitor's");
    tutorial.write("plugins/VehicleFramework/data/tracks/two.json", "a visitor's");
    assertNull(run().problem());
    assertEquals(built, tutorial.files());

    tutorial.now = tutorial.now.plusSeconds(60);
    CleanCopies copies = tutorial.reset().copies;
    copies.request(new CleanCopies.Request("undo", 2, "Builder", "2026-12-28T11:00:00"));
    DailyReset.Report report = run();
    assertNull(report.problem());
    assertEquals(1, report.version());
    assertEquals(clean, tutorial.files());
  }

  @Test
  void halfOfTheLaterListIsNoList() throws IOException {
    edit(json -> json.getAsJsonArray("folders").remove(new com.google.gson.JsonPrimitive("plugins/VehicleFramework/data/tracks")));
    buildInTheLaterPlaces("a visitor's");
    refuses("does not hold the whole map");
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
