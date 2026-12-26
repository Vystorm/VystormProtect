package at.esoren.vystormprotect;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WeatherType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * The flags of 0.3.0 that are about the player: entry and exit (pushed back over the border, no move handler: Core's
 * region events and the teleport event are enough), teleports in and out, chorus fruit, flight, riptide, vehicles,
 * mounting, fall damage, invincible, keep inventory and XP, chat, command lists, and the value flags (greeting and
 * farewell, game mode, heal and feed, time and weather per player, walk speed, effects). Decisions are pure static
 * methods; the handlers only read the {@link Guard}.
 */
final class PlayerRules implements Listener {
    /** What this plugin changed on a player, to put it back when the player leaves the area. */
    static final class Applied {
        GameMode mode;
        boolean time, weather, relativeTime, muted, nearFlightEdge;
        long timeOffset;
        WeatherType previousWeather;
        Float speed;
        Boolean allowFlight;
        final Set<String> effects = new HashSet<>();
        int seconds;
    }

    /** What the plugin offers the rules: tasks, messages, area lookup. */
    interface Host {
        Guard guard();
        Area area(String name);
        void later(Runnable task);
        void message(Player p, String key, Object... placeholders);
        void raw(Player p, String text, String where);
        boolean messagesOn();
        /** A task after {@code ticks} server ticks. */
        default void later(long ticks, Runnable task) { later(task); }
        /** A task on the next tick on the player's own thread (Folia: the region that holds him; else the main thread). */
        default void later(Player p, Runnable task) { later(task); }
        /** A task after {@code ticks} server ticks on the player's own thread. */
        default void later(Player p, long ticks, Runnable task) { later(ticks, task); }
        /** Moves the player; on Folia it happens a moment later. Completes with whether he was moved. */
        default java.util.concurrent.CompletableFuture<Boolean> teleport(Player p, Location to) {
            return java.util.concurrent.CompletableFuture.completedFuture(p.teleport(to));
        }
        /** The command the server runs for this label (its command map), or null when none is known. */
        default org.bukkit.command.Command command(String label) { return null; }
        /** A line for the server log. */
        default void log(String line) { }
        /** {@code repair.clear-unexplained-flight-on-join} in config.yml. */
        default boolean logUnexplainedFlight() { return true; }
        default boolean repairFlightOnJoin() { return false; }
        /**
         * {@code flight.assume-area-grant} in config.yml (default true): flight a survival or adventure player has
         * without a record of this plugin while standing in an area that grants it counts as granted by that area
         * (taken away on leaving). Off: such flight (for example from {@code /fly}) is left alone.
         */
        default boolean assumeAreaGrant() { return true; }
        /** {@code flight.fall-grace-seconds}: no fall damage this long after an area took flight from a player in the air. */
        default int fallGraceSeconds() { return 5; }
        /** The clock, in milliseconds. */
        default long now() { return System.currentTimeMillis(); }
        /** Effects on players, by list item such as {@code speed:2}. */
        default Effects effects() { return BUKKIT_EFFECTS; }
        /** The location of a stored place ({@link Rule.Place}), or null when its world is not loaded. */
        default Location place(String stored) {
            Rule.Place p = Rule.Place.parse(stored);
            World w = p == null ? null : org.bukkit.Bukkit.getWorld(p.world());
            return w == null ? null : new Location(w, p.x(), p.y(), p.z(), p.yaw(), p.pitch());
        }
    }

    /** The effect flag's work on a player, by list item ({@code speed:2}); tests use one without the server registry. */
    interface Effects {
        /** The server knows the effect. */
        boolean known(String item);
        boolean has(Player p, String item);
        /** Endless, ambient, no particles, with icon, at the item's level. */
        void addEndless(Player p, String item);
        void remove(Player p, String item);
        /** The player has this effect without an end (the kind the effects flag gives). */
        boolean endless(Player p, String item);
    }

    static final Effects BUKKIT_EFFECTS = new Effects() {
        @Override public boolean known(String item) { return effect(item) != null; }
        @Override public boolean has(Player p, String item) { PotionEffectType t = effect(item); return t != null && p.hasPotionEffect(t); }
        @Override public void addEndless(Player p, String item) {
            PotionEffectType t = effect(item);
            if (t == null) return;
            int level = Integer.parseInt(item.substring(item.indexOf(':') + 1));
            p.addPotionEffect(new PotionEffect(t, PotionEffect.INFINITE_DURATION, level - 1, true, false, true));
        }
        @Override public void remove(Player p, String item) { PotionEffectType t = effect(item); if (t != null) p.removePotionEffect(t); }
        @Override public boolean endless(Player p, String item) {
            PotionEffectType t = effect(item);
            PotionEffect now = t == null ? null : p.getPotionEffect(t);
            return now != null && now.getDuration() == PotionEffect.INFINITE_DURATION && now.isAmbient()
                    && !now.hasParticles() && now.hasIcon() && now.getAmplifier() == Integer.parseInt(item.substring(item.indexOf(':') + 1)) - 1;
        }
    };

    /** No second entry teleport within this time (two areas that send players to each other). */
    static final long ENTRY_TARGET_PAUSE_MILLIS = 3000;
    private final Map<UUID, Map<String, Long>> sent = new ConcurrentHashMap<>();

    private final Host host;
    private final Map<UUID, Applied> applied = new ConcurrentHashMap<>();
    /** Players this plugin is moving right now (its own push-back teleports are not judged again). */
    private final Set<UUID> pushing = ConcurrentHashMap.newKeySet();

    PlayerRules(Host host) { this.host = host; }

