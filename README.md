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
```

Without that file nothing runs and nothing is registered. Five locks must all hold, or nothing is touched and one error is
logged: this file; every file of the clean copy matches its checksum; the world has Tutorial's ID; there is no `TFMC_Map`
(fixed in the code); and `tutorial-server.txt` in the server folder holds `port=<server-port>`.

Everything is in `tutorial-reset/` in the server folder: `objects/` and `versions/` are the saved clean copies, `days/` holds
the replaced files of the last 3 days. Only files that differ are written. If a reset is cut off, the next start puts the old
files back first; if that is impossible, also because one of the locks fails, the server stops instead of running on a mix.
On a server with `TFMC_Map` it never stops anything.

| Command | Permission | What it does |
| --- | --- | --- |
| `/tutorial status` | `tfmccore.tutorial.status` | Last reset, clean copy in use, what is planned, who is building |
| `/tutorial edit` | `tfmccore.tutorial.edit` | Edit mode: reminds you to save |
| `/tutorial save all` | `tfmccore.tutorial.save` | Makes the map a new clean copy at the next start, before the reset |
| `/tutorial undo` | `tfmccore.tutorial.save` | Cancels what is planned, or goes back one clean copy at the next start |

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
