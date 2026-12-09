# Content packs

A content pack is one `.cwppack` file (a zip) with definitions: everything built for a server, without player progress. Use it to build content in singleplayer and move it to a server, to back up a server's content, or to ship content in a mod later.

## Folders

All folders are in `config/cwp`:

| Folder | What it holds |
| --- | --- |
| `export` | Packs written by `/cwp content export` |
| `export/backups` | A full export made before every import. `content.keep_backups` in `config/crazy-world-progression.yml` sets how many are kept (default 10). |
| `import` | Drop `.cwppack` files (or unzipped pack folders) here to import them |
| `import/done`, `import/failed` | Imported files are moved here, each with a `.log.txt` of what happened |

## Commands

| Command | What it does |
| --- | --- |
| `/cwp content export` | Everything into `export/all_<date>.cwppack` |
| `/cwp content export <kind>` | Every entry of one kind, with everything those entries use |
| `/cwp content export <kind> <id>` | One entry, with everything it uses (the loot pools a quest rewards, the scripts and buildings of a pocket, ...) |
| `/cwp content import` | Shows what the files in `import` would do. The full list goes to `config/cwp/import-preview.txt`. |
| `/cwp content import confirm` | Imports them, after a backup into `export/backups` |

The **Export** button in a pocket's editor writes the same pack as `/cwp content export pocket <id>`.

## Kinds

`loot_pool`, `reforge_pool`, `reforge_tier`, `cooking_recipe`, `fletching_recipe`, `crossbreeding_recipe`, `smithing_tier`, `building`, `mob_template`, `pocket`, `portal`, `fishing_place`, `fishing_rule`, `mob_loot`, `boss_encounter`, `script`, `quest`, `npc`, `dialog`. Other mods can register their own kinds.

## Importing

Nothing on the server is overwritten:

- An entry that is identical to one on the server is skipped.
- An entry whose ID is already taken by something different gets a new ID with a number (`raid_rewards` becomes `raid_rewards_2`). Every reference to it inside the pack (quests, scripts, portals, mob loot, ...) is changed to the new ID.
- Entries with fixed IDs (fishing places, mob loot for an entity type) cannot be renumbered; if the server already has a different one, the pack's entry is skipped and the preview says so.
- An entry that refers to something neither the pack nor the server has is listed as broken and not imported.

Pockets bring their saved blocks and are rebuilt in a free workshop. Portals keep their placements only inside the pocket's workshop; other placements arrive unplaced, ready to be placed on the new server.

## Where definitions live

Since 0.7, the definitions below are files in `config/cwp/data`, one JSON file each, instead of in the world. They are shared by every world of the game folder, like quests, NPCs and MobForge files, and can be versioned and compared. Edit a file by hand, then run `/cwp reload`. A file that cannot be read is left untouched and logged; its content stays empty until it is fixed.

`loot_pools.json`, `fishing.json`, `mob_loot.json`, `cooking.json`, `crossbreeding.json`, `smithing.json`, `reforge.json`, `fletching.json`, `admin_categories.json`, `boss_encounters.json`.

Buildings, pockets and portals stay in the world, because their blocks and placements belong to it. Content packs carry them between worlds.
