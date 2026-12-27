package at.esoren.vystormprotect;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.lang.Lang;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** Mocked worlds, blocks and players at plain coordinates, and the real language files. */
final class Fakes {
    static final String[] LANGUAGES = {"de", "en", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"};
    static final World WORLD = world("world");

    private Fakes() {}

    static World world(String name) {
        World w = mock(World.class);
        when(w.getName()).thenReturn(name);
        when(w.getUID()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)));
        return w;
    }

    static Block block(Material type, int x, int y, int z) { return block(WORLD, type, x, y, z); }

    static Block block(World world, Material type, int x, int y, int z) {
        Block b = mock(Block.class);
        when(b.getType()).thenReturn(type);
        when(b.getWorld()).thenReturn(world);
        when(b.getX()).thenReturn(x);
        when(b.getY()).thenReturn(y);
        when(b.getZ()).thenReturn(z);
        when(b.getLocation()).thenReturn(new Location(world, x, y, z));
        when(b.getRelative(any(BlockFace.class))).thenAnswer(i -> {
            BlockFace f = i.getArgument(0);
            return block(world, Material.AIR, x + f.getModX(), y + f.getModY(), z + f.getModZ());
        });
        return b;
    }

    static Player player(int x, int y, int z, String... permissions) {
        Player p = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(id);
        when(p.getName()).thenReturn("Tester");
        Set<String> perms = Set.of(permissions);
        // "-node" negates a node; the rights per flag (0.6.0) have their Bukkit defaults (true or op) like on a server
        when(p.hasPermission(anyString())).thenAnswer(i -> {
            String n = i.getArgument(0);
            return perms.contains(n) || !perms.contains("-" + n) && SetRights.defaultTrue(n);
        });
        when(p.isPermissionSet(anyString())).thenAnswer(i -> perms.contains((String) i.getArgument(0)) || perms.contains("-" + i.getArgument(0)));
        when(p.getLocation()).thenReturn(new Location(WORLD, x + 0.5, y, z + 0.5));
        when(p.getWorld()).thenReturn(WORLD);
        when(p.getFoodLevel()).thenReturn(20);
        return p;
    }

    static <E extends Entity> E entity(Class<E> type, int x, int y, int z) {
        E e = mock(type);
        when(e.getLocation()).thenReturn(new Location(WORLD, x + 0.5, y, z + 0.5));
        when(e.getWorld()).thenReturn(WORLD);
        return e;
    }

    static Lang lang() {
        Map<String, String> files = new HashMap<>();
        for (String code : LANGUAGES) {
            try (var in = Fakes.class.getResourceAsStream("/lang/" + code + ".yml")) {
                if (in != null) files.put(code, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        }
        return Lang.create("vystormprotect", files);
    }

    /** The spawn preset around 0 0, radius 10, in "world". */
    static Area spawn() { return Area.create("spawn", "world", Shape.CIRCLE, 0, 0, 10, "spawn", Presets.of("spawn")); }

    static Guard guard(List<Area> areas, boolean[] on, boolean[] yields) {
        Guard g = new Guard(() -> on == null || on[0], (w, x, y, z, kinds) -> yields != null && yields[0] && kinds.contains("estate"));
        g.index(AreaIndex.of(areas));
        return g;
    }
}
