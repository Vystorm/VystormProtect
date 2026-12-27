## 0.14.0 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.
- Members with timed access to an area get one warning ten minutes before their access ends.
- The area chest menu closes when the plugin is disabled or reloaded.

## 0.13.0 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling now comes from Vystorm Core: config.yml, areas.yml and plugin-flags.yml with a typo are still left as they are and reported with line and column, the same as before.

## 0.12.2 — 2026-12-26

- `commands-blocked` and `commands-allowed` now catch a command under every name the server knows it by: with `tp` blocked, `/teleport`, `/tele`, `/essentials:tp` and the other aliases of the same command are blocked too. Vanilla's short forms count as one command (`tp`/`teleport`, `msg`/`tell`/`w`, `xp`/`experience`, `tm`/`teammsg`). An allowed command works under its aliases as well.
- The `chat-send` and `chat-receive` flags no longer read player positions on the chat thread; they use the block each player was last seen on, which moves, teleports, joins and a check every second keep current. This is safe on Folia.

## 0.12.1 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 0.12.0 — 2026-12-20

- Menu (/protect) is simpler. The first-start offer no longer prints "Vystorm Protect: nothing is protected yet." under its own heading, and its three buttons have no brackets ("Protect spawn, radius 32", "Choose radius", "Not now"). Each button explains itself on hover.
- While that offer is shown, the "Protect the spawn" tool button is hidden, so there is only one way in. It comes back once you dismiss the offer or an area exists.
- The two top tabs are now short ("Areas" and "Hub"), and the area tab "Values and lists" is now called "Rules", so they are no longer cut off on screen menus.
- Settings tab: the line about who wins where areas overlap only appears when the area really overlaps another one.
- People tab: "Add player" is the first button of the tab, and the extra "Add a player" heading around it is gone.
- More tab: "Show the border" and "Teleport to the centre" come first, then the preset, and "Delete area" is last.
- New "Reload" button in the Plugin part for admins. It does the same as /protect reload after you edit config.yml or areas.yml by hand.

## 0.11.0 — 2026-12-17

- The people of an area are known to other Vystorm plugins (Vystorm Core 0.88.2): Vystorm Paddock lets them handle the manager's animals there. Access with an end date stops on time. Switch it off in Paddock (`region-members.enabled`).
- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Apart from the points above, commands, permissions, configs and saved data stay the same.
- Requires Vystorm Core 0.88.0 or newer.

## 0.10.0 — 2026-12-16

- Runs on Folia. Area rules, flight, healing and the menus work on each player's own thread there; `/protect tp` reads the landing where the area lies and then moves the player.
- Requires Vystorm Core 0.88.0 or newer.
- New flag `end-crystals` (under `explosions-blocks`, which it follows until you set it): inside an area where it is denied nobody can set off an end crystal (hits, arrows, another blast), and crystal blasts break no blocks, item frames or armour stands there. Existing areas that deny explosions keep crystals safe at once.
- Item frames, paintings and armour stands: a blast now asks the flag of what exploded (creeper, TNT, end crystal ...) and `explosions-blocks` as well, and pulling a frame or stand with a fishing rod counts as changing it (`frames-stands`), even where fishing is allowed.

## 0.9.2 — 2026-12-09

- Personal time, weather, game mode and walk speed from an area now end however a player leaves it: by teleport, on foot, by world change, through death and respawn, or because the value or the whole area was removed while the player stood inside. Before, a player who teleported out of an area that had been created around them while they stood still kept the area's locked time (night stayed night). The same check also applies an area's lock when a player teleports into it.

## 0.9.1 (2026-12-07)

Chest lists with search and pages, confirmations, and many smaller fixes. Requires Vystorm Core 0.71.0 or newer (flags of other plugins: 0.74.0 or newer).

### Menus and commands

- Search and page through the chest lists of areas, members and groups. Pick single rule entries to remove, manage group attachments for the whole server and edit other plugins' flags of the public region.
- Both menus ask before protection is switched off. Messages and the border preview show their saved settings while protection is off. Staff who only have the bypass permission can open their toggle, and the main menu links back to Core's menu.
- Flight repairs can be previewed from the admin menu. Repairs for several players need `confirm` (`/protect fixflight all-online confirm`). Reset and copy of the public region list the affected worlds before you confirm.
- Console help lists the command syntax; tab completion suggests group actions and flag subjects.
- Staff can create a build-protected area in one step, choose a group preset without flight, keep plants growing in a safe area, give an area a display name (new permission `vystormprotect.value.set.display-name`, default true) and give a crew timed access in one edit.

