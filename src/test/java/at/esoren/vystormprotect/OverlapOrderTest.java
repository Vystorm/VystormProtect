package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** Owner rule 2026-11-27: where areas overlap, the higher priority wins, then the older area; size does not count. */
class OverlapOrderTest {
    static Area circle(String name, int x, int r, int created) {
        return Area.create(name, "world", Shape.CIRCLE, x, 0, r, "safe", Map.of()).withCreated(created);
    }

    static AreaIndex index(Area... all) { return AreaIndex.of(List.of(all)); }

    @Test void priorityBeatsAgeAndAgeDecidesAtEqualPriority() {
        Area old = circle("old", 0, 64, 1).withFlag(Flag.BUILD, FlagState.DENY);
        Area young = circle("young", 0, 8, 2).withFlag(Flag.BUILD, FlagState.ALLOW);
        assertEquals(FlagState.DENY, index(old, young).state("world", 0, 64, 0, Flag.BUILD), "equal priority: the older one, although it is bigger");
        assertSame(old, index(old, young).top("world", 0, 64, 0));
        Area loud = young.withPriority(2000);
        assertEquals(FlagState.ALLOW, index(old, loud).state("world", 0, 64, 0, Flag.BUILD), "a higher priority beats age");
        // the same with the list handed in any order
        assertEquals(FlagState.DENY, index(young, old).state("world", 0, 64, 0, Flag.BUILD));
    }

    @Test void threeAreasOverlapping() {
        Area a = circle("a", 0, 50, 1).withFlags(Map.of(Flag.BUILD, FlagState.DENY, Flag.PVP, FlagState.DENY));
        Area b = circle("b", 0, 30, 2).withFlags(Map.of(Flag.BUILD, FlagState.ALLOW, Flag.FIRE, FlagState.DENY, Flag.PVP, FlagState.ALLOW));
        Area c = circle("c", 0, 10, 3).withPriority(1000).withFlags(Map.of(Flag.PVP, FlagState.ALLOW, Flag.HUNGER, FlagState.DENY));
        AreaIndex i = index(c, b, a);
        assertEquals(List.of("c", "a", "b"), i.areas().stream().map(Area::name).toList(), "priority, then age");
        assertEquals(FlagState.ALLOW, i.state("world", 0, 64, 0, Flag.PVP), "c (priority 1000)");
        assertEquals(FlagState.DENY, i.state("world", 0, 64, 0, Flag.BUILD), "c inherits, a (older) before b");
        assertEquals(FlagState.DENY, i.state("world", 0, 64, 0, Flag.FIRE), "only b sets it");
        assertEquals(FlagState.DENY, i.state("world", 0, 64, 0, Flag.HUNGER));
        assertEquals(FlagState.INHERIT, i.state("world", 40, 64, 0, Flag.FIRE), "outside b");
    }

    @Test void kindsOnlyGiveTheirDefaultPriority() {
        Area spawn = Area.create("spawn", "world", Shape.CIRCLE, 0, 0, 40, "spawn", Map.of(Flag.BUILD, FlagState.DENY)).withCreated(5);
        Area shop = circle("shop", 0, 5, 1).withFlag(Flag.BUILD, FlagState.ALLOW);
        assertEquals(1000, spawn.priority());
        assertEquals(950, shop.priority());
        assertEquals(FlagState.DENY, index(spawn, shop).state("world", 0, 64, 0, Flag.BUILD), "spawn kind (1000) over an older safe area (950)");
        Area equal = spawn.withPriority(950);
        assertEquals(FlagState.ALLOW, index(equal, shop).state("world", 0, 64, 0, Flag.BUILD), "at equal priority the kind does not count: the older shop");
        assertEquals(950, spawn.withKind("safe").priority(), "changing the kind (admins) sets that kind's priority");
    }

    @Test void theFootprintTrickNoLongerChangesTheWinner() {
        Area neighbour = circle("neighbour", 0, 40, 1).withFlag(Flag.BUILD, FlagState.DENY);
        Area mine = circle("mine", 60, 30, 2).withFlag(Flag.BUILD, FlagState.ALLOW);
        Area grown = mine.withRadius(64).withHeight(60, 70);
        assertTrue(grown.footprint() < neighbour.footprint(), "the trick: a smaller footprint than the neighbour");
        assertTrue(AreaIndex.OLD_ORDER.compare(grown, neighbour) < 0, "before 0.6.0 this made it win");
        assertEquals(FlagState.DENY, index(neighbour, grown).state("world", 10, 64, 0, Flag.BUILD), "now the older neighbour still wins");
        assertEquals(FlagState.ALLOW, index(neighbour, grown).state("world", 80, 64, 0, Flag.BUILD), "outside the neighbour: mine");
    }

