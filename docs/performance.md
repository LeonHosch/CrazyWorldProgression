# Performance design and profiling

This page records why CWP schedules work as it does. Counts and cadences below describe the current code; they are not measured tick times or a throughput promise. Minecraft runs these callbacks in single player too, on the integrated server.

## Work cadence and ownership

| Work | Current behavior | Reason |
| --- | --- | --- |
| MobForge script execution | Server tick callback registered before portal and selection maintenance | A live encounter should make progress before reclaiming expired instances. Script-driven building changes and wipe recovery take priority over old-instance cleanup. |
| Portal contact | Client tests its rendered portal snapshot each client tick and sends a request on contact change | Avoid scanning every server player against every portal each server tick. The server still validates the claimed portal and player position. |
| Portal snapshots and expiry | Checked every 20 server ticks; snapshot is sent only when its hash changes | Reduce routine network traffic. Snapshot construction and hashing still scale with placed portals. |
| Building and portal editor previews | Checked every 40 server ticks for players in editor dimensions; unchanged payloads are not sent | Keep editor work away from normal players and avoid repeated transfers. |
| Random events | Scheduler checks every 20 server ticks | Second-level scheduling needs no per-tick scan. |
| MobForge AI targets | Registry work is staggered; several target checks run every 20 entity ticks with an entity-ID offset | Spread target searches across ticks instead of aligning all mobs on one tick. |

Sources: [initialization](../src/main/java/ekuzo/crazyworldprogression/CrazyWorldProgression.java), [portal maintenance](../src/main/java/ekuzo/crazyworldprogression/portals/PortalService.java), [portal networking](../src/main/java/ekuzo/crazyworldprogression/portals/PortalNetworking.java), [building preview](../src/main/java/ekuzo/crazyworldprogression/buildings/BuildingPreviewNetworking.java), [random events](../src/main/java/ekuzo/crazyworldprogression/events/RandomEventService.java), and [mob AI](../src/main/java/ekuzo/crazyworldprogression/mobforge/ai/MobAiRegistry.java).

## Many players online

Changes for 50-100 players at once. None of them changes how often something happens for a player; they only change when in the second it happens and how much work it takes.

- **Per-player checks are spread over the ticks** ([PlayerCadence](../src/main/java/ekuzo/crazyworldprogression/cleanup/PlayerCadence.java)). Quicksort, pets, buff food, build mode and quest checks still run every 20 (buff food: 10) ticks for each player, but each player on a tick offset by their entity id instead of everyone on the same tick.
- **Loaded mobs and NPCs come from an index** ([LoadedEntityIndex](../src/main/java/ekuzo/crazyworldprogression/cleanup/LoadedEntityIndex.java)) kept by the entity load and unload events. Mob abilities and `Npcs.loaded` no longer walk every entity of every world (items, orbs, projectiles included).
- **Quicksort** reads the block entity lists of the few chunks around the player instead of looking up all 1,331 positions of its cube, in the same order as before.
- **Instance start and end** no longer resend the restriction snapshot to every player when no restriction changed, and encode it once for everyone without player-specific states. The portal broadcast sends only the part that changed (usually the small hidden-dimension list, not the portal geometry).
- **Placed-block marks** are kept unboxed (`LongOpenHashSet`) and saved as long arrays; older saves load unchanged.

## Block work time budget

All block work (instance building, wipe rebuilds, script building pastes and removals, instance deletion and area clearing) runs inside one adjusting time budget per server tick, implemented in [TickBudget](../src/main/java/ekuzo/crazyworldprogression/cleanup/TickBudget.java):

- **Budget = tick length (50 ms) − server load − buffer**, kept between a minimum and a maximum. The server load is the server's average tick time minus the time this budget itself handed out, so block work does not shrink its own budget. Example: 15 ms load and a 10 ms buffer leave 25 ms per tick.
- **Priorities:**
  1. **Scripts** (building `add`/`delete`, clearing at `encounter_start`/`encounter_end`) always come first and may use up to `script_max_ms` per tick, however busy the server is, so raid and dungeon mechanics never stall.
  2. **Instance creation** and wipe rebuilds (and the building clears they wait for) come next. They keep room for what scripts usually need later in the tick and always get at least `min_budget_ms`.
  3. **Instance deletion** and admin area clearing come last and only use what is left, plus a small `cleanup_floor_ms` so slots are freed eventually.
- Settings live under `performance` in `config/crazy-world-progression.yml` ([configuration](configuration.md)): `tick_buffer_ms: 10`, `min_budget_ms: 2`, `max_budget_ms: 30`, `script_max_ms: 30`, `cleanup_floor_ms: 1`. Restart the server after changing them.
- Loops check the clock every 128 blocks. Some costs appear after the tick (chunk saving, lighting, sending block changes), which is what the buffer and the maximum leave room for.

