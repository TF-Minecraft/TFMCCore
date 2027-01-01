# TFMC Core

> Shared roleplay features and server systems for TF-Minecraft.

TFMC Core brings together small gameplay features and server rules. It supports personalized items and activity records, alongside custom drops and crafting-station interactions.

These features give other TF-Minecraft plugins common building blocks while also adding everyday interactions players can use directly.

## Features

- **Personalized items** — lorestones add descriptive text (or `clear` it all) and namestones rename an item through an in-game prompt. A plain name is followed by a clickable colour palette; names typed with `&` codes skip it. The name and the added lines stay when MMOItems builds the item again: when a gem is put in or taken out, when AdvancedCrafting or Magic updates its values, and when its item revision is raised.
- **Animal whistles** — highlight nearby supported animals to help players locate them.
- **Shared gameplay rules** — custom drop handling and station interactions connect everyday world actions to server content.
- **Player utilities** — shared player commands and resource-pack delivery support everyday server use.
- **Gameplay Guide links** — `/guide` lists the website Gameplay Guide topics as clickable links (hover shows what each covers), and `/guide <topic>` links one page or section. Any other words search the wiki and link up to three sections. Topics, the base URL and messages live in `guide.yml` (`/tcore reload guide`); everyone has `tfmccore.guide`.
- **Guide hints** — a player who asks something the wiki answers in a listed chat channel or `/helpop` privately gets a link to that section. The wiki's `search-index.json` is downloaded in the background, kept in `wiki-search-index.json` for when the website is down, and searched off the server thread. The switch, channels, messages and the words players use for each section live in `guide-search.yml` (`/tcore reload guide`).
- **Resource-pack texture guard** — warns the console and staff when the ItemsAdder pack holds a texture over 16384 px, which stops the whole pack loading on most Intel graphics.
- **Required pack on join** — opt-in (`resource-pack.require-on-join`); sends the pack as required and publishes `tfmccore:required-pack` player metadata (`loading`, `ready`, `failed`) for RPCharacters. Staff retry a failed load with `/tcore packretry <player>`.
- **Book appearance** — optionally hides the default glint on signed books by storing a glint override on the books (`hide-book-glint`).
- **Book copies** — written books can be copied with a Book and Quill at a crafting table, even though MMOItems blocks vanilla recipes that use a disable-crafting MMOItem (`allow-book-copies`).
- **Wounded healing** — anyone under the Wounded status (a MythicMobs aura from TFMC class skills) heals by `wounded-healing-multiplier` (0.5): lifesteal, skill heals, food and MMOCore regeneration alike. Absorption shields are not affected.
- **Accurate damage indicators** — MythicLib's floating damage numbers show the health the target really lost after armour, absorption hearts included, one tick after the hit. Regeneration, other heals and other damage in that tick don't move it, a killing blow shows the health that was left, and a hit that took nothing shows nothing (`accurate-damage-indicators`).
- **Editable texts** — every other text a player or staff member sees is in `messages.yml`, which holds only the server's own changes; `messages-default.yml` beside it lists the shipped texts. Every `/tcore reload` reads them again and reports mistakes to staff.
- **Tutorial map reset** — only on the Tutorial server, see [below](#tutorial-map-reset).
- **Cross-plugin statistics** — records supported vehicle, character, crafting, skill, and faction events for staff queries.

TFMC Core works alongside the server's specialist plugins, connecting their systems with the smaller details that make the roleplay world feel consistent.

## Tutorial map reset

On the Tutorial server the map `TFMC_S2` and the plugin data tied to it go back to a saved clean copy at every start, before
the worlds load. Characters, inventories, bans, configs and jars are never touched. It is switched on by
`plugins/TFMCCore/tutorial.yml`, which is never created by itself:

```yaml
enabled: true      # /tutorial and everything below
daily-reset: true  # the reset at every start
repair-after-minutes: 10  # how long a station must be empty before it repairs itself
lobby: lobby       # the server on the proxy that /tutorial reset sends everyone to
training:          # optional, requires MythicLib, MMOItems and MMOCore
  classes: [WARRIOR, GUARDIAN, ARCHER]  # class IDs available in the picker
  lookout: [179.5, -36, 80.5, 0]      # x, y, z and yaw in TFMC_S2
  arena: [232.5, 11, 461.5, 0]
topics:            # the menu's sorting, at most nine. The first one is the route for new players, in its order below
  start: {name: Start here, icon: COMPASS}
  craft: {name: Craft gear, icon: ANVIL}
try:               # shortcuts on the menu's first page, at most nine
  arena: {name: Training arena, icon: TARGET, about: "Dummies to hit", go: forging, place: [139.5, 24, 409.5, 0, 0]}
  gear:            # with "page" it opens a page of its own, also at most nine; "run" is what the player would type, "undo" its right-click
    name: Practice gear
    icon: IRON_CHESTPLATE
    page:
      iron: {name: Iron, icon: IRON_SWORD, run: tfmc kit iron, undo: tfmc kit iron remove}
stations:
  forging:
    name: Forging
    topic: craft
    icon: ANVIL
    learn: "to forge a weapon"            # follows "Learn"
    do: "Forge an iron sword"             # what the visitor ends with
    search: [smith, sword, anvil]         # words /tutorial <words> finds it by, its name counts too
    end: [141.5, 24.3, 399.5]             # where the clickable Next and All tutorials lines float
    place: [140.5, 24, 405.5, 0, 0]  # where visitors arrive: x, y, z, yaw, pitch
    borders: 134 21 400 147 28 416   # lower corner, then upper corner
    leave: ["135 21 401 136 22 402"] # parts that only the restart puts back
    checked: {AdvancedCrafting: "2.11.0"} # what the station teaches, and the version its signs were last checked against
    guide: crafting                       # the topic /guide opens for it
    work: [142 24 408]                    # blocks that hold unfinished work, see below
    lanterns: [141 25 401]                # a right-click there lends the kit
    kit:                                  # console commands, everything they give is lent
      - give %player% iron_ingot 8
    note: "<text>A line for whoever takes the kit."
wall-map:
  frames: 140 -36 76 143 -32 76  # item frames with maps, facing south
  corner: [0, 0]                 # x and z of the map's top left corner
```

When the last visitor leaves a station, what the repair can't see goes at once, so the next visitor finds it free. Each
block in `work` looks broken to the plugins in `checked`, so they give up the recipe, paper or brew on it; the block itself
stays. ItemsAdder furniture that visitors put down there is removed, and InteractibleFurniture is back as in the clean copy
where `checked` names it.
Nothing drops. It waits while a builder is near or a save is planned. `/tutorial fix` does it too, unless
a visitor is in the station.

Right-click a training dummy to choose a class at your level, click armour or a shield in your bags,
or copy your current equipment and stats. The build is shared at that dummy. Only the attacker sees
their results. Hits to kill uses average damage, and a ten-second break or changing the build resets
the count. As with a player, attacks on one target share its brief hit immunity. Use separate
targets for independent trials. Equipment is a client-side display. No items are moved or saved with the world.

Without that file nothing runs and nothing is registered. Five locks must all hold, or nothing is touched and one error is
logged: this file; every file of the clean copy matches its checksum; the world has Tutorial's ID; there is no `TFMC_Map`
(fixed in the code); and `tutorial-server.txt` in the server folder holds `port=<server-port>`.

Everything is in `tutorial-reset/` in the server folder: `objects/` and `versions/` are the saved clean copies, `days/` holds
the replaced files of the last 3 days. Only files that differ are written. If a reset is cut off, the next start puts the old
files back first; if that is impossible, also because one of the locks fails, the server stops instead of running on a mix.
On a server with `TFMC_Map` it never stops anything.

| Command | Permission | What it does |
| --- | --- | --- |
| `/tutorial` | everyone | A menu of topics, shortcuts to try things out, and Start here; a tick marks what you visited. The console gets a list |
| `/tutorial <words>` | everyone | Goes to the station that fits the words, or lets you pick when several do. The staff words below win |
| `/tutorial go <station>`, `return`, `empty` | everyone | What the menu's clicks run |
| `/tutorial status` | `tfmccore.tutorial.status` | Last reset, clean copy in use, what is planned, who is building, damaged stations and who changed them, stations to check after a plugin update |
| `/tutorial fix <station>`, `here`, `all` | `tfmccore.tutorial.fix` | Puts stations back from the clean copy now |
| `/tutorial edit` | `tfmccore.tutorial.edit` | Edit mode: stations near you are left alone, and you are reminded to save |
| `/tutorial save <station>` | `tfmccore.tutorial.save` | Makes the station as it stands part of the clean copy at once |
| `/tutorial save all` | `tfmccore.tutorial.save` | Makes the map a new clean copy at the next start, before the reset |
| `/tutorial undo` | `tfmccore.tutorial.save` | Cancels what is planned, or goes back one clean copy at the next start |
| `/tutorial reset`, `reset cancel` | `tfmccore.tutorial.save` | A minute's notice, everyone to the Lobby, then a stop. The host starts the server again, and the start puts everything back |

### Stations that repair themselves

A station somebody was in is compared with the clean copy once it has been empty for ten minutes, and put back where it
differs, a few blocks per tick. Coming in stops that; `/tutorial fix` does it while people stand there. Both leave a station
alone while somebody builds near it in edit mode. While `save all` is planned nothing repairs itself, so that no new building is lost, and
`save <station>` is refused because the restart saves everything. Stations are switched off when the last start did not put the
map back, for example because one of the locks failed.

Only what no plugin keeps a record of is put back: blocks, the contents and texts of saved chests and signs, item frames,
paintings and ItemsAdder furniture. The restart does the rest, because it puts the plugins' data back too:

- ItemsAdder blocks and invisible hitboxes without their furniture, note blocks, crops and farmland, lights, spawners and end portal frames
- chests, barrels, furnaces, signs, doors, lecterns, jukeboxes, anvils, smithing tables and the like that a player placed
- what is inside cauldrons, lecterns and jukeboxes
- armour stands, displays, animals and InteractibleFurniture
- the `leave` parts of a station

`save <station>` skips the same plugin blocks and says how many; use `save all` for those. Names in the status and the log come
from CoreProtect, when it is installed.

### Kits and the wall map

A click on a station's lantern gives what is missing of its kit. Each kit command runs from the console while the player's own
inventory is put aside for that moment, so the items of any plugin can be lent. A command must hand its items over at once: what comes a tick later is not
lent. Commands that give no item, such as profession
points, run at every click. Lent items carry a hidden tag (`tfmccore:tutorial_kit`) and disappear from whoever carries them
outside their station, also in bundles and shulker boxes, when they take another kit, log out or change the server, and from
what a player drops at death. Inside the station they can be stored, dropped, sold and used. What is crafted from them is not
tagged and stays. A block placed from a kit and broken again is an ordinary block.

The wall map draws every station with its name over the maps in the frames, coloured by area with a legend. A right-click on a
marker or name goes there. The maps themselves are not changed.

## Documentation

[Project documentation](https://github.com/TF-Minecraft/Docs/blob/main/projects/TFMCCore/README.md)

Technical documentation is maintained in [TF-Minecraft/Docs](https://github.com/TF-Minecraft/Docs).

## Tests

With Java 21 and the pinned plugin dependencies installed (see the build workflow), run:

```sh
mvn -B --no-transfer-progress clean verify
```

JUnit 5 and Mockito tests cover drops, statistics storage, stone and whistle
configuration, player commands (including `/guide` and guide hints), signed-book appearance, the Xaero fair-play listener
and resource-pack compaction and delivery, with server and plugin APIs mocked.
Surefire writes test results to `target/surefire-reports/`. CI runs verification
on pushes and pull requests to `main` and uploads those reports;
JaCoCo writes HTML/XML to `target/site/jacoco/` and enforces 100% production
line coverage in `verify`, with no class or package exclusions. CI also uploads
coverage reports. The gate does not require 100% branch coverage. The suite does not start a live Paper server.

## License

Copyright (c) 2026 TF-Minecraft contributors.

TF-Minecraft-authored material in this repository is licensed under the
[Artistic License 2.0](LICENSE). Third-party dependencies and bundled material
retain their own licenses.
