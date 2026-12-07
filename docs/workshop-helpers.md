# Workshop helpers and building placement

## Builders and build mode

There are two ranks (`CwpPermissions`):

- **Admins** are operators of level 2 or higher. They may do everything everywhere, including the real creative and spectator modes. Game mode changes no longer swap inventories, so an admin in `/gamemode creative` keeps their normal inventory.
- **Builders** have the builder role: `/cwp builder add <player>` (and `remove`, `list`). Admins always count as builders. With `permissions.builder: op1` in the config, operators of level 1 get the role too.
- **World builders** are builders with the world rank: `/cwp builder add <player> world` (gives the role too), `/cwp builder remove <player> world` takes only the rank. In build mode they also build in the main worlds (every world that is neither a workshop nor an instance), edit what nobody owns (older pockets, portals and so on), move world helpers with F8/F9, and use Mob drops, Fishing, and Echelon's Anomalies and Boss Encounters. What other builders own stays theirs. Items still can't be dropped or picked up in the main worlds in build mode.

Nobody but admins may be in creative or spectator outside build mode. Anyone else is switched to survival at login and within a second, with a chat message. Spectators inside instance worlds are left alone, because raids put downed players into spectator there.

### Build mode (`/build`)

- **`/build`** enters build mode where you stand. It saves your place, game mode, health, hunger and experience, and swaps in your **build inventory** (inventory, armor, offhand, accessories, buff food and ammo), which is completely separate from your normal one. `/build` again swaps your normal inventory back and puts you exactly where you were.
- Build mode starts in creative. **`/build spectator`** and **`/build creative`** switch between the two; build mode has no other mode. You take no damage in build mode.
- Entering a workshop (admin panel, Enter) starts build mode by itself. `/build` in a workshop saves it, leaves it and takes you back to where you started.
- Outside workshops you may edit, you can fly and look around, but you can't break, place, use or attack anything, and you can't drop or pick up items. Ender chests and portals don't work in build mode anywhere. Being taken into an instance ends build mode.
- Players who had a separate creative inventory from before keep it: it becomes their build inventory.
- **`/build test [kit]`** in a workshop (or **Test** with a **Kit** in the pocket editor) plays the saved build and its scripts alone in a fresh instance, through the first portal that leads into the pocket and with that portal's rules. Build mode ends, your own inventory is put away and the kit (or an empty inventory) is put on; when you leave the instance in any way, everything you carry is replaced by your own inventory again. Ender chests stay shut during a test. Unsaved edits are saved first (press Test again once that is done). The workshop itself is never changed.
- **Kits** (Build, Kits): save what you carry (in build mode your build inventory, with armor, offhand, accessories, buff food and ammo) under an ID. Saving the same ID replaces the kit; its author and admins delete it.

### Who edits what

Everything a builder creates in the admin panel belongs to them: pockets (with their workshop worlds), portals, buildings, mobs, scripts and loot pools. A builder may edit only what they own and what builders who trust them own. Admins edit everything.

- **`/build trust <player>`**, **`/build untrust <player>`**, **`/build trusted`**: whom you trust, and whose things you may edit. Trust goes one way: trusting Ben lets Ben edit your things, not you his.
- **`/build mine`** lists what you own.
- Things nobody created through the panel (older content, imported files, things made by commands) have no owner, so only admins and world builders edit them. An admin hands one over with `/cwp builder owner <player> <kind> <id>` (kinds: pocket, portal, building, mob, script, loot).
- A builder entering a workshop they may not edit is sent out of it. Helpers (F8/F9) show only in workshops you may edit.

### The admin panel for builders

Builders open the admin panel like admins (F6, rebindable in Controls, or `/cwp admin` for admins). Builders who aren't admins see only the **Build** pages: Pockets, Portals, Buildings, Mobs, Scripts and Loot pools. Mob drops, Fishing and Echelon's Anomalies and Boss Encounters need the world rank. The Moderate and Logs pages, and pages of other mods, stay admin-only unless that mod registers a `BuilderGate` (`AdminPanelRegistry.registerBuilderGate`). Lists hide the cards of things the builder may not edit. Spawning a mob, running a script and placing or moving a portal only work where the builder may build.

