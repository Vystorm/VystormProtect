package at.esoren.vystormprotect;

import java.util.List;
import java.util.Locale;

/**
 * Value flags of an area: a text, a number or a choice instead of allow / deny. Empty = not set, the next area below
 * (and in the end nothing) decides. They apply to everyone in the area; the bypass toggle does not lift them.
 */
enum Rule {
    GREETING("greeting", Type.TEXT, 0, 160, null),
    FAREWELL("farewell", Type.TEXT, 0, 160, null),
    MESSAGE_WHERE("message-where", Type.CHOICE, 0, 0, List.of("chat", "actionbar", "title")),
    GAME_MODE("game-mode", Type.CHOICE, 0, 0, List.of("survival", "creative", "adventure", "spectator")),
    HEAL_AMOUNT("heal-amount", Type.NUMBER, -20, 20, null),
    HEAL_EVERY("heal-every", Type.NUMBER, 1, 3600, null),
    HEAL_MIN("heal-min", Type.NUMBER, 0, 20, null),
    HEAL_MAX("heal-max", Type.NUMBER, 1, 20, null),
    FEED_AMOUNT("feed-amount", Type.NUMBER, -20, 20, null),
    FEED_EVERY("feed-every", Type.NUMBER, 1, 3600, null),
    FEED_MIN("feed-min", Type.NUMBER, 0, 20, null),
    FEED_MAX("feed-max", Type.NUMBER, 1, 20, null),
    TIME_LOCK("time-lock", Type.NUMBER, 0, 24000, null),
    WEATHER_LOCK("weather-lock", Type.CHOICE, 0, 0, List.of("clear", "rain")),
    WALK_SPEED("walk-speed", Type.DECIMAL, 0, 1, null),
    // 0.4.0: places, set from the menu to the admin's position ("here" in the console from a player)
    RESPAWN("respawn-location", Type.LOCATION, 0, 0, null),
    ENTRY_TARGET("entry-target", Type.LOCATION, 0, 0, null),
    DISPLAY_NAME("display-name", Type.TEXT, 0, 64, null);

    enum Type { TEXT, NUMBER, DECIMAL, CHOICE, LOCATION }

    /** A stored place: world, block-precise coordinates and the view. */
    record Place(String world, double x, double y, double z, float yaw, float pitch) {
        static String of(String world, double x, double y, double z, float yaw, float pitch) {
            String token = world.matches("[A-Za-z0-9_./-]{1,64}") ? world
                    : "~" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(world.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return token + " " + round(x) + " " + round(y) + " " + round(z) + " " + round(yaw) + " " + round(pitch);
        }

        private static String round(double v) {
            double r = Math.round(v * 100) / 100.0;
            return r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r);
        }

        /** Null for a text that is not a stored place. */
        static Place parse(String text) {
            if (text == null) return null;
            String[] p = text.trim().split("\\s+");
            if (p.length != 4 && p.length != 6) return null;
            try {
                String world = p[0];
                if (world.startsWith("~")) world = new String(java.util.Base64.getUrlDecoder().decode(world.substring(1)), java.nio.charset.StandardCharsets.UTF_8);
                else if (!world.matches("[A-Za-z0-9_./-]{1,64}")) return null;
                if (world.isBlank()) return null;
                double x = Double.parseDouble(p[1]), y = Double.parseDouble(p[2]), z = Double.parseDouble(p[3]);
                float yaw = p.length == 6 ? Float.parseFloat(p[4]) : 0, pitch = p.length == 6 ? Float.parseFloat(p[5]) : 0;
                if (!Double.isFinite(x + y + z + yaw + pitch) || Math.abs(x) > 3.0e7 || Math.abs(z) > 3.0e7 || Math.abs(y) > 4096) return null;
                return new Place(world, x, y, z, yaw, pitch);
            } catch (IllegalArgumentException no) { return null; }
        }

        String text() { return of(world, x, y, z, yaw, pitch); }

        /** For the menu: world and block coordinates. */
        String shortText() { return world + " " + (long) Math.floor(x) + " " + (long) Math.floor(y) + " " + (long) Math.floor(z); }
    }

    final String key;
    final Type type;
    final double min, max;
    final List<String> options;

    Rule(String key, Type type, double min, double max, List<String> options) {
        this.key = key;
        this.type = type;
        this.min = min;
        this.max = max;
        this.options = options == null ? List.of() : options;
    }

    static Rule byKey(String key) {
        if (key == null) return null;
        String k = key.trim().toLowerCase(Locale.ROOT);
        for (Rule r : values()) if (r.key.equals(k)) return r;
        return null;
    }

    /**
     * The stored form of a typed value, "" to clear ({@code off}, {@code none} or empty), or null when it does not fit
     * (the reason is then {@link #problem}).
     */
    String normalise(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.equalsIgnoreCase("off") || t.equalsIgnoreCase("none")) return "";
        return switch (type) {
            case TEXT -> t.length() <= max ? t : null;
            case CHOICE -> options.contains(t.toLowerCase(Locale.ROOT)) ? t.toLowerCase(Locale.ROOT) : null;
            case NUMBER -> {
                try { int v = Integer.parseInt(t); yield v >= min && v <= max ? String.valueOf(v) : null; }
                catch (NumberFormatException no) { yield null; }
            }
            case DECIMAL -> {
                try {
                    double v = Double.parseDouble(t.replace(',', '.'));
                    yield v >= min && v <= max ? String.valueOf(Math.round(v * 100) / 100.0) : null;
                } catch (NumberFormatException no) { yield null; }
            }
            case LOCATION -> { Place place = Place.parse(t); yield place == null ? null : place.text(); }
        };
    }

    /** What may be typed, for the message when {@link #normalise} refused a value. */
    String problem() {
        return switch (type) {
            case TEXT -> String.valueOf((int) max);
            case CHOICE -> String.join(", ", options);
            case NUMBER -> (int) min + " .. " + (int) max;
            case DECIMAL -> min + " .. " + max;
            case LOCATION -> "here, world x y z";
        };
    }
}