## Instance building

Pockets have no size limit. A new dungeon or public instance is placed over several ticks within instance creation's share of the budget; several builds take turns so they progress together. Builds work in whole 16 x 16 x 16 sections, the unit Minecraft stores chunks in, instead of block by block:

- **Storage.** Saving a pocket writes a section snapshot ([PocketSnapshot](../src/main/java/ekuzo/crazyworldprogression/portals/PocketSnapshot.java)) to `generated/<namespace>/cwp_sections/<path>.dat` next to the structure file: one block container per section of the workshop (cut to the pocket's bounds), the data of its block entities, and the sky and block light of those sections and the ones around them, as the workshop had it. The structure file is still written for content packs. A snapshot is only used while it is at least as new as the structure file and comes from the same game version ([PocketSnapshots](../src/main/java/ekuzo/crazyworldprogression/portals/PocketSnapshots.java)); otherwise (older pockets, imports, another game version) the structure file is read and laid out into sections in memory, without light. The next save writes a fresh snapshot.
- **Planning, off the server thread.** The snapshot is read, decoded and laid out for the destination ([SectionPlan](../src/main/java/ekuzo/crazyworldprogression/portals/SectionPlan.java)) before the build touches the world: sections grouped by chunk column, block entities and points of interest found, and (when light is not copied) the blocks that need a light check listed. New instances are placed so they line up with the workshop's sections (moved by up to 15 blocks from the slot's centre; `PortalService.alignedInstanceOrigin`); workshops are rebuilt where they were captured, so both use the snapshot's sections as they are. Anything else is laid out into new sections off-thread.
- **Writing.** The server thread swaps each section for a copy of the planned one ([FastBlockWriter](../src/main/java/ekuzo/crazyworldprogression/portals/FastBlockWriter.java)), keeping the biomes: no neighbour updates, no per-block change packets, heightmaps rebuilt once per chunk, block entities created with their saved data, points of interest updated only in sections that have some. Chunks are loaded in the background ahead of the build; a build never loads or generates a chunk on the server thread but waits a tick instead. Each chunk being written is held loaded by a short ticket and marked for saving as soon as it is touched.
- **Light.** When the pocket lines up with its workshop and `performance.copy_pocket_light` is on, the workshop's light is handed to the light engine section by section before the blocks go in, the way Minecraft takes in the light of a chunk loaded from disk, and the column's sky light sources are set up once. Nothing is checked block by block. Light goes only into sections that hold blocks and their neighbours, since the engine keeps no light anywhere else. Otherwise every block whose light behaves differently from what it replaces is checked, sent to the light thread as one task per chunk.
- Players already in a chunk receive it as soon as it is complete (with copied light: once the light thread has taken it in). Players who enter meanwhile see "Your instance is being prepared… N%" on the action bar and are brought in when the build is finished. Pocket scripts start only after the build.
- **Wipes.** A raid wipe does not build the pocket again. Every section a build wrote is tracked ([TrackedSection](../src/main/java/ekuzo/crazyworldprogression/portals/TrackedSection.java), one flag and an initially empty position set per chunk section, kept by [LevelChunkSectionMixin](../src/main/java/ekuzo/crazyworldprogression/mixin/LevelChunkSectionMixin.java)): every block change in it after the build remembers its position. The wipe goes through the pocket's volume section by section and puts back only those positions, sends them to the players inside one by one and checks light only where a block's light changes; untouched sections are left alone, only their block entities get their saved data again (chests are refilled). A section that changed in more than 512 places, or that is not tracked (the server restarted, the chunk was unloaded, the pocket was saved again since the build), is written whole again with its light checked where it differs, and its chunk is sent again. Sections of the volume that should be empty but are not are emptied. Script buildings that lie completely inside the volume are not cleared first, since the wipe puts their sections back anyway; sections holding a building are written whole again. The log line says "Restored instance …" with how many sections were put back block by block or left unchanged.
- **Script buildings** ([BuildingWrites](../src/main/java/ekuzo/crazyworldprogression/portals/BuildingWrites.java)) are placed and removed straight in the chunk sections, instead of one `Level.setBlock` per block. Which block goes where is sorted into sections off the server thread once per placement. In an instance that lines up with its workshop, each section the building touches is also worked out off the thread as it will look afterwards (the pocket's section with the building on it, or taken off again), together with the block entities, points of interest, light checks and fluids that change. Every tracked section records what it holds (the pocket, or the pocket plus a given building at a given place); where a section still holds exactly what the plan expects and nothing in it changed, it is swapped in one step and its chunk is sent again once. Block entities elsewhere in it keep their contents. A section taken back to the pocket's own blocks counts as the pocket again, so placing and removing the same building again and again stays on the fast path. Any other section (changed by players or scripts, another building on it, outside an instance) is written block by block in the section: light checks go to the light thread as one task per chunk, heightmaps are rebuilt once per chunk, each changed block is sent to players on its own, and placed blocks react as with Level.setBlock (fluids start to flow). Walking mobs near a finished placement look for a new path once. Swapping a building of 500,000 blocks costs well under a millisecond on the server thread (block by block about 40 ms); the light thread still checks every block whose light changes.

The log line written when a build or clear finishes ("Built instance …", "Cleared instance …") gives blocks, whole sections, light checks, copied light sections, the server-thread milliseconds and the ticks it took. Compare it before and after a change with `/portal pockets stresstest <id> <x> <y> <z>`, which builds and saves a large test pocket.

Instance deletion goes one 16-block section at a time and empties every section the instance touched, since the slot belongs to the instance: sections holding only air are skipped, the rest are swapped for empty ones in one step, and only sections holding points of interest (such as beds) are cleared block by block. Light is rechecked block by block only next to sections outside the cleared area that still hold blocks (or are not loaded); everywhere else the light engine drops the light of the emptied space, which then reads as open sky, so clearing costs the light thread nothing. The chunks around the area are loaded in the background first so that decision can look at them.

Workshops are a pool: a pocket only has one while it is open. Closing a workshop (5 minutes after the last person left, after one more save) and deleting a pocket reset the workshop the same way in the background, at deletion's priority, and then free the slot for the next pocket. On every shutdown CWP notes the workshops no pocket uses, and on the next start, before any world loads, it deletes their folders. That gives the disk space back, since Minecraft never shrinks region files ([WorkshopWipes](../src/main/java/ekuzo/crazyworldprogression/portals/WorkshopWipes.java)).

Saving a pocket from its workshop is spread over ticks too ([PocketCaptures](../src/main/java/ekuzo/crazyworldprogression/portals/PocketCaptures.java)): it finds the build's bounds chunk by chunk (only blocks closer to the entry than the best spot so far are tested as entry spots), copies the sections inside the bounds whole within instance creation's share of the budget, together with their block entities and the light around them, and cuts them to the bounds and writes the snapshot and the structure file off the server thread. Chunks are loaded in the background ahead of time. Snapshots that are not cached yet are read and decoded off the server thread before an instance or workshop is built from them; they are kept in memory only as long as memory allows. Opening the workshop of an existing pocket builds it like an instance, and players who try to enter meanwhile are brought in when it is ready. Automatic saves only happen while someone is in the workshop (after 10 quiet seconds, or once a minute during continuous changes); when the last person leaves, however they leave, the latest state is saved once, and workshops nobody is in are never saved. Only the final save on server shutdown runs in one step.

## Portal contact and trust boundary

[Client contact detection](../src/client/java/ekuzo/crazyworldprogression/client/PortalClientRenderer.java) uses the client portal snapshot and shared [contact geometry](../src/main/java/ekuzo/crazyworldprogression/portals/PortalContactGeometry.java). A contact packet is only a request. [PortalService.requestPortalContact](../src/main/java/ekuzo/crazyworldprogression/portals/PortalService.java) rate limits requests, resolves the exact placed portal in the player's dimension, checks the player's real position inside its shape, and applies entry rules. Confirmation revalidates the pending entry before teleporting. Keep these server checks whenever client detection changes; client state is not authoritative.

This shifts the broad detection loop to each client, while server work occurs on contact rather than every player tick. Rendering and particles remain client-side. If players report missed contact, test fast movement and snapshot freshness before increasing server polling.

## Building preview cache

[BuildingPreviewNetworking](../src/main/java/ekuzo/crazyworldprogression/buildings/BuildingPreviewNetworking.java) caches serialized block occupancy per server and pocket editor. It reuses a snapshot while dimension, linked script IDs, script object identities, and building metadata match. It builds one snapshot per pocket per check, sends only when the player's last payload differs, and clears the cache on server stop. This avoids repeatedly saving structure NBT and rebuilding the occupied-block bitset for every editor viewer.

**Invalidation rule:** any new code path that mutates a building template or linked script must update the compared metadata/object or explicitly invalidate this cache. A raw on-disk structure edit that bypasses those paths is not detected merely because the file changed. Reload the relevant data after external edits and add a targeted invalidation hook if such edits become a supported live workflow. The cache holds serialized previews in memory, so profile its size if editors use many large buildings.

## Client caching of read-mostly data

**Rule: whenever a window or HUD shows data that rarely changes, the client keeps the last copy it received, and the server only rebuilds and resends it when something it depends on changed.** Use this for every new feature where it fits, and move existing features over to it when you touch them.

The pattern, as used by the [fishing journal](../src/main/java/ekuzo/crazyworldprogression/loot/FishingJournal.java):

1. **Pick a cheap change key per player** from everything the data depends on: a revision counter that the shared data bumps on every change (`FishingLootData.REVISION`, bumped from `setDirty()` of the fishing and loot pool data), plus small per-player values (caught count, fishing level). Never hash the data itself to build the key; that costs as much as rebuilding it.
2. **The server remembers the key it last sent** to each online player and forgets it on disconnect.
3. **When the key is unchanged**, send an empty "use your copy" message instead of the data. When it changed, rebuild, send, and store the new key.
4. **The client keeps the last full copy** and drops it on disconnect, so the first open after joining always loads fresh data.
5. **Keep the server authoritative.** The cache only decides what is displayed. Every action (reforge, repair, study, claim) is still checked on the server with real values, so a stale or tampered cache can never grant anything.
6. **Split live values from static ones.** Balances, inventory contents and anything that changes every few seconds go in their own small message. Only the slow-changing part is cached.

Candidates that still rebuild and send everything on every open or action:

| System | Sent today | Cacheable part | Change key |
| --- | --- | --- | --- |
| [Soulforging / enchanting](../src/main/java/ekuzo/crazyworldprogression/reforge/ReforgeNetworking.java) | Tiers, costs and nested enchantment pools as opening data, and again after every reforge | Tiers, costs, pools | Reforge data revision + enchanting proficiency + research levels |
| [Anvil smithing](../src/main/java/ekuzo/crazyworldprogression/smithing/SmithingNetworking.java) | All tiers, prices and failure chances plus balances at open and after every repair | Tiers, prices, failure chances | Smithing data revision + smithing proficiency |
| [Study table](../src/main/java/ekuzo/crazyworldprogression/reforge/ResearchService.java) | The full research list at open and after every study | Research list | Player's research revision (bumped when they study) |
| Loot pool editor and other admin pages | Full page snapshots | Page content | Data revision of that page's SavedData |

Balances and the item currently in a slot stay live in all of them. Note in this table when a system moves over to caching.

Exception: [crossbreeding](../src/main/java/ekuzo/crazyworldprogression/farming/CrossbreedingNetworking.java) must not send its recipes to the client, since undiscovered results are secret. It sends a small state for the current seed pair whenever the seeds change instead.

## Known costs to measure before 1.0

- [Building capture](../src/main/java/ekuzo/crazyworldprogression/buildings/BuildingService.java) calls `fillFromWorld` synchronously. Volume limits prevent unlimited input, but a large valid building can still produce a long tick.
- Encounter transitions and instance teardown have [world entity scans](../src/main/java/ekuzo/crazyworldprogression/mobforge/script/MobScriptExecutor.java), [raid entity scans](../src/main/java/ekuzo/crazyworldprogression/portals/RaidService.java), and [template entity scans](../src/main/java/ekuzo/crazyworldprogression/portals/PortalTemplateService.java). Measure them with high entity counts before adding indexes or chunk-scoped queries.
- Script conditions that count entities in a box and many simultaneous active scripts can add repeated per-tick queries. Measure actual script count and entity density before changing condition semantics.
- [PortalNetworking](../src/main/java/ekuzo/crazyworldprogression/portals/PortalNetworking.java) reconstructs and hashes the portal snapshot once per second even when unchanged. If portal counts grow substantially, measure this path and consider dirty-state invalidation.

These are inspection findings, not benchmark results. Optimize only after identifying a reproducible slow path.

## Profiling and release checks

Test both an integrated single-player server and a dedicated server. Record baseline and worst server tick time, client frame time, player/entity count, portal count, template volume, active script count, cleanup backlog, and whether chunks were already loaded. Compare: idle world; many players near portals; a large script building placement/removal; a raid wipe; simultaneous expired instances and area clears; several editor viewers; many mobs executing target logic. Run a Java profiler or Minecraft tick profiler over the spike, and compare stack samples rather than inferring cost from source alone.

When changing one of these paths, preserve server validation, cleanup cursor persistence/completion, cache invalidation, and the active-script priority. Verify the same scenario in single player because its integrated server runs the server-side callbacks. No live performance benchmark is recorded in this document yet.
