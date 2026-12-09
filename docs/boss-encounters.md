# Boss encounters

A boss encounter places one or more bosses in an area of the open world. Players who enter the area fight them, and everyone inside when the last boss falls gets the encounter's loot pools. Then the bosses come back after a respawn time.

Boss encounters are part `boss_encounters` in `config/crazy-world-progression.yml` and need `world_boundary`, because each encounter's area is a restriction.

## How a fight works

- The area is invisible and passable, and nobody can break or place blocks in it or within its **protection radius** (8 blocks by default). No mobs spawn there by themselves.
- Entering the area shows the encounter's name as a title.
- The bosses wait until a player inside the area comes within the **aggro radius** (12 blocks) or hits one. Creative players never start a fight by coming close.
- During the fight each boss has a boss bar for the players inside. Bosses and the hostile mobs they summon only target players inside the area, and players outside cannot hurt the bosses. A boss that strays out of the area walks back, or is put back when it strays far.
- A player may spend 10 seconds outside the area in total during one fight (all trips out added up). After that the area turns solid and visible for that player only, until the encounter resets.
- When nobody is left inside, the fight resets: the bosses come back at full health and everyone may enter.
- When all bosses are dead, every player inside gets the loot pools. The encounter is then cleared: the area stays open and safe, and the bosses come back after the **respawn time** (30 minutes by default), once nobody is inside.
- A fight does not survive a server restart; it starts over with fresh bosses.

## Making one

Admins use the admin panel's **Boss encounters** page (Build, Creatures) or `/cwp encounter`. Builders need the world rank.

1. Create it with an ID and an area around you: `/cwp encounter create crypt sphere 24` (also `cylinder <radius> <height>`, `cube <width> <height> <depth>`, `pyramid <width> <height> <depth>`). An ID without a namespace gets `crazy-world-progression:`.
2. Stand where a boss should wait and run `/cwp encounter boss add crypt <entity type>`. Any entity type works, including MobForge and Echelon bosses.
3. Attach loot pools: `/cwp encounter loot add crypt <pool>`.
4. Adjust `name`, `aggro`, `respawn`, `shape` or `move <id> here` if needed. `reset` brings the bosses back at once.

In build mode, **F8/F9** show where each boss waits and let you move it; moving one resets the encounter.

## Where it is stored

- The definitions are in `config/cwp/data/boss_encounters.json`, shared by all worlds of the game folder. Edit the file by hand and run `/cwp reload`, or move encounters between servers with content packs (kind `boss_encounter`; the loot pools they use come along).
- What a fight is doing (idle, active, cleared and until when) and which entities were spawned is saved in the world.
- Each encounter owns the restriction `<namespace>:encounter/<path>`. CWP keeps it equal to the definition; change the area through the encounter, not with restriction commands.

Encounters from versions before 0.7.0 (when they were part of EchelonCore and stored in the world) are not carried over. Create them again.

## For other mods

`ekuzo.crazyworldprogression.encounter.BossEncounters`:

| Method | Use |
| --- | --- |
| `onChange(Consumer<MinecraftServer>)` | Called at the end of a tick in which an encounter changed (for maps) |
| `list(server)`, `get(server, id)` | The definitions |
| `state(server, id)`, `respawnIn(server, id)` | Idle, active or cleared, and seconds until a cleared encounter's bosses may return |
| `ownsArea(restrictionId)` | Leave encounter areas out of your own area lists |
| `manages(mob)`, `mayTarget(mob, player)` | For boss entities: let the encounter own the boss bar, and only target players in an active arena |

EchelonCore uses these for its JourneyMap layer and its bosses.
