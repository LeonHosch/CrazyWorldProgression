# Configuration

CWP keeps all of its settings in one file, `config/crazy-world-progression.yml`. CWP creates the file the first time the game or server starts, and rewrites it on every start. That way new settings appear in it, each with an explanation. Changes take effect after a restart.

The file has these sections:

- **modules:** turns each part of the framework on or off.
- **worlds:** sets how many instance and workshop worlds CWP creates.
- **performance:** the tick time budget for block work, in milliseconds.
- **permissions:** whether level-1 operators get the builder role.
- **buildings:** how script `building` steps without their own `mode` place and remove saved buildings.
- **content:** `keep_backups`, how many backups made before [content pack](content-packs.md) imports are kept.

## Parts

Each part is `true` (on) or `false` (off). A part that is off does nothing. It has no events or commands, no screens or admin pages, and its mixins are not applied, so it makes no changes to the game. Its items, menus, effects and saved data stay registered, though. A world that used the part still loads with its items and data intact, and switching the part back on brings everything back.

| Part | What it covers |
|---|---|
| `skill_trees` | YAML skill trees, the skill tree screen and `/skilltree` |
| `character_sheet` | The character sheet beside the inventory |
| `skills` | Skill levels gained by doing, and their passives |
| `equipment` | Equipment sets, protection stats and set effects |
| `smithing` | Craftsmanship: item quality from crafting, the smithing table, repairs and durability |
| `reforge` | Reforging and research |
| `fletching` | Arrow crafting and special arrow effects |
| `ammo` | Ammo slots and ammo switching |
| `accessories` | Accessory slots and the buff food slot |
| `farming` | Farming levels, produce quality, crossbreeding and animal produce |
| `cooking` | Cooking and food quality |
| `fishing` | Fishing loot, the fishing journal and fishing levels |
| `mob_loot` | Loot pools for mob drops |
| `storage` | Chest qualities, scrolling chests, chest filters, quicksort, sort buttons and item locks |
| `social` | Friends, clans, clan chat, clan missions and chest locks |
| `collectibles` | Collectibles and mounts |
| `divine_protection` | Divine protection |
| `respawn` | Respawn feedback and instant respawn |
| `titles` | Player titles |
| `currency` | Currency wallets and commands |
| `postmaster` | The postmaster |
| `random_events` | Random world events |
| `world_boundary` | The advanced world boundary, area restrictions and bonus areas |
| `portals` | Portals, pockets and workshops, instances, raids, parties, buildings and waypoints |
| `mobforge` | Custom mobs, their AI and encounter scripts |
| `boss_encounters` | Boss encounters: bosses in an area of the open world ([boss encounters](boss-encounters.md)); needs `world_boundary` |

Some things are always on because the parts depend on them: the stat system, the admin panel, area selection and the tick budget.

For example, a mod that only needs skill trees can set `skill_trees: true` and turn every other part off. A server set up this way runs no portal worlds at all.

On a server, each player's game reads its own copy of this file to decide which screens and client features to load. Ship the same file in your modpack. If the copies differ, nothing breaks: CWP only sends a packet when the other side listens for it. A player whose copy turns a part off simply doesn't get that part's screens.

### Parts another mod needs

A content mod can keep the parts it needs switched on by declaring them in its `fabric.mod.json`:

```json
"custom": {
  "crazy-world-progression": {
    "requires_modules": ["skill_trees", "portals"]
  }
}
```

A required part stays on even if the file says `false`. CWP logs a warning when that happens and notes it in the file next to the part. EchelonCore requires `mobforge`, `world_boundary`, `currency`, `collectibles`, `fletching`, `reforge`, `equipment`, `skill_trees`, `random_events`, `divine_protection`, `accessories` and `boss_encounters`. The admin panel's **CWP status** page lists every part and which mods need it.

## Worlds

```yaml
worlds:
  instances: 20
  workshops: 4
```

