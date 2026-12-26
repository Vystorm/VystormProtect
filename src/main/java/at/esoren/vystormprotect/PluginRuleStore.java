package at.esoren.vystormprotect;

import Vystorm.vystorm_core.config.YamlFilesInterface;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * {@code plugin-flags.yml}: the {@link PluginRules}. Layout: {@code rules.<scope>.<subject>.<flag key>: allow|deny};
 * scope and subject names hold dots and other signs, so the path separator of the file is {@code |}. A file that
 * cannot be read blocks writes until the next successful load, so a typo never costs the stored rules.
 */
final class PluginRuleStore {
    static final int VERSION = 1;
    private static final char SEP = '|';

    private final Path file;
    private final AtomicFilesInterface files;
    private String blocked;
    private String known;

    /** Core's YAML part ({@code api.data().yaml()}): names the position of a YAML error. */
    private final YamlFilesInterface yaml;

    PluginRuleStore(Path file, AtomicFilesInterface files, YamlFilesInterface yaml) {
        this.file = file;
        this.files = files;
        this.yaml = yaml;
    }

    Path file() { return file; }
    /** Why writes are refused, or null. */
    String blocked() { return blocked; }

    PluginRules load() {
        blocked = null;
        if (Files.notExists(file)) { known = null; return PluginRules.EMPTY; }
        String text;
        try { text = Files.readString(file, StandardCharsets.UTF_8); }
        catch (IOException unreadable) { blocked = "plugin-flags.yml cannot be read: " + unreadable.getMessage(); return PluginRules.EMPTY; }
        try { PluginRules rules = parse(text); known = text; return rules; }
        catch (InvalidConfigurationException invalid) {
            String problem = yaml.problemInText(text);
            blocked = "plugin-flags.yml has a YAML error at " + (problem != null ? problem : invalid.getMessage());
            return PluginRules.EMPTY;
        }
    }

    static PluginRules parse(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(SEP);
        yaml.loadFromString(text);
        Map<String, Map<String, Map<String, FlagState>>> all = new TreeMap<>();
        ConfigurationSection rules = yaml.getConfigurationSection("rules");
        if (yaml.contains("version") && (!yaml.isInt("version") || yaml.getInt("version") != VERSION))
            throw new InvalidConfigurationException("unsupported plugin-flags.yml version " + yaml.get("version"));
        if (yaml.contains("rules") && rules == null) throw new InvalidConfigurationException("rules must be a section");
        if (rules != null) for (String scope : rules.getKeys(false)) {
            ConfigurationSection sc = rules.getConfigurationSection(scope);
            if (!(Area.validName(scope) || PluginRules.GLOBAL.equals(scope) || PluginRules.isPublic(scope) && scope.length() > PluginRules.publicScope("").length()) || sc == null) throw new InvalidConfigurationException("invalid rules scope: " + scope);
            for (String subject : sc.getKeys(false)) {
                ConfigurationSection set = sc.getConfigurationSection(subject);
                if (!Subject.valid(subject) || set == null) throw new InvalidConfigurationException("invalid subject: " + scope + "/" + subject);
                for (String key : set.getKeys(false)) {
                    FlagState state = FlagState.parse(set.getString(key));
                    if (!PluginRules.validKey(key) || state == null) throw new InvalidConfigurationException("invalid entry: " + scope + "/" + subject + "/" + key);
                    all.computeIfAbsent(scope, k -> new TreeMap<>()).computeIfAbsent(subject, k -> new TreeMap<>()).put(key, state);
                }
            }
        }
        return PluginRules.of(all);
    }

    static String write(PluginRules rules) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(SEP);
        yaml.set("version", VERSION);
        rules.raw().forEach((scope, subjects) -> subjects.forEach((subject, set) -> set.forEach((key, state) ->
                yaml.set("rules" + SEP + scope + SEP + subject + SEP + key, state.key()))));
        return yaml.saveToString();
    }

    void verifyCurrent() throws IOException {
        if (blocked != null) throw new IOException(blocked);
        String disk = Files.notExists(file) ? null : Files.readString(file, StandardCharsets.UTF_8);
        if (!java.util.Objects.equals(known, disk)) throw new IOException("plugin-flags.yml changed on disk; reload before editing");
    }

    String snapshot() { return known; }

    void restore(String snapshot) throws IOException {
        verifyCurrent();
        if (snapshot == null) Files.deleteIfExists(file);
        else files.write(file, snapshot.getBytes(StandardCharsets.UTF_8));
        known = snapshot;
    }

    void save(PluginRules rules) throws IOException {
        verifyCurrent();
        if (rules.isEmpty() && !Files.isRegularFile(file)) return;
        Files.createDirectories(file.getParent());
        String text = write(rules);
        files.write(file, text.getBytes(StandardCharsets.UTF_8));
        known = text;
    }
}
