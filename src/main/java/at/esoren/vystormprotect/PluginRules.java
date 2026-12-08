package at.esoren.vystormprotect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the areas say about the flags other plugins offer through Core ({@code api.area().flags()}): per scope (an
 * area, the public region of a world, or the global groups), per subject ({@link Subject}: everyone, members,
 * non-members, an own group, a global group, one player), per flag key ({@code <plugin>.<id>}) ALLOW or DENY. A key
 * that is missing inherits. Kept apart from areas.yml in {@code plugin-flags.yml}: an older Protect ignores the file
 * and never rewrites it. Keys of plugins that are not installed stay stored. Immutable.
 */
final class PluginRules {
    static final PluginRules EMPTY = new PluginRules(Map.of());
    /** The scope of the global groups: their plugin flags are the same in every area that attaches them. */
    static final String GLOBAL = "@global";
    private static final String PUBLIC = PublicRegion.NAME + "/";

    static String area(String name) { return name; }
    static String publicScope(String world) { return PUBLIC + world; }
    static boolean isPublic(String scope) { return scope != null && scope.startsWith(PUBLIC); }

    /** The rule sets of one scope by subject. */
    static final class Scope {
        static final Scope NONE = new Scope(Map.of());
        private final Map<String, Map<String, FlagState>> subjects;

        private Scope(Map<String, Map<String, FlagState>> subjects) { this.subjects = subjects; }

        /** INHERIT when the subject does not set the key. */
        FlagState get(String subject, String key) {
            Map<String, FlagState> set = subjects.get(subject);
            if (set == null) return FlagState.INHERIT;
            FlagState s = set.get(key);
            return s == null ? FlagState.INHERIT : s;
        }

        Map<String, FlagState> of(String subject) { return subjects.getOrDefault(subject, Map.of()); }
        Set<String> subjects() { return subjects.keySet(); }
        boolean isEmpty() { return subjects.isEmpty(); }
    }

    private final Map<String, Scope> scopes;

    private PluginRules(Map<String, Scope> scopes) { this.scopes = scopes; }

    boolean isEmpty() { return scopes.isEmpty(); }

    /** Never null: a scope without rules is {@link Scope#NONE}. */
    Scope scope(String name) {
        Scope s = scopes.get(name);
        return s == null ? Scope.NONE : s;
    }

    Scope globals() { return scope(GLOBAL); }
    Set<String> scopes() { return scopes.keySet(); }

    FlagState get(String scope, String subject, String key) { return scope(scope).get(subject, key); }

    /** With one state set; INHERIT (or null) removes the entry, and a scope or subject that is empty goes with it. */
    PluginRules with(String scope, String subject, String key, FlagState state) {
        FlagState next = state == null ? FlagState.INHERIT : state;
        if (get(scope, subject, key) == next) return this;
        Map<String, Map<String, Map<String, FlagState>>> all = raw();
        Map<String, Map<String, FlagState>> sc = all.computeIfAbsent(scope, k -> new TreeMap<>());
        Map<String, FlagState> set = sc.computeIfAbsent(subject, k -> new TreeMap<>());
        if (next == FlagState.INHERIT) set.remove(key); else set.put(key, next);
        return of(all);
    }

    /** Without a scope (an area that was deleted). */
    PluginRules without(String scope) {
        if (!scopes.containsKey(scope)) return this;
        Map<String, Map<String, Map<String, FlagState>>> all = raw();
        all.remove(scope);
        return of(all);
    }

    /** The rules of {@code from} under the name {@code to} (an area that was renamed). */
    PluginRules renamed(String from, String to) {
        if (from.equals(to)) return this;
        if (!scopes.containsKey(from)) return without(to);
        Map<String, Map<String, Map<String, FlagState>>> all = raw();
        all.put(to, all.remove(from));
        return of(all);
    }

    PluginRules copied(String from, String to) {
        var all = raw();
        var source = all.get(from);
        if (source == null) all.remove(to); else all.put(to, source);
        return of(all);
    }

    PluginRules withoutSubject(String scope, String subject) {
        if (!scope(scope).subjects().contains(subject)) return this;
        var all = raw();
        all.get(scope).remove(subject);
        return of(all);
    }

    /** A mutable deep copy: scope, subject, key, state. Sorted, so the file is stable. */
    Map<String, Map<String, Map<String, FlagState>>> raw() {
        Map<String, Map<String, Map<String, FlagState>>> out = new TreeMap<>();
        scopes.forEach((name, sc) -> {
            Map<String, Map<String, FlagState>> subjects = new TreeMap<>();
            sc.subjects.forEach((subject, set) -> subjects.put(subject, new TreeMap<>(set)));
            out.put(name, subjects);
        });
        return out;
    }

    /** From scope, subject, key, state; empty sets, INHERIT entries and broken names are dropped. */
    static PluginRules of(Map<String, Map<String, Map<String, FlagState>>> all) {
        Map<String, Scope> scopes = new LinkedHashMap<>();
        if (all != null) new TreeMap<>(all).forEach((name, subjects) -> {
            if (name == null || name.isBlank() || subjects == null) return;
            Map<String, Map<String, FlagState>> kept = new LinkedHashMap<>();
            new TreeMap<>(subjects).forEach((subject, set) -> {
                if (!Subject.valid(subject) || set == null) return;
                Map<String, FlagState> clean = new TreeMap<>();
                set.forEach((key, state) -> { if (validKey(key) && state != null && state != FlagState.INHERIT) clean.put(key, state); });
                if (!clean.isEmpty()) kept.put(subject, Collections.unmodifiableMap(clean));
            });
            if (!kept.isEmpty()) scopes.put(name, new Scope(Collections.unmodifiableMap(kept)));
        });
        return scopes.isEmpty() ? EMPTY : new PluginRules(Collections.unmodifiableMap(scopes));
    }

    /** {@code <plugin>.<id>} as Core builds it: lower case, one dot at least, no spaces. */
    static boolean validKey(String key) {
        if (key == null || key.length() > 120) return false;
        int dot = key.indexOf('.');
        if (dot <= 0 || dot == key.length() - 1) return false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '.')) return false;
        }
        return true;
    }

    @Override public boolean equals(Object o) { return o == this || o instanceof PluginRules r && r.raw().equals(raw()); }
    @Override public int hashCode() { return raw().hashCode(); }
}
