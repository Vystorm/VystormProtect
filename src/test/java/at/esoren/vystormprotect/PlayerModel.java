package at.esoren.vystormprotect;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.WeatherType;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * A stand-in player that keeps what the server keeps (vanilla 26.x {@code ServerPlayer}/{@code Player} save code):
 * the player file holds the abilities ({@code mayfly}, {@code flying}, {@code walkSpeed}), the game mode, the active
 * effects (infinite ones too) and the persistent data container; player time and player weather live in memory only
 * and are gone after a rejoin. Setting the game mode updates the abilities like the server does (creative and
 * spectator may fly, survival and adventure may not, flying stops). {@link #save} is the player file as written at
 * quit or autosave, {@link #load} the player at the next join.
 */
final class PlayerModel {
    /** What the player file holds. */
    record Saved(UUID id, String name, GameMode mode, boolean allowFlight, boolean flying, float walkSpeed,
                 Map<String, Boolean> effects, Map<String, String> data) {}

    final UUID id;
    final String name;
    GameMode mode = GameMode.SURVIVAL;
    boolean allowFlight, flying;
    float walkSpeed = 0.2f;
    final Map<String, Boolean> effects = new LinkedHashMap<>();
    final Map<String, String> data = new HashMap<>();
    Long time;
    WeatherType weather;
    /** {@code isPlayerTimeRelative}: true = the world's time plus {@link #time} as offset, false = fixed at {@link #time}. */
    boolean timeRelative = true;
    Location at;
    final Player player;

    PlayerModel(int x, int y, int z) { this(UUID.randomUUID(), "Tester", x, y, z); }

    PlayerModel(UUID id, String name, int x, int y, int z) {
        this.id = id;
        this.name = name;
        this.at = new Location(Fakes.WORLD, x + 0.5, y, z + 0.5);
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(id);
        when(p.getName()).thenReturn(name);
        when(p.isOnline()).thenReturn(true);
        when(p.hasPermission(anyString())).thenAnswer(i -> SetRights.defaultTrue(i.getArgument(0)));
        when(p.getLocation()).thenAnswer(i -> at.clone());
        when(p.getWorld()).thenAnswer(i -> at.getWorld());
        when(p.getGameMode()).thenAnswer(i -> mode);
        doAnswer(i -> { gameMode(i.getArgument(0)); return null; }).when(p).setGameMode(any());
        when(p.getAllowFlight()).thenAnswer(i -> allowFlight);
        doAnswer(i -> { allowFlight = i.getArgument(0); if (!allowFlight) flying = false; return null; }).when(p).setAllowFlight(anyBoolean());
        when(p.isFlying()).thenAnswer(i -> flying);
        doAnswer(i -> {
            boolean v = i.getArgument(0);
            if (v && !allowFlight) throw new IllegalArgumentException("Cannot make player fly if getAllowFlight() is false");
            flying = v;
            return null;
        }).when(p).setFlying(anyBoolean());
        when(p.getWalkSpeed()).thenAnswer(i -> walkSpeed);
        doAnswer(i -> { walkSpeed = i.getArgument(0); return null; }).when(p).setWalkSpeed(anyFloat());
        doAnswer(i -> { time = i.getArgument(0); timeRelative = i.getArgument(1); return null; }).when(p).setPlayerTime(anyLong(), anyBoolean());
        doAnswer(i -> { time = null; timeRelative = true; return null; }).when(p).resetPlayerTime();
        when(p.isPlayerTimeRelative()).thenAnswer(i -> timeRelative);
        when(p.getPlayerTimeOffset()).thenAnswer(i -> time == null ? 0L : time);
        doAnswer(i -> { weather = i.getArgument(0); return null; }).when(p).setPlayerWeather(any());
        doAnswer(i -> { weather = null; return null; }).when(p).resetPlayerWeather();
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        doAnswer(i -> { data.put(((NamespacedKey) i.getArgument(0)).toString(), i.getArgument(2)); return null; })
                .when(pdc).set(any(NamespacedKey.class), eq(PersistentDataType.STRING), any());
        when(pdc.get(any(NamespacedKey.class), eq(PersistentDataType.STRING))).thenAnswer(i -> data.get(((NamespacedKey) i.getArgument(0)).toString()));
        when(pdc.has(any(NamespacedKey.class), eq(PersistentDataType.STRING))).thenAnswer(i -> data.containsKey(((NamespacedKey) i.getArgument(0)).toString()));
        doAnswer(i -> { data.remove(((NamespacedKey) i.getArgument(0)).toString()); return null; }).when(pdc).remove(any(NamespacedKey.class));
        when(p.getPersistentDataContainer()).thenReturn(pdc);
        this.player = p;
        ALL.put(p, this);
    }

    /** {@code GameMode.updatePlayerAbilities}: creative and spectator may fly, the others may not and stop flying. */
    void gameMode(GameMode next) {
        mode = next;
        allowFlight = next == GameMode.CREATIVE || next == GameMode.SPECTATOR;
        if (next == GameMode.SPECTATOR) flying = true;
        else if (!allowFlight) flying = false;
    }

    void moveTo(int x, int y, int z) { at = new Location(Fakes.WORLD, x + 0.5, y, z + 0.5); }

    /** The player file as the server writes it now (quit, autosave, stop). */
    Saved save() {
        return new Saved(id, name, mode, allowFlight, flying, walkSpeed, new LinkedHashMap<>(effects), new HashMap<>(data));
    }

    /** The player loaded from the file at the next join, standing where they were. */
    static PlayerModel load(Saved s, int x, int y, int z) {
        PlayerModel m = new PlayerModel(s.id(), s.name(), x, y, z);
        m.mode = s.mode();
        m.allowFlight = s.allowFlight();
        m.flying = s.flying();
        m.walkSpeed = s.walkSpeed();
        m.effects.putAll(s.effects());
        m.data.putAll(s.data());
        return m;
    }

    /** Every model by its player mock. */
    static final Map<Player, PlayerModel> ALL = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    private static String effectName(String item) { return item.contains(":") ? item.substring(0, item.indexOf(':')) : item; }

    /**
     * The effects as the server keeps them, by name (the test JVM has no server registry for PotionEffectType):
     * true = endless (what the effects flag gives), false = a potion with an end. Known: speed and regeneration.
     */
    static final PlayerRules.Effects EFFECTS = new PlayerRules.Effects() {
        @Override public boolean known(String item) { String n = effectName(item); return n.equals("speed") || n.equals("regeneration"); }
        @Override public boolean has(Player p, String item) { return ALL.get(p).effects.containsKey(effectName(item)); }
        @Override public void addEndless(Player p, String item) { ALL.get(p).effects.put(effectName(item), true); }
        @Override public void remove(Player p, String item) { ALL.get(p).effects.remove(effectName(item)); }
        @Override public boolean endless(Player p, String item) { return Boolean.TRUE.equals(ALL.get(p).effects.get(effectName(item))); }
    };
}
