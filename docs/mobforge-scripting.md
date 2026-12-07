# MobForge scripting manual

MobForge scripts are plain UTF-8 `.mfs` files in `config/mobforge/scripts/`. They look like Python, but run through CWP's bounded game-script interpreter. They cannot import Python modules, access files, call Java methods, or execute arbitrary Python code. The script ID in the first line must match the filename, without `.mfs`, and use lowercase letters, digits, `_`, or `-`.

```python
script plate_encounter

# Coordinates in a pocket script are authored in the pocket editor.
eventbox(name="plate", min={"x":0,"y":64,"z":0}, max={"x":2,"y":66,"z":2})
variable(name="charge", operation="set", value="0")
event(condition="portal_used(\"cwp:entrance\")", variable="charge", operation="increment", value="1")

while kills("raid_add") < 6, max_iterations=1000:
    if players_in("plate") >= 2 and powered(10, 64, 5):
        trigger(event="cwp:plate_ready")
    else:
        wait(duration="1s")

if var("charge") >= 1:
    portal(portal="cwp:boss_gate", action="add", location="arena", position={"x":20,"y":64,"z":10})
```

## Layout and execution

- `script <id>` starts a file. Empty lines and `#` comments are allowed.
- Commands use named arguments: `mob_spawn(template="raid_zombie", count=3, location={"x":0,"y":64,"z":0})`.
- Use four spaces per indentation level. `if <condition>:`, `else:`, and `while <condition>:` define blocks. A block needs at least one command. The text format adds the matching end steps automatically.
- `while` accepts `max_iterations=<1..100000>` after the condition. The default is 1000. Each completed iteration yields until the next server tick, so live player, mob, portal, and redstone checks can change. An infinite true condition eventually reaches the configured cap and cancels that run.
- Scripts execute at most 256 operations per tick and wait across ticks. A run's variables, kill counts, watches, and portal counters belong to that run in that instance.
- Strings use quotes. Numeric and boolean values use `3`, `2.5`, `true`, or `false`. Positions use `{"x":0,"y":64,"z":0}`. For `variable` and `event`, `value` is a quoted whole number or `"true"`/`"false"`.

## Conditions

Use conditions in `if`, `while`, `wait`, and `event`. Combine them with `and`, `or`, and `not` (in that precedence order: `not`, then `and`, then `or`). Supported checks are:

| Check | Example | Meaning |
| --- | --- | --- |
| `kills(id)` | `kills("adds") >= 6` | Count mob deaths by `mob_spawn` tag, MobForge template ID, entity type ID, definition ID, or MobForge tag. |
| `portal_used(id)` | `portal_used("cwp:gate") >= 1` | Count successful uses of a portal ID in this run. |
| `players_in(box)` | `players_in("plate") >= 2` | Count players or matching mobs, according to the event box mode. |
| `platform_active(box)` | `platform_active("p1") == 1` | 1 once a charging platform has been entered (until it is declared again), else 0. |
| `box_triggers(box)` | `box_triggers("plate") >= 2` | Count transitions from empty to occupied in an event box. |
| `powered(x, y, z)` | `powered(10, 64, 5)` | Check redstone power at block coordinates. Pocket editor coordinates translate to the active instance. This is the editor's single redstone check. |
| `var(name)` | `var("charge") >= 3` | Read a run variable; unset variables read as zero. |
| `dead(tag)` | `dead("boss")` | True once every mob spawned with this tag is dead. |
| `health_percent(tag)` | `health_percent("boss") <= 0.5` | Combined health of the living mobs with this tag, as a fraction of their combined maximum. |
| `phase(tag)` | `phase("boss") == "enraged"` | Phase of the first living MobForge mob with this tag. |
| `blocks(box, block)` | `blocks("core", "minecraft:ancient_debris") > 0` | How many blocks of that type are in an event box (at most 65,536 blocks big). |
| `elapsed()` | `elapsed() < 1800` | Seconds since this script run started. |
| `alive(tag)` | `alive("guards") < 14` | How many mobs with this tag are alive (mobs in unloaded chunks count as alive). |
| `count(list)` | `count("hell") >= 1` | How many players a player list holds. |
| `standing(list)` | `standing("riders") >= 1` | How many players of a list are in this world, alive and not down (spectating). |
| `running(script)` | `running("ice_hell_1")` | True while a run of that script is active in this world (see `run_script`). |