- The accessory, buff food and ammo slots also show on the creative inventory tab, right of the player (accessories and buff food on top, ammo below). Their effects work the same in every mode.
## World helpers outside workshops

Admins and world builders in creative mode see and move world objects within 128 blocks with **F8** and **F9**, in every world except instance worlds:

| Category | What | Moves |
| --- | --- | --- |
| Portals | Every named location of every portal (the marker is the portal's bottom centre) | x, y, z |
| Anomalies and boss areas | Veil anomalies and other restrictions; a boss encounter's area is one too | x, y, z |
| Bonus areas | Drawn as a circle on the ground | x and z only (they have no height) |
| Boss spawns (Echelon) | Where each boss of a boss encounter waits, with a facing arrow; moving one resets that encounter | x, y, z |

In a workshop these show together with the script helpers. Moves save at once to the object's own data, like editing it in the admin panel. Other mods add kinds with `WorkshopHelpers.registerProvider(key, provider)`.

## Helpers

Inside a workshop (a pocket's editor world), designers see the things the pocket's attached scripts place but players never see, including the scripts those start with `run_script` (and the scripts those start). Designers are builders who may edit that workshop (see above). Everyone else, and anyone outside a workshop, receives nothing: the server sends the helper list only to designers in that workshop, about once a second, and clears it when they leave or stop being designers.

| Category | Comes from | Drawn as |
| --- | --- | --- |
| Event boxes | `eventbox` steps | Outlined box (corners inclusive, like the script) |
| Event areas | `area` steps | Cylinder: circles at ± height, radius around the center |
| Mob spawns | `mob_spawn` steps (template or mob ID) | Marker, label with mob, count and tag; arrow to the AI target when the step sets one |
| Portal spawns | `portal(action="add")` steps | Marker with preset/location; arrow to the target when set. The portal shape itself is the existing purple preview |
| Building spawns | `building` steps | Outlined box of the building's size (label shows add/delete and `replace`); the existing purple block preview stays |
| Player spawns | Workshop entry, `encounter_end(spawn=…)`, `finish_instance(spawn=…)`, `teleport`, `boat`, `revive_point` | Marker |
| Redstone sensors | `redstone` steps | Outlined block |
| Block replacements | `replace_blocks` steps with corners, `set_block` | Outlined box |
| Auras | `aura` steps (not `remove`) | Circle of the aura radius |
| Effects | `particles`, `explosion`, `sound` with a location | Marker |

Every helper is labelled with its name and the script step that defines it (`script_id #step`). Labels show within 40 blocks, shapes within 160.

### Menu

Press **F8** in a workshop (Controls → CWP admin → *Workshop helpers menu*), run `/cwp workshop`, or click **Helpers** next to Enter/Leave in the pocket's admin editor. The menu has a switch per category with its count, **Show all**, **Show none**, and **Labels** on/off. These choices are saved per player (by UUID) on the designer's own game in `config/crazy-world-progression-workshop-helpers.properties`.

**Scripts** and **Encounters** open a list where you choose whose helpers you see: switch single scripts or encounters off, or press **Only** next to one to hide all the others (**Show all** brings them back). A step belongs to the encounter from its `encounter_start` to the matching `encounter_end`; name it with `encounter_start(name="crystal")`, otherwise it is listed as "encounter 1", "encounter 2" and so on. A script started with `run_script` inside an encounter counts as part of it, unless it has encounters of its own. Steps outside every encounter are listed as *Outside encounters*. The workshop entry and world helpers always show. These filters only change what you see; other designers keep their own, and they are saved with your other helper settings.

The bottom row works on the categories (and scripts and encounters) you have switched on:

- **Previous** / **Next** teleport you to the previous or next helper, in script and step order.
- **Nearest** names the closest helper and its script step without moving you.
- **List** prints the helpers with a count per category in chat. Click an entry to put a `/tp` to it in the chat box.

The same actions are available as `/cwp workshop list|next|previous|nearest [category]` (game masters). The server checks every request: you must be a designer inside a workshop.

### Keys

All inside a workshop, all rebindable under Controls → CWP admin:

| Key | Action |
| --- | --- |
| F6 | The admin panel key: inside a workshop it opens this workshop's pocket editor in the admin panel (game master), elsewhere the panel itself |
| F7 | Open the script attached to this workshop's pocket in the admin script editor (game master). With several attached, the first opens and chat names the count; pick the others in the pocket editor. With none, chat says so |
| F8 | Open the helper menu |
| F9 | Move mode on/off |
| Arrow keys (+Shift, +Alt) | Move the selection in move mode |
| G | Quick edit the selected helpers (move mode) |

Vanilla binds none of F6–F9 by default, and neither do JourneyMap or Simple Voice Chat.

### Moving helpers

Turn on **Move mode** in the menu or with **F9**. While it is on inside a workshop, clicks never break, place or use anything:

- **Left click** a shown helper to add it to the selection (selected helpers get a thick white outline). Helpers are picked through blocks; the nearest one along your crosshair wins, and a box you stand inside counts only when nothing else is in line.
- **Right click** a selected helper to deselect it. Right click at no helper to deselect everything.
- **Arrow keys** move every selected helper together: Up north (−Z), Down south (+Z), Left west (−X), Right east (+X). **Alt+Up/Down** moves up/down. Hold **Shift** to move 5 blocks. The arrow keys can be rebound under Controls → CWP admin.

The server moves them (same designer check as the helpers) and saves at once. Only the line of each moved step is rewritten in the script's `.mfs` file; other lines, indentation and comments stay as written. A box moves with both corners. Arrow targets (a mob's AI target, a portal's target) are absolute points and stay where they are. Moving the workshop entry changes the pocket's spawn. In the workshop, buildings are only previewed, so a moved building spawn moves its purple preview within about two seconds; running instances keep the script version they started with, and new instances place the building at the new spot in its placement mode. A `powered(x, y, z)` condition is not changed when a redstone sensor moves.

Turning move mode off, leaving the workshop or disconnecting clears the selection.

### Quick edit

With helpers selected in move mode, press **G** (rebindable) to open the quick edit menu. Each selected script step shows as its line from the script, such as `eventbox(name="gate_1", min=…, max=…, mode="players")`. Edit any line directly: name, corners, mode, count, tag or any other input. Changed lines are marked with `*`.

- **Rename all** sets a new name for every selected step: its `name`, or its `tag` when it has no name (mob spawns). `#` becomes the step's number in selection order, so `gate_#` gives `gate_1`, `gate_2`, `gate_3`. Press **Apply**, check the lines, then **Save**.
- **Rename uses** (on by default): when a step's name changes, the old name is also replaced wherever it appears as a whole quoted value in the same script, for example `players_in("gate")` in a condition. Other scripts are not changed.
- **Save** sends only the changed lines. The server checks that each line still reads as it did when the menu opened, and that the whole script still loads, before writing it. If not, that script is not saved and chat names the problem. Indentation and other lines stay as written.

The workshop entry and world helpers (portals, anomalies, bonus areas) are skipped; they have no script line.

## Building placement mode

`building(...)` steps place a saved building in one of two modes:

- **`skip_air`** (default): only the building's own blocks are placed. Blocks already standing in the building's empty space stay. `action="delete"`, a wipe, an encounter boundary and instance cleanup remove only the building's non-air positions, so the arena around and inside it is kept. Blocks the building overwrote are not restored.
- **`replace`** (the old behaviour): the building's air is written too, clearing its whole box, and removal clears the whole box.

Choose per step with `mode="replace"` or `mode="skip_air"`, for example `building(build_id="cwp:bridge", action="add", location={…}, mode="replace")`. Steps without a mode use `buildings.placement_mode` in `config/crazy-world-progression.yml` (`skip_air` unless you set `replace`). Scripts saved before this keep loading; their YAML only gets a `mode:` key once you choose one.

Each placement in an instance remembers its mode, so it is removed the way it was placed even if the config changes. Placements saved by older versions are treated as `replace`, which is how they were placed. If a building's saved blocks are deleted while a `skip_air` copy still stands, its removal falls back to clearing the box.

## Not built yet (suggestions)

- Undo for the last building placement. Buildings are only placed by scripts in instances today; a designer "place building here" tool in the workshop would come first.
- Duplicate an event box or area from the menu (copy a step with an offset).
- Undo for moves.
- Click a helper to open its script step in the admin script editor.
- Drag box corners in the world to edit event boxes.
- Per-helper colours from the script, and filtering by script.
