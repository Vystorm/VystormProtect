package at.esoren.vystormprotect;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The feature switches in config.yml, listed in Core's {@code /vadmin features}. All on by default; a missing key counts
 * as on. Readable name: {@code switch-names.<id>}, description: {@code switches.<id>}.
 */
enum Feature {
    /** Master switch: off = nothing is denied, the areas stay saved and stay published for the other plugins. */
    PROTECTION("protection.enabled"),
    /** Entry and exit messages in the action bar. */
    MESSAGES("messages.enabled"),
    /** The border preview with particles. */
    BORDER("border-display.enabled");

    final String path;

    Feature(String path) { this.path = path; }

    String id() { return name().toLowerCase(Locale.ROOT); }
    String description() { return "switches." + id(); }
    String label() { return "switch-names." + id(); }

    /**
     * Plain top-level switches outside the master switch logic (read where they are used). Core lists them in
     * {@code /vadmin features} as well, so they get a name {@code switch-names.<path>} and {@code switches.<path>} too.
     */
    static final List<String> PLAIN = List.of("first-run-hint", "deny-message");

    static String plainLabel(String path) { return "switch-names." + path; }
    static String plainDescription(String path) { return "switches." + path; }

    static final class Switches {
        private final Set<Feature> off = EnumSet.noneOf(Feature.class);

        static Switches read(ConfigurationSection config) {
            Switches s = new Switches();
            if (config != null) for (Feature f : values()) if (!config.getBoolean(f.path, true)) s.off.add(f);
            return s;
        }

        static Switches without(Feature... off) {
            Switches s = new Switches();
            s.off.addAll(List.of(off));
            return s;
        }

        /** Messages and the border preview also need the master switch. */
        boolean saved(Feature f) { return !off.contains(f); }

        boolean on(Feature f) {
            if (off.contains(f)) return false;
            return f == PROTECTION || !off.contains(PROTECTION);
        }

        @Override public boolean equals(Object o) { return o instanceof Switches s && s.off.equals(off); }
        @Override public int hashCode() { return off.hashCode(); }
    }
}
