package at.esoren.vystormprotect;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandContext;
import Vystorm.vystorm_core.commands.CommandHandler;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.Suggester;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /protect} (alias {@code /vprotect}): for players the one menu. The subcommands are the console and automation
 * path (the console cannot open a menu): they are hidden from players' help and tab completion, still run when a player
 * with the permission types one (old habits keep working), and then add one line "everything is in /protect".
 * {@code /protect bypass} stays a visible quick toggle for staff with the bypass permission. Names stay English in
 * every language.
 */
final class ProtectCommands {
    private ProtectCommands() {}

    /** Only the console (and other non-players) see the subcommands in help and completion. */
    static final Predicate<CommandSender> CONSOLE = sender -> !(sender instanceof Player);

    private static Suggester areas(ProtectPlugin p) {
        return forConsole(ctx -> p.names(), true);
    }

    /** Suggestions for the console only (players are not taught the subcommands); {@code lower}: match ignoring case. */
    private static Suggester forConsole(java.util.function.Function<CommandContext, List<String>> values, boolean lower) {
        return (ctx, prefix) -> {
            if (ctx.sender() instanceof Player) return List.of();
            String start = lower ? prefix.toLowerCase(Locale.ROOT) : prefix;
            return values.apply(ctx).stream().filter(n -> lower ? n.toLowerCase(Locale.ROOT).startsWith(start) : n.startsWith(start)).toList();
        };
    }

    private static Arg<Integer> radius(ProtectPlugin p) {
        return Arg.integer("radius", 0, Area.MAX_RADIUS).suggests(forConsole(ctx -> {
            Area area = p.area(ctx.get("area"));
            return List.of(String.valueOf(area == null ? Math.min(ProtectPanels.NEW_RADIUS, p.maxRadius()) : area.radius()));
        }, false));
    }

    private static Arg<String> newName(ProtectPlugin p, String id) {
        return Arg.word(id).suggests(forConsole(ctx -> List.of(ProtectPlugin.nextName(p.names())), true));
    }

    private static Arg<String> worldOrConfirm(ProtectPlugin p) {
        return Arg.word("world").suggests(forConsole(ctx -> {
            List<String> worlds = new ArrayList<>(p.publicWorlds());
            if (!worlds.contains("confirm")) worlds.add("confirm");
            return worlds;
        }, true));
    }

    private static Arg<String> area(ProtectPlugin p) { return Arg.word("area").suggests(areas(p)); }

    /** A world for the public region (loaded worlds and worlds with a stored region). */
    private static Arg<String> world(ProtectPlugin p) { return Arg.word("world").suggests(forConsole(ctx -> p.publicWorlds(), false)); }

    /**
     * A choice whose words only the console is offered: Core's own suggestions of a choice would also answer a player
     * who typed a hidden subcommand, so they are replaced by a console-only list.
     */
    static Arg<String> choice(String id, String... keys) {
        Arg<String> arg = Arg.choice(id, keys);
        List<String> words = arg.keys();
        return arg.suggests(forConsole(ctx -> words, true));
    }

    private static CommandSpec.Builder console(CommandSpec.Builder s) { return s.permission(ProtectPlugin.ADMIN).visibleWhen(CONSOLE); }

    /** Runs the handler; a player also gets the hint that everything is in the menu. */
    private static CommandHandler legacy(ProtectPlugin p, CommandHandler handler) {
        return ctx -> {
            handler.execute(ctx);
            if (ctx.isPlayer() && !p.menuHintSeen(ctx.player())) p.lang().send(ctx.sender(), "menu-hint");
        };
    }

    private static List<String> groupNames(ProtectPlugin p) {
        List<String> names = new ArrayList<>(p.groups().keySet());
        for (Area area : p.areas()) for (Group g : area.groups()) names.add(area.name() + ":" + g.name());
        return names.stream().sorted().toList();
    }