### Areas and rules

- Rename, delete, copy and reset take the flags of other plugins along. Switching the public region on lists the groups and plugin features it will restrict. Every successful area edit is written to the server log with who changed it and the old and new value.
- A reload keeps the working protection when an area edit in the file is invalid. Edits of other plugins' flags notice changed files and reject broken rules.
- Spawn setup avoids area names that are taken and keeps to the radius limit. Changing a role keeps temporary access, and changing the kind of an area keeps its own priority. Limits for offline management survive restarts.
- Players riding something get the area effects of where they are. Personal time and weather come back after leaving an area that locks them. Area healing stops at each player's maximum health.
- Teleports to an area's centre look for a safe floor within the area's height range. Saved destinations work with world names that contain spaces. The border preview names the nearest edge and uses the protected height range.

### Messages

- Players get one border message per crossing, a notice that names the denied action, and feedback when their chat is muted or their access has run out. "This area is protected." is no longer repeated while a player keeps trying the same thing.
- New setting `bypass-reminder-seconds` (default 0: only when the bypass is switched on or off).
- New setting `repair.log-unexplained-flight` (default false): the once-per-start list of players with leftover flight from Protect 0.4.x/0.5.x is now off unless you switch it on. `/protect fixflight` works as before.

## 0.8.0 (2026-11-29)

This release brings two big parts: flags for the features of other Vystorm plugins, and the public region (planned as 0.7.0, which was never published on its own).

### Flags of other plugins

- **Flags of other plugins.** The Flags page of an area now has one section per installed Vystorm plugin, under the own flags. Each row is a feature of that plugin, for example a rail effect, a machine, tree felling or a portal, and has the same three states as every other flag: deny, allow, not set. Deny switches the feature off inside the area; the plugin's own switch in its config still comes first, so a flag never switches on what the plugin has off.
- **For whom:** features a player uses can be set for everyone, members, non-members, a group or a single player, exactly like the own flags (the own entry first, then groups by priority, then members or non-members, then everyone). Features that act without a player, such as a machine running, have one answer per place and are only listed under "everyone".
- **Public region:** the same sections are on the public region's Flags page, so a feature can be switched off for the whole world outside the areas, or for a permission group there. They count while the public region is switched on.
- Where areas overlap, the area that decides first is the same as for the own flags (priority, then the older area); an area that leaves a plugin flag unset passes it on to the area below and in the end to the public region.
- The bypass toggle lifts a denied plugin flag for the player who has it on. The master switch off means no plugin flag is denied.
- **Who may change them:** the new permission `vystormprotect.flag.plugins` (default true, so managers can set them in their areas; negate it to keep them admin-only). In the public region the permission for the public region is needed as before.
- The rows come from the plugins themselves: a plugin shows up once it is updated to offer its features as flags. This needs Vystorm Core 0.74.0 or newer; on an older Core the menu has no plugin sections and nothing else changes.
- New file `plugin-flags.yml` next to areas.yml holds these settings; areas.yml is unchanged. Renaming an area keeps its plugin flags, deleting it removes them. Flags of a plugin that is not installed at the moment stay stored.
- The chest menu (players without Vystorm Screens) has them too: the "Other plugins" tile after the flag groups shows one plugin at a time (click: next plugin, right click: back) and the flags for the chosen subject below.
- Not in this version: console commands for plugin flags.

### Public region