    @Test void oldFilesAreNumberedSoThatEveryOverlapKeepsItsWinner() {
        // created 0: an areas.yml of 0.5.0 or older; the file is sorted by name, so it says nothing about age
        Area town = Area.create("town", "world", Shape.CIRCLE, 0, 0, 64, "safe", Map.of(Flag.BUILD, FlagState.DENY));
        Area bakery = Area.create("bakery", "world", Shape.CIRCLE, 10, 0, 6, "safe", Map.of(Flag.BUILD, FlagState.ALLOW));
        Area hall = Area.create("hall", "world", Shape.SQUARE, 0, 0, 20, "safe", Map.of(Flag.FIRE, FlagState.DENY));
        Area spawn = Area.create("spawn", "world", Shape.CIRCLE, 0, 0, 100, "spawn", Map.of(Flag.PVP, FlagState.DENY));
        List<Area> old = List.of(town, bakery, hall, spawn);
        List<Area> stamped = AreaIndex.stamp(old);
        assertEquals(old.stream().map(Area::name).toList(), stamped.stream().map(Area::name).toList(), "same areas, same order");
        Map<String, Integer> n = new java.util.HashMap<>();
        for (Area a : stamped) n.put(a.name(), a.created());
        assertEquals(Map.of("spawn", 1, "bakery", 2, "hall", 3, "town", 4), n, "numbered in the order that decided before");
        // every pair decides as before
        for (Area a : old) for (Area b : old) {
            if (a == b) continue;
            Area sa = stamped.get(old.indexOf(a)), sb = stamped.get(old.indexOf(b));
            assertEquals(Integer.signum(AreaIndex.OLD_ORDER.compare(a, b)), Integer.signum(AreaIndex.ORDER.compare(sa, sb)), a.name() + " / " + b.name());
        }
        // areas with a number keep it; new ones go after the highest
        List<Area> mixed = AreaIndex.stamp(List.of(town.withCreated(7), bakery));
        assertEquals(7, mixed.get(0).created());
        assertEquals(8, mixed.get(1).created());
        assertSame(AreaIndex.stamp(stamped).get(0), stamped.get(0), "nothing to do: the same objects");
    }

    @Test void theNumberIsSavedAndReadAgain() throws Exception {
        Area a = circle("a", 0, 10, 3);
        YamlConfiguration yaml = AreaStore.write(List.of(a, circle("b", 50, 5, 0)));
        assertEquals(3, yaml.getInt("areas.a.created"));
        assertFalse(yaml.contains("areas.b.created"), "an area without a number writes none");
        YamlConfiguration back = new YamlConfiguration();
        back.loadFromString(yaml.saveToString());
        List<Area> read = AreaStore.read(back, new ArrayList<>());
        assertEquals(3, read.stream().filter(x -> x.name().equals("a")).findFirst().orElseThrow().created());
        assertEquals(0, read.stream().filter(x -> x.name().equals("b")).findFirst().orElseThrow().created());
        assertEquals(3, a.withName("c").withRadius(4).withFlag(Flag.PVP, FlagState.DENY).created(), "rename and changes keep the age");
    }

    @Test void overlapGeometry() {
        Area c1 = circle("c1", 0, 10, 1), c2 = circle("c2", 25, 10, 2), c3 = circle("c3", 20, 10, 3);
        assertFalse(c1.overlaps(c2), "circles 25 apart, radii 10 + 10");
        assertTrue(c1.overlaps(c3), "20 apart: they touch");
        Area sq = Area.create("sq", "world", Shape.SQUARE, 18, 8, 3, "safe", Map.of());
        assertFalse(c1.overlaps(sq), "corner of the square stays outside the circle");
        assertTrue(c1.overlaps(sq.withRadius(9)), "its edge at x 9 reaches into the circle");
        assertFalse(c1.withHeight(0, 10).overlaps(c3.withHeight(20, 30)), "height ranges apart");
        assertTrue(c1.withHeight(0, 10).overlaps(c3), "one without a height range");
        assertFalse(c1.overlaps(Area.create("n", "nether", Shape.CIRCLE, 0, 0, 10, "safe", Map.of())), "another world");
        List<AreaIndex.Overlap> o = AreaIndex.overlaps(c3, List.of(c1, c2, c3));
        assertEquals(List.of("c1", "c2"), o.stream().map(x -> x.other().name()).toList());
        assertFalse(o.get(0).wins(), "c1 is older");
        assertFalse(o.get(1).wins(), "c2 is older too");
        assertTrue(AreaIndex.overlaps(c1, List.of(c1, c2, c3)).getFirst().wins(), "c1 wins over c3");
        assertFalse(o.get(0).byPriority());
        assertTrue(AreaIndex.overlaps(c3.withPriority(2000), List.of(c1)).getFirst().byPriority());
    }

    @Test void theMenuSaysWhoWinsWhereAreasOverlap() {
        Area old = circle("old", 0, 40, 1);
        Area young = circle("young", 10, 10, 2);
        Area far = circle("far", 500, 5, 3);
        List<Area> all = List.of(old, young, far);
        // made before any stubbing: a mock created inside thenReturn breaks Mockito (LESSONS 2026-11-27)
        var lang = Fakes.lang();
        var guard = Fakes.guard(all, null, null);
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.areas()).thenReturn(all);
        when(plugin.names()).thenReturn(all.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> all.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.guard()).thenReturn(guard);
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.online()).thenReturn(List.of());
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player admin = Fakes.player(10, 64, 0, ProtectPlugin.ADMIN);
        panels.state().select(admin.getUniqueId(), "young");
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), admin, null);
        JsonObject row = PanelTesting.find(doc, "overlap.old");
        assertNotNull(row, PanelTesting.ids(doc).toString());
        String text = row.toString();
        assertTrue(text.contains("menu.overlap-loses") || text.contains("wins there"), text);
        assertEquals("warn", row.get("style").getAsString(), "a loss is shown as a warning");
        assertNull(PanelTesting.find(doc, "overlap.far"));
        panels.state().select(admin.getUniqueId(), "far");
        assertNotNull(PanelTesting.find(PanelTesting.render(panels.spec(plugin.lang()), admin, null), "overlap-none"));
        assertEquals("older", ProtectPlugin.overlapReason(Fakes.lang(), admin, young, AreaIndex.overlaps(young, all).getFirst()));
        assertEquals("priority 2000", ProtectPlugin.overlapReason(Fakes.lang(), admin, young.withPriority(2000), AreaIndex.overlaps(young.withPriority(2000), all).getFirst()));
    }
}
