# Modrinth release kit

Everything needed to publish CWP on Modrinth. Section 1 is the project page body (paste it into the description editor), section 2 the version changelog, section 3 the fields to fill in.

---

## 1. Project page

**Summary (the one line under the title, max 120 characters):**

> A modular RPG and MMO framework: skill trees, item quality, instanced dungeons, parties, clans, custom mobs and more.

**Description:**

```markdown
# Crazy World Progression

**Crazy World Progression (CWP)** is a framework for building RPG and MMO servers and content mods on Fabric. It brings the systems an RPG server needs (progression, crafting quality, instanced dungeons, social features, custom mobs), so your mod or server can focus on its own world and story.

Every part can be switched on or off in one config file. If you only need skill trees, turn everything else off and CWP adds nothing else to your game.

> CWP is a framework. It ships no currencies, skill trees, dungeons or quests of its own. Those come from your content mod, your config files or the in-game admin panel.

## What's inside

**Progression**
- Skill trees written in YAML, with an in-game skill tree screen and a character sheet
- Skill levels gained by doing (mining, fishing, cooking, farming, craftsmanship, ...) with proficiency ranks and passives
- Equipment sets, protection stats and set effects

**Crafting and items**
- Item quality from Miserable to Perfect, rolled by the crafter's skill
- Craftsmanship, repairs, reforging and research
- Fletching with special arrows (bleeding, stun, explosive, grappling, ...) and ammo slots
- Farming with produce quality and crossbreeding; cooking dishes whose quality depends on their ingredients
- Fishing loot pools with biome, weather and time conditions, plus a fishing journal

**World and instances**
- Portals into instanced copies of builds you make in your own workshop worlds: dungeons per party, shared public instances and raids with checkpoints
- Encounter scripting and custom mobs with their own AI and abilities (MobForge)
- Boss encounters: bosses placed in the open world with a protected arena, boss bars, loot for everyone inside and a respawn time
- Random world events, an advanced world boundary, bonus areas and area restrictions
- Loot pools for mob drops, given straight to the killer

**Social**
- Parties (with Simple Voice Chat groups if it is installed)
- Friends, clans with ranks, clan chat and clan missions
- Chest locks (public, private, friends, clan)

**Storage**
- Chest qualities from 18 to 54 slots, and scrolling chests when two large chests merge
- Chest filters, quicksort into nearby chests, sort buttons and item locks

**For server owners**
- One admin panel (`/cwp admin`) to edit pockets, portals, mobs, scripts, loot pools, recipes and more in game
- Currencies with generated commands, titles, a postmaster for rewards
- Performance tools: a per-tick time budget for block work and `/cwp performance`

## Modular

Everything is configured in `config/crazy-world-progression.yml`:

- turn any of the 25 parts on or off
- choose how many instance and workshop worlds exist
- tune the per-tick time budget for block work

A part that is off adds no events, commands, screens or game changes. Its items and saved data stay known, so a world that used it keeps loading.

## For developers

CWP has APIs for currencies, skill tree stats, portals and instance lifecycles, MobForge mobs and abilities, admin panel pages, collectibles, map data and window styles (`PanelStyle`), so your content mod can give CWP's windows its own look. Declare the parts your mod needs in your `fabric.mod.json` and CWP keeps them on.

Documentation, examples and the source are on [GitHub](https://github.com/LeonHosch/CrazyWorldProgression). [EchelonCore](https://github.com/LeonHosch/EchelonCore) is the reference content mod built on CWP.

## Requirements

- Minecraft 26.2, Fabric Loader 0.19.3+, Fabric API, Java 25
- Install on both the server and the client
- Optional: Simple Voice Chat (party voice groups), JourneyMap (map integration)

CWP is in beta (0.x). Expect changes before 1.0.
```

---

## 2. Version 0.8.2 changelog