- **Public region: the normal world outside all areas.** Every world now has a public region for every block no area covers. Admins set flags there in `/protect` like in an area: no PvP in the wilderness, no creeper holes or no fire spread outside the towns, permission groups such as "players with `vystormprotect.public.miners` may build out there", and the lists `block-place`, `block-break`, `item-use`, `spawn-types` and `spawn-reasons` (deny lists only).
- **On the update nothing changes.** The public region is off and every flag is unset until an admin sets something and switches it on. Flags can be prepared while it is off and switched on (or off again) in one step. While it is off, nothing is asked outside the areas. areas.yml stays exactly as it is until a public region is set.
- **Areas win.** Inside an area the areas decide first, as before (priority, then the older area). A flag every area at a spot leaves on inherit falls through to the public region of that world, then vanilla: an arena with `pvp allow` stays an arena when the public region denies PvP.
- **One per world**, each with its own switch; "Copy to all" copies the settings to every other world whose public region is off; worlds that are on are left alone.
- Flags that need a border are not offered for the public region: entry and exit (with their vehicle and teleport forms), the entry messages, flight, and the flags about things crossing into an area (fluids, pistons, dispensers, hoppers, falling blocks, growing trees, sponges), and `winter`. Value flags, people, roles and command lists are not offered either.
- **Who may change it:** the new permission `vystormprotect.area.edit.public` (default op, part of `vystormprotect.flag.category.admin`, not of `vystormprotect.area.edit.all`), and the permission of every flag and list it changes, as in an area; switching on needs the permission of everything that starts to act. Everyone else who can open the menu sees it locked with the reason.
- **Safety:** before switching on rules that block players (building, using, moving, deny lists), the menu shows what will be blocked everywhere outside the areas and asks once; a player who types `protect public on` adds `confirm`. The bypass toggle and the per-flag bypass nodes lift it as they lift an area, it never blocks commands, and the console can always switch it off: `protect public off|on|reset [world]`.
- Menu: the public region is the first entry of the area list, with its state. Its page has the switch, "Copy to all", "Reset" and the parts flags, lists and groups, also in the chest menu. `/protect info` outside all areas names it and what it sets; the Overlaps part of an area names the flags that fall through to it.
- Console: `protect public [world]`, `protect public flag <flag> allow|deny|unset [world]`, `on|off|reset|copy [world]`, `lists ...` and `group ...`.
- Tools that ask Vystorm Core (bulk edits, block and area picks) get the same answer as building by hand for `build`, also in the public region; its block lists apply by hand only.
- areas.yml: a new section `public`, written only once a public region is set; such a file is version 5, so Protect 0.6.0 does not overwrite it. The file as it was is kept once as `areas.yml.before-v5`.
- Texts in all seven languages; README section "The public region".

## 0.6.0 (2026-11-27)

- **Fix: what an area gives a player no longer sticks after a quit or a restart inside the area.** Flight, game mode, walk speed and endless effects from an area are saved with the player by the server; until now (also in the released 0.4.1) a player who quit, was kicked, or was online during a restart while inside such an area kept it for good, for example flight after leaving the spawn. Now the plugin gives it all back before the player is saved (quit, kick, server stop, plugin disabled), when protection is switched off, after a world change and after respawn. Before it changes one of these it writes a marker into the player's data, so even after a crash the next join gives back exactly what the area had changed, once, and then applies the area at the spot as usual.
- **Fix: members of an area kept flight after leaving it.** Three causes. (1) A player whose saved data still had flight from the old bug and who joined or stood inside an area that grants him flight was never recorded as flying by that area, so leaving took nothing away; `/protect fixflight` skipped exactly these players. Now such flight counts as the area's (`flight.assume-area-grant`, default true; set it to false if another plugin or `/fly` gives flight on your server, since with true that flight ends when the player leaves a flight area), and `/protect fixflight` records it for players inside a flight area instead of skipping them. (2) Leaving by teleport (commands, portals, ender pearls) was judged at the old spot inside the area; it is now settled on the next tick. (3) Leaving in a vehicle sent no leave at all until the player got off; flight now ends on the first block outside, on getting off, and in any other case within a second. A player who flies out over the border stops flying and falls; the first landing within `flight.fall-grace-seconds` (default 5) does no damage.
- Players who are already stuck are not changed on their own (other plugins give flight too): each player in survival or adventure who can fly without an area granting it is named once per start in the server log, `/protect fixflight <player|all-online>` (admins, console) takes that flight away, and `repair.clear-unexplained-flight-on-join` in config.yml (default false) does it at every join. Flight given by another plugin or a `/fly` command cannot be told apart from stuck flight.
- **First change in behaviour: area managers lose the admin-grade settings until you grant them.** Managers (the manager role of an area, `vystormprotect.manage.<area>`, groups with the menu right) can no longer set invincible, keep inventory, keep levels, flight, game mode, heal and feed, walk speed, time and weather, respawn place and entry target, effects, the allowed and blocked commands, move the centre (or the area into another world), or grow an area beyond `limits.manager-max-radius` (new, default 128). Ops and admins keep all of it. To give it back to a rank in one line: `vystormprotect.flag.category.admin`.
- **Second change in behaviour: where areas overlap, the older area wins at equal priority** (until now the smaller area won). Priority still decides first and only admins change it; the kind only gives a new area its default priority (spawn 1000, safe 950). Size, shape and height no longer count, so nobody can win over a neighbour by making his area smaller or flatter.
  - On the update nothing changes: areas.yml never kept the order in which areas were made (it is written sorted by name), so existing areas are numbered once, in the order that decided for them until now. Wherever two existing areas overlap, the same one wins as before. The numbers are written to areas.yml (`created: <n>`).
  - What can change afterwards: a new area made inside or over an existing one of the same priority now loses there (before, a smaller new area won); for a small shop inside a big area of the same priority, give the shop a higher priority. Changing an area's size no longer changes who wins. An area added to areas.yml by hand without `created` counts as the newest.
  - Between areas there is still no "a deny always wins": the first area in this order that sets a flag decides. Deny over allow applies only among one player's groups of the same priority inside one area, as before.
  - The Settings part of an area and `protect info` list the areas it overlaps, who wins there and why ("older" or "priority N"). Making or resizing an area so that it newly overlaps one that wins there says so in the chat (information only).
