package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Every language key the code uses exists; every flag, group, state, preset and switch has its texts. */
class LangKeysTest {
    private static final Pattern CALL = Pattern.compile("(?:ref|send|actionBar|component|plain|text)\\((?:[^\"()]*?, )?\"([a-z0-9_.-]+)\"");

    private static YamlConfiguration en() { return YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml")); }

    @Test void everyKeyInTheCodeIsInEnglish() throws IOException {
        YamlConfiguration en = en();
        List<String> missing = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = CALL.matcher(Files.readString(file));
                while (m.find()) {
                    String key = m.group(1);
                    if (key.endsWith(".")) continue;   // prefix, checked below
                    if (!en.isString(key)) missing.add(file.getFileName() + ": " + key);
                }
            }
        }
        assertEquals(List.of(), missing);
    }

    @Test void everyFlagGroupStatePresetShapeKindAndSwitchHasTexts() {
        YamlConfiguration en = en();
        for (Flag f : Flag.values()) {
            assertTrue(en.isString("flag." + f.key), "flag." + f.key);
            assertTrue(en.isString("flag-desc." + f.key), "flag-desc." + f.key);
        }
        for (Flag.Group g : Flag.Group.values()) assertTrue(en.isString("group." + g.key()), g.key());
        for (FlagState s : FlagState.values()) assertTrue(en.isString("state." + s.key()), s.key());
        for (String p : Presets.NAMES) assertTrue(en.isString("preset." + p), p);
        for (Shape s : Shape.values()) assertTrue(en.isString("shape." + s.key()), s.key());
        for (String k : Area.KINDS) assertTrue(en.isString("kind." + k), k);
        for (Feature f : Feature.values()) {
            assertTrue(en.isString(f.label()), f.label());
            assertTrue(en.isString(f.description()), f.description());
        }
        for (String p : List.of("area", "area_id", "pvp", "count")) assertTrue(en.isString("placeholder." + p), p);
    }

    @Test void configHoldsEverySwitch() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        for (Feature f : Feature.values()) assertTrue(config.isBoolean(f.path), f.path);
        assertEquals(4096, config.getInt("limits.max-radius"));
    }

    /** Release proof row labels:VystormProtect: a switch without a name shows a name Core makes from the key. */
    @Test void everySwitchHasANameAndDescriptionInEveryLanguage() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        Map<String, String[]> switches = new LinkedHashMap<>();
        for (Feature f : Feature.values()) switches.put(f.path, new String[] { f.label(), f.description() });
        for (String p : Feature.PLAIN) switches.put(p, new String[] { Feature.plainLabel(p), Feature.plainDescription(p) });
        // Core lists every top-level on/off key and every <section>.enabled: each one must be registered with a name
        for (String key : config.getKeys(false)) {
            if (config.isBoolean(key)) assertTrue(switches.containsKey(key), "switch without a name: " + key);
            if (config.isBoolean(key + ".enabled")) assertTrue(switches.containsKey(key + ".enabled"), "switch without a name: " + key + ".enabled");
        }
        List<String> missing = new ArrayList<>();
        for (String code : Fakes.LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (var e : switches.entrySet())
                for (String k : e.getValue()) if (!lang.isString(k) || lang.getString(k).isBlank()) missing.add(code + ": " + k);
        }
        assertEquals(List.of(), missing);
    }

    @Test void switchesFollowTheMasterSwitch() {
        Feature.Switches off = Feature.Switches.without(Feature.PROTECTION);
        assertFalse(off.on(Feature.PROTECTION));
        assertFalse(off.on(Feature.MESSAGES));
        assertFalse(off.on(Feature.BORDER));
        Feature.Switches messagesOff = Feature.Switches.without(Feature.MESSAGES);
        assertTrue(messagesOff.on(Feature.PROTECTION));
        assertFalse(messagesOff.on(Feature.MESSAGES));
        assertTrue(messagesOff.on(Feature.BORDER));
        assertTrue(Feature.Switches.read(new YamlConfiguration()).on(Feature.BORDER), "a missing key counts as on");
    }

    @Test void allSevenLanguagesExist() {
        for (String code : Fakes.LANGUAGES) assertTrue(new File("src/main/resources/lang/" + code + ".yml").isFile(), code);
    }
}