`players_in(name)` also works for an `area`: it counts the players inside it right now.

The older `${kills.raid_add >= 6}` style still works in imported scripts and in the in-game condition fields. Conditions are deliberately limited: arithmetic, arbitrary function calls, and general Python expressions are not supported.

## Commands

All IDs that refer to registered content use their full namespace, such as `cwp:gate` or `minecraft:diamond`.

| Command | Example | Effect |
| --- | --- | --- |
| `mob_spawn` | `mob_spawn(template="raid_zombie", location={"x":0,"y":64,"z":0}, offset={"x":2,"y":0,"z":2}, count=3, tag="adds")` | Spawn mobs. Give exactly one of `template=` (a MobForge template) or `mob_id=` (an entity type or MobForge ID, such as `"minecraft:zombie"`). `count` defaults to 1. With `template=`, optional `ai={"mode":"nearest_player","combat":true,"range":32}` overrides the template AI. The optional `tag` names these mobs so `kills("adds")`, `dead("adds")`, `health_percent("adds")`, `phase("adds")`, `mob_cast` and `mob_phase` can refer to them. Several `mob_spawn` steps can share a tag. |
| `wait` | `wait(duration="1s")` | Pause for the full duration; accepts ticks (`40t`), seconds (`5s`), milliseconds (`500ms`), or minutes (`2m`). |
| `wait` | `wait(condition="dead(\"boss\")", timeout="5m")` | Poll until true, or cancel this run on timeout. |
| `mob_cast` | `mob_cast(mob="boss", ability="cwp:slam")` | Every living MobForge mob with this tag casts the ability. |
| `mob_phase` | `mob_phase(mob="boss", phase="enraged")` | Every living MobForge mob with this tag changes phase. |
| `trigger` | `trigger(event="cwp:plate_ready")` | Emit a script event. |
| `variable` | `variable(name="charge", operation="increment", value="1")` | Set or increment a run variable. |
| `event` | `event(condition="kills(\"raid_add\")", variable="charge", operation="increment", value="1")` | Register a watch. A bare `kills` or `portal_used` condition fires for each new occurrence; other conditions fire on false-to-true changes. |
| `eventbox` | `eventbox(name="plate", min={"x":0,"y":64,"z":0}, max={"x":2,"y":66,"z":2}, mode="players", player_variable="entered", count_variable="inside")` | Save every entering player's ID in `entered`, and continuously update the current occupancy in numeric variable `inside`. With `mode="mobs", mob_id="minecraft:zombie"`, the count tracks matching mobs. The maximum block is included. |
| `eventbox` (charging platform) | `eventbox(name="p1", min=…, max=…, stack_id="charge", stack_interval="1s", max_stacks=20, charges=1, on_max="minecraft:glowing", on_max_duration="60s", on_expire="explode", abandon_wipe="5s", abandon_recover=0.5)` | Every `stack_interval` each player inside (not creative or spectator) gains one stack of the per-player counter `stack_id`; boxes with the same `stack_id` add to the same stacks, and stacks stay when a player leaves. The action bar shows `Stacks n/max`. At `max_stacks` the stacks are used up: while the box has `charges` left (default 1) the player gets `on_max` for `on_max_duration` (omit for until removed), otherwise the player dies. With `on_expire="explode"` a player whose `on_max` runs out explodes (no block damage) and dies. With `abandon_wipe`, once the box has been entered, every tick it is empty adds a danger tick and every tick someone is inside removes `abandon_recover` (default 0.5); players within 48 blocks see the countdown, and at `abandon_wipe` the box explodes and the encounter wipes (`wipe()`). Defaults: `stack_interval` 1s, `max_stacks` 20. `stack_effect="crazy-world-progression:charge"` shows the stacks as that effect's level (CWP's Charge and Overcharge effects show on the left side of the screen with a timer bar); without it the action bar shows them. With `stack_decay="5s"`, a player standing on no platform of that `stack_id` loses a stack that often; stacks of a `stack_id` vanish when no platform uses it any more. Declaring the box again (with or without these options) replaces the platform: its charges and activation start over, and without `stack_id` it is a plain event box again. Sounds: activation, each stack, overcharge, each death-value step (a bell on the last one), a fuse while a timed charge runs, the delivery chime. |
| `mob_hide` | `mob_hide(tag="boss", hidden=true, location={"x":0,"y":40,"z":0})` | Hide the living mobs with this tag: invisible, invulnerable, without AI, gravity or sound, keeping their health. `hidden=false` shows them again. With `location` they are moved there. |
| `eventbox` (delivery) | `eventbox(name="core", min=…, max=…, remove_effect="minecraft:glowing", on_remove_variable="delivered")` | Takes `remove_effect` off every player inside (a charge that would explode is defused) and adds 1 to `on_remove_variable` for each removal. |
| `portal` | `portal(portal="cwp:gate", action="add", location="arena", position={"x":20,"y":64,"z":10})` | Place a copy of a saved portal preset at this position in this world or instance. `location` is the name of this copy: one preset can have several copies with different names, adding the same name again moves that copy, and `action="delete", location="arena"` removes just that copy. `action="delete"` without a location removes every copy of the preset in this instance, including its original placement. Coordinates portals also accept `target={...}`. |
| `building` | `building(build_id="cwp:bridge", action="add", location={"x":5,"y":64,"z":5})` | Paste saved blocks with their minimum corner here. By default only the building's own blocks are placed and `action="delete"` removes only those; `mode="replace"` also writes its air and clears its whole box on delete. See [workshop helpers](workshop-helpers.md#building-placement-mode). |
| `particles` | `particles(particle_id="minecraft:flame", location={"x":0,"y":65,"z":0}, offset={"x":1,"y":1,"z":1}, count=20, speed=0.1)` | Show a particle effect. Particles that require extra data are unsupported. |
| `explosion` | `explosion(location={"x":0,"y":65,"z":0}, power=2)` | Create an explosion that damages entities but leaves blocks intact. |
| `distances` | `distances(view=8, simulation=4)` | Change this instance's view and simulation distance in chunks (2–32). Leave one out to keep it; 0 returns to the portal's setting. Saving the portal or closing the instance applies the portal's setting again. Mobs only move inside the simulation distance of some player. |
| `sound` | `sound(sound_id="minecraft:entity.experience_orb.pickup", location={"x":0,"y":65,"z":0})` | Play a sound effect at the location. Leave out `location` to play it to every player in the script's world at full volume, following them as they move, for example encounter music: `sound(sound_id="minecraft:music_disc.pigstep")`. The sound ID must be registered by the game or a mod. |
| `sound_stop` | `sound_stop(sound_id="minecraft:music_disc.pigstep")` | Stop a sound that scripts played in this world, for every player in it. `sound_stop()` stops all of them. Wipes, `encounter_end()` and the end of a raid instance also stop every script sound. |
| `effect` | `effect(effect_id="minecraft:speed", player_id="entered", action="apply", amplifier=0)` | Apply an infinite effect to every player ID stored in `entered`. Omit `player_id` to target every player in the instance. Amplifier 0 is level I; the effect ID names the effect, not its level. Use `action="remove"` to remove that effect from the same targets. A literal player UUID also works. |
| `encounter_start` | `encounter_start(name="crystal")` | Begin raid encounter restrictions; each player has one revive to use. First clears everything the script manages (see below). The optional `name` (up to 48 characters, no `,` or `;`) groups the encounter's steps in the workshop helper filters. |
| `encounter_end` | `encounter_end(spawn={"x":-15,"y":64,"z":-10})` | Finish the raid encounter, reset revive and once-per-attempt entry state, and save a checkpoint for everyone inside. First clears everything the script manages (see below). The optional `spawn` becomes the rally, respawn and rejoin point, and is where a run resumed from this checkpoint starts. Outside an encounter, ordinary respawning is available. |
| `wipe` | `wipe()` | Fail the encounter, for example on an enrage timer. Everyone still standing is downed in place as a spectator (they do not die, so nothing drops) and an "Encounter failed" banner shows. After 5 seconds the encounter resets like a normal wipe. If `encounter_end()` runs within those 5 seconds, the reset is cancelled, everyone is brought back at the new spawn, and a "Cleared in the clutch!" banner shows. Operators can test it with `/cwp wipe` inside a raid. |
| `redstone_sensor` | `redstone_sensor(name="lever", position={"x":10,"y":64,"z":5})` | Legacy named redstone check; existing scripts still load. Use `powered(x, y, z)` for new scripts. |
| `reward_currency` | `reward_currency(currency="cwp:coins", amount=100)` | Credit each player currently in the pocket instance; currency must be player scoped. |
| `reward_item` | `reward_item(item="minecraft:diamond", count=1)` | Give each player currently in the pocket instance an item. |
| `reward_loot` | `reward_loot(loot_table="minecraft:chests/simple_dungeon", rolls=1)` | Roll a chest loot table separately for each player in the instance. |
| `skill_xp` | `skill_xp(amount=50, player="entered")` | Give skill XP to the players stored in `entered`, or to every player in the script's world when `player` is left out. The skill is dungeoning unless `skill=` names another one (`cooking`, `fishing`, `farming`, `mining`, `fighting`). Not repeated when an encounter resumes. |
| `loot` | `loot(lootpool_id="cwp:raid_rewards", player="entered")` | Roll a saved CWP loot pool for players stored in `entered`. Omit `player` to roll separately for every player in the pocket instance. A literal player UUID also works. |
| `achievement` | `achievement(achievement_id="echelon-core:mysteries/root", player="entered")` | Complete a real Minecraft advancement for players saved in `entered`. Omit `player` for everyone in the script's world. A literal player UUID also works. Advancements can unlock titles. |
| `finish_instance` | `finish_instance(spawn={"x":-15,"y":64,"z":-10})` | Mark the instance finished and clear this raid portal's checkpoints for everyone admitted to or recorded as visiting this instance. Once no players remain, the instance is cleaned up even if scripts are still running. Optional `spawn` changes the rally, respawn and rejoin point for this instance; omit it to keep the current point. |
| `area` | `area(name="star", center={"x":0,"y":64,"z":0}, radius=40, height=24, grace="20s", player_variable="present", count_variable="taking_part")` | A round event area: `radius` around the center, `height` blocks up and down (default 32). Players who enter join the list `present` and get a message. Someone on the list who leaves sees "Return to the event area: Ns" and is taken off the list when `grace` runs out; back in time, they stay on it. Give rewards with `player="present"` so only those still taking part get them. `count_variable` holds how many are on the list. With `defend_radius=7`, mobs kept in the area check every 3 seconds and most likely (65%) turn on a player within 7 blocks of the center (for example someone mining what the mobs guard). |
| `replace_blocks` | `replace_blocks(from="minecraft:ancient_debris", to="minecraft:cobblestone", area="core")` | Replace every block of one type with another, in a named area or event box, or between `min=` and `max=` (up to 4 million blocks). |
| `aura` | `aura(name="heat", effect_id="echelon-core:unbearable_heat", center={"x":0,"y":64,"z":0}, radius=9, interval="2s", max_stacks=5, duration="3s")` | A stacking effect: every `interval`, players within `radius` get one level more (up to `max_stacks`), each level lasting `duration`. It runs until `aura(name="heat", action="remove")` or the end of the run. Creative and spectator players are left out. |
| `message` | `message(text="Get away from the star!", player="present", style="title", color="dark_purple")` | Show text as `chat`, `actionbar` or `title` to a player list, or everyone in the world. `color` is a Minecraft colour name. |
| `mob_despawn` | `mob_despawn(mob="guards")` | Remove every living mob with this tag, with a puff of smoke. |
| `variable` (random) | `variable(name="pick", operation="random", min=1, max=3)` | Set the variable to a random whole number from `min` (default 1) to `max`, both included. |
| `variable` (copy) | `variable(name="next", operation="copy", value="route_2")` | Set the variable to the current value of another variable. |
| `players` | `players(list="hell", action="take", from="pool", count=1)` | Change a player list. `action="set"` (default) makes it a copy of `from`; `add` adds `from`'s players; `remove` takes `from`'s players off it; `keep` keeps only the players also in `from`; `take` moves `count` (default 1) random players from `from` that are not on it yet, off `from` when it is a list; `clear` empties it. Without `from`, the source is everyone in the script's world who is not a spectator. Any command with `player=` can use the list. |
| `teleport` | `teleport(player="hell", location={"x":0,"y":64,"z":0}, yaw=90)` | Move the players of a list (everyone in the world without `player`; spectators stay). A player riding a boat or other vehicle takes it, and everyone on it, along. `yaw` (0 south, 90 west, 180 north, -90 east) and `pitch` are optional. |
| `set_block` | `set_block(block="minecraft:sculk", location={"x":0,"y":64,"z":0})` | Place one block (its default state). `minecraft:air` removes the block there. |
| `kill` | `kill(player="hell")` | Kill the players of a list. In raids and dungeons they go down instead (see below). Creative and spectator players are left alone. |
| `boat` | `boat(player="team_a", location={"x":0,"y":64,"z":0}, yaw=90, locked=true)` | Spawn a boat at the location and seat the list's players on it, the first one steering (a boat seats two). `type` takes another vehicle entity ID (default `minecraft:oak_boat`). With `locked=true` a rider who gets off within 8 blocks is put back on. A new `boat` for a player replaces their old one; `boat(player="team_a", action="remove")` removes it. A boat is removed once none of its riders is on it, online, or standing any more, and with everything else the script manages at `encounter_start()`, `encounter_end()` and wipes. |
| `run_script` | `run_script(script="ice_hell_1", wait=true)` | Start another script in the same world or pocket instance, moved like this one. It runs at the same time and **shares this run's variables and player lists**, so it can read the plan and report back. With `wait=true` this script continues once it has finished. Do not use `encounter_start()`, `encounter_end()` or `finish_instance()` in started scripts; leave encounter boundaries to the pocket's own script. Started scripts stop on a wipe like the rest, and are not started by themselves when the pocket opens (do not also attach them to the pocket). |
| `stop_script` | `stop_script(script="ice_hell_1")` | Stop every run of that script in this world. |
| `revive_point` | `revive_point(player="riders", location={"x":0,"y":64,"z":0})` | In raids and dungeons, the list's players go down at this point (where teammates can revive them) instead of where they fell. `revive_point(player="riders", action="clear")` returns to the normal rules; `encounter_start()`, `encounter_end()` and wipes clear it too. Going down again within 5 seconds of a revive still uses the checkpoint spawn. |
| `shuffle` | `shuffle(name="route", count=3)` | Set `route_1` to `route_3` to the numbers 1 to 3 in random order. |
| `sequence` | `sequence(name="gate", length=8, options=3, answer="answer", hits=3)` | Set `gate_1` to `gate_8` to numbers from 1 to `options` (default 3) so that the number held by variable `answer` is the first to appear `hits` (default 3) times; before that, every other number appears fewer times. Values after the deciding one are random. Use it for callouts that are decided in advance. |