- **Limits by permission.** `vystormprotect.limit.radius.<n>` sets the largest radius a player may give an area he manages (the highest granted number wins and replaces `limits.manager-max-radius`; `.unlimited` for none; never above `limits.max-radius`; ops and admins without a node have no limit, a number set for an op holds for him too; `vystormprotect.area.edit.radius-over-cap` still means no limit). `vystormprotect.limit.areas.<n>` sets how many areas a player may be a manager of through the plugin (manager role or a group with the menu right); default no limit, so nothing changes until you set one; making someone a manager beyond it is refused with the reason, existing assignments stay. The menu shows each player's radius limit and where it comes from; `/protect` in the console lists the patterns.
- **Rights per flag.** What a manager may change is now one permission each: `vystormprotect.flag.set.<flag>`, `vystormprotect.value.set.<value>`, `vystormprotect.list.set.<list>` and `vystormprotect.area.edit.<part>` (shape, radius, radius-over-cap, height, centre, world, yield, difficulty, people, groups). Everything else a manager could change before stays allowed by default; negate a permission to take one thing away. Category permissions (`vystormprotect.flag.category.mobs` and the other menu groups) and `...set.all` / `...edit.all` hold their children, so no wildcard support is needed. All of them are listed in plugin.yml (and so in `/vadmin permissions` and in the tab completion of permission plugins).
- A permission that is set for a player decides, granted or negated, also for an op or an admin; an op with nothing set may change everything. The console is never limited.
- A parent flag (for example `build` or `use-items`) can only be changed when every child that follows it may be changed too; the menu names the child that blocks it. Attaching a global group or choosing a group preset needs the permission of every flag it sets.
- The menu shows what you may not change, locked, with the reason (admins also see the permission), on the screen menu and in the chest menu. Prompts, the player picker and the console commands follow the same check, which runs at the one place where areas.yml is written.
- Group nodes: a manager may give a group only a node of the plugin's own family (`vystormprotect.group....`); a new node or switching on the menu right of a group needs the permission of every flag the group sets, and the people right. `/execute as` counts for the player it runs as.
- Existing areas keep every value they have, also settings a manager may no longer change.
- Texts in all seven languages; README section "Rights per flag" with the permission tables and examples.
- `/vadmin features` shows the switches `first-run-hint` and `deny-message` with a translated name and description ("First-run hint", "Deny message") instead of a name made from the key.

## 0.5.0 (not released, part of 0.6.0)