    private static List<String> targets(ProtectPlugin p, CommandContext ctx) {
        Area a = p.area(ctx.get("area"));
        return switch (ctx.getOr("for", "")) {
            case "-s" -> List.of(Subject.EVERYONE, Subject.MEMBERS, Subject.NON_MEMBERS);
            case "-g" -> {
                List<String> names = new ArrayList<>(p.groups().keySet());
                if (a != null) a.groups().forEach(g -> names.add(g.name()));
                yield names.stream().distinct().sorted().toList();
            }
            case "-p" -> {
                List<String> names = new ArrayList<>(p.online().stream().map(Player::getName).toList());
                if (a != null) {
                    a.members().values().forEach(m -> names.add(m.name()));
                    a.extra().players().forEach((id, entry) -> names.add(entry.name().isBlank() ? id.toString() : entry.name()));
                }
                yield names.stream().distinct().sorted().toList();
            }
            default -> List.of();
        };
    }

    private static Arg<String> operand(ProtectPlugin p, String id) {
        return Arg.word(id).optional().suggests(forConsole(ctx -> {
            String action = ctx.getOr("action", "");
            if (id.equals("second")) return action.equals("right") ? List.of("allow", "deny", "inherit") : List.of();
            String target = ctx.getOr("group", "");
            String[] parts = target.split(":", 2);
            Area area = parts.length == 2 ? p.area(parts[0]) : null;
            Group group = area == null ? p.groups().get(target) : area.group(parts[1]);
            return switch (action) {
                case "add" -> p.online().stream().map(Player::getName).toList();
                case "remove" -> group == null ? List.of() : List.copyOf(group.players().values());
                case "attach", "detach" -> p.areas().stream().filter(a -> a.extra().attached().contains(target) == action.equals("detach")).map(Area::name).toList();
                case "create", "preset" -> Group.PRESETS;
                case "manage" -> List.of("on", "off");
                case "priority" -> List.of(String.valueOf(group == null ? 0 : group.priority()));
                case "permission" -> List.of("default", "none");
                case "right" -> Flag.keys();
                default -> List.of();
            };
        }, true));
    }

    private static List<String> listItems(ProtectPlugin p, CommandContext ctx, boolean pub) {
        String action = ctx.getOr("action", "");
        ListRule rule = ListRule.byKey(ctx.get("list"));
        if (rule == null) return List.of();
        if (action.equals("mode")) return rule.moded ? (pub ? List.of("deny") : List.of("allow", "deny")) : List.of();
        if (action.equals("clear")) return pub ? p.publicWorlds() : List.of();
        if (action.equals("remove")) {
            if (pub) return p.publicWorlds().stream().flatMap(w -> p.publicRegion(w).list(rule).items().stream()).distinct().toList();
            Area area = p.area(ctx.get("area"));
            return area == null ? List.of() : area.list(rule).items();
        }
        if (!action.equals("add")) return List.of();
        return switch (rule.kind) {
            case MATERIAL -> java.util.Arrays.stream(org.bukkit.Material.values()).map(Enum::name).toList();
            case ENTITY -> java.util.Arrays.stream(org.bukkit.entity.EntityType.values()).map(Enum::name).toList();
            case REASON -> java.util.Arrays.stream(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.values()).map(Enum::name).toList();
            case EFFECT -> org.bukkit.Registry.EFFECT.stream().map(t -> t.getKey().getKey()).toList();
            case COMMAND -> {
                var platform = p.core().compat().platform();
                yield platform.getKnownCommands(platform.getCommandMap()).keySet().stream().sorted().toList();
            }
        };
    }

    private static Arg<String> publicOperand(ProtectPlugin p, String id, int position) {
        return Arg.word(id).optional().suggests(forConsole(ctx -> {
            String action = ctx.getOr("action", "");
            int worldPosition = switch (action) { case "right" -> 3; case "priority", "permission" -> 2; default -> 1; };
            if (position == worldPosition) return p.publicWorlds();
            if (position > worldPosition) return List.of();
            return switch (action) {
                case "priority" -> List.of("0");
                case "permission" -> List.of("default", "none");
                case "right" -> position == 2 ? List.of("deny", "allow", "unset", "inherit") :
                        Flag.keys().stream().filter(k -> PublicRegion.offered(Flag.byKey(k))).toList();
                default -> List.of();
            };
        }, true));
    }