```markdown
- Admin panel: quest editor with tabs (General, Graph, Quest file, Scripts); the visual quest graph is built in, shows the quests needed before and after, and opens them with a click
- Admin panel: NPC editor; quests, NPCs and loot pools are listed like Pockets, with categories and a + button
- One ID system: everything built in the panel gets an ID made once from its first name (pockets, buildings, portals, kits, loot pools, tiers, boss encounters, quests, quest steps, NPCs, dialogs, mobs, scripts). Nobody types IDs any more, renaming changes only the name, and editors show the ID as read-only
- Names instead of IDs everywhere in the panel: search boxes, dropdowns, the quest graph and the script editor show names (items and mobs too) and save IDs; typing an ID still finds the entry. Script files keep their IDs
- Equipment set balancing in the admin panel: name and bonuses per set, saved in `config/cwp/equipment-sets/` over the mod's values and used at once
- Boss encounters: the boss can be any monster or a MobForge mob (`mobforge:<id>`); mounts, pets and animals can no longer be bosses
- The admin panel keeps its layout at every GUI scale; suggestion lists open downward
- Menu shell for CWP's screens with tabs, saved waypoints, route planner terrain, UI text that no longer overflows
- Fixed: pages with several rows of the same field (such as Roads) always reported unsaved changes and showed wrong values
- Instances wait for neighbouring chunks before clearing their edge columns
```

## Version 0.8.0 changelog

```markdown
- Instances build up to about 100 times faster: whole chunk sections and their light are copied from the saved pocket, and planning runs off the server thread, so even huge pockets build within seconds without lag spikes
- Deleting and wiping instances clears whole sections at once instead of block by block
- Saving a pocket in the workshop is much faster and also stores its sections and light (`generated/<namespace>/cwp_sections/`). Pockets saved with older versions still work; save them once in the workshop to get the full speed
- New instances are placed so their sections line up with the workshop (moved by at most 15 blocks inside their own slot); scripts, raids and portals follow the instance as before
- Raid wipes put back only the blocks that changed since the instance was built (chests are refilled), instead of building the whole pocket again; players inside get only those blocks
- Script buildings are placed and removed straight in the chunk sections, with light worked out per chunk instead of per block. In instances, untouched sections are swapped in one step (a building of 500,000 blocks takes well under a millisecond on the server thread), also when the same building is removed and placed again
- Buildings can now hold up to 524,288 blocks (was 131,072)
- New option `performance.copy_pocket_light` (default `true`)
```

## Version 0.7.1 changelog

```markdown
- Map (JourneyMap): roads and the route on the minimap are clipped at its edge; names of areas show on the fullscreen map only
- Map: other players as dots (clan orange, friends blue, others grey) within `map.player_radius` blocks, with a Players layer toggle
- Map: JourneyMap's own buttons are replaced by CWP's layer toggles (also after resizing or reopening the map); no JourneyMap waypoints, the right-click menu offers "Navigate here" and "Copy coordinates"
- Coordinates like `[x, y, z]` in chat (and JourneyMap's shared waypoints) become links that start the guide; `/cwpnavigate` accepts dimension ids again
- Bonus areas: names, a radius per area level for outposts, both editable in the admin panel; entering an area shows its name large on screen
- Boss encounters: bosses spawn and return to free ground inside their area, never outside it
```

## Version 0.7.0 changelog

```markdown
- MobForge scripts are written in a Python-style language (`.mfs`) and run on a script VM: functions, loops, conditions, variables; the old YAML step format is gone
- NPCs (`cwp:npc`): definitions, modes, downed and revive, commands, admin page and script functions
- Quests: chains, branching steps and outcomes, kill/dungeon/talk/escort/harvest/deliver/reach steps, shared requirements, reputation, dailies, clan quests, party credit, journal tracker
- Dialogs: YAML dialog trees with script conditions and actions and a dialog window
- Journal: a Completions section with quests, reputation, dungeons and raids
- Content packs: `/cwp content export` and `/cwp content import` move everything built for a server (pockets, scripts, mobs, loot pools, quests, fishing, ...) as `.cwppack` files; taken IDs are renumbered, a backup is made first
- Definitions (loot pools, fishing, mob loot, recipes, smithing and reforge tiers) are JSON files in `config/cwp/data`, shared by all worlds
- Scripts can let players break and place certain blocks in protected areas
- Server buildup mode (`/cwp buildup on|off`): no mobs spawn, blocks change only in build mode, noon, clear weather, no damage or hunger
- Boss encounters are now part of CWP (part `boss_encounters`, `/cwp encounter`, admin page Boss encounters): bosses in an area of the open world, lockout when leaving a fight, boss bars, loot pools for everyone inside and a respawn time. Definitions are stored in `config/cwp/data/boss_encounters.json` and travel in content packs. Encounters made with EchelonCore before 0.7.0 must be created again
```

## Version 0.6.2 changelog