- **Adding people uses Vystorm Core's player picker.** In the People part of an area, "Add player" opens Core's player list with the tabs Online, Nearby, Recent and Search, instead of the plugin's own row of online players and the "Type a name" prompt. Search also finds players who are offline but have been on the server. Tick one or more players (up to 10 at a time, and never more than the area has room for) and they become builders, as before; players who are already in the area are not listed. Afterwards you are back on the People tab of the same area, on the screen menu and in the chest menu. The "+" button next to each area in the list opens the same picker.
- If Core's pickers are switched off (`pickers.enabled: false` in Core's config), the menu shows the online players and "Type a name" as before.
- `protect member <area> add <player> ...` in the console is unchanged.
- The plugin tells Vystorm Core its Spigot page, so Core's update check can name a newer version of the plugin.
- README: the comparison section and the names of other plugins are gone.

## 0.4.1 (2026-11-24)

- First public release. It contains everything listed below for 0.1.0 to 0.4.0 (those were test builds and were not released on their own).
- Needs Vystorm Core 0.71.0 or newer. With an older Core the plugin stays off and says in one console line which Core version it needs.
- Tools follow the same rights as building by hand: inside an area, builders, managers and admins with `/protect bypass` could break blocks by hand but were refused by tools, so choosing a block or an area in a Core menu said "You may not build here" and bulk edits that ask Core were refused too. Tools now get the same answer as building by hand: the player's own entry, groups, members and everybody else, time-limited access, the bypass toggle and `vystormprotect.bypass.build`, `yield-to`, height limits and overlapping areas. Where a `block-place` or `block-break` deny list applies, tools are refused, since they do not say which blocks they set; an edit that goes on after its player left is refused inside areas. Machines and edits without a player still follow the area's rule for everyone.
- An area's own group gets the permission `vystormprotect.group.<area>.<name>` by default (a global group keeps `vystormprotect.group.<name>`), so a player with the node of one group is never also put into a global group or another area's group of the same name.

## 0.4.0 (test build, not released)

- 67 new flags. Blocks and items: buckets (fill and empty), work blocks with anvils, enchanting tables, crafting tables, brewing stands and furnaces on their own, taking lectern books, respawn anchors, ender chests, beds, spawn eggs, bone meal, flint and steel, fire charges, turning items in frames, dressing armour stands, fireworks, throwing, fishing, trading, shearing, milking, leads and name tags.
- Combat and mobs: hurting villagers, monsters and golems on their own; phantom, patrol, animal and wandering trader spawns, raids; mob griefing split into creepers, endermen, withers, ghast fireballs, the ender dragon, ravagers, zombies on doors, silverfish, snow golem trails, mobs picking up items, farming villagers and sheep eating grass.
- World: TNT, lava fire and lightning fire on their own, lightning strikes, travel by portal, falling blocks, trees and sponges reaching in from outside, the dragon egg, ice and snow forming and melting, frost walker, grass, mycelium, vines, sculk and mushrooms spreading, plants growing, coral dying and other blocks fading. The `winter` flag is unchanged.
- Parent flags: `build`, `interact-containers`, `use-items`, `frames-stands`, `animals-hurt`, `monster-spawn`, `entity-grief`, `explosions-blocks` and `fire` now hold the new single flags. A single flag that is set decides for itself; one that is not set follows its parent. The menu shows them indented under the parent. Since anvils, crafting and enchanting tables follow `interact-containers` through `workstations`, an area that denies containers now also denies them: allow `workstations` to let players use them.
- Mob spawn lists by type and by spawn reason (allow list or deny list).
- Values `respawn-location` and `entry-target`, set in the menu to your own position.
- Access for a time: a person of an area can stay until removed or for 1 hour, 1 day or 7 days. Ended access stops counting at once and is dropped with the next saved change; players are told on joining how long their access still lasts. Console: `protect member <area> add <player> [role] [1h|1d|7d|forever]`.
- The spawn preset still means that players, mobs and the world change nothing; uses that change nothing (ender chests, beds, fireworks, throwing, fishing, trading, portals, hurting monsters, animal spawns) stay vanilla.
- Players who type a hidden console subcommand no longer get its arguments suggested.
- `areas.yml` is version 4 (ends of access). Older files are read as before and copied to `areas.yml.before-v4` on the first change; a builder group of version 3 gets the new player flags allowed.
- Redstone switching has no flag: it would have to be checked thousands of times a second.