    private static void publicWrite(ProtectPlugin p, CommandSpec.Builder f, boolean copy) {
        console(f).arg(worldOrConfirm(p).optional()).arg(choice("confirm", "confirm").optional()).executes(legacy(p, ctx -> {
            String typed = ctx.getOr("world", null);
            boolean implicit = "confirm".equalsIgnoreCase(typed) && !ctx.has("confirm");
            String world = p.publicWorld(ctx.sender(), implicit ? null : typed);
            if (world == null) return;
            if (implicit || ctx.has("confirm")) {
                if (copy) p.copyPublic(ctx.sender(), world);
                else p.publicReset(ctx.sender(), world);
            } else {
                List<String> affected = copy ? p.publicWorlds().stream().filter(w -> !w.equals(world) && !p.publicRegion(w).active()).toList() : List.of(world);
                ctx.reply("qol.public-confirm", "worlds", affected.isEmpty() ? "-" : String.join(", ", affected), "command", "/protect public " + (copy ? "copy " : "reset ") + world + " confirm");
            }
        }));
    }

    private static void help(CommandSender sender, CommandSpec parent, String prefix) {
        for (CommandSpec node : parent.children().values()) {
            if (node.playerOnly() || !node.visibleTo(sender) || node.permission() != null && !sender.hasPermission(node.permission())) continue;
            String path = prefix + " " + node.name();
            if (node.name().equals("group") || node.name().equals("lists")) {
                boolean pub = parent.name().equals("public");
                for (String action : node.args().stream().filter(arg -> arg.id().equals("action")).findFirst().orElseThrow().keys()) {
                    String suffix = switch (action) {
                        case "create" -> pub ? "" : " [preset]";
                        case "right" -> " <flag> <state>";
                        case "priority" -> " <number>";
                        case "permission" -> " <node|default|none>";
                        case "manage" -> " <on|off>";
                        case "preset" -> " <builder|visitor|manager>";
                        case "attach", "detach" -> " <area>";
                        case "add", "remove" -> node.name().equals("group") ? " <player>" : " <item>";
                        case "mode" -> pub ? " <deny>" : " <allow|deny>";
                        default -> "";
                    };
                    String target = node.name().equals("group") ? (pub ? " <group>" : " <group|area:group>") : pub ? " <list>" : " <area> <list>";
                    sender.sendMessage(path + target + " " + action + suffix + (pub ? " [world]" : ""));
                }
            } else {
                StringBuilder line = new StringBuilder(path);
                for (Arg<?> arg : node.args()) {
                    String name = arg.keys().isEmpty() ? arg.id() : String.join("|", arg.keys());
                    if (node.name().equals("fixflight") && arg.id().equals("player")) name = "player|all-online";
                    if (node.name().equals("flag") && arg.id().equals("for")) name = "-g|-p|-s";
                    line.append(arg.isOptional() ? " [" + name + "]" : " <" + name + ">");
                }
                sender.sendMessage(line.toString());
            }
            help(sender, node, path);
        }
    }

