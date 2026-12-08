package at.esoren.vystormprotect;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What each player has chosen in the one menu, shared by the screen and the chest fallback: the selected area, the
 * part of it (settings, flags, people, more), the flag group of the chest, the preset to apply and one message for the
 * next draw (a refused name, a player that was not found). Memory only, cleared on quit. A plain class so that tests
 * can use it without a server.
 */
final class MenuState {
    /** The parts of a selected area, in menu order. */
    enum Page {
        SETTINGS, FLAGS, RULES, PEOPLE, MORE;

        String key() { return name().toLowerCase(java.util.Locale.ROOT); }

        static Page parse(String text) {
            for (Page p : values()) if (p.key().equals(text)) return p;
            return null;
        }
    }

    private final Map<UUID, String> selected = new ConcurrentHashMap<>();
    private final Map<UUID, Page> page = new ConcurrentHashMap<>();
    private final Map<UUID, Flag.Group> group = new ConcurrentHashMap<>();
    private final Map<UUID, String> preset = new ConcurrentHashMap<>();
    private final Map<UUID, String> subject = new ConcurrentHashMap<>();
    private final Map<UUID, String> filter = new ConcurrentHashMap<>();
    /** How long a message stays in the screen menu (Core may draw it more than once: refreshes, its own checks). */
    static final long NOTICE_MILLIS = 15_000;
    private record Notice(String text, long at) {}
    private final Map<UUID, Notice> notice = new ConcurrentHashMap<>();

    String selected(UUID id) { return selected.get(id); }
    void select(UUID id, String area) { if (area == null) selected.remove(id); else selected.put(id, area); }

    Page page(UUID id) { return page.getOrDefault(id, Page.SETTINGS); }
    void page(UUID id, Page p) { if (p != null) page.put(id, p); }

    Flag.Group group(UUID id) { return group.getOrDefault(id, Flag.Group.BUILDING); }
    void group(UUID id, Flag.Group g) { if (g != null) { group.put(id, g); pluginGroup.remove(id); } }

    private final Map<UUID, String> pluginGroup = new ConcurrentHashMap<>();
    /** The plugin whose flags the chest shows instead of a flag group (0.8.0), or null. */
    String pluginGroup(UUID id) { return pluginGroup.get(id); }
    void pluginGroup(UUID id, String plugin) { if (plugin == null) pluginGroup.remove(id); else pluginGroup.put(id, plugin); }

    /** Who the flag rows are for (see {@link Subject}); everyone by default. */
    String subject(UUID id) { return subject.getOrDefault(id, Subject.EVERYONE); }
    void subject(UUID id, String s) { if (s == null || !Subject.valid(s)) subject.remove(id); else subject.put(id, s); }

    /** The text the flag rows are filtered by ("" = all). */
    String filter(UUID id) { return filter.getOrDefault(id, ""); }
    void filter(UUID id, String text) { if (text == null || text.isBlank()) filter.remove(id); else filter.put(id, text.trim()); }

    private final Map<UUID, String> publicWorld = new ConcurrentHashMap<>();
    private final Map<UUID, Page> publicPage = new ConcurrentHashMap<>();

    /** The world whose public region the menu shows (0.7.0); null: the viewer's own world. */
    String publicWorld(UUID id) { return publicWorld.get(id); }
    void publicWorld(UUID id, String world) { if (world == null) publicWorld.remove(id); else publicWorld.put(id, world); }

    /** The part of the public region the chest shows: FLAGS, RULES (lists) or PEOPLE (groups). */
    Page publicPage(UUID id) { return publicPage.getOrDefault(id, Page.FLAGS); }
    void publicPage(UUID id, Page p) { if (p == Page.FLAGS || p == Page.RULES || p == Page.PEOPLE) publicPage.put(id, p); }

    String preset(UUID id) { return preset.getOrDefault(id, "spawn"); }
    void preset(UUID id, String name) { if (Presets.OPTIONS.contains(name)) preset.put(id, name); }

    /** The next preset in {@link Presets#NAMES} order. */
    String nextPreset(UUID id) {
        String next = Presets.OPTIONS.get((Presets.OPTIONS.indexOf(preset(id)) + 1) % Presets.OPTIONS.size());
        preset.put(id, next);
        return next;
    }

    /** A message for the next draw of the menu (already in the player's language). */
    void notice(UUID id, String text) { notice(id, text, System.currentTimeMillis()); }
    void notice(UUID id, String text, long now) { if (text == null) notice.remove(id); else notice.put(id, new Notice(text, now)); }
    /** The message while it is fresh (it stays for every draw in that time), else null. */
    String notice(UUID id) { return notice(id, System.currentTimeMillis()); }
    String notice(UUID id, long now) {
        Notice n = notice.get(id);
        if (n == null) return null;
        if (now - n.at() > NOTICE_MILLIS) { notice.remove(id, n); return null; }
        return n.text();
    }
    /** Returns the message and forgets it. */
    String takeNotice(UUID id) {
        String text = notice(id);
        notice.remove(id);
        return text;
    }

    private final Map<UUID, Map<String, ChestPage>> chestPages = new ConcurrentHashMap<>();

    ChestPage chestPage(UUID viewer, String list) {
        return chestPages.computeIfAbsent(viewer, k -> new java.util.HashMap<>()).computeIfAbsent(list, k -> new ChestPage());
    }

    void forget(UUID id) {
        chestPages.remove(id);
        selected.remove(id);
        page.remove(id);
        group.remove(id);
        pluginGroup.remove(id);
        preset.remove(id);
        subject.remove(id);
        filter.remove(id);
        notice.remove(id);
        publicWorld.remove(id);
        publicPage.remove(id);
    }
}