## 0.3.0 (test build, not released)

- Groups with rights: players added by hand and everyone who holds the group's permission (ranks of a permission plugin work without any link). Rights are allow, deny or inherit per flag, with the presets builder, visitor and manager. A group belongs to one area or is a global group that areas use.
- The builder and manager of 0.2.0 are now the two built-in groups of every area; their rights can be changed.
- A flag can be set for everyone, for the members of an area, for everybody else, for one group or for one player. Inside an area the player's own entry decides first, then the groups by priority (deny wins at the same priority), then members or everybody else, then everyone.
- New flags: entry, exit, entry and exit by vehicle and by teleport, chorus fruit, flight, riptide, vehicle placing, mounting, fall damage, invincible, keep inventory, keep levels, chat send and receive.
- Value flags: greeting and farewell (chat, action bar or title), game mode, heal and feed with interval and limits, time and weather per player, walking speed.
- Lists: blocks to place and to break (allow or deny list), items that cannot be used, effects inside, blocked commands, only allowed commands.
- Permissions `vystormprotect.manage.<area>`, `vystormprotect.bypass.<flag>` and `vystormprotect.group.<name>`, registered with default false.
- The menu: "for whom" and a search field on the Flags part, a new part for values and lists, groups in the People part, global groups on the left, and a button on each area row to add a player at once. The chest menu has the same places.
- Console: `protect flag <area> <flag> <state> -s members|non-members|-g <group>|-p <player>`, `protect group ...`, `protect value ...`, `protect lists ...`.
- `areas.yml` is version 3. Files of version 1 and 2 are read as before and copied to `areas.yml.before-v3` on the first change.

## 0.2.0 (test build, not released)

- One menu: `/protect` opens it, and every area is made and managed there. The list of areas sits on the left (the one you stand in is marked), the selected area on the right with the parts Settings, Flags, People and More. The menu remembers the area and the part you had open. The chest menu for players without the Vystorm screens has the same places.
- "New area here" asks for a name with a free name already filled in, makes the area around you with radius 32 and the safe zone rules, and selects it. "Protect the spawn" is offered while the world has no spawn area.
- Areas can be renamed in the menu.
- People per area: builders may build and use everything in that area, managers may also change the area and its people. The world rules (explosions, fire, fluids, PvP, monsters) still apply to both. Add players who are online with one click or type the name of a player who has been on the server. Managers open `/protect` without a permission and see only their areas.
- An inner area's people are free of the outer area's player rules inside the inner area, so a shop inside the spawn can have its own builders.
- People of an area read "you may build here" in the entry message.
- The bypass toggle and the three switches (protection, entry messages, border preview) are in the menu.
- The subcommands are kept for the console and scripts and are no longer shown to players; `/protect bypass` stays as a quick toggle for staff. New console commands: `protect member <area> add|remove|list [player] [builder|manager]` and `protect rename <area> <new>`.
- The first-run line in the chat is now [Open /protect] [Protect spawn, radius 32].
- New areas start with the safe zone rules (0.1.0 used the spawn rules).
- In a second world the spawn area is called `spawn-<world>` when `spawn` is already taken.
- `areas.yml` is version 2 (people of an area). A version 1 file is read as before and copied to `areas.yml.before-v2` on the first change.

## 0.1.0 (2026-11-22, test build, not released)

- First version. Areas around a centre, circle or square, with an optional height range, any number per world.
- `/protect spawn [radius]` protects the world spawn in one step with the spawn preset.
- 29 flags with allow, deny or inherit per area; overlapping areas are ordered by priority, then size.
- Presets spawn, safe, market and arena.
- Every area is published as a Core region (kind `spawn` or `safe`), so the other Vystorm plugins respect it.
- Menus as Vystorm screens with a chest menu for everyone else, a border preview with particles, entry and exit messages in the action bar.
- Staff bypass with `/protect bypass` and a reminder while it is on.
- Placeholders `protect:area`, `protect:area_id`, `protect:pvp`, `protect:count`.
- Seven languages.
- Not yet: trust lists, blocking WorldEdit and FastAsyncWorldEdit edits, stopping a BlockIntegrations harvester or XP collector outside an area from reaching in.