    static CommandSpec spec(ProtectPlugin p) {
        return CommandSpec.command("protect")
                .aliases("vprotect")
                .help(false)
                .executes(ctx -> {
                    if (ctx.isPlayer()) {
                        if (ctx.player().hasPermission(ProtectPlugin.ADMIN) || ctx.player().hasPermission(ProtectPlugin.BYPASS) || p.mayOpenMenu(ctx.player())) p.openMenu(ctx.player()); else p.lang().send(ctx.sender(), "no-permission");
                    } else if (ctx.sender().hasPermission(ProtectPlugin.ADMIN)) { p.list(ctx.sender()); ctx.reply("console-help"); help(ctx.sender(), ctx.node(), "/protect"); p.lang().send(ctx.sender(), "limits-help"); }
                    else p.lang().send(ctx.sender(), "no-permission");
                })
                .sub("spawn", s -> console(s).arg(radius(p).optional())
                        .executes(legacy(p, ctx -> p.protectSpawn(ctx.sender(), ctx.getOr("radius", ctx.isPlayer() ? p.defaultRadius() : 32)))))
                .sub("create", s -> console(s).playerOnly().arg(newName(p, "name")).arg(radius(p).optional())
                        .executes(legacy(p, ctx -> p.create(ctx.player(), ctx.get("name"), ctx.getOr("radius", null)))))
                .sub("list", s -> console(s).executes(legacy(p, ctx -> p.list(ctx.sender()))))
                .sub("info", s -> console(s).arg(area(p).optional()).executes(legacy(p, ctx -> p.info(ctx.sender(), ctx.getOr("area", null)))))
                .sub("rename", s -> console(s).arg(area(p)).arg(newName(p, "new"))
                        .executes(legacy(p, ctx -> p.rename(ctx.sender(), ctx.get("area"), ctx.get("new")))))
                .sub("radius", s -> console(s).arg(area(p)).arg(radius(p))
                        .executes(legacy(p, ctx -> p.radius(ctx.sender(), ctx.get("area"), ctx.get("radius")))))
                .sub("height", s -> console(s).arg(area(p)).arg(Arg.word("min").suggests(forConsole(ctx -> {
                            Area a = p.area(ctx.get("area"));
                            return a == null ? List.of("off") : List.of("off", String.valueOf(a.minY()));
                        }, false))).arg(Arg.integer("max").suggests(forConsole(ctx -> {
                            Area a = p.area(ctx.get("area"));
                            return a == null || "off".equals(ctx.get("min")) ? List.of() : List.of(String.valueOf(a.maxY()));
                        }, false)).optional())
                        .executes(legacy(p, ctx -> p.height(ctx.sender(), ctx.get("area"), ctx.get("min"), ctx.getOr("max", null)))))
                .sub("center", s -> console(s).playerOnly().arg(area(p)).executes(legacy(p, ctx -> p.centre(ctx.player(), ctx.get("area")))))
                .sub("shape", s -> console(s).arg(area(p)).arg(choice("shape", "circle", "square"))
                        .executes(legacy(p, ctx -> p.shape(ctx.sender(), ctx.get("area"), ctx.get("shape")))))
                .sub("flag", s -> console(s).arg(area(p)).arg(Arg.word("flag").suggests(forConsole(ctx -> Flag.keys(), true))).arg(choice("state", "deny", "allow", "inherit"))
                        .arg(Arg.word("for").suggests(forConsole(ctx -> List.of("-g", "-p", "-s"), true)).optional()).arg(Arg.word("who").suggests(forConsole(ctx -> targets(p, ctx), true)).optional())
                        .executes(legacy(p, ctx -> {
                            String kind = ctx.getOr("for", null);
                            if (kind == null) p.flag(ctx.sender(), ctx.get("area"), ctx.get("flag"), ctx.get("state"));
                            else p.flag(ctx.sender(), ctx.get("area"), ctx.get("flag"), ctx.get("state"), kind, ctx.getOr("who", null));
                        })))
                .sub("group", s -> console(s).arg(Arg.word("group").suggests(forConsole(ctx -> groupNames(p), true))).arg(choice("action", "create", "delete", "priority", "permission", "add", "remove",
                                "right", "preset", "manage", "attach", "detach", "info"))
                        .arg(operand(p, "first")).arg(operand(p, "second"))
                        .executes(legacy(p, ctx -> p.group(ctx.sender(), ctx.get("group"), ctx.get("action"), ctx.getOr("first", null), ctx.getOr("second", null)))))
                .sub("value", s -> console(s).arg(area(p)).arg(Arg.word("rule").suggests(forConsole(ctx -> java.util.Arrays.stream(Rule.values()).map(r -> r.key).toList(), true)))
                        .arg(Arg.greedy("value").suggests(forConsole(ctx -> {
                            Rule rule = Rule.byKey(ctx.get("rule"));
                            List<String> values = new ArrayList<>(List.of("off"));
                            if (rule != null) values.addAll(rule.options);
                            Area a = p.area(ctx.get("area"));
                            if (a != null && rule != null && !a.value(rule).isEmpty()) values.add(a.value(rule));
                            return values;
                        }, true)).optional())
                        .executes(legacy(p, ctx -> p.value(ctx.sender(), ctx.get("area"), ctx.get("rule"), ctx.getOr("value", "")))))
                .sub("lists", s -> console(s).arg(area(p)).arg(Arg.word("list").suggests(forConsole(ctx -> java.util.Arrays.stream(ListRule.values()).map(r -> r.key).toList(), true)))
                        .arg(choice("action", "add", "remove", "mode", "clear")).arg(Arg.word("item").suggests(forConsole(ctx -> listItems(p, ctx, false), true)).optional())
                        .executes(legacy(p, ctx -> p.list(ctx.sender(), ctx.get("area"), ctx.get("list"), ctx.get("action"), ctx.getOr("item", null)))))
                .sub("preset", s -> console(s).arg(area(p)).arg(choice("preset", Presets.OPTIONS.toArray(String[]::new)))
                        .executes(legacy(p, ctx -> p.preset(ctx.sender(), ctx.get("area"), ctx.get("preset")))))
                .sub("kind", s -> console(s).arg(area(p)).arg(choice("kind", "spawn", "safe"))
                        .executes(legacy(p, ctx -> p.kind(ctx.sender(), ctx.get("area"), ctx.get("kind")))))
                .sub("priority", s -> console(s).arg(area(p)).arg(Arg.integer("priority", 0, Area.MAX_PRIORITY).suggests(forConsole(ctx -> {
                            Area a = p.area(ctx.get("area"));
                            return List.of(String.valueOf(a == null ? 0 : a.priority()));
                        }, false)))
                        .executes(legacy(p, ctx -> p.priority(ctx.sender(), ctx.get("area"), ctx.get("priority")))))
                .sub("difficulty", s -> console(s).arg(area(p)).arg(Arg.word("value").suggests(forConsole(ctx -> List.of("off", "peaceful-zone"), false)))
                        .executes(legacy(p, ctx -> p.difficulty(ctx.sender(), ctx.get("area"), ctx.get("value")))))
                .sub("member", s -> console(s).arg(area(p)).arg(choice("action", "add", "remove", "list"))
                        .arg(Arg.word("player").suggests(forConsole(ctx -> {
                            Area a = p.area(ctx.get("area"));
                            if ("remove".equals(ctx.get("action")) && a != null) return a.members().values().stream().map(Member::name).toList();
                            return "add".equals(ctx.get("action")) ? p.online().stream().map(Player::getName).toList() : List.of();
                        }, true)).optional()).arg(choice("role", "builder", "manager").optional())
                        .arg(Arg.word("time").suggests(forConsole(ctx -> List.of("1h", "1d", "7d", "forever"), true)).optional())
                        .executes(legacy(p, ctx -> {
                            String time = ctx.getOr("time", null);
                            if (time == null) p.member(ctx.sender(), ctx.get("area"), ctx.get("action"), ctx.getOr("player", null), ctx.getOr("role", null));
                            else p.member(ctx.sender(), ctx.get("area"), ctx.get("action"), ctx.getOr("player", null), ctx.getOr("role", null), time);
                        })))
                .sub("tp", s -> console(s).playerOnly().arg(area(p)).executes(legacy(p, ctx -> p.teleport(ctx.player(), ctx.get("area")))))
                .sub("delete", s -> console(s).arg(area(p)).arg(choice("confirm", "confirm").optional())
                        .executes(legacy(p, ctx -> p.delete(ctx.sender(), ctx.get("area"), ctx.has("confirm")))))
                .sub("show", s -> console(s).playerOnly().visibleWhen(() -> p.on(Feature.BORDER)).arg(area(p).optional())
                        .executes(legacy(p, ctx -> p.show(ctx.player(), ctx.getOr("area", null)))))
                // 0.7.0: the public region of a world (everything outside the areas); off and empty until an admin sets it
                .sub("public", s -> console(s).arg(world(p).optional())
                        .executes(legacy(p, ctx -> p.publicInfo(ctx.sender(), ctx.getOr("world", null))))
                        .sub("flag", f -> console(f).arg(Arg.word("flag").suggests(forConsole(ctx -> Flag.keys().stream().filter(k -> PublicRegion.offered(Flag.byKey(k))).toList(), true)))
                                .arg(choice("state", "deny", "allow", "unset", "inherit")).arg(world(p).optional())
                                .executes(legacy(p, ctx -> p.publicFlag(ctx.sender(), ctx.get("flag"), ctx.get("state"), ctx.getOr("world", null)))))
                        .sub("on", f -> console(f).arg(worldOrConfirm(p).optional()).arg(Arg.word("confirm").suggests(forConsole(ctx -> List.of("confirm"), true)).optional())
                                .executes(legacy(p, ctx -> {
                                    String w = ctx.getOr("world", null), c = ctx.getOr("confirm", null);
                                    // "on confirm" without a world: the word is the confirmation
                                    if ("confirm".equalsIgnoreCase(w) && c == null) { w = null; c = "confirm"; }
                                    p.publicOn(ctx.sender(), w, "confirm".equalsIgnoreCase(c));
                                })))
                        .sub("off", f -> console(f).arg(world(p).optional()).executes(legacy(p, ctx -> p.publicOff(ctx.sender(), ctx.getOr("world", null)))))
                        .sub("reset", f -> publicWrite(p, f, false))
                        .sub("copy", f -> publicWrite(p, f, true))
                        .sub("lists", f -> console(f).arg(Arg.word("list").suggests(forConsole(ctx -> PublicRegion.LISTS.stream().map(r -> r.key).toList(), true)))
                                .arg(choice("action", "add", "remove", "mode", "clear")).arg(Arg.word("first").suggests(forConsole(ctx -> listItems(p, ctx, true), true)).optional())
                                .arg(Arg.word("second").suggests(forConsole(ctx -> "clear".equals(ctx.get("action")) ? List.of() : p.publicWorlds(), true)).optional())
                                .executes(legacy(p, ctx -> p.publicList(ctx.sender(), ctx.get("list"), ctx.get("action"), ctx.getOr("first", null), ctx.getOr("second", null)))))
                        .sub("group", f -> console(f).arg(Arg.word("group").suggests(forConsole(ctx -> p.publicWorlds().stream()
                                .flatMap(w -> p.publicRegion(w).groups().keySet().stream()).distinct().sorted().toList(), true))).arg(choice("action", "create", "delete", "permission", "priority", "right"))
                                .arg(publicOperand(p, "first", 1)).arg(publicOperand(p, "second", 2)).arg(publicOperand(p, "third", 3))
                                .executes(legacy(p, ctx -> p.publicGroup(ctx.sender(), ctx.get("group"), ctx.get("action"), ctx.getOr("first", null),
                                        ctx.getOr("second", null), ctx.getOr("third", null))))))
                .sub("bypass", s -> s.playerOnly().permission(ProtectPlugin.BYPASS).executes(ctx -> p.bypass(ctx.player())))
                .sub("reload", s -> console(s).executes(legacy(p, ctx -> p.reload(ctx.sender()))))
                .sub("fixflight", s -> console(s).arg(Arg.word("player").suggests(forConsole(ctx -> {
                            List<String> names = new java.util.ArrayList<>(List.of("all-online"));
                            for (Player online : p.online()) names.add(online.getName());
                            return names;
                        }, true)))
                        .arg(choice("confirm", "confirm").optional())
                        .executes(legacy(p, ctx -> {
                            String target = ctx.get("player");
                            if (target.equalsIgnoreCase("all-online") && !ctx.has("confirm")) p.previewFlight(ctx.sender(), target);
                            else p.fixFlight(ctx.sender(), target);
                        })))
                .build();
    }
}
