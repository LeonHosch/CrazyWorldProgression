# Loot pools

Open the CWP admin panel and choose **Loot Pools**. The tab works like Pockets, Portals and Buildings: click **Create**, enter a namespaced pool ID such as `cwp:raid_rewards` and a display name, and the pool opens in its editor. Pools are saved in `config/cwp/data/loot_pools.json`, shared by every world of the game folder.

The editor lists the pool's entries. The last row adds an entry directly: type an item (a dropdown suggests items with their icons; `currency:…`, `mount:…`, `pet:…` and `vanilla:<mob>` for a mob's vanilla drops), its chance (or weight in a nested pool) and an amount such as `2` or `1-3`, then click **Add**. **+ Nested pool** adds a nested pool with that chance. Nested pools open and close in place (▸/▾): their entries appear indented, followed by a row to add to that nested pool. Nested pools can contain more nested pools, up to 16 levels deep.

Each entry row has **Edit** (chance or weight, amount, chat announcement; a nested pool's name), **↑ / ↓** to reorder, and **Remove**. Which nested pools are open is remembered per player while the server runs.

An item's optional **Level** is a minimum level for the stat associated with the roll. A blank value means no level requirement. Fishing rolls check it against the player's fishing level (the `addFishingLevel` stat from skill trees and sets): entries above it are left out, as if they were not in the pool, so a pick-one pool shares its odds among the rest. Other rolls do not check levels yet.

The **Loot Journal** (Esc menu → Loot Journal) lists every fishing biome or pocket and its fish. Caught fish show as themselves, uncaught ones as a grey fish, and fish above the player's fishing level as a black fish.

How a pool rolls:

- **A top-level pool rolls every entry on its own.** A 100% entry always drops, and a 25% entry drops in about 1 of 4 rolls. Entries do not affect each other. For example, a currency reward at 100%, a sword at 10% and a nested armor pool at 25% are three separate rolls.
- **A nested pool first rolls its own chance in its parent. If that roll succeeds, it picks exactly one of its entries.** Inside a nested pool, each entry's percentage is its share of the pick. For example, four armor pieces at 25% each are equally likely. If the shares do not add up to 100%, they are scaled. The editor shows the total and each entry's real odds. A nested entry that is itself a nested pool continues the same way.

Chances accept up to two decimal places, such as `2.5`. Removing a nested pool entry also deletes that nested pool, unless another pool or a script still uses it. Deleting a top-level pool deletes the nested pools that only it uses. Nested pools are not listed on the main Loot Pools page; open them from their parent.

Pools saved before this change keep their odds. Old **Pick one** weights are converted to shares when the world loads.

Add `loot(lootpool_id="cwp:raid_rewards")` to a pocket script to roll the pool once for each player in the instance. Set `player="entered"` to use the player list collected by an event box, or set `player` to a UUID. Loot pools can be edited without changing scripts that reference their ID. The older `reward_loot` command still rolls a vanilla loot table for existing scripts.

Every targeted player gets an independent roll. Each item entry has a **Chat: off / Chat: on** toggle in the pool table, and the same setting is on its Edit page. It is off by default. When it is on and a player rolls that item, everyone sees "Player just got [Item]" in chat, or "Player just got 3x [Item]" for more than one. Hovering the item shows its tooltip, and the name uses its rarity color and custom name.

Item rewards go into the player's inventory first, but only as much as really fits. This also applies in creative mode, where Minecraft would otherwise delete items that do not fit. Whatever does not fit goes to the player's persistent **Postmaster**, which has 20 usable collection slots. The player gets one chat message per roll with a clickable **[Open postmaster]** link. Players can also open it with `/postmaster` and take items into their inventory; the postmaster does not accept manual deposits. After a roll, players with a postmaster more than half full (over 10 of 20 slots) get a warning to clear it. If the postmaster is full too, the remainder drops on the ground at the player's feet, where any player can pick it up, and the player is told so. Loot is only rolled for players who are online in the pocket instance, so there is no offline delivery.