    void register(org.bukkit.plugin.Plugin owner, EventStages stages) {
        stages.handle(owner, org.bukkit.event.player.PlayerMoveEvent.class, EventStage.PROTECT, this::rememberCrossing);
        stages.handle(owner, PlayerTeleportEvent.class, EventStage.PROTECT, this::teleport);
        stages.handle(owner, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleported);
        stages.handle(owner, VehicleEnterEvent.class, EventStage.PROTECT, this::mount);
        stages.handle(owner, EntityPlaceEvent.class, EventStage.PROTECT, this::vehiclePlace);
        stages.handle(owner, EntityDamageEvent.class, EventStage.PROTECT, this::damage);
        stages.handle(owner, PlayerDeathEvent.class, EventStage.ADJUST, this::death);
        stages.handle(owner, org.bukkit.event.player.PlayerRespawnEvent.class, EventStage.ADJUST, this::respawn);
        owner.getServer().getPluginManager().registerEvents(this, owner);
    }

    /** Settles the player once the move that caused an event is complete (a teleport moves only after its event). */
    private void settleNextTick(Player p) { host.later(p, () -> { if (p.isOnline()) refresh(p); }); }

    private Guard guard() { return host.guard(); }

    private boolean denied(Player p, Flag f, Location l) {
        return l != null && l.getWorld() != null && guard().denied(p, f, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private Area denier(Player p, Flag f, Location l) {
        return l == null || l.getWorld() == null ? null : guard().denier(p, f, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private FlagState state(Player p, Flag f, Location l) {
        return l == null || l.getWorld() == null ? FlagState.INHERIT : guard().state(p, f, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static boolean in(Area a, Location l) {
        return a != null && l != null && l.getWorld() != null && a.world().equals(l.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    // ---- geometry of the push-back --------------------------------------------------------------------------------

    /**
     * A point just outside ({@code outward}) or just inside the border of the area, on the line from the centre through
     * (px, pz): 1.5 blocks beyond or within the edge. For a square the side nearest to the point is used.
     */
    static double[] across(Area a, double px, double pz, boolean outward) {
        double cx = a.x() + 0.5, cz = a.z() + 0.5;
        double dx = px - cx, dz = pz - cz;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) { dx = 1; dz = 0; len = 1; }
        double r = a.radius() + 0.5;
        double target = outward ? r + 1.5 : Math.max(0, r - 1.5);
        if (a.shape() == Shape.SQUARE) {
            if (Math.abs(dx) >= Math.abs(dz)) return new double[]{cx + Math.signum(dx) * target, pz};
            return new double[]{px, cz + Math.signum(dz) * target};
        }
        return new double[]{cx + dx / len * target, cz + dz / len * target};
    }

    static boolean safeLanding(World w, int x, int y, int z) {
        Material floor = w.getBlockAt(x, y - 1, z).getType();
        return floor.isSolid() && floor != Material.MAGMA_BLOCK && floor != Material.CACTUS && floor != Material.CAMPFIRE
                && floor != Material.SOUL_CAMPFIRE && w.getBlockAt(x, y, z).getType().isAir()
                && w.getBlockAt(x, y + 1, z).getType().isAir();
    }

    private final Map<UUID, Location> lastSafe = new ConcurrentHashMap<>();

    /** Where a player stands, by block. Written on the player's own thread, read by the chat filter on the chat thread. */
    record Spot(World world, int x, int y, int z) {}
    private final Map<UUID, Spot> spots = new ConcurrentHashMap<>();

    /** Notes the player's block for the chat filter; call on the player's own thread. */
    void remember(Player p, Location at) {
        if (at == null || at.getWorld() == null) return;
        spots.put(p.getUniqueId(), new Spot(at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ()));
    }

    /** The player's last noted block, or null before the first note. */
    Spot spot(UUID id) { return spots.get(id); }

    private boolean deniedAt(Player p, Flag f, Spot s) {
        return s != null && guard().denied(p, f, s.world(), s.x(), s.y(), s.z());
    }

    void rememberCrossing(org.bukkit.event.player.PlayerMoveEvent event) {
        Location from = event.getFrom(), to = event.getTo();
        if (event.isCancelled() || event instanceof PlayerTeleportEvent || to == null) return;
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) return;
        remember(event.getPlayer(), to);
        if (!guard().active()) return;
        AreaIndex idx = guard().index();
        if (!crossed(idx, from, to) && !crossed(idx, to, from)) return;
        Player player = event.getPlayer();
        if (safeLanding(from.getWorld(), from.getBlockX(), from.getBlockY(), from.getBlockZ())) lastSafe.put(player.getUniqueId(), from.clone());
        Area entered = denier(player, Flag.ENTRY, to);
        if (entered != null && !in(entered, from)) {
            remember(player, from);
            event.setTo(from);
            host.message(player, "entry-denied", "area", entered.displayName());
            return;
        }
        AreaIndex.Entry[] previous = idx.entries(from.getWorld().getName(), from.getBlockX(), from.getBlockZ());
        if (previous != null) for (AreaIndex.Entry entry : previous) {
            Area left = entry.area();
            if (in(left, from) && !in(left, to) && guard().deniedIn(player, left, Flag.EXIT)) {
                remember(player, from);
                event.setTo(from);
                host.message(player, "exit-denied", "area", left.displayName());
                return;
            }
        }
        // a border of our own was crossed: time, weather, game mode ... follow on the next tick, also when Core's
        // tracker never saw the player inside (an area made around a player standing still sends no leave)
        settleNextTick(player);
    }

    /**
     * Every teleport that really happened (command, portal, pearl, another plugin): the areas at the new spot are
     * applied on the next tick. Core's leave event is not enough: its tracker sends none when it never saw the player
     * inside (an area made or changed around a player standing still, a respawn), and the time lock stayed (T-386).
     */
    void teleported(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (e.getTo() != null) { remember(p, e.getTo()); settleNextTick(p); }
    }

    /**
     * What this plugin set on the player no longer fits the areas at the player's spot (time lock, weather lock, game
     * mode, walk speed, effects of an area left), or the spot wants a time or weather lock or a walk speed not set yet.
     * The once-a-second net under every way in or out that brings no event.
     */
    boolean stale(Player p) {
        Location l = p.getLocation();
        if (l == null || l.getWorld() == null) return false;
        boolean on = guard().active();
        String time = on ? value(l, Rule.TIME_LOCK) : "";
        String weather = on ? value(l, Rule.WEATHER_LOCK) : "";
        String mode = on ? value(l, Rule.GAME_MODE) : "";
        String speed = on ? value(l, Rule.WALK_SPEED) : "";
        Applied a = applied.get(p.getUniqueId());
        if (a == null) return !time.isEmpty() || !weather.isEmpty() || !mode.isEmpty() || !speed.isEmpty();
        // only whether the spot wants a lock at all: a value edited in place is applied by the edit's own refresh, and
        // what a player or another plugin changes inside an area (a /gamemode, a personal time) stays as before
        if (a.time == time.isEmpty() || a.weather == weather.isEmpty()) return true;
        if (mode.isEmpty() && a.mode != null) return true;
        if (speed.isEmpty() == (a.speed != null)) return true;
        return !a.effects.isEmpty() && (on ? list(l, ListRule.EFFECTS) : null) == null;
    }

    private void push(Player p, Area a, boolean outward) {
        Location l = p.getLocation();
        World w = l.getWorld();
        Location to = lastSafe.get(p.getUniqueId());
        if (to == null || to.getWorld() != w || in(a, to) == outward || !safeLanding(w, to.getBlockX(), to.getBlockY(), to.getBlockZ())) {
            boolean vertical = a.heightLimited() && a.contains(l.getBlockX(), a.minY(), l.getBlockZ());
            double[] xz = vertical ? new double[]{l.getX(), l.getZ()} : across(a, l.getX(), l.getZ(), outward);
            int x = (int) Math.floor(xz[0]), z = (int) Math.floor(xz[1]);
            to = null;
            for (int delta = 0; delta < w.getMaxHeight() - w.getMinHeight() && to == null; delta++) {
                for (int y : new int[]{l.getBlockY() - delta, l.getBlockY() + delta}) {
                    if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 1 || a.contains(x, y, z) == outward) continue;
                    if (safeLanding(w, x, y, z)) { to = new Location(w, xz[0], y, xz[1], l.getYaw(), l.getPitch()); break; }
                }
            }
        }
        if (to == null) return;
        if (p.isInsideVehicle()) p.leaveVehicle();
        UUID id = p.getUniqueId();
        pushing.add(id);
        // the flag lasts until the move is done (at once on Paper; Folia moves a moment later)
        try { host.teleport(p, to).whenComplete((moved, failure) -> pushing.remove(id)); }
        catch (RuntimeException failure) { pushing.remove(id); throw failure; }
        p.setVelocity(new Vector());
    }

    // ---- entering and leaving (Core's region events, from the plugin) ----------------------------------------------

    /** The player entered one of our areas (already inside, after the move). */
    void entered(Player p, Area a) {
        if (a == null) return;
        Location l = p.getLocation();
        boolean vehicle = p.isInsideVehicle();
        Area d = denier(p, Flag.ENTRY, l);
        if (d == null && vehicle) d = denier(p, Flag.ENTRY_VEHICLE, l);
        if (d != null && d.name().equals(a.name())) {
            Area target = d;
            host.later(p, () -> { if (p.isOnline() && in(target, p.getLocation())) { push(p, target, true); host.message(p, "entry-denied", "area", target.name()); } });
            return;
        }
        refresh(p);
        settleNextTick(p);
        String target = guard().active() ? a.value(Rule.ENTRY_TARGET) : "";
        if (!target.isEmpty() && sendOnEntry(p.getUniqueId(), a.name(), host.now())) {
            Location to = host.place(target);
            if (to == null) {
                host.message(p, "target-unavailable", "area", a.name());
                host.log("Invalid entry target for " + a.name() + ": " + target);
            } else host.later(p, () -> {
                if (p.isOnline() && in(a, p.getLocation()))
                    host.teleport(p, to).thenAccept(moved -> host.message(p, moved ? "entry-sent" : "target-unavailable", "area", a.name()));
            });
        }
    }

    /** Whether the player may be sent by an entry target now (at most once in {@link #ENTRY_TARGET_PAUSE_MILLIS}). */
    boolean sendOnEntry(UUID id, long now) {
        return sendOnEntry(id, "", now);
    }

    boolean sendOnEntry(UUID id, String area, long now) {
        Map<String, Long> recent = sent.computeIfAbsent(id, key -> new java.util.HashMap<>());
        recent.values().removeIf(t -> now - t >= ENTRY_TARGET_PAUSE_MILLIS);
        Long last = recent.get(area);
        if (last != null && now - last < ENTRY_TARGET_PAUSE_MILLIS) return false;
        recent.put(area, now);
        return true;
    }

    /**
     * Players who died inside an area with a respawn location come back there, unless they respawn at their bed or
     * respawn anchor.
     */
    void respawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        // death took the effects, the new spot may be in another area: put everything in line once the player is back
        Player back = e.getPlayer();
        host.later(back, () -> { if (back.isOnline()) refresh(back); });
        if (!guard().active() || e.isBedSpawn() || e.isAnchorSpawn()) return;
        Location death = e.getPlayer().getLastDeathLocation();
        String stored = value(death, Rule.RESPAWN);
        if (stored.isEmpty()) return;
        Location to = host.place(stored);
        if (to != null) e.setRespawnLocation(to);
    }

    /**
     * The player left one of our areas. After a walk the player already stands outside; Core sends the leave of a
     * teleport (portal, command, ender pearl) from the teleport event, before the player is moved, so everything is
     * applied once more on the next tick.
     */
    void left(Player p, Area a) {
        if (a == null) return;
        Location l = p.getLocation();
        // the area's own rules for this player (Core tells only after the step out)
        boolean exitDenied = guard().deniedIn(p, a, Flag.EXIT) || p.isInsideVehicle() && guard().deniedIn(p, a, Flag.EXIT_VEHICLE);
        if (exitDenied && !in(a, l)) {
            host.later(p, () -> { if (p.isOnline() && !in(a, p.getLocation())) { push(p, a, false); host.message(p, "exit-denied", "area", a.name()); } });
            return;
        }
        refresh(p);
        settleNextTick(p);
    }

    /**
     * Riding: the player sends no moves of his own, so Core's region events stay silent until he gets off. A player
     * crossing an area boundary needs the same rule refresh as a player moving on foot.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void vehicleMoved(org.bukkit.event.vehicle.VehicleMoveEvent e) {
        Location from = e.getFrom(), to = e.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) return;
        AreaIndex idx = guard().index();
        if (from.getWorld() == to.getWorld() && !crossed(idx, from, to) && !crossed(idx, to, from)) return;
        for (Entity passenger : e.getVehicle().getPassengers())
            if (passenger instanceof Player p) settleNextTick(p);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void vehicleLeft(org.bukkit.event.vehicle.VehicleExitEvent e) {
        if (e.getExited() instanceof Player p) settleNextTick(p);
    }

    private static boolean crossed(AreaIndex index, Location from, Location to) {
        if (from.getWorld() == null) return false;
        AreaIndex.Entry[] entries = index.entries(from.getWorld().getName(), from.getBlockX(), from.getBlockZ());
        if (entries != null) for (AreaIndex.Entry entry : entries) if (in(entry.area(), from) && !in(entry.area(), to)) return true;
        return false;
    }

    /** The player holds flight from an area but no area grants it at {@code l}. */
    private boolean flightOutside(Player p, Location l) {
        Applied a = applied.get(p.getUniqueId());
        return a != null && a.allowFlight != null && (!guard().active() || state(p, Flag.FLIGHT, l) != FlagState.ALLOW);
    }

    // ---- shared events ----------------------------------------------------------------------------------------

    private static String name(Enum<?> e) { return e == null ? "" : e.name(); }

    void teleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (pushing.contains(p.getUniqueId())) return;
        Location from = e.getFrom(), to = e.getTo();
        if (to == null) return;
        String cause = name(e.getCause());
        // chorus fruit: 1.20.6 CHORUS_FRUIT, 26.x CONSUMABLE_EFFECT (read by name)
        if ((cause.equals("CHORUS_FRUIT") || cause.equals("CONSUMABLE_EFFECT")) && (denied(p, Flag.CHORUS_FRUIT, from) || denied(p, Flag.CHORUS_FRUIT, to))) {
            e.setCancelled(true); host.message(p, "protected-move"); return;
        }
        for (Flag f : List.of(Flag.ENTRY, Flag.ENTRY_TELEPORT)) {
            Area d = denier(p, f, to);
            if (d != null && !in(d, from)) { e.setCancelled(true); host.message(p, "entry-denied", "area", d.name()); return; }
        }
        for (Flag f : List.of(Flag.EXIT, Flag.EXIT_TELEPORT)) {
            Area d = denier(p, f, from);
            if (d != null && !in(d, to)) { e.setCancelled(true); host.message(p, "exit-denied", "area", d.name()); return; }
        }
    }

    void mount(VehicleEnterEvent e) {
        if (e.getEntered() instanceof Player p && denied(p, Flag.MOUNT, e.getVehicle().getLocation())) { e.setCancelled(true); host.message(p, "protected-move"); }
    }

    void vehiclePlace(EntityPlaceEvent e) {
        Entity placed = e.getEntity();
        Player p = e.getPlayer();
        if (p != null && placed instanceof Vehicle && !(placed instanceof LivingEntity) && denied(p, Flag.VEHICLE_PLACE, placed.getLocation())) {
            e.setCancelled(true);
            host.message(p, "protected-move");
        }
    }

    void damage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (!guard().active()) { fallGrace.remove(p.getUniqueId()); return; }
        Location l = p.getLocation();
        if (state(p, Flag.INVINCIBLE, l) == FlagState.ALLOW) { e.setCancelled(true); return; }
        if (!name(e.getCause()).equals("FALL")) return;
        // the first landing after an area took flight away in the air (crossing the border while flying)
        Long until = fallGrace.remove(p.getUniqueId());
        if (until != null && host.now() <= until) { e.setCancelled(true); return; }
        if (denied(p, Flag.FALL_DAMAGE, l)) e.setCancelled(true);
    }

    /** Until when (millis) the next fall of a player who lost area flight in the air does no damage. */
    private final Map<UUID, Long> fallGrace = new ConcurrentHashMap<>();

    /** Takes flight away (to {@code allow}); a player in the air gets the fall grace. */
    private void setFlight(Player p, boolean allow) {
        if (allow) { p.setAllowFlight(true); return; }
        boolean air = p.isFlying() || !onGround(p);
        p.setFlying(false);
        p.setAllowFlight(false);
        int seconds = host.fallGraceSeconds();
        if (air && seconds > 0) fallGrace.put(p.getUniqueId(), host.now() + seconds * 1000L);
    }

    @SuppressWarnings("deprecation")
    private static boolean onGround(Player p) {
        try { return p.isOnGround(); } catch (RuntimeException | LinkageError unknown) { return false; }
    }

    /** For tests: a fall grace is waiting. */
    boolean fallGrace(UUID id) { Long until = fallGrace.get(id); return until != null && host.now() <= until; }

    void death(PlayerDeathEvent e) {
        if (!guard().active()) return;
        Player p = e.getEntity();
        Location l = p.getLocation();
        if (state(p, Flag.KEEP_INVENTORY, l) == FlagState.ALLOW) { e.setKeepInventory(true); e.getDrops().clear(); }
        if (state(p, Flag.KEEP_XP, l) == FlagState.ALLOW) { e.setKeepLevel(true); e.setDroppedExp(0); }
    }

    /** Another world: the areas of the old one no longer apply (Core's region events need not cover the change). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void worldChanged(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        host.later(p, () -> { if (p.isOnline()) refresh(p); });
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void riptide(PlayerRiptideEvent e) {
        Player p = e.getPlayer();
        if (!denied(p, Flag.RIPTIDE, p.getLocation())) return;
        // the event cannot be cancelled: stop the launch now and once more on the next tick
        Location start = p.getLocation();
        p.setVelocity(new Vector());
        host.later(p, () -> {
            if (!p.isOnline()) return;
            p.setVelocity(new Vector());
            UUID id = p.getUniqueId();
            pushing.add(id);
            try { host.teleport(p, start).whenComplete((moved, failure) -> pushing.remove(id)); }
            catch (RuntimeException failure) { pushing.remove(id); throw failure; }
        });
        host.message(p, "protected-move");
    }

    // ---- chat and commands (own events, not shared) ---------------------------------------------------------------

    /** The command of a chat line is refused here: the blocked list has it, or an allowed list exists without it. */
    static boolean commandRefused(String command, ListRule.Value blocked, ListRule.Value allowed) {
        return command != null && commandRefused(Set.of(command), blocked, allowed);
    }

    /**
     * The same for a command known by several names (its label, aliases, short forms): refused when the blocked list
     * has any of them, or an allowed list exists with none of them. The protect menu always works.
     */
    static boolean commandRefused(Set<String> names, ListRule.Value blocked, ListRule.Value allowed) {
        if (names.isEmpty() || names.contains("protect") || names.contains("vprotect")) return false;
        if (blocked != null && names.stream().anyMatch(blocked::contains)) return true;
        return allowed != null && !allowed.items().isEmpty() && names.stream().noneMatch(allowed::contains);
    }

    /** Vanilla's short forms that are separate commands on the server and not aliases of the long ones. */
    static final List<Set<String>> VANILLA_SHORT_FORMS = List.of(Set.of("teleport", "tp"), Set.of("msg", "tell", "w"),
            Set.of("experience", "xp"), Set.of("teammsg", "tm"));

    /**
     * Every name of the command a chat line runs, so a list entry catches it however it is typed: what was typed
     * ({@code /essentials:tele} = {@code tele}), the name, label and aliases of the command the server runs for it
     * ({@code tp}, {@code teleport}, ...), and vanilla's short forms ({@code tp} and {@code teleport}).
     */
    static Set<String> commandNames(String typed, org.bukkit.command.Command resolved) {
        Set<String> names = new java.util.LinkedHashSet<>();
        if (typed == null) return names;
        names.add(typed);
        if (resolved != null) {
            List<String> all = new ArrayList<>(List.of(resolved.getName(), resolved.getLabel()));
            all.addAll(resolved.getAliases());
            for (String name : all) {
                String plain = name == null ? null : ListRule.COMMANDS_BLOCKED.normalise(name);
                if (plain != null) names.add(plain);
            }
        }
        for (Set<String> forms : VANILLA_SHORT_FORMS) if (names.stream().anyMatch(forms::contains)) names.addAll(forms);
        return names;
    }

    /** The command the server runs for a chat line: by the label as typed (with its namespace), else without it. */
    private org.bukkit.command.Command resolve(String message, String typed) {
        String label = message.trim().split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (label.startsWith("/")) label = label.substring(1);
        try {
            org.bukkit.command.Command found = label.isEmpty() ? null : host.command(label);
            return found != null || typed == null ? found : host.command(typed);
        } catch (RuntimeException unknown) { return null; }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void command(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        Location l = p.getLocation();
        if (l.getWorld() == null || !guard().active() || guard().bypasses(p)) return;
        AreaIndex index = guard().index();
        String world = l.getWorld().getName();
        ListRule.Value blocked = index.list(world, l.getBlockX(), l.getBlockY(), l.getBlockZ(), ListRule.COMMANDS_BLOCKED);
        ListRule.Value allowed = index.list(world, l.getBlockX(), l.getBlockY(), l.getBlockZ(), ListRule.COMMANDS_ALLOWED);
        if (blocked == null && allowed == null) return;
        String cmd = ListRule.command(e.getMessage());
        if (cmd == null) return;
        if (commandRefused(commandNames(cmd, resolve(e.getMessage(), cmd)), blocked, allowed)) { e.setCancelled(true); host.message(p, "command-blocked", "command", cmd); }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    @SuppressWarnings("deprecation")
    public void chat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        if (!guard().active()) return;
        // the chat thread may not read where players stand (Folia: their regions own that): the blocks noted on their
        // own threads are used instead (moves, teleports, joins and the once-a-second check keep them current)
        if (deniedAt(p, Flag.CHAT_SEND, spots.get(p.getUniqueId()))) {
            e.setCancelled(true);
            host.later(p, () -> host.message(p, "chat-denied"));
            return;
        }
        try { e.getRecipients().removeIf(r -> r != p && deniedAt(r, Flag.CHAT_RECEIVE, spots.get(r.getUniqueId()))); }
        catch (UnsupportedOperationException fixed) { /* another plugin froze the recipients */ }
    }

    // ---- value flags and per-player state --------------------------------------------------------------------------

    private String value(Location l, Rule r) {
        return l == null || l.getWorld() == null ? "" : guard().index().value(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), r);
    }

    private ListRule.Value list(Location l, ListRule r) {
        return l == null || l.getWorld() == null ? null : guard().index().list(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), r);
    }

    /** Puts game mode, time, weather, walk speed, effects and flight in line with the areas at the player's spot. */
    void refresh(Player p) { apply(p, guard().active()); }

    /**
     * Gives the player back everything this plugin changed (quit, plugin stop, protection switched off) and forgets
     * the record. Game mode, flight, walk speed and effects are saved with the player, so this must run before the
     * server writes the player file (quit, disable: both come before the save).
     */
    void restore(Player p) {
        Applied a = applied.get(p.getUniqueId());
        if (a != null) apply(p, false);
        else if (marker(p) != null) restoreMarked(p);
    }

    /** Quit or kick: restore first (the player file is written after the quit event), then forget. */
    void quit(Player p) {
        try { restore(p); } catch (RuntimeException failure) { host.log("Could not give " + p.getName() + " back what an area changed: " + failure); }
        forget(p.getUniqueId());
    }

    /**
     * Join: first what a marker says was left changed (quit without restore: a crash, a kill, Protect 0.6.0 stopped
     * by force), then the areas at the spot as usual, then the check for flight nobody can explain.
     */
    void join(Player p) {
        remember(p, p.getLocation());
        try { restoreMarked(p); } catch (RuntimeException failure) { host.log("Could not read what an area changed on " + p.getName() + ": " + failure); }
        refresh(p);
        host.later(p, 40, () -> { if (p.isOnline()) checkFlight(p); });
    }

    /** {@code on}: the areas apply; off: everything this plugin changed is given back. */
    private void apply(Player p, boolean on) {
        Location l = p.getLocation();
        Applied a = applied.computeIfAbsent(p.getUniqueId(), k -> new Applied());
        boolean muted = on && denied(p, Flag.CHAT_RECEIVE, l);
        if (muted != a.muted) {
            a.muted = muted;
            host.message(p, muted ? "chat-muted" : "chat-resumed");
        }
        String mode = on ? value(l, Rule.GAME_MODE) : "";
        if (!mode.isEmpty()) {
            GameMode want = GameMode.valueOf(mode.toUpperCase(Locale.ROOT));
            if (p.getGameMode() != want) { if (a.mode == null) { a.mode = p.getGameMode(); mark(p, a); } p.setGameMode(want); }
        } else if (a.mode != null) { p.setGameMode(a.mode); a.mode = null; }
        String time = on ? value(l, Rule.TIME_LOCK) : "";
        if (!time.isEmpty()) {
            if (!a.time) {
                a.relativeTime = p.isPlayerTimeRelative();
                a.timeOffset = p.getPlayerTimeOffset();
            }
            p.setPlayerTime(Long.parseLong(time), false);
            a.time = true;
        } else if (a.time) {
            p.setPlayerTime(a.timeOffset, a.relativeTime);
            a.time = false;
        }
        String weather = on ? value(l, Rule.WEATHER_LOCK) : "";
        if (!weather.isEmpty()) {
            if (!a.weather) a.previousWeather = p.getPlayerWeather();
            p.setPlayerWeather(weather.equals("rain") ? WeatherType.DOWNFALL : WeatherType.CLEAR);
            a.weather = true;
        } else if (a.weather) {
            if (a.previousWeather == null) p.resetPlayerWeather(); else p.setPlayerWeather(a.previousWeather);
            a.weather = false;
        }
        String speed = on ? value(l, Rule.WALK_SPEED) : "";
        if (!speed.isEmpty()) { if (a.speed == null) { a.speed = p.getWalkSpeed(); mark(p, a); } p.setWalkSpeed((float) Double.parseDouble(speed)); }
        else if (a.speed != null) { p.setWalkSpeed(a.speed); a.speed = null; }
        // effects that are gone (death, milk, another plugin) are not ours any more: given again while the area wants them
        Effects fx = host.effects();
        a.effects.removeIf(e -> !fx.known(e) || !fx.has(p, e));
        ListRule.Value effects = on ? list(l, ListRule.EFFECTS) : null;
        Set<String> want = new HashSet<>(effects == null ? List.of() : effects.items());
        for (String old : new HashSet<>(a.effects)) if (!want.contains(old)) { if (fx.endless(p, old)) fx.remove(p, old); a.effects.remove(old); }
        for (String e : want) if (!a.effects.contains(e)) {
            if (!fx.known(e) || fx.has(p, e)) continue;
            a.effects.add(e);
            mark(p, a);
            fx.addEndless(p, e);
        }
        boolean free = free(p);
        FlagState flight = on && !free ? state(p, Flag.FLIGHT, l) : FlagState.INHERIT;
        if (flight == FlagState.ALLOW) {
            if (!p.getAllowFlight()) { if (a.allowFlight == null) { a.allowFlight = false; mark(p, a); } p.setAllowFlight(true); }
            // flight without a record inside a granting area: left over from older versions (flight from the area
            // stuck in the player file), so it counts as the area's and ends on leaving (flight.assume-area-grant)
            else if (a.allowFlight == null && host.assumeAreaGrant()) { a.allowFlight = false; mark(p, a); }
        }
        else if (a.allowFlight != null && !free) { setFlight(p, a.allowFlight); a.allowFlight = null; }
        else if (!on && free) a.allowFlight = null;   // creative and spectator fly anyway: nothing to give back
        mark(p, a);
    }

    private static boolean free(Player p) { return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR; }

    // ---- the marker in the player's data (0.6.0) --------------------------------------------------------------------

    /**
     * Key of the marker: what this plugin changed on the player and the value before, for the things the server saves
     * with the player (flight, game mode, walk speed, infinite effects). Written BEFORE the change, so the player file
     * never holds a change without its marker; the next join gives the player back what is in it, exactly once.
     */
    static final String MARKER = "vystormprotect:granted";
    private static final NamespacedKey KEY = NamespacedKey.fromString(MARKER);

    /** The marker text of a record, null when nothing saved is changed. */
    static String markerText(Applied a) {
        StringBuilder s = new StringBuilder();
        if (a.allowFlight != null) s.append("flight=").append(a.allowFlight).append(';');
        if (a.mode != null) s.append("mode=").append(a.mode.name()).append(';');
        if (a.speed != null) s.append("speed=").append(a.speed).append(';');
        if (!a.effects.isEmpty()) s.append("effects=").append(String.join(",", new java.util.TreeSet<>(a.effects))).append(';');
        return s.isEmpty() ? null : "v1;" + s;
    }

    /** A marker text read back into a record (unknown parts are skipped). */
    static Applied parseMarker(String text) {
        Applied a = new Applied();
        if (text == null) return a;
        for (String part : text.split(";")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String k = part.substring(0, eq), v = part.substring(eq + 1);
            try {
                switch (k) {
                    case "flight" -> a.allowFlight = Boolean.parseBoolean(v);
                    case "mode" -> a.mode = GameMode.valueOf(v);
                    case "speed" -> a.speed = Float.parseFloat(v);
                    case "effects" -> { for (String e : v.split(",")) if (!e.isEmpty()) a.effects.add(e); }
                    default -> { }
                }
            } catch (IllegalArgumentException broken) { /* a damaged part is skipped */ }
        }
        return a;
    }

    private void mark(Player p, Applied a) {
        String text = markerText(a);
        try {
            var data = p.getPersistentDataContainer();
            if (text == null) { if (data.has(KEY, PersistentDataType.STRING)) data.remove(KEY); }
            else if (!text.equals(data.get(KEY, PersistentDataType.STRING))) data.set(KEY, PersistentDataType.STRING, text);
        } catch (RuntimeException | LinkageError noData) { /* a stand-in without data: the quit restore still runs */ }
    }

    private static String marker(Player p) {
        try { return p.getPersistentDataContainer().get(KEY, PersistentDataType.STRING); }
        catch (RuntimeException | LinkageError noData) { return null; }
    }

    /** Gives back what a marker from an earlier session says, then removes it. Nothing happens without a marker. */
    void restoreMarked(Player p) {
        String text = marker(p);
        if (text == null) return;
        Applied m = parseMarker(text);
        List<String> done = new java.util.ArrayList<>();
        if (m.mode != null && p.getGameMode() != m.mode) { p.setGameMode(m.mode); done.add("game mode " + m.mode.name().toLowerCase(Locale.ROOT)); }
        if (m.speed != null) { p.setWalkSpeed(m.speed); done.add("walk speed " + m.speed); }
        for (String e : m.effects) {
            // only the endless effect the area gave, not a potion the player drank since
            if (host.effects().endless(p, e)) { host.effects().remove(p, e); done.add("effect " + e); }
        }
        if (m.allowFlight != null && !free(p) && p.getAllowFlight() != m.allowFlight) {
            setFlight(p, m.allowFlight);
            done.add("flight " + (m.allowFlight ? "on" : "off"));
        }
        try { p.getPersistentDataContainer().remove(KEY); } catch (RuntimeException | LinkageError noData) { }
        if (!done.isEmpty()) host.log("Gave " + p.getName() + " back what an area had changed before the last quit or stop: " + String.join(", ", done) + ".");
    }

    // ---- flight left over from older versions --------------------------------------------------------------------

    private final Set<UUID> reported = ConcurrentHashMap.newKeySet();

    /**
     * True for a player in survival or adventure who may fly although no area at the spot grants flight and this
     * plugin has no record of granting it: left over from Protect 0.4.x/0.5.x/early 0.6.0 (flight from an area stuck
     * after a quit or restart inside it), or given by another plugin or command (that cannot be told apart).
     */
    boolean unexplainedFlight(Player p) {
        GameMode m = p.getGameMode();
        if (m != GameMode.SURVIVAL && m != GameMode.ADVENTURE) return false;
        if (!p.getAllowFlight()) return false;
        Applied a = applied.get(p.getUniqueId());
        if (a != null && a.allowFlight != null) return false;
        return !guard().active() || state(p, Flag.FLIGHT, p.getLocation()) != FlagState.ALLOW;
    }

    /** Once per server start and player: a log line; with the repair switch on, the flight is taken away at once. */
    void checkFlight(Player p) {
        if (!unexplainedFlight(p)) return;
        if (host.repairFlightOnJoin()) {
            clearFlight(p);
            host.log("Took flight away from " + p.getName() + " (repair.clear-unexplained-flight-on-join): no area here grants it and Vystorm Protect had not given it.");
            return;
        }
        if (!host.logUnexplainedFlight() || !reported.add(p.getUniqueId())) return;
        host.log(p.getName() + " can fly in " + p.getGameMode().name().toLowerCase(Locale.ROOT) + " mode, but no area here grants flight and Vystorm Protect"
                + " did not give it. Possibly left over from an older Protect (area flight stuck after a quit or restart inside the area),"
                + " or given by another plugin. '/protect fixflight " + p.getName() + "' takes it away.");
    }

    /** What {@code /protect fixflight} did: flight taken away, and flight inside a granting area now counted as its grant. */
    record FlightFix(List<String> taken, List<String> recorded) {
        boolean nothing() { return taken.isEmpty() && recorded.isEmpty(); }
    }

    /**
     * {@code /protect fixflight}: for every player in survival or adventure who can fly without a record of this
     * plugin: outside a granting area the flight is taken away; inside one it is recorded as that area's grant, so it
     * ends when the player leaves (the player keeps flying for now).
     */
    FlightFix fixFlight(Iterable<? extends Player> players) {
        return flightReview(players, true);
    }

    FlightFix flightReview(Iterable<? extends Player> players, boolean apply) {
        List<String> taken = new java.util.ArrayList<>(), recorded = new java.util.ArrayList<>();
        for (Player p : players) {
            GameMode m = p.getGameMode();
            if (m != GameMode.SURVIVAL && m != GameMode.ADVENTURE || !p.getAllowFlight()) continue;
            Applied a = applied.get(p.getUniqueId());
            if (a != null && a.allowFlight != null) continue;
            if (guard().active() && state(p, Flag.FLIGHT, p.getLocation()) == FlagState.ALLOW) {
                if (apply) {
                    a = applied.computeIfAbsent(p.getUniqueId(), k -> new Applied());
                    a.allowFlight = false;
                    mark(p, a);
                }
                recorded.add(p.getName());
            } else {
                if (apply) clearFlight(p);
                taken.add(p.getName());
            }
        }
        return new FlightFix(taken, recorded);
    }

    private void clearFlight(Player p) { setFlight(p, false); }

    /** {@code speed:2} = speed; null for a name the server does not know (names read through the registry). */
    static PotionEffectType effect(String item) {
        String name = item.contains(":") ? item.substring(0, item.indexOf(':')) : item;
        try {
            return org.bukkit.Registry.EFFECT.get(org.bukkit.NamespacedKey.minecraft(name));
        } catch (LinkageError | RuntimeException old) {
            @SuppressWarnings("deprecation") PotionEffectType t = PotionEffectType.getByName(name.toUpperCase(Locale.ROOT));
            return t;
        }
    }

    /**
     * The next health or food value of heal and feed: {@code amount} every {@code every} seconds, never above
     * {@code max} when healing and never below {@code min} when hurting. Null: nothing to do this second.
     */
    static Double step(double now, String amount, String every, String min, String max, int seconds) {
        if (amount.isEmpty()) return null;
        int interval = every.isEmpty() ? 1 : Integer.parseInt(every);
        if (seconds % interval != 0) return null;
        double a = Double.parseDouble(amount);
        double hi = max.isEmpty() ? 20 : Double.parseDouble(max), lo = min.isEmpty() ? 0 : Double.parseDouble(min);
        if (a > 0 && now < hi) return Math.min(hi, now + a);
        if (a < 0 && now > lo) return Math.max(lo, now + a);
        return null;
    }

    /** Once a second for every online player: heal and feed. */
    void second(Iterable<? extends Player> online) {
        // the net under every way in or out without a region event (vehicles, pushes, an area made around a player
        // standing still, a respawn): flight from an area ends, time, weather, game mode and speed follow the spot
        for (Player p : online) remember(p, p.getLocation());
        for (Player p : online) if (flightOutside(p, p.getLocation()) || stale(p)) refresh(p);
        if (!guard().active()) return;
        for (Player p : online) {
            Location l = p.getLocation();
            Applied a = applied.computeIfAbsent(p.getUniqueId(), k -> new Applied());
            a.seconds++;
            boolean near = false;
            if (a.allowFlight != null && p.isFlying()) {
                AreaIndex.Entry[] entries = guard().index().entries(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
                if (entries != null) for (AreaIndex.Entry entry : entries) {
                    Area area = entry.area();
                    if (!in(area, l) || entry.rights().resolve(p.getUniqueId(), guard().view(p.getUniqueId()), Flag.FLIGHT) != FlagState.ALLOW) continue;
                    double[] edge = BorderPreview.nearestEdge(area, l);
                    near = Math.hypot(edge[0] - l.getX(), edge[2] - l.getZ()) <= 5 || area.heightLimited()
                            && Math.min(l.getY() - area.minY(), area.maxY() - l.getY()) <= 5;
                    break;
                }
            }
            if (near && !a.nearFlightEdge) host.message(p, "flight-edge");
            a.nearFlightEdge = near;
            if (p.isDead()) continue;
            if (fallGrace.containsKey(p.getUniqueId())) {
                if (onGround(p) || p.isFlying() || p.isInWater()) fallGrace.remove(p.getUniqueId());
                else if (p.getFallDistance() > 0) fallGrace.put(p.getUniqueId(), host.now() + Math.max(1, host.fallGraceSeconds()) * 1000L);
            }
            Double h = step(p.getHealth(), value(l, Rule.HEAL_AMOUNT), value(l, Rule.HEAL_EVERY), value(l, Rule.HEAL_MIN), value(l, Rule.HEAL_MAX), a.seconds);
            if (h != null) p.setHealth(Math.min(h, p.getMaxHealth()));
            Double f = step(p.getFoodLevel(), value(l, Rule.FEED_AMOUNT), value(l, Rule.FEED_EVERY), value(l, Rule.FEED_MIN), value(l, Rule.FEED_MAX), a.seconds);
            if (f != null) p.setFoodLevel((int) Math.round(f));
        }
    }

    void forget(UUID id) { applied.remove(id); lastSafe.remove(id); spots.remove(id); pushing.remove(id); sent.remove(id); fallGrace.remove(id); }

    /** For the menu and tests: what was changed on a player. */
    Map<UUID, Applied> applied() { return new HashMap<>(applied); }

}