`mob_spawn` with `mob_id=` also takes:

- `area="star"`: the mobs stay in that area (they walk back from its edge and are put back in the middle when far out), drop targets outside it, and can only be hurt by players inside it.
- `per_player=1, max=6`: one more mob per player in the area beyond the first, but never more than `max`.
- `health=2, damage=1.5`: multiply the mob's health and attack damage.
- `fireproof=true`: undead mobs don't burn in daylight.
- `cap=8, cap_per_player=3, cap_after=2, cap_max=20` (needs `tag`): never more than 8 living mobs with this tag, 3 more for every player in the area beyond the second, and never more than 20. A spawn that would go over the cap spawns fewer (or none).

Scripts can also run outside pocket instances, for example placed in the overworld by a content mod's event (Echelon's Fallen Star). There, `loot()` needs `player=` (an area's player list).

The keys inside `ai={...}` use the existing MobForge AI fields: `mode`, `combat`, `target` (a position), `arrival_radius`, `player`, `range`, and any template-specific AI settings. `template_default` means omit `ai` entirely.

## Scripts running side by side

One script runs one step after another. When several things must happen at the same time, for example three players each riding their own course, let the pocket's script decide everything up front and start one small script per course with `run_script`. They share the variables and player lists of the script that started them, so the course scripts read their plan (who rides, which exit is right) and report back (for example `variable(name="hell_done", value="1")`), and the main script waits with `wait(condition="var(\"hell_done\") == 1 or not running(\"ice_hell_1\")", timeout="10m")`. Choose distinct variable names for each course. Because only the main script picks destinations, two course scripts cannot send players to the same place.

```python
script crystal_round

players(list="pool", action="set")
players(list="rider_a", action="take", from="pool")
players(list="rider_b", action="take", from="pool")
shuffle(name="start", count=3)             # start_1..start_3: each rider's first dimension
variable(name="answer_a", operation="random", min=1, max=3)
sequence(name="gate_a", length=8, answer="answer_a")
if var("start_1") == 1:
    teleport(player="rider_a", location={"x":100,"y":64,"z":0})
    boat(player="rider_a", location={"x":100,"y":64,"z":0}, locked=true)
    run_script(script="ice_hell_1")
```

## Raid example

```python
script boss_encounter

eventbox(name="start", min={"x":0,"y":64,"z":0}, max={"x":3,"y":67,"z":3})
wait(condition="players_in(\"start\") >= 6", timeout="30m")
encounter_start()
mob_spawn(template="raid_add", location={"x":12,"y":64,"z":12}, count=6, tag="adds")
while kills("adds") < 6, max_iterations=36000:
    wait(duration="1s")
encounter_end()
portal(portal="cwp:boss_gate", action="add", location="after_adds", position={"x":25,"y":64,"z":12})
finish_instance()
```

Configure the pocket's entrance portal as **Private** with instance mode **Raid** (or **Dungeon**), and set its party limit to the team size. A projected Coordinates portal with **Once per attempt** can serve as the encounter entrance. On a wipe, the pocket scripts restart and each player's once-per-attempt entry record clears.

A wipe, `encounter_end()`, or raid instance end removes all effects from players in that instance, stops every sound the scripts played there, and clears the script's variables. The player list and live count variables can be reused in a later encounter.

Use **Buildings** in `/cwp admin` to name and save a selected block range. The saved copy persists after the source blocks are removed. Scripts can paste or clear that copy at any location. Add `encounter_start()` before the fight if pre-fight sections should allow unlimited respawns.

When you enter the pocket editor, attached scripts show the non-air blocks of every building spawn as translucent purple blocks at the scripted coordinates. This is a preview only. In a live instance, the coordinates shift with the pocket so the building keeps the same position relative to the saved arena. Building copies are cleared on a wipe or when an instance slot is released, including copies outside the arena's captured range.
Scripted portal `add` locations are previewed there in the same purple, using each saved portal's shape, plane, width, and height. The preview does not open a portal or trigger travel.

## Encounter boundaries and checkpoints

`encounter_start()` and `encounter_end()` both clear everything the script manages in the instance before doing anything else: mobs the script spawned, pasted buildings, portal locations the script added, eventboxes, redstone sensors, and their counters. Re-add anything that should still exist after the boundary, such as an exit portal or bridge, with steps after it. `encounter_end()` also clears the script's variables (existing behavior); `encounter_start()` keeps them.

Each `encounter_end()` gives every party member in the instance a raid checkpoint for 24 hours. A new run, or a run restarted after a wipe, starts directly after the party leader's last completed `encounter_end()`. If that step has a `spawn`, players are moved there and it stays the rally point. Loot, achievements and other rewards right after it are skipped until the next `encounter_start()`, so they are not given twice. Without a `spawn`, players stay at the pocket's normal spawn.

## Deaths in raids and dungeons

Raids and dungeons (portals set to **Dungeon** access) use the same rules. Players never really die inside one. Instead they go down: no death screen, they become spectators at their **revive point**, and a "Revive <name>" marker appears there. Going down and being revived never touch the inventory. A downed spectator cannot fly more than 10 blocks from the revive point.

- The revive point is where they went down. If they fell out of the world, it is the last spot where they stood on solid ground, and they are moved there.
- If they go down again within 5 seconds of getting back up, or within 20 seconds when falling out of the world or drowning, the revive point is the checkpoint spawn instead (the last `encounter_end` spawn, or the pocket's spawn).
- Outside an encounter, after 15 seconds they can fly into their revive point to get back up there. The action bar counts down and then says so.
- In a dungeon, teammates can revive as often as they like. During an encounter, a dungeon that keeps inventory allows self-revive after 60 seconds; a dungeon without keep-inventory has no self-revive during encounters.
- In a raid, during an encounter there is no self-revive and each teammate has one revive per attempt.
- Reviving: right-click the marker and stay within 5 blocks for 2 seconds. The encounter wipes when everyone is down.

## Inventory orbs

Items are never dropped in a raid. Only when a wipe actually resets the encounter (not when a clutch clear cancels it), and only if the raid portal does not keep inventory, is each downed player's whole inventory stored in an **inventory orb** at their revive marker. Their inventory is then empty. The orb glows and shows "<name>'s inventory". Only its owner can right-click it to get every item back into its original slot. Items picked up since then move to free slots or, if there is no room, to the postmaster, and anything that still fits nowhere stays in the orb. If the same player wipes again before claiming it, the old orb and its contents are destroyed and the new inventory takes its place. Orbs survive encounter resets and server restarts, but an unclaimed orb is lost when the instance closes. Players who were inside when the encounter started but are offline during the wipe are included: the inventory they logged out with goes into their orb right away, and their inventory is emptied when they log back in. If that orb was destroyed by another wipe or the instance closed in the meantime, their inventory is still emptied. Logging back in before any wipe changes nothing.

## Wipes

When every party member is down, or a `wipe()` step runs, the encounter fails: an "Encounter failed" banner shows and the encounter resets 5 seconds later, back to the checkpoint and rally point, with everyone's previous game mode restored. The script keeps running during those 5 seconds, so if it reaches `encounter_end()` in time (for example, the boss dies to damage already dealt), the encounter counts as cleared: rewards and the checkpoint are given, everyone respawns at that step's spawn, and a "Cleared in the clutch!" banner shows.

## Editing, migration, and errors

Use the **MobForge** or **Pocket → Mob scripts** section in `/cwp admin` to create, edit, and save scripts in the in-game text editor. You can also modify `config/mobforge/scripts/<id>.mfs` and run `/mobforge reload` to load it. Failed files are logged with their filename; the server keeps other valid scripts.

Existing `.yml` and `.yaml` scripts still load. Saving one from the in-game editor converts it to `.mfs` and removes its old YAML file after the new file is written and validated. Keep a copy before editing an existing script by hand. Mob templates and other CWP configuration files still use their own formats.

## In-game editor

The in-game MobForge script editor shows the script's `.mfs` text in a multiline editor. Tab completes a command or condition together with its required inputs and selects the first one, so typing replaces it. Inside a call, Tab selects the next input (or the next coordinate inside a position), typing the start of an input name and pressing Tab adds that input, and Tab on an empty input adds the next missing required one. Otherwise Tab inserts four spaces. While Tab would insert something, the insertion shows as faded text after the cursor. Inside a quoted ID such as `sound_id`, `effect_id`, `particle_id`, `item`, `template`, `mob_id`, `ability`, `lootpool_id`, `build_id`, `portal`, `currency`, `achievement_id` or `loot_table`, a list of matching IDs opens as you type; it also finds near matches, so `explosion` finds `entity.generic.explode`. Tag, event box and variable inputs suggest the names the script already uses. Up and Down pick, Tab or Enter accepts, Escape closes the list. The panel right of the editor shows the inputs of the command or condition at the cursor: required ones (marked when missing; alternatives such as `template` or `mob_id` are grouped as "one of these"), optional ones, and an example. Saving preserves comments and formatting. To save a copy, change the ID in the first line before saving; the original stays as it is. The server checks administrator permission, the script ID, and every step before writing. The in-game editor accepts up to 65,536 characters; larger files can still be edited directly on the server.

Line numbers left of the editor are the file's line numbers, so they match the line in a load error. A block line that ends in `:` (`if`, `else:`, `while`) shows an arrow next to its number: click it to fold the block's indented body, and click again to unfold it. A folded header shows how many lines it hides. Folding only changes what you see: saving always writes the whole script, folded lines included. Deleting a folded header line deletes its hidden body too. Folds are kept while you stay in the editor and reset when you open a script again.

The editor colors the source: commands, conditions, input names, strings, numbers, comments and keywords (`if`, `while`, `else`, `and`, `or`, `not`, `true`, `false`) each have their own color, and thin guides mark each indentation level. The client checks the script a moment after you stop typing, the same way the server loads it. A problem shows in red above the editor, with a red line number and an underline on its line (or on the folded block that hides it). IDs such as sounds or templates are still only checked by the server when you save.

| Keys | What they do |
| --- | --- |
| Enter | New line with the same indentation, one level deeper after a line ending in `:` |
| Tab / Shift+Tab | Tab completes as described above. With several lines selected it indents them; Shift+Tab removes one level from the current or selected lines |
| Ctrl+K, then C | Comment out the current or selected lines (`# ` at their smallest indentation) |
| Ctrl+K, then U | Uncomment the current or selected lines |
| Ctrl+K, then 0 / J | Fold all outermost blocks / unfold everything |
| Ctrl+F | Find. Matches are highlighted; Enter jumps to the next, Shift+Enter to the previous, Escape closes. Text inside folded blocks is found by unfolding them |
| Ctrl+G | Go to a file line number, unfolding the block it is in |
| Ctrl+P | Insert the position of the block you look at (up to 64 blocks away) as `{"x":..,"y":..,"z":..}`. Inside an existing position it replaces it. Ctrl+Shift+P uses the block you stand in |
| Ctrl+Z / Ctrl+Y (or Ctrl+Shift+Z) | Undo / redo. Typing is grouped into steps; undo history is kept while the admin panel stays open |

## Renamed steps

Most older scripts still load, but the editor and saved scripts use the new names: `event_box` is now `eventbox`, `wait_until` is now `wait`, `portal_location` is now `portal`, `spawn` and `spawn_mobs` are now `mob_spawn`, and `set_phase` is now `mob_phase`. Replace any `sleep(duration="5s")` with `wait(duration="5s")`; the old `sleep` command no longer loads. `spawn_entity(id=…, at=…, save_as=…)` can no longer be added, but old scripts that use it still run: its `save_as` name works like a `mob_spawn` tag. Both `portal` and `building` use `action="add"` or `action="delete"`. The old `spawn`/`despawn` (building) and `remove`/`clear` (portal) values are still accepted and are converted to `add`/`delete`.