```markdown
- Admin panel: flat new look without the module column; F6 opens it everywhere (inside a workshop: the workshop's pocket editor)
- Creating a pocket, portal, building, mob or loot pool asks only for the ID and opens the editor right away
- Buildings can start empty; set their area by typing the corners or by selecting them in the world (the panel closes for that and reopens afterwards)
- Category tabs above every list (All, each category, Uncategorized) with a "+" to create a new entry; Save and Discard only where something can be saved
- Input fields suggest values as soon as they are focused (worlds, players, enchantments, time zones, weekdays and more)
- Pick-one loot pools use weights; the editor shows each entry's resulting chance
- Portal locations snap to whole blocks
- Builder role and build mode (`/build`, `/cwp builder`), with per-builder ownership and `/build trust`
- The Loot Journal (Esc menu) replaces the Fishing Journal item
- Scripts: player lists, `teleport`, `boat`, `set_block`, `kill`, `revive_point`, random values, `shuffle`, `sequence`, and `run_script`/`stop_script`/`running()` to run scripts side by side
```

## Version 0.6.1 changelog

```markdown
- Charging platforms for scripts: event boxes can give per-player stacks (shown on the left as Charge), turn full stacks into a timed effect (Overcharge, always fatal when it runs out), allow a limited number of charges per platform, let stacks fade off the platform, and wipe the encounter when an activated platform stays empty
- Delivery boxes take an effect off players and count each delivery
- New condition `platform_active(...)` and new step `mob_hide(...)` (hide a boss between damage phases, keeping its health)
- Sound cues for platform activation, stacks, overcharge, the death value and deliveries
```

## Version 0.6.0 changelog

```markdown
- Workshop helpers: inside a workshop, builders see event boxes, areas, mob, portal, building and player spawns, sensors and more, with labels and facing arrows; a menu (F8) switches categories, teleports between helpers and lists them
- Move mode (F9): select helpers with left click and move them with the arrow keys (Shift: 5 blocks, Alt: up/down); scripts keep their comments
- F6/F7 open the workshop's pocket editor and script
- In creative, admins can also show and move portals, anomalies and bonus areas outside workshops (never in instances)
- Builder role with build mode (`/build`): its own inventory, creative and spectator, back to where you started when you leave; builders edit only their own pockets, portals, mobs, scripts and loot pools, and those of builders who trust them
- Accessory, buff food and ammo slots in the creative inventory
- Buildings placed by scripts skip air by default and remove only their own blocks; `mode="replace"` or `buildings.placement_mode: replace` keeps the old behaviour
```

## Version 0.5.0 changelog

```markdown
First public beta.

- One config file, `config/crazy-world-progression.yml`: switch each of the 25 parts on or off, choose how many instance and workshop worlds exist, and tune the tick time budget (the old performance properties file is imported automatically)
- Mods can keep the parts they need switched on (`requires_modules` in fabric.mod.json)
- Instance and workshop worlds are created at startup from the config
- The client settings screen is now "CWP Settings"; content mods can give it their own name
- Packets are only sent to games that listen for them, so a client without a part (or without CWP) is never disconnected
```

---

## 3. Upload checklist

| Field | Value |
|---|---|
| Project type | Mod |
| Name | Crazy World Progression |
| URL slug | `crazy-world-progression` |
| Summary | see section 1 |
| Categories | Library, Adventure, Game Mechanics (optionally Management) |
| Environment | Client and server: **required** on both |
| License | AGPL-3.0-only (the repository's `LICENSE`) |
| Source code | https://github.com/LeonHosch/CrazyWorldProgression |
| Issue tracker | https://github.com/LeonHosch/CrazyWorldProgression/issues |
| Icon | `src/main/resources/assets/crazy-world-progression/icon.png` |
| Gallery | screenshots of the skill tree, admin panel, party and clan windows, a scrolling chest |

**Version upload**

| Field | Value |
|---|---|
| File | `crazy-world-progression-0.8.2.jar` (not the `-sources` jar) |
| Version number | `0.8.2` |
| Version title | `0.8.2` |
| Release channel | **Beta** |
| Loaders | Fabric |
| Game versions | 26.2 |
| Dependencies | Fabric API: required · Simple Voice Chat: optional · JourneyMap: optional |
| Changelog | see section 2 |

Moderation usually looks at: a clear description of what the mod does, working source and issue links, a license that matches the repository, and a jar without bundled third-party mods. The only bundled libraries are SnakeYAML and SnakeYAML Engine (Apache 2.0, jar-in-jar), which is allowed.

When EchelonCore is published later, add CWP as a **required** dependency of it.
