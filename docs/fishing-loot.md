# Fishing loot

Open **/cwp admin → Build → Fishing** and add a biome or pocket with the **+** button. Each biome or pocket can be added once; choosing one that already has fishing opens it instead, and the field only suggests places without fishing. A pocket matches catches inside its workshop and running instances, whatever biome is placed there, and takes precedence over the biome.

Each biome or pocket has two tabs of catches, built like loot pools: **Catches** is fishing in water, **Lava** is fishing in lava. A bobber in water uses the Catches tab only, one in lava the Lava tab only (a lava pool is a nested pool with the lava condition behind the scenes).

- The last rows of a tab add a catch directly: an item (or `currency:…`, `mount:…`, `pet:…`), its **weight** and amount, and the **Rank** (fishing proficiency, 1 Novice to 5 Master) it needs. **+ Nested pool** adds a group that opens in place (▸/▾) with its own add row; the **Nested pool bites when** dropdown in the add row sets its condition.
- Conditions exist on **nested pools only**, and a nested pool has **one** condition (or none): Day, Night, Clear or Rain. Everything inside it can only bite when that condition is true. For a second condition, put another nested pool inside it: a pool for "Night" containing a pool for "Rain" gives items that bite only on rainy nights. Items themselves have no conditions.
- Every row shows its weight, the resulting % and (for nested pools) its condition. **Edit** changes the item, weight, amount, rank, condition (nested pools) and chat announcement; **↑ / ↓** reorder; **Remove** deletes it.

One catch gives exactly one entry. It is picked by weight among the entries that can bite right now: an item the player has the rank for, or a nested pool whose condition matches and that holds something that can bite. A nested pool then picks one of its own entries by weight, the same way. **Vanilla fishing loot is switched off**: a place without a fishing setup, or one where nothing can bite right now (wrong time or weather, or every catch needs a higher rank), catches nothing. The % in the list is the odds when every entry can bite.

| Condition | Options |
| --- | --- |
| Time | No condition, Day, Night (world ticks 13000–22999 of the bobber's dimension) |
| Weather | No condition, Clear, Rain (also holds in thunderstorms) |

The vanilla fishing rod only bites in water, so lava catches need a lava-capable rod or bobber that calls `FishingLootService.catchAt(ServerLevel, ServerPlayer, BlockPos, FluidState)`. It never returns `null`: an empty list means nothing was caught, and vanilla loot is not used.

Worlds from before CWP 0.6.2 had several rulesets per biome or pocket, each with conditions and its own pool. They are merged once on load: each biome or pocket gets a new pool (`crazy-world-progression:fishing/<namespace>/<path>`) with the entries of all its rulesets, each carrying its ruleset's conditions. The odds stay the same: with one ruleset the weights are kept (a 25% entry becomes weight 25); with several, each entry's weight is its ruleset's weight times its share of the ruleset's pool. Pools that gave several drops per catch now give one by weight. The old pools stay as normal loot pools. The server log lists every merge ("Fishing rules merged: …").

Older worlds with a "thunder" condition now mean rain. Worlds from before conditions moved to nested pools (fishing data format 3) are converted once on load: a condition on an item, or several conditions on one nested pool, become nested pools of their own with the same odds (named like "Fishing: minecraft:river · lava"). The server log says how many pools changed.
