package net.tfminecraft.tfmccore.tutorial;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

/** A small server folder that looks like Tutorial, with a clean copy saved from it. */
final class FakeTutorial {
  static final String LEDGER = "plugins/DenarEconomy/ledger.db";
  static final String FACTION = "plugins/SimpleFactions/Data/Clan.json";
  static final String EDGE = "TFMC_S2/region/r.1.0.mca";

  final Path server;
  Instant now = Instant.parse("2026-12-27T08:00:12Z");

  FakeTutorial(Path server) throws IOException {
    this.server = server;
    world("TFMC_S2", 25567);
    write("tutorial-server.txt", "port=25567\n");
    write("TFMC_S2/uid.dat", MapData.WORLD_ID);
    write("TFMC_S2/level.dat", "level");
    write("plugins/RPCharacters/data/a.json", "character");
    write("plugins/SimpleFactions/config.yml", "config");
    write(MapData.CITY, "clean city");
    write(EDGE, "edge");
    write("plugins/Archaeo/sites/one.yml", "site");
    for (String file : MapData.FILES) write(file, "clean " + file);
    Path id = server.resolve("TFMC_S2/uid.dat");
    UUID uuid = UUID.fromString(MapData.WORLD_ID);
    Files.write(id, ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array());
  }

  void world(String name, int port) throws IOException {
    write("server.properties", "#x\nlevel-name=" + name + "\nserver-port=" + port + "\n");
  }

  /** Saves the files as they are now as the clean copy. */
  FakeTutorial saved() throws IOException {
    CleanCopies copies = reset().copies;
    copies.request(new CleanCopies.Request("save", copies.current(), "Builder", "2026-12-26T12:00:00"));
    DailyReset.Report report = reset().run(true, false);
    if (report.problem() != null) throw new IOException(report.problem());
    now = now.plusSeconds(86400);
    return this;
  }

  /** A day of play: changed, removed and new files, in the map and in the plugin data. */
  void wreck() throws IOException {
    write(MapData.CITY, "wrecked city");
    write(LEDGER, "other " + LEDGER);
    write(LEDGER + "-shm", "old");
    write(FACTION, "faction");
    write("TFMC_S2/region/r.9.9.mca", "explored");
    write("TFMC_S2/vss-lod/store.db", "distant");
    write("TFMC_S2/data/lss-timestamps.bin", "times");
    Files.delete(server.resolve("plugins/Archaeo/sites/one.yml"));
    write("plugins/RPCharacters/data/a.json", "character, a day later");
  }

  DailyReset reset() {
    return new DailyReset(server, server.resolve("no-such-folder"), Clock.fixed(now, ZoneOffset.UTC), 0);
  }

  void write(String file, String text) throws IOException {
    Path path = server.resolve(file);
    Files.createDirectories(path.getParent());
    Files.writeString(path, text);
  }

  String read(String file) throws IOException {
    return Files.readString(server.resolve(file));
  }

  /** Every file of the server outside the reset's own folder. */
  Map<String, String> files() throws IOException {
    Map<String, String> files = new TreeMap<>();
    try (Stream<Path> all = Files.walk(server)) {
      for (Path file : all.filter(Files::isRegularFile).toList()) {
        String name = server.relativize(file).toString().replace('\\', '/');
        if (!name.startsWith(DailyReset.FOLDER + "/")) files.put(name, Files.readString(file, java.nio.charset.StandardCharsets.ISO_8859_1));
      }
    }
    return files;
  }
}
