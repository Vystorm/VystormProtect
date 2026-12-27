# Vystorm Protect

Free spawn and area protection for Paper 1.20.6 to 26.x, Java 21 or newer (the build compiles it against the Paper 1.20.6 API). Checked on Purpur 26.3, Paper 1.20.6 and Spigot 26.2; it also runs on Folia. It needs [Vystorm Core](https://www.spigotmc.org/resources/139848/) 0.91.0 or newer (free); with an older Core it stays off and says so in one console line.

Everything is done in one menu: type `/protect`.

- **Areas by radius:** a circle (default) or a square around a centre, with an optional height range, in any world. As many areas as you like, each with its own name.
- **Spawn in one click:** "Protect the spawn" in the menu protects the world spawn with radius 32: no building, no PvP, no monsters, no explosions, no fire, no griefing mobs. Doors, buttons, damage and hunger stay as in vanilla.
- **Flags per area:** every rule is allow, deny or inherit. Where areas overlap, the higher priority wins, then the older area (the one made first); size and shape do not count. Only admins change the priority. A flag set to inherit is decided by the next area below, then by the public region of the world (see below; it is off and empty until you set it), and in the end by vanilla.
- **People and groups:** add players to an area as builders or managers, for good or for an hour, a day or a week, make groups with their own rights, or let a permission decide who is in a group (that is how the ranks of a permission plugin come in). A flag can be set for everyone, for the members of an area, for everybody else, for one group or for one player.
- **Values and lists:** greeting and farewell texts, game mode, healing and feeding, time and weather per player, walking speed, effects, block and item lists, blocked or allowed commands.
- **Works with the other Vystorm plugins:** every area is published as a Core region (kind `spawn` or `safe`, id `vprotect.<name>`), so Vystorm Winter lays no snow inside, BlockIntegrations traps and towers stay off, CustomTrees leaves it alone, and plugins that read region flags (`build`, `pvp`, `explosions` ...) see the same rules.
- **Languages:** 16 languages (English, German, French, Spanish, Italian, Brazilian Portuguese, Russian, Simplified Chinese, Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek) through the Vystorm Core language system.

A fresh install protects nothing. Admins get one line in the chat after joining: [Open /protect] [Protect spawn, radius 32].

Set `spawn-protection=0` in `server.properties` so vanilla's own spawn protection does not block players before this plugin decides. The plugin never changes `server.properties`.

## The menu

`/protect` (or `/vprotect`) opens it. Players with the Vystorm screens see a screen, everyone else gets the same menu as a chest.

- **Left:** your areas with shape, radius, world and kind; the area you stand in is marked, and each row has a button to add a player to that area at once. Below them "New area here" (asks for a name, a free name such as `area-3` is already filled in, the radius is capped by the server limit; append `+build` to restrict building, or use the name alone to inherit building rules) and, while the world has no spawn area, "Protect the spawn". Then the plugin part (your bypass and the three switches: protection, entry messages, border preview) and the groups for all areas.
- **Right, for the selected area:**
  - *Settings:* name, shape, radius (slider and exact number), centre to your spot, height limit with lowest and highest y, region kind, priority, "Estates plots decide inside", difficulty profile.
  - *Flags:* first choose for whom (everyone, members, everybody else, a group, a player) and, if you like, type part of a flag's name to find it. Then every flag in its group, each row switching deny, allow and inherit.
  - *Values and lists:* the value flags (typed, empty means not set) and the lists, one row per entry to remove and a row to add one.
  - *People:* everyone added as builder or manager (click to change the role, or remove them; choose how long their access lasts: until removed, 1 hour, 1 day or 7 days), "Add player" (Core's player picker: players online, nearby or seen recently, or a name search that also finds players who are offline but have been on the server; the chosen players become builders and you come back to this tab), the area's groups (priority, permission, rights preset, players) and the global groups the area uses.
  - *More:* presets, border preview with particles, teleport to the centre, delete (asks first).

The menu remembers the area, the part and the "for whom" you had open. In the chest the bottom row switches between the parts; on the flags page the top row picks the group of flags and the head in the corner switches for whom.

To let everyone open chests or use doors in an area, set `interact-containers` or `interact-doors` to allow there; people and groups are only needed when some players should have other rules than the rest.

## People, groups and who decides

Every area has two built-in groups: **builder** (every player flag allowed: building, using, moving) and **manager** (the same, and they may change the area in the menu). The people added in the People part are in one of these. Their rights can be changed like those of any group.

A **group** has a name, players added by hand, a permission (a new global group gets `vystormprotect.group.<name>`, an area's own group `vystormprotect.group.<area>.<name>`, so that the group `shop` of one area never puts players into a global group `shop` or into the `shop` group of another area; you can type any other, for example the node of a rank in your permission plugin; empty means only the players added by hand), a priority and rights: allow, deny or inherit per flag. Presets: builder, visitor (doors and buttons only), manager. A group belongs to one area, or it is a global group in the left part of the menu that any area can use.

Inside one area the first of these that is not inherit decides for a player:

1. the player's own entry ("for whom: player"),
2. the player's groups, the highest group priority first; among groups of the same priority deny wins over allow,
3. "members" (the player is in any group of the area or has an own entry) or "everybody else",
4. "everyone": the area's own flags.

When all of them inherit, the next area at that spot decides (higher priority first, at equal priority the older area), then the public region of the world while it is switched on, and in the end vanilla. There is no "a deny always wins" between areas: the first area in that order that sets the flag decides, deny or allow. Deny wins only among one player's groups of the same priority inside one area (above).

Overlaps in the menu: the Settings part of an area lists every area it overlaps, who wins there and why ("older" or "priority N"); `protect info <area>` prints the same. Whoever makes an area or changes its size, shape, centre, height or priority so that it newly overlaps an area that wins there is told so in the chat. This is information only: an area never gains precedence by its geometry. The kind only gives a new area its default priority (spawn 1000, safe 950); after that only the priority counts. The world itself (fire, explosions, fluids, mobs) only ever uses "everyone".

Who holds a group's permission is looked up when a player joins, every 5 seconds and after every change in the menu, never while a block is placed or broken. A change of rank therefore counts after at most 5 seconds.

Tools follow the same rights as building by hand: bulk edits that ask Vystorm Core and choosing a block or an area in a Core menu let builders, managers and admins in bypass work where they may build, and refuse everybody else. Where a `block-place` or `block-break` deny list applies, tools are refused, because they do not say which blocks they set.

## Permissions

| Permission | Default | What it allows |
| --- | --- | --- |
| `vystormprotect.admin` | op | The whole menu: every area, the global groups, the plugin switches |
| `vystormprotect.bypass` | op | The bypass toggle: build and use everything in every area while it is on (set `bypass-reminder-seconds` to enable periodic reminders) |
| `vystormprotect.manage.<area>` | false | Manage that one area in the menu, like its managers |
| `vystormprotect.bypass.<flag>` | false | That flag never applies to the player, for example `vystormprotect.bypass.entry` |
| `vystormprotect.group.<name>` | false | Being in the global group of that name (the node a new global group gets) |
| `vystormprotect.group.<area>.<name>` | false | Being in that area's own group of that name (the node a new area group gets) |

The last three are registered with default false, so being op does not put anyone into a group or lift a flag. Managers of an area need no permission: they open `/protect` and see only the areas they manage. What they may change there is decided per flag, value, list and area part (see "Rights per flag" below). Deleting, renaming, kind, priority, teleport, new areas and the global groups stay with admins. This is a protection plugin: players cannot claim areas of their own.

## Rights per flag

Who may open an area is unchanged (admins, the area's managers, `vystormprotect.manage.<area>`, groups with the menu right). What a manager may change there is one permission each:

- `vystormprotect.flag.set.<flag>` for every flag, for example `vystormprotect.flag.set.pvp`;
- `vystormprotect.value.set.<value>` for every value, for example `vystormprotect.value.set.greeting`;
- `vystormprotect.list.set.<list>` for every list, for example `vystormprotect.list.set.block-break`;
- `vystormprotect.area.edit.<part>` for `shape`, `radius`, `radius-over-cap`, `height`, `centre`, `world`, `yield`, `difficulty`, `people` and `groups`.

How they decide:

- Everything a manager could change before stays allowed by default (default true). Take one thing away by negating its permission, for example `vystormprotect.flag.set.pvp` set to false.
- The admin-grade settings (table below) default to op. Give them back to a rank with `vystormprotect.flag.category.admin`, or one at a time.
- A permission that is set for a player decides, granted or negated, also for an op or an admin. An op with nothing set may change everything; ops need no grant.
- The console is never limited. Admins (`vystormprotect.admin`) may change everything that is not negated for them.
- A manager may always make an area smaller. How far he may grow it is his radius limit (below). Moving the centre needs `vystormprotect.area.edit.centre`, moving it into another world also `vystormprotect.area.edit.world`.

Limits by permission (a number at the end of the node; the highest granted number wins and replaces the default, `.unlimited` means no limit, a negated node is ignored; read from the player's effective permissions, so it works with any permission plugin, and `*` or op never count as a number):

| Permission | Limit | Without a node |
| --- | --- | --- |
| `vystormprotect.limit.radius.<n>` | the largest radius the player may give an area he manages (never above `limits.max-radius`) | `limits.manager-max-radius` (default 128); ops, admins and holders of `vystormprotect.area.edit.radius-over-cap` have no limit. A number set for an op holds for him too. |
| `vystormprotect.limit.areas.<n>` | how many areas the player may be a manager of through the plugin (the manager role, or a group with the menu right) | no limit |

The area limit is checked when someone is made a manager in the menu or by command: it is refused with the reason, and assignments that existed before stay. A player who is offline is checked against the limit last seen while he was online (none if he was not online since the start). The menu shows each player's largest radius and where it comes from.

Examples: `/lp group vip permission set vystormprotect.limit.radius.256`, `/lp group default permission set vystormprotect.limit.areas.2`.
- A parent flag (for example `build`) changes every child that is not set on its own (for example `bucket-fill`). So the parent can only be changed when every such child may be changed too; the menu names the child that blocks it.
- Attaching a global group to an area brings that group's rights into the area, so it needs the permission of every flag the group sets. A group preset sets many flags at once and needs all of them.
- A setting the player may not change stays visible in the menu, shown locked with the reason (admins also see the permission). Values that were set before the permission was taken away stay in force.
- The same check runs for the screen menu, the chest menu, every prompt and the console commands.

Examples for LuckPerms (plain permission nodes, they work the same in any permission plugin):

- Managers may not change PvP: `/lp group manager permission set vystormprotect.flag.set.pvp false`
- Managers may not touch any mob flag: `/lp group manager permission set vystormprotect.flag.category.mobs false`
- Moderators get the admin-grade settings back: `/lp group moderator permission set vystormprotect.flag.category.admin true`
- Team leads may set the game mode: `/lp group lead permission set vystormprotect.value.set.game-mode true`
- An op who must not set flight: `/lp user Alex permission set vystormprotect.flag.set.flight false`

<!-- rights-table:start (generated from SetRights by RightsDocsTest) -->

Admin-grade settings (default op, everything else defaults to true):

| Permission | Why only ops have it by default |
| --- | --- |
| `vystormprotect.flag.set.invincible` | nobody inside can be hurt, a god mode for everyone in the area |
| `vystormprotect.flag.set.keep-inventory` | dying inside costs no items |
| `vystormprotect.flag.set.keep-xp` | dying inside costs no levels |
| `vystormprotect.flag.set.flight` | survival players can fly inside |
| `vystormprotect.value.set.game-mode` | puts players inside into creative or spectator mode |
| `vystormprotect.value.set.heal-amount` | free healing (or damage) every few seconds |
| `vystormprotect.value.set.heal-every` | free healing (or damage) every few seconds |
| `vystormprotect.value.set.heal-min` | free healing (or damage) every few seconds |
| `vystormprotect.value.set.heal-max` | free healing (or damage) every few seconds |
| `vystormprotect.value.set.feed-amount` | free food (or hunger) every few seconds |
| `vystormprotect.value.set.feed-every` | free food (or hunger) every few seconds |
| `vystormprotect.value.set.feed-min` | free food (or hunger) every few seconds |
| `vystormprotect.value.set.feed-max` | free food (or hunger) every few seconds |
| `vystormprotect.value.set.time-lock` | sets the time of day every player inside sees |
| `vystormprotect.value.set.weather-lock` | sets the weather every player inside sees |
| `vystormprotect.value.set.walk-speed` | makes players inside faster or slower than the game allows |
| `vystormprotect.value.set.respawn-location` | moves where players respawn, also into other worlds |
| `vystormprotect.value.set.entry-target` | teleports everyone who walks in, also into other worlds |
| `vystormprotect.list.set.effects` | free potion effects for everyone inside (speed, regeneration, resistance ...) |
| `vystormprotect.list.set.commands-blocked` | takes commands away from players inside |
| `vystormprotect.list.set.commands-allowed` | leaves players inside only the listed commands |
| `vystormprotect.area.edit.centre` | moves the protection onto other players' land |
| `vystormprotect.area.edit.world` | moves the area into another world (needs centre too) |
| `vystormprotect.area.edit.radius-over-cap` | grows the area beyond limits.manager-max-radius (up to limits.max-radius) |
| `vystormprotect.area.edit.public` | sets the rules of the whole world outside all areas (the public region) and switches them on or off |

Parent permissions (default false; granting or negating one grants or negates all its children):

| Permission | Holds |
| --- | --- |
| `vystormprotect.flag.category.building` | Every flag of the menu group building except the admin-grade ones: `build`, `crop-trample`, `vehicles-break`, `bucket-fill`, `bucket-empty` |
| `vystormprotect.flag.category.interaction` | Every flag of the menu group interaction except the admin-grade ones: `interact-containers`, `interact-doors`, `interact-buttons`, `interact-redstone`, `use-items`, `frames-stands`, `item-drop`, `item-pickup`, `workstations`, `anvil`, `enchanting-table`, `crafting-table`, `brewing-stand`, `furnaces`, `lectern-take`, `respawn-anchor`, `ender-chest`, `bed`, `spawn-eggs`, `bone-meal`, `flint-and-steel`, `fire-charge`, `frame-rotate`, `armor-stand-use` |
| `vystormprotect.flag.category.items` | Every flag of the menu group items except the admin-grade ones: `fireworks`, `throw-items`, `fishing` |
| `vystormprotect.flag.category.creatures` | Every flag of the menu group creatures except the admin-grade ones: `villager-trading`, `shearing`, `milking`, `leash`, `name-tag` |
| `vystormprotect.flag.category.combat` | Every flag of the menu group combat except the admin-grade ones: `pvp`, `damage`, `animals-hurt`, `hunger`, `hurt-villagers`, `hurt-monsters`, `hurt-golems` |
| `vystormprotect.flag.category.mobs` | Every flag of the menu group mobs except the admin-grade ones: `monster-spawn`, `entity-grief`, `phantom-spawn`, `patrol-spawn`, `animal-spawn`, `trader-spawn`, `raids`, `creeper-blocks`, `enderman-pickup`, `wither-blocks`, `ghast-blocks`, `dragon-blocks`, `ravager-blocks`, `zombie-doors`, `silverfish-blocks`, `snow-golem-trail`, `mob-pickup`, `villager-farming`, `sheep-eat-grass` |
| `vystormprotect.flag.category.environment` | Every flag of the menu group environment except the admin-grade ones: `explosions-blocks`, `fire`, `fluid-inflow`, `pistons-cross`, `dispense-in`, `hopper-out`, `portals-create`, `leaf-decay`, `winter`, `tnt`, `lava-fire`, `lightning-fire`, `lightning`, `portal-use`, `falling-blocks-in`, `growth-in`, `sponges-in`, `dragon-egg`, `end-crystals` |
| `vystormprotect.flag.category.world` | Every flag of the menu group world except the admin-grade ones: `ice-form`, `ice-melt`, `snow-form`, `snow-melt`, `frost-walker`, `grass-spread`, `mycelium-spread`, `vine-spread`, `sculk-spread`, `mushroom-spread`, `crop-growth`, `coral-death`, `block-fade` |
| `vystormprotect.flag.category.movement` | Every flag of the menu group movement except the admin-grade ones: `elytra`, `pearls`, `entry`, `exit`, `entry-vehicle`, `exit-vehicle`, `entry-teleport`, `exit-teleport`, `chorus-fruit`, `riptide`, `vehicle-place`, `mount` |
| `vystormprotect.flag.category.player` | Every flag of the menu group player except the admin-grade ones: `fall-damage`, `chat-send`, `chat-receive` |
| `vystormprotect.flag.category.messages` | Every flag of the menu group messages except the admin-grade ones: `entry-messages` |
| `vystormprotect.flag.category.admin` | Every admin-grade setting (flags, values, lists, centre, world, radius over the cap, the public region); default op: `vystormprotect.flag.set.invincible`, `vystormprotect.flag.set.keep-inventory`, `vystormprotect.flag.set.keep-xp`, `vystormprotect.flag.set.flight`, `vystormprotect.value.set.game-mode`, `vystormprotect.value.set.heal-amount`, `vystormprotect.value.set.heal-every`, `vystormprotect.value.set.heal-min`, `vystormprotect.value.set.heal-max`, `vystormprotect.value.set.feed-amount`, `vystormprotect.value.set.feed-every`, `vystormprotect.value.set.feed-min`, `vystormprotect.value.set.feed-max`, `vystormprotect.value.set.time-lock`, `vystormprotect.value.set.weather-lock`, `vystormprotect.value.set.walk-speed`, `vystormprotect.value.set.respawn-location`, `vystormprotect.value.set.entry-target`, `vystormprotect.list.set.effects`, `vystormprotect.list.set.commands-blocked`, `vystormprotect.list.set.commands-allowed`, `vystormprotect.area.edit.centre`, `vystormprotect.area.edit.world`, `vystormprotect.area.edit.radius-over-cap`, `vystormprotect.area.edit.public` |
| `vystormprotect.flag.set.all` | Every flag, including the admin-grade flags (all categories and the four admin-grade flags): `vystormprotect.flag.category.building`, `vystormprotect.flag.category.interaction`, `vystormprotect.flag.category.items`, `vystormprotect.flag.category.creatures`, `vystormprotect.flag.category.combat`, `vystormprotect.flag.category.mobs`, `vystormprotect.flag.category.environment`, `vystormprotect.flag.category.world`, `vystormprotect.flag.category.movement`, `vystormprotect.flag.category.player`, `vystormprotect.flag.category.messages`, `vystormprotect.flag.set.flight`, `vystormprotect.flag.set.invincible`, `vystormprotect.flag.set.keep-inventory`, `vystormprotect.flag.set.keep-xp` |
| `vystormprotect.value.set.all` | Every value, including the admin-grade values: `greeting`, `farewell`, `message-where`, `game-mode`, `heal-amount`, `heal-every`, `heal-min`, `heal-max`, `feed-amount`, `feed-every`, `feed-min`, `feed-max`, `time-lock`, `weather-lock`, `walk-speed`, `respawn-location`, `entry-target`, `display-name` |
| `vystormprotect.list.set.all` | Every list, including the admin-grade lists: `block-place`, `block-break`, `item-use`, `effects`, `commands-blocked`, `commands-allowed`, `spawn-types`, `spawn-reasons` |
| `vystormprotect.area.edit.all` | Every area edit, including centre, world and radius over the cap (not the public region): `vystormprotect.area.edit.shape`, `vystormprotect.area.edit.radius`, `vystormprotect.area.edit.radius-over-cap`, `vystormprotect.area.edit.height`, `vystormprotect.area.edit.centre`, `vystormprotect.area.edit.world`, `vystormprotect.area.edit.yield`, `vystormprotect.area.edit.difficulty`, `vystormprotect.area.edit.people`, `vystormprotect.area.edit.groups` |

Values, lists and area edits:

| Permission | Default |
| --- | --- |
| `vystormprotect.value.set.greeting` | true |
| `vystormprotect.value.set.farewell` | true |
| `vystormprotect.value.set.message-where` | true |
| `vystormprotect.value.set.game-mode` | op |
| `vystormprotect.value.set.heal-amount` | op |
| `vystormprotect.value.set.heal-every` | op |
| `vystormprotect.value.set.heal-min` | op |
| `vystormprotect.value.set.heal-max` | op |
| `vystormprotect.value.set.feed-amount` | op |
| `vystormprotect.value.set.feed-every` | op |
| `vystormprotect.value.set.feed-min` | op |
| `vystormprotect.value.set.feed-max` | op |
| `vystormprotect.value.set.time-lock` | op |
| `vystormprotect.value.set.weather-lock` | op |
| `vystormprotect.value.set.walk-speed` | op |
| `vystormprotect.value.set.respawn-location` | op |
| `vystormprotect.value.set.entry-target` | op |
| `vystormprotect.value.set.display-name` | true |
| `vystormprotect.list.set.block-place` | true |
| `vystormprotect.list.set.block-break` | true |
| `vystormprotect.list.set.item-use` | true |
| `vystormprotect.list.set.effects` | op |
| `vystormprotect.list.set.commands-blocked` | op |
| `vystormprotect.list.set.commands-allowed` | op |
| `vystormprotect.list.set.spawn-types` | true |
| `vystormprotect.list.set.spawn-reasons` | true |
| `vystormprotect.area.edit.shape` | true |
| `vystormprotect.area.edit.radius` | true |
| `vystormprotect.area.edit.radius-over-cap` | op |
| `vystormprotect.area.edit.height` | true |
| `vystormprotect.area.edit.centre` | op |
| `vystormprotect.area.edit.world` | op |
| `vystormprotect.area.edit.yield` | true |
| `vystormprotect.area.edit.difficulty` | true |
| `vystormprotect.area.edit.people` | true |
| `vystormprotect.area.edit.groups` | true |
| `vystormprotect.area.edit.public` | op |

<!-- rights-table:end -->

## The public region

Besides the areas every world has a **public region**: the normal world, every block that no area covers. Admins set flags there in the same menu, for example no PvP in the wilderness, no creeper holes or no fire spread outside the towns.

- **It changes nothing until you switch it on.** Out of the box every flag of the public region is unset (vanilla) and its switch is off. You can prepare flags while it is off, check them and switch them on in one step, and switch everything off again in one step when something goes wrong. While no public region is on, the lookups outside the areas cost one check more than before and ask nothing else.
- **Areas win.** Where an area covers a spot, the areas decide first in their usual order (priority, then the older area). A flag that every area there leaves on inherit falls through to the public region of the world, and when that does not set it either, vanilla decides. This is what "inherit" always meant: the next thing below, and the public region is the last thing below every area. An area with `pvp allow` stays a PvP arena when the public region denies PvP; an area with `pvp` on inherit gets the public region's rule.
- **One per world.** Each world has its own flags and its own switch. "Copy to all" copies the flags, groups and lists of one world to every other world whose public region is off; worlds that are on are left alone and named, so copying never starts blocking anywhere.
- **What it offers:** every flag that makes sense without a border, the lists `block-place`, `block-break`, `item-use`, `spawn-types` and `spawn-reasons` (as deny lists only: an allow list would let the listed blocks or mobs past the deny of every area that has no list of its own), and groups by permission ("players with the node `vystormprotect.public.miners` may build in the wilderness"). It has no people, no roles, no managers, no value flags and no shape.
- **Not offered, because they need a border:** `entry`, `exit`, `entry-vehicle`, `exit-vehicle`, `entry-teleport`, `exit-teleport`, `entry-messages`, `flight` (given and taken when a player crosses a border), `fluid-inflow`, `pistons-cross`, `dispense-in`, `hopper-out`, `falling-blocks-in`, `growth-in`, `sponges-in` and `winter` (Vystorm Winter reads it from the published region; the public region is not published). The command lists are left out on purpose: a world-wide command block belongs into a permission plugin.
- **Who may change it:** `vystormprotect.area.edit.public` (default op), and on top the node of every flag and list that is changed, as in an area (`vystormprotect.flag.set.<flag>`, `vystormprotect.list.set.<list>`); switching on needs the node of everything that starts to act. It is part of `vystormprotect.flag.category.admin`, not of `vystormprotect.area.edit.all`. A node that is set decides, also for an op. Everyone else who can open `/protect` sees it locked, with the reason.
- **Admins are never locked out:** the bypass toggle (`/protect bypass`) and the per-flag bypass nodes lift the public region exactly as they lift an area. The public region never blocks commands, and the console can always switch it off or reset it.
- **Before it switches on what blocks players** (building, using, moving: the player flags, and deny lists with entries), the menu lists what will be blocked everywhere outside the areas and asks once. A player who types `protect public on` gets the same list and adds `confirm`; the console switches at once.
- In the menu the public region is the first entry of the list, with its state (off, off with settings prepared, on with the number of settings). Its page has the switch on top, "Copy to all", "Reset", and the parts flags, lists and groups. `/protect info` outside all areas names the public region and what it sets; the Overlaps part of an area and `protect info <area>` name the flags that fall through to it.
- Tools that ask Vystorm Core (bulk edits, block and area picks) get the same answer as building by hand for the `build` flag; the public block lists are not asked there (the ask names no block, so one listed block would refuse every edit in the world), by hand they apply. Machines and edits without a player, and the other Vystorm plugins (which read the published Core regions), do not see the public region.

Console:

| Command | What it does |
| --- | --- |
| `protect public [world]` | State, what is set, what is not offered |
| `protect public flag <flag> allow\|deny\|unset [world]` | One flag for everyone (`inherit` is the same as `unset`) |
| `protect public on\|off [world]` | Switch on (a player adds `confirm` when it blocks players), or switch off |
| `protect public reset [world] [confirm]` | Preview the world, then add `confirm` to switch off its public region and clear its settings |
| `protect public copy [world] [confirm]` | Preview the inactive destination worlds, then add `confirm` to copy settings to them |
| `protect public lists <list> add\|remove <item> [world]`, `clear [world]` | The lists (deny lists) |
| `protect public group <name> create\|delete [world]`, `permission <node\|default\|none> [world]`, `priority <n> [world]`, `right <flag> <state> [world]` | Groups by permission |

Without a world the command means the world of the player, or the first world for the console. In `areas.yml` the public regions are a section `public` (one entry per world with `world`, `active`, `flags`, `groups`, `lists`); it is only written once an admin sets something, and a file with it is version 5 (Protect 0.6.0 refuses to overwrite such a file instead of dropping it). The first time, the file as it was is kept as `areas.yml.before-v5`. A world whose region is reset is removed from the file again.

## Flags of other plugins

Other Vystorm plugins offer their features as flags. On the Flags page of an area (and of the public region) each installed plugin that does so has its own section under Protect's flags; a row can be denied, allowed or left unset like any other flag. Deny switches that feature off inside the area. A plugin's own config switch comes first: a flag cannot switch on what the plugin has off.

- Features a player uses follow the subject chosen at the top of the page (everyone, members, non-members, a group, one player). Features that act without a player are only listed for "everyone".
- Overlapping areas and the public region decide in the same order as for Protect's own flags.
- The bypass toggle lifts a denied plugin flag.
- Permission to change them: `vystormprotect.flag.plugins` (default true).
- Needs Vystorm Core 0.74.0 or newer and plugins that offer flags. The settings are stored in `plugin-flags.yml`.
- In the chest menu they are behind the "Other plugins" tile after the flag groups, one plugin at a time.

## Commands

| Command | What it does |
| --- | --- |
| `/protect` | Opens the menu |
| `/protect bypass` | Bypass on or off (also in the menu), for staff who use it all the time |
| `/protect fixflight <player\|all-online> [confirm]` | With `all-online`, review the affected names and fall risk, then add `confirm` to apply the repair. Admins and console: for players in survival or adventure who can fly although Protect did not give it. Outside an area that grants them flight, the flight is taken away (players in the air fall, without fall damage for `flight.fall-grace-seconds`). Inside such an area they keep flying, but the flight now counts as the area's and ends when they leave; the answer names both lists. For flight left over from Protect 0.4.x/0.5.x and early 0.6.0 (it could stick after a quit or restart inside an area). Flight from another plugin or `/fly` cannot be told apart, so check the names first: enable `repair.log-unexplained-flight` to list such players in the server log. `repair.clear-unexplained-flight-on-join` in config.yml (default false) takes it away at every join outside a flight area. |

For the console and scripts the subcommands still work, since the console cannot open a menu: `protect spawn 32`, `protect list`, `protect flag spawn pvp allow`, `protect flag spawn entry deny -s non-members`, `protect flag spawn build allow -g staff`, `protect flag spawn build allow -p Alex`, `protect member spawn add Alex builder`, `protect member spawn add Alex builder 1d` (access for a day; also `1h`, `7d`, `forever`), `protect value spawn respawn-location here` (typed by a player), `protect group staff create builder`, `protect group staff permission group.moderator`, `protect group staff attach spawn`, `protect group spawn:shop create visitor` (an area's own group), `protect value spawn greeting Welcome`, `protect lists spawn block-break add stone` and the others. Players are not shown them; an admin who types one out of habit still gets it done, with a reminder that everything is in `/protect`.

## Flags

Allow, deny or inherit. Denied in the spawn preset unless noted. The bypass toggle lifts the player flags (building, using, moving, chat). Builders and managers have every player flag allowed in their area; PvP, damage, hunger and the world flags still apply to them.

Some flags belong to a broader one, their parent: `use-items` holds bone meal, spawn eggs, flint and steel and fire charges, `entity-grief` holds every single kind of mob griefing, and so on (the column "Follows" below). A child that is set to allow or deny decides for itself. A child left on inherit takes what its parent says in the same place (for everyone, for a group, for one player), so setting the parent sets all children that were not set on their own. In the menu the children are indented under their parent. The bypass node of a parent (`vystormprotect.bypass.use-items`) also lifts its children.

| Flag | What it is about |
| --- | --- |
| `build` | Placing and breaking blocks, buckets, signs, paintings and item frames, axes and hoes on blocks |
| `crop-trample` | Trampling farmland and eggs (players and mobs) |
| `vehicles-break` | Players breaking boats and minecarts |
| `interact-containers` | Opening chests, barrels, furnaces, hoppers, shulker boxes, pots, lecterns, cauldrons and similar |
| `interact-doors` | Doors, trapdoors, fence gates (allowed in the spawn preset) |
| `interact-buttons` | Buttons and pressure plates (allowed) |
| `interact-redstone` | Levers, repeaters, comparators, note blocks, daylight detectors |
| `use-items` | Flint and steel, fire charges, bone meal, spawn eggs, armour stands, end crystals |
| `frames-stands` | Turning or taking items from item frames, changing or hitting armour stands |
| `item-drop`, `item-pickup` | Dropping and picking up items (allowed) |
| `animals-hurt` | Players hurting animals and villagers |
| `pvp` | Players hurting players, through Core's combat rules; healing potions still work |
| `damage` | Any other damage to players: falls, mobs, fire (allowed: vanilla) |
| `hunger` | The hunger bar going down (allowed) |
| `monster-spawn` | Hostile mobs spawning; `/summon` and plugins still spawn them |
| `entity-grief` | Endermen, withers, ravagers, zombies on doors and every other mob changing blocks (falling sand stays vanilla) |
| `explosions-blocks` | Explosions breaking blocks inside; outside blocks still break; TNT cannot be lit inside |
| `fire` | Fire spreading, burning blocks and being lit |
| `fluid-inflow` | Water and lava flowing in from outside; inside they flow as usual |
| `pistons-cross` | Pistons moving blocks across the border in either direction |
| `dispense-in` | Dispensers outside shooting in |
| `hopper-out` | Hoppers outside pulling items from containers inside |
| `portals-create` | Nether portals forming inside |
| `leaf-decay` | Leaves decaying (allowed) |
| `winter` | Vystorm Winter snow; deny by default, allow lets Winter lay snow inside |
| `elytra`, `pearls` | Starting to glide; ender pearls landing in or thrown from the area (allowed) |
| `entry` | Going in (allowed). Deny puts players back just outside the border, also when they teleport |
| `exit` | Going out (allowed). Deny puts players back just inside |
| `entry-vehicle`, `exit-vehicle` | Crossing the border in a boat, minecart or on a mount (allowed); deny takes the player off at the border |
| `entry-teleport`, `exit-teleport` | Any teleport into or out of the area (allowed) |
| `chorus-fruit` | Chorus fruit teleports from or into the area (allowed) |
| `flight` | Allow lets players fly here and takes it back when they leave; deny is off (vanilla) |
| `riptide` | The riptide trident launch (allowed) |
| `vehicle-place` | Placing boats and minecarts |
| `mount` | Getting on boats, minecarts, horses and other mounts (allowed) |
| `fall-damage` | Fall damage (allowed) |
| `invincible` | Allow: no damage at all, PvP included; deny is off |
| `keep-inventory`, `keep-xp` | Allow: players who die here keep their items or levels; deny is off |
| `chat-send`, `chat-receive` | Writing in the chat and reading other players' chat (allowed) |
| `entry-messages` | "Entering" and "Leaving" in the action bar (allowed); people of the area read "you may build here" |

Added in 0.4.0:

| Flag | Follows | What it is about |
| --- | --- | --- |
| `bucket-fill` | `build` | Scooping up water, lava or powder snow with a bucket |
| `bucket-empty` | `build` | Pouring water or lava out of a bucket |
| `workstations` | `interact-containers` | All work blocks; grindstones, stonecutters, looms, cartography and smithing tables only through this one |
| `anvil` | `workstations` | Using anvils |
| `enchanting-table` | `workstations` | Using enchanting tables |
| `crafting-table` | `workstations` | Using crafting tables |
| `brewing-stand` | `workstations` | Using brewing stands |
| `furnaces` | `workstations` | Using furnaces, blast furnaces and smokers |
| `lectern-take` | `interact-containers` | Taking the book off a lectern; opening it to read is `interact-containers` |
| `respawn-anchor` | `interact-containers` | Charging and using respawn anchors |
| `ender-chest` |  | Opening ender chests (allowed) |
| `bed` |  | Sleeping in a bed and setting the spawn point there (allowed) |
| `spawn-eggs` | `use-items` | Using spawn eggs |
| `bone-meal` | `use-items` | Using bone meal on blocks |
| `flint-and-steel` | `use-items` | Lighting fires with flint and steel |
| `fire-charge` | `use-items` | Using fire charges |
| `frame-rotate` | `frames-stands` | Turning the item in a filled item frame |
| `armor-stand-use` | `frames-stands` | Putting things on an armour stand or taking them off |
| `fireworks` |  | Firing rockets, also for elytra boosts (allowed) |
| `throw-items` |  | Throwing snowballs, eggs, potions, tridents, bottles o' enchanting and wind charges (allowed) |
| `fishing` |  | Casting a rod here, and pulling mobs out of the area with it (allowed) |
| `villager-trading` |  | Opening the trades of villagers and wandering traders (allowed) |
| `shearing` |  | Shearing sheep, mooshrooms and other mobs |
| `milking` |  | Milking cows and goats with a bucket |
| `leash` |  | Putting a mob on a lead or taking it off |
| `name-tag` |  | Naming a mob with a name tag |
| `hurt-villagers` | `animals-hurt` | Players hurting villagers and wandering traders |
| `hurt-monsters` |  | Players hurting hostile mobs (allowed) |
| `hurt-golems` |  | Players hurting iron, snow and copper golems |
| `phantom-spawn` | `monster-spawn` | Phantoms showing up over players who did not sleep |
| `patrol-spawn` | `monster-spawn` | Pillager patrols showing up |
| `animal-spawn` |  | Animals spawning on their own; breeding and eggs do not count (allowed) |
| `trader-spawn` |  | The wandering trader and its llamas showing up |
| `raids` |  | A raid starting here |
| `creeper-blocks` | `entity-grief` | Creeper explosions breaking blocks; a denied `explosions-blocks` keeps them too |
| `enderman-pickup` | `entity-grief` | Endermen taking and placing blocks |
| `wither-blocks` | `entity-grief` | The wither and its skulls breaking blocks; a denied `explosions-blocks` keeps them too |
| `ghast-blocks` | `entity-grief` | Ghast fireballs breaking blocks; a denied `explosions-blocks` keeps them too |
| `dragon-blocks` | `entity-grief` | The ender dragon flying through blocks; a denied `explosions-blocks` keeps them too |
| `ravager-blocks` | `entity-grief` | Ravagers breaking leaves and crops |
| `zombie-doors` | `entity-grief` | Zombies and vindicators breaking doors |
| `silverfish-blocks` | `entity-grief` | Silverfish hiding in blocks and breaking out |
| `snow-golem-trail` | `entity-grief` | Snow golems leaving snow behind |
| `mob-pickup` | `entity-grief` | Foxes, villagers, zombies, piglins and allays picking up items |
| `villager-farming` | `entity-grief` | Farmer villagers harvesting and planting |
| `sheep-eat-grass` | `entity-grief` | Sheep turning grass into dirt |
| `tnt` | `explosions-blocks` | TNT and TNT minecarts breaking blocks; TNT cannot be lit inside |
| `end-crystals` | `explosions-blocks` | End crystals exploding: nobody can set one off here (hits, arrows, other blasts), and their blasts break no blocks, item frames or armour stands |
| `lava-fire` | `fire` | Lava setting the blocks next to it on fire |
| `lightning-fire` | `fire` | Fire where lightning strikes |
| `lightning` |  | Lightning from storms and channeling tridents; `/summon` and plugins still strike |
| `portal-use` |  | Travelling through a nether or end portal here, or arriving here (allowed) |
| `falling-blocks-in` |  | Sand, gravel and other falling blocks that started outside landing inside |
| `growth-in` |  | A tree or huge mushroom growing outside putting blocks inside |
| `sponges-in` |  | A sponge outside soaking up water inside |
| `dragon-egg` |  | The dragon egg jumping away from, or into, the area |
| `ice-form` |  | Water freezing to ice |
| `ice-melt` |  | Ice melting next to light (frost walker ice always melts) |
| `snow-form` |  | Vanilla snow settling while it snows; `winter` stays the flag for Vystorm Winter |
| `snow-melt` |  | Snow layers melting next to light |
| `frost-walker` |  | Frost walker boots freezing water |
| `grass-spread` |  | Grass growing onto dirt |
| `mycelium-spread` |  | Mycelium growing onto dirt |
| `vine-spread` |  | Vines, cave vines, weeping and twisting vines and glow lichen spreading |
| `sculk-spread` |  | Sculk catalysts spreading sculk |
| `mushroom-spread` |  | Small mushrooms spreading |
| `crop-growth` |  | Crops, stems, sugar cane, cactus, berries, kelp and bamboo growing |
| `coral-death` |  | Coral out of water dying |
| `block-fade` |  | Any other fading: farmland drying out, grass and mycelium turning to dirt under blocks |

Redstone switching on and off is not a flag: the server reports every change of a redstone signal, thousands a second on a busy server, and a check for each of them would cost far more than any other rule here.

Presets: `spawn` (the tables above: what changes blocks, mobs or the world is denied, uses that change nothing stay vanilla; the children follow their parents), `safe` (the world protections plus no PvP and no monsters; building and the other player flags are left to the area below), `market` (spawn, but containers can be opened), `arena` (spawn, but PvP is allowed and items cannot be dropped).

People of an inner area are free of the outer area's player rules inside the inner one, as long as the inner area decides first there: make a small `shop` area inside the spawn, give it a higher priority than the spawn (an admin sets it in the Settings part), add the shop owner as builder, and they can build in the shop and nowhere else in the spawn. At equal priority the older area (usually the spawn) wins.

By default an area lets plots of Vystorm Estates decide inside them (`yield-to: [estate]`): in a plot the player rules (building, containers, items) are the plot's rules, so a plot inside a protected spawn still works for its owner. World rules (fire, explosions, fluids, pistons) still apply. Switch it in the menu ("Estates plots decide inside").

### Values

Empty means not set: the next area below decides, in the end nothing happens. They apply to everyone in the area.

| Value | What it does |
| --- | --- |
| `greeting`, `farewell` | A text when a player comes in or goes out; `message-where` chooses chat, action bar or title |
| `game-mode` | Survival, creative, adventure or spectator inside; the player's own mode comes back outside |
| `heal-amount`, `heal-every`, `heal-min`, `heal-max` | So many health points every so many seconds, up to the maximum; a negative amount hurts down to the minimum |
| `feed-amount`, `feed-every`, `feed-min`, `feed-max` | The same for the food bar |
| `time-lock`, `weather-lock` | The time of day (0 to 24000) and clear or rain, only as the players inside see it |
| `walk-speed` | 0 to 1 (vanilla 0.2); the old speed comes back outside |
| `respawn-location` | Players who die inside come back to life at this place, unless their bed or respawn anchor waits for them. Set in the menu to your own position |
| `entry-target` | Players who come in are taken to this place. Set in the menu to your own position; a player is sent at most once in 3 seconds, so two areas pointing at each other cannot throw anyone back and forth |

### Lists

| List | What it does |
| --- | --- |
| `block-place`, `block-break` | As an allow list: these blocks may be placed or broken even where `build` is denied. As a deny list: these are refused even where building is allowed |
| `item-use` | Right clicking with these items does nothing |
| `effects` | Players get these effects inside (`speed`, `speed:2`), they end outside |
| `commands-blocked` | These commands do not work inside |
| `commands-allowed` | When not empty, only these commands (and `/protect`) work inside |
| `spawn-types` | Mob types (`zombie`, `pig`). As a deny list: these never spawn here on their own. As an allow list: these spawn even where `monster-spawn` or `animal-spawn` is denied |
| `spawn-reasons` | The same by spawn reason (`natural`, `spawner`, `breeding` ...). Commands, plugins and spawn eggs are never stopped by either list |

The bypass toggle lifts the block, item and command lists.

## Files

`config.yml` is editable in the menu (the three switches), in Core's config editor (`/vadmin config`) and by hand:

- `protection.enabled`: the whole protection. Off: nothing is denied; the areas stay saved and stay known to the other plugins.
- `messages.enabled`: entry and exit messages.
- `border-display.enabled`, `border-display.seconds` (10): the particle preview.
- `limits.max-radius` (4096), `first-run-hint`, `deny-message`.
- `flight.assume-area-grant` (true): a player in survival or adventure who stands in an area that grants him flight and can already fly without Protect having given it is treated as flying by that area, so the flight ends when he leaves. This heals flight that older versions left in player files. The cost: on a server where another plugin or `/fly` gives flight, such flight is taken away when the player leaves a flight area; set it to false there. Creative and spectator are never touched.
- `flight.fall-grace-seconds` (5, 0-60): a player who loses area flight in the air (flying out over the border) falls, and his first landing within this time does no damage.

The three switches are also listed in `/vadmin features` and apply at once.

`areas.yml` holds the areas and the global groups (version 4; version 5 once a public region is set, see "The public region"):

```yaml
version: 4
groups:
  staff:
    priority: 50
    permission: group.moderator
    players: {}
    rights:
      build: allow
areas:
  spawn:
    world: world
    shape: circle
    x: 0
    z: 0
    radius: 32
    kind: spawn
    priority: 1000
    created: 1          # creation number: at equal priority the lower (older) one wins
    yield-to: [estate]
    flags:
      build: deny
      pvp: deny
    groups:
      builder:
        priority: 10
        permission: ''
        players:
          00000000-0000-0000-0000-00000000a1e5: Alex
        rights:
          build: allow
    attach: [staff]
    subjects:
      non-members:
        chat-send: deny
    values:
      greeting: Welcome to the spawn
    lists:
      block-break:
        mode: allow
        items: [STONE]
```

`min-y` and `max-y` (both) add a height range, `difficulty` a text value, `players.<uuid>` the flags of one player. A flag that is not listed inherits. A player whose access ends is written as `<uuid>: {name: Alex, until: <epoch seconds>}`; from that second on the plugin no longer counts them, and the entry is dropped with the next change that is saved. Files of 0.1.0 to 0.3.0 (versions 1 to 3) are read as they are; a group of a version 3 file that allows every player flag (the builder preset) also gets the new player flags of 0.4.0 allowed. On the first change the old file is copied to `areas.yml.before-v4` and then written as version 4. The plugin writes the file safely and never overwrites it when it has a YAML error, comes from a newer version, has an entry it cannot read, or was edited by hand since it was read: the change is refused and the reason shown. Edit by hand, then `protect reload` in the console.

## Placeholders

Namespace `protect`: `%vystorm_protect_area%` (area the player stands in, empty outside), `%vystorm_protect_area_id%` (its Core region id), `%vystorm_protect_pvp%` (true or false at the player's spot), `%vystorm_protect_count%`. Short form: `{protect:area}`.

## What it does not do yet

- Access for a time is only for the people of an area (builder and manager), not for other groups; no trust of a whole Estates team at once.
- No import of regions from other protection plugins.
- No flag for redstone switching (see above) and none for chat by mob type.
- Edits made with other world editing plugins are not blocked.
- A BlockIntegrations harvester or XP collector placed outside an area can still reach blocks and orbs inside until that plugin is updated.
- Other plugins read the published regions through Core, which orders overlapping regions by priority only, and they see the flags for everyone, not the groups.

## Build

`./gradlew build -PvystormCoreJar=/path/to/Vystorm_Core.jar`

## License

Copyright (c) 2026 Esoren / Vystorm

Licensed under the GNU General Public License v3.0 (GPL-3.0), see [LICENSE](LICENSE).


### Area decisions and edit history

On the server thread, integrations with the full plugin can call `ProtectPlugin.flagAt(player, location, flagKey)` for the effective player flag. It returns `allow`, `deny` or `inherit`. Block tools that know the operation and material can call `mayEditBlock(player, location, material, placing)`. Obtain the full plugin through `ProtectBootstrap.fullPlugin()` while Core is active. The Core chunk selection API omits materials and the operation. In a protected area with block deny lists it can refuse a selection even when the particular edit would pass. Consumers reading published regions see the everyone flags and Core's overlap order. Protect's own checks also include group and player rules and use creation order to resolve equal priorities.

Search the server logs for `Protect edit` and an area, group or flag name to see who changed it and its previous and new values. The timestamp is the server log timestamp.

Use `/protect value AREA display-name NAME` to set the name shown on arrival and departure. The area ID remains the command and integration identifier. The `safe-growth` preset leaves crops, spreading plants, ice and snow to underlying rules. For a group that should build and interact without a flight grant, select the `build-only` group preset. Durations accept minutes, hours, days or weeks, such as `30m` or `2d`. A group add accepts an optional duration after the player name. Use `forever` to remove a time limit.

## Support

Questions, bug reports and update news: [Vystorm Discord](https://discord.gg/U9DK6Huv7z)