- **instances:** how many instances (dungeon runs, raids, public instances) can run at once. Each one needs its own world.
- **workshops:** how many pockets can be open for building at once. Any number of pockets can be saved. Opening a pocket builds it into a free workshop world from its saved blocks, like an instance; 5 minutes after the last person left, it is saved once more, its restrictions, portals and building records are put aside (under `crazy-world-progression:stored_pocket/<pocket>`), and the workshop is emptied and free for the next pocket. When all workshops are taken, opening another pocket says so.

Both can be set from 0 to 256. Every world is a loaded world, so only create as many as you need. With `portals` off, CWP creates no worlds, not even the shared portal workshop.

Minecraft can't add or remove worlds while a server is running, so CWP writes them as a data pack at startup. The pack goes in `.crazy-world-progression/worlds-pack` in the game folder and is always enabled. Lowering a count is safe:

- Pockets open in a workshop above the new count are closed at startup with what they were last saved as (always the latest unless the server crashed). A pocket that was never saved stays hidden until you raise the count again.
- The next load logs one `Failed to parse saved data for 'SavedDataType[minecraft:world_clocks]'` error for the removed instance worlds' clocks. It is harmless.

## Performance

```yaml
performance:
  tick_buffer_ms: 10.0
  min_budget_ms: 2.0
  max_budget_ms: 30.0
  script_max_ms: 30.0
  cleanup_floor_ms: 1.0
  copy_pocket_light: true
```

See [performance](performance.md) for how the budget is shared between scripts, instance building and cleanup. `copy_pocket_light`: instances take the light their pocket's workshop had, section by section, instead of the light engine working it out again block by block. Set it to `false` if an instance ever shows wrong light.

## Permissions

```yaml
permissions:
  builder: op2
```

Builders get the role with `/cwp builder add <player>` and build in build mode (`/build`). Admins (operator level 2 or higher) are always builders and are the only ones allowed in the real creative and spectator modes. `op2` (default): only the role and admins. `op1`: operators of level 1 get the builder role too. See [builders and build mode](workshop-helpers.md#builders-and-build-mode).

## Server buildup mode

Not in the config file: an admin switches it with `/cwp buildup on|off` (or **Turn on/off** on the admin panel's CWP status page) while the server runs; `/cwp buildup` shows its state. It is saved in `config/cwp/data/buildup.json` (`active` and `saved_rules`, the game rule values from before) and applied again after a restart. Like the other files there it belongs to the game folder, so in singleplayer it holds for every world.

While it is on:

- **No mobs spawn.** No mob is added to any world: natural spawns, new chunks and structures, spawners and trial spawners, breeding, raids and patrols, MobForge scripts, spawn eggs and `/summon`. Exceptions: CWP NPCs, and mobs a builder in build mode places with a spawn egg. Mobs already there stay.
- **Blocks change only in build mode** (`/build`), for admins too. Everyone else cannot break or place blocks, use items on blocks (buckets, flint and steel, fire charges, bone meal, hoes, shovels, axes, ...), trample farmland, or hit or use armor stands, item frames, paintings and other non-living entities. Chests, doors, buttons and other blocks that work with an empty hand still work.
- **Easier building:** explosions and fire change no block (with the `world_boundary` part on), time stands at noon, the weather is clear, random ticks are off, inventories are kept, and players take no damage (except the void and `/kill`) and stay fed.
- Every player sees the boss bar **Server-Aufbau aktiv**.

Game rules it sets (and puts back on `off`): `spawn_mobs`, `spawn_monsters`, `spawn_patrols`, `spawn_wandering_traders`, `spawn_wardens`, `spawn_phantoms`, `spawner_blocks_work`, `raids`, `advance_time`, `advance_weather`, `mob_griefing`, `tnt_explodes` off; `fire_spread_radius_around_player` and `random_tick_speed` 0; `keep_inventory` on. Time and weather are not put back: the clock and weather run on from noon and clear.

## Buildings

```yaml
buildings:
  placement_mode: skip_air
```

`skip_air` (default) places only a building's own blocks and removes only those. `replace` writes its air as well and clears its whole box on removal (the behaviour before this setting). A step's own `mode` wins. See [workshop helpers](workshop-helpers.md#building-placement-mode).
