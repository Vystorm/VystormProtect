package at.esoren.vystormprotect;

import Vystorm.vystorm_core.blocks.CellTest;
import Vystorm.vystorm_core.blocks.EditAsk;
import Vystorm.vystorm_core.blocks.EditGuard;
import Vystorm.vystorm_core.blocks.EditVerdict;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionService;
import Vystorm.vystorm_core.region.RegionShape;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Core's edit ask ({@code api.area().mayEdit}: bulk edits, world and area picks with BUILD protection) for this
 * plugin's own areas, registered with {@code editGuards().registerOwnRegions} so Core skips the {@code build} flag of
 * the published regions and asks here instead. Only loaded on a Core with {@code edit-ask-own-regions}.
 *
 * <p>With a player the answer is the one the hand checks give for breaking or placing a block, from the same code
 * ({@link Guard#deciding}, {@link Rights}, {@link AreaIndex#list}): flag {@code build} (the edit ask does not say
 * whether a cell is placed or broken, and every edit does both), the bypass toggle, the node
 * {@code vystormprotect.bypass.build}, {@code yield-to} and the master switch. The block lists {@code block-place} and
 * {@code block-break} name materials, which the ask does not carry: a cell where a deny list with entries applies is
 * refused (stricter than by hand, where only the listed blocks are), an allow list frees nothing (also stricter).
 *
 * <p>For a player who is not online (an edit that outlives its player) permissions cannot be read, so a permission
 * group that denies could not count: every chunk with an area in the asked height range is refused.
 *
 * <p>Without a player (console, automation, machines) the answer is what the published flag {@code build} says,
 * read from the published regions exactly as Core reads them.
 *
 * <p>Asked on the server thread. A {@link EditVerdict.Partial} holds only values taken when it was asked (the index
 * snapshot, the chunk's areas, the player's view and bypass state, the shapes of the regions it may yield to), so it
 * may run on any thread and allocates nothing per cell.
 */
final class ProtectEditGuard implements EditGuard {
    static final String FLAG = "build";
    private static final EditVerdict ALLOW = new EditVerdict.Allow();

    private final Guard guard;
    private final Function<UUID, Player> players;
    private final RegionService regions;
    /** The plugin's name: Core skips the {@code build} flag of the regions with this owner. */
    private final String owner;

    /**
     * @param players the online player of an id, or null (Bukkit.getPlayer on a server)
     * @param owner the plugin's name, which Core stored as {@code Region.owner()} of the published regions
     */
    ProtectEditGuard(Guard guard, Function<UUID, Player> players, RegionService regions, String owner) {
        this.guard = guard;
        this.players = players;
        this.regions = regions;
        this.owner = owner;
    }

    @Override
    public EditVerdict ask(EditAsk ask) {
        World world = ask.world();
        return ask.actor() == null ? published(world.getUID(), ask) : forPlayer(world, ask);
    }

    // ---- with a player: Protect's own decision ---------------------------------------------------------------------

    private EditVerdict forPlayer(World world, EditAsk ask) {
        if (!guard.active()) return ALLOW;
        AreaIndex index = guard.index();
        int cx = ask.chunkX(), cz = ask.chunkZ(), minX = cx << 4, minZ = cz << 4;
        AreaIndex.Entry[] chunk = index.entries(world.getName(), minX, minZ);
        // 0.7.0: the world's public region while it acts, asked last like by hand (null: none acts, the default)
        AreaIndex.Entry pub = index.publicEntry(world.getName());
        if (chunk == null && pub == null) return ALLOW;
        AreaIndex.Entry[] list = chunk == null ? NO_AREAS : chunk;
        UUID id = ask.actor();
        Player online = players.apply(id);
        // offline (an edit that outlives its player): no view and no permissions to read, so a permission group that
        // denies could not count; any area in the asked box refuses, the public region when it may refuse building
        if (online == null) {
            for (AreaIndex.Entry e : list) if (inRange(e.area(), ask.minY(), ask.maxY())) return new EditVerdict.Deny("vystormprotect-offline");
            if (pub != null && mayRefuseBuild(pub.area())) return new EditVerdict.Deny("vystormprotect-offline");
            return ALLOW;
        }
        if (guard.bypasses(online)) return ALLOW;   // lifts build and the block lists, as by hand
        PlayerView view = guard.view(id);
        boolean node = view != null && view.bypasses(Flag.BUILD);

        boolean lists = false, mayRefuse = false;
        Set<String> yieldKinds = new HashSet<>();
        for (AreaIndex.Entry e : list) {
            if (!inRange(e.area(), ask.minY(), ask.maxY())) continue;
            if (denyList(e.area(), ListRule.BLOCK_PLACE) || denyList(e.area(), ListRule.BLOCK_BREAK)) lists = true;
            if (!node && e.rights().resolve(id, view, Flag.BUILD) == FlagState.DENY) {
                mayRefuse = true;
                yieldKinds.addAll(e.area().yieldTo());
            }
        }
        if (pub != null) {
            // the public region's block lists are not asked here: the edit ask names no material, so one listed block
            // would refuse every edit in the whole world; by hand the lists still apply
            if (!node && pub.rights().resolve(id, view, Flag.BUILD) == FlagState.DENY) {
                mayRefuse = true;
                yieldKinds.addAll(pub.area().yieldTo());
            }
        }
        if (!lists && !mayRefuse) return ALLOW;

        UUID worldId = world.getUID();
        YieldShapes yields = yieldKinds.isEmpty() ? YieldShapes.NONE : YieldShapes.of(regions, worldId, minX, minZ, yieldKinds);
        if (!lists && deniedEverywhere(list, pub, id, view, node, yields, minX, minZ, ask.minY(), ask.maxY()))
            return new EditVerdict.Deny("vystormprotect");
        return new EditVerdict.Partial(new Cells(index, world.getName(), worldId, chunk, pub, cx, cz, id, view, node, lists, yields));
    }

    private static final AreaIndex.Entry[] NO_AREAS = new AreaIndex.Entry[0];

    /** Whether the public region could refuse building to someone: denied for everyone or for one of its groups, or a deny list. */
    static boolean mayRefuseBuild(Area pub) {
        if (pub.state(Flag.BUILD) == FlagState.DENY) return true;
        for (Group g : pub.extra().groups().values()) if (Flag.table(g.rights())[Flag.BUILD.ordinal()] == FlagState.DENY) return true;
        return false;
    }

    /** Whether an area with a deny list for the rule that names anything decides the list at its blocks. */
    private static boolean denyList(Area a, ListRule rule) {
        ListRule.Value v = a.extra().lists().get(rule);
        return v != null && !v.allow() && !v.items().isEmpty();
    }

    private static boolean inRange(Area a, int minY, int maxY) {
        return !a.heightLimited() || a.maxY() >= minY && a.minY() <= maxY;
    }

    /**
     * True only when every cell of the box is refused: going down the decision order, every area before the first
     * area that covers the box denies (or inherits) without a yield-to that a region in the chunk could lift, and that
     * covering area denies too. Anything else is left to the cell test.
     */
    private static boolean deniedEverywhere(AreaIndex.Entry[] list, AreaIndex.Entry pub, UUID id, PlayerView view, boolean node, YieldShapes yields,
                                            int minX, int minZ, int minY, int maxY) {
        if (node) return false;
        for (AreaIndex.Entry e : list) {
            Area a = e.area();
            if (!inRange(a, minY, maxY)) continue;
            FlagState s = e.rights().resolve(id, view, Flag.BUILD);
            if (s == FlagState.INHERIT) continue;
            if (s == FlagState.ALLOW) return false;
            if (yields.mayLift(a)) return false;
            if (covers(a, minX, minZ, minY, maxY)) return true;
        }
        // below every area: the public region covers the whole chunk
        return pub != null && pub.rights().resolve(id, view, Flag.BUILD) == FlagState.DENY && !yields.mayLift(pub.area());
    }

    /** Whether the area holds every cell of the chunk's columns between minY and maxY. */
    static boolean covers(Area a, int minX, int minZ, int minY, int maxY) {
        if (a.heightLimited() && (a.minY() > minY || a.maxY() < maxY)) return false;
        int y = a.heightLimited() ? a.minY() : 0;
        // squares and circles are convex: the four corner columns decide
        return a.contains(minX, y, minZ) && a.contains(minX + 15, y, minZ) && a.contains(minX, y, minZ + 15) && a.contains(minX + 15, y, minZ + 15);
    }

    /** The per-cell answer for a player: immutable fields only, nothing allocated per cell. */
    /** {@code chunk}: the areas of the asked chunk (may be null); {@code pub}: the world's public region while it acts, or null. */
    record Cells(AreaIndex index, String worldName, UUID worldId, AreaIndex.Entry[] chunk, AreaIndex.Entry pub, int cx, int cz, UUID id,
                 PlayerView view, boolean node, boolean lists, YieldShapes yields) implements CellTest {
        @Override
        public boolean allowed(int x, int y, int z) {
            boolean inChunk = x >> 4 == cx && z >> 4 == cz;
            AreaIndex.Entry[] list = inChunk ? chunk : index.entries(worldName, x, z);
            if (list == null && pub == null) return true;
            if (lists || !inChunk) {
                if (refusedByList(list, pub, x, y, z, ListRule.BLOCK_PLACE) || refusedByList(list, pub, x, y, z, ListRule.BLOCK_BREAK)) return false;
            }
            Area decider = Guard.deciding(list, pub, id, view, Flag.BUILD, x, y, z);
            if (decider == null || node) return true;
            // a region of another plugin lifts the deny where yield-to names its kind (known for the asked chunk only)
            return inChunk && yields.lifts(decider, worldId, x, y, z);
        }

        private static boolean refusedByList(AreaIndex.Entry[] list, AreaIndex.Entry pub, int x, int y, int z, ListRule rule) {
            ListRule.Value v = list == null ? null : AreaIndex.list(list, x, y, z, rule);
            return v != null && !v.allow() && !v.items().isEmpty();
        }
    }

    /** The regions of other plugins in one chunk whose kind an area may yield to: shapes and kinds, immutable. */
    record YieldShapes(RegionShape[] shapes, String[] kinds) {
        static final YieldShapes NONE = new YieldShapes(new RegionShape[0], new String[0]);

        static YieldShapes of(RegionService regions, UUID world, int minX, int minZ, Set<String> wanted) {
            List<RegionShape> shapes = new ArrayList<>();
            List<String> kinds = new ArrayList<>();
            for (Region r : regions.intersecting(world, minX, minZ, minX + 15, minZ + 15)) {
                if (!wanted.contains(r.kind()) || RegionPublisher.areaOf(r) != null) continue;
                RegionShape shape = r.shape();
                if (shape instanceof RegionShape.Chunks) {   // a chunk set is the whole chunk here (no boxed lookup per cell)
                    if (!shape.containsColumn(minX, minZ)) continue;
                    shape = new RegionShape.Box(world, minX, shape.minY(), minZ, minX + 15, shape.maxY(), minZ + 15);
                }
                shapes.add(shape);
                kinds.add(r.kind());
            }
            return shapes.isEmpty() ? NONE : new YieldShapes(shapes.toArray(new RegionShape[0]), kinds.toArray(new String[0]));
        }

        /** Whether a region here has a kind the area yields to. */
        boolean mayLift(Area a) {
            if (a.yieldTo().isEmpty()) return false;
            for (String kind : kinds) if (a.yieldTo().contains(kind)) return true;
            return false;
        }

        boolean lifts(Area decider, UUID world, int x, int y, int z) {
            List<String> yieldTo = decider.yieldTo();
            if (yieldTo.isEmpty()) return false;
            for (int i = 0; i < shapes.length; i++) if (yieldTo.contains(kinds[i]) && shapes[i].contains(world, x, y, z)) return true;
            return false;
        }
    }

    // ---- without a player: the published flag ---------------------------------------------------------------------

    /** What Core's region answer said for the published regions of this plugin before it skipped them. */
    private EditVerdict published(UUID world, EditAsk ask) {
        int minX = ask.chunkX() << 4, minZ = ask.chunkZ() << 4, maxX = minX + 15, maxZ = minZ + 15;
        List<RegionShape> shapes = new ArrayList<>();
        List<Boolean> values = new ArrayList<>();
        boolean anyAllows = false, anyDenies = false, deniedEverywhere = false;
        for (Region r : regions.intersecting(world, minX, minZ, maxX, maxZ)) {   // highest priority first, as Core
            if (!owner.equals(r.owner())) continue;   // exactly the regions Core skips for this guard
            Boolean value = r.flags().get(FLAG);
            if (value == null) continue;
            shapes.add(r.shape());
            values.add(value);
            RegionShape shape = r.shape();
            if (shape.maxY() < ask.minY() || shape.minY() > ask.maxY()) continue;
            if (value) { anyAllows = true; continue; }
            anyDenies = true;
            if (!deniedEverywhere && coversBox(shape, minX, minZ, ask.minY(), ask.maxY())) deniedEverywhere = true;
        }
        if (!anyDenies) return ALLOW;
        if (deniedEverywhere && !anyAllows) return new EditVerdict.Deny("vystormprotect");
        RegionShape[] order = shapes.toArray(new RegionShape[0]);
        boolean[] allowed = new boolean[order.length];
        for (int i = 0; i < allowed.length; i++) allowed[i] = values.get(i);
        return new EditVerdict.Partial(new Published(regions, owner, world, ask.chunkX(), ask.chunkZ(), order, allowed));
    }

    private static boolean coversBox(RegionShape shape, int minX, int minZ, int minY, int maxY) {
        if (shape.minY() > minY || shape.maxY() < maxY) return false;
        return shape.containsColumn(minX, minZ) && shape.containsColumn(minX + 15, minZ) && shape.containsColumn(minX, minZ + 15)
                && shape.containsColumn(minX + 15, minZ + 15);   // this plugin publishes boxes and cylinders only (convex)
    }

    /**
     * The published flag per cell: the highest region that sets it decides, none means allowed. A cell outside the
     * asked chunk reads the regions live (lock-free in Core).
     */
    record Published(RegionService regions, String owner, UUID world, int cx, int cz, RegionShape[] order, boolean[] allowed) implements CellTest {
        @Override
        public boolean allowed(int x, int y, int z) {
            if (x >> 4 != cx || z >> 4 != cz) {
                for (Region r : regions.at(world, x, y, z)) {
                    if (!owner.equals(r.owner())) continue;
                    Boolean value = r.flags().get(FLAG);
                    if (value != null) return value;
                }
                return true;
            }
            for (int i = 0; i < order.length; i++) if (order[i].contains(world, x, y, z)) return allowed[i];
            return true;
        }
    }
}
