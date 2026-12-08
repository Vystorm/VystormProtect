package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * plugin.yml and the README table of the rights per flag are generated from {@link SetRights}: these tests fail when
 * they drift apart. {@code PROTECT_REGEN_DOCS=1 ./gradlew test --tests '*RightsDocsTest*'} writes both again.
 */
class RightsDocsTest {
    static final Path PLUGIN_YML = Path.of("src/main/resources/plugin.yml"), README = Path.of("README.md");
    static final String YML_MARK = "  # ---- rights per flag, value, list and area edit (0.6.0): generated from SetRights by RightsDocsTest, do not edit by hand ----";
    static final String README_START = "<!-- rights-table:start (generated from SetRights by RightsDocsTest) -->", README_END = "<!-- rights-table:end -->";

    static boolean regen() { return "1".equals(System.getenv("PROTECT_REGEN_DOCS")); }

    static String q(String text) { return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    /** The generated end of plugin.yml (every leaf with its default, every parent with its children). */
    static String pluginYml() {
        StringBuilder b = new StringBuilder(YML_MARK).append('\n');
        for (SetRights.Node n : SetRights.leaves())
            b.append("  ").append(n.node()).append(":\n    description: ").append(q(n.description())).append("\n    default: ").append(n.defaultValue()).append('\n');
        for (Map.Entry<String, List<String>> e : SetRights.parents().entrySet()) {
            b.append("  ").append(e.getKey()).append(":\n    description: ").append(q(SetRights.parentText(e.getKey()))).append("\n    default: false\n    children:\n");
            for (String c : e.getValue()) b.append("      ").append(c).append(": true\n");
        }
        return b.toString();
    }

    static String code(String s) { return "`" + s + "`"; }

    /** The generated part of the README section "Rights per flag". */
    static String readme() {
        StringBuilder b = new StringBuilder(README_START).append("\n\n");
        b.append("Admin-grade settings (default op, everything else defaults to true):\n\n| Permission | Why only ops have it by default |\n| --- | --- |\n");
        for (Map.Entry<String, String> e : SetRights.ADMIN_GRADE.entrySet()) b.append("| ").append(code(e.getKey())).append(" | ").append(e.getValue()).append(" |\n");
        b.append("\nParent permissions (default false; granting or negating one grants or negates all its children):\n\n| Permission | Holds |\n| --- | --- |\n");
        for (Map.Entry<String, List<String>> e : SetRights.parents().entrySet()) {
            List<String> shortNames = new ArrayList<>();
            boolean full = e.getKey().equals(SetRights.ADMIN_CATEGORY) || e.getKey().equals(SetRights.FLAG_ALL) || e.getKey().equals(SetRights.EDIT_ALL);
            for (String c : e.getValue()) shortNames.add(code(full ? c : c.substring(c.lastIndexOf('.') + 1)));
            b.append("| ").append(code(e.getKey())).append(" | ").append(SetRights.parentText(e.getKey())).append(": ").append(String.join(", ", shortNames)).append(" |\n");
        }
        b.append("\nValues, lists and area edits:\n\n| Permission | Default |\n| --- | --- |\n");
        for (SetRights.Node n : SetRights.leaves()) if (!n.node().startsWith(SetRights.FLAG)) b.append("| ").append(code(n.node())).append(" | ").append(n.defaultValue()).append(" |\n");
        b.append('\n').append(README_END);
        return b.toString();
    }

    private static String read(Path p) throws IOException { return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n"); }

    @Test void pluginYmlDeclaresEveryRightWithItsDefaultAndChildren() throws IOException {
        String text = read(PLUGIN_YML);
        int at = text.indexOf(YML_MARK);
        String want = pluginYml();
        if (regen()) {
            Files.writeString(PLUGIN_YML, (at < 0 ? text + (text.endsWith("\n") ? "" : "\n") : text.substring(0, at)) + want, StandardCharsets.UTF_8);
            text = read(PLUGIN_YML);
            at = text.indexOf(YML_MARK);
        }
        assertTrue(at >= 0, "plugin.yml has no generated rights part");
        assertEquals(want, text.substring(at));
        // and Bukkit reads it as meant
        // Bukkit reads plugin.yml as plain maps: node names keep their dots
        YamlConfiguration yml = new YamlConfiguration();
        yml.options().pathSeparator('/');
        try { yml.loadFromString(Files.readString(PLUGIN_YML, StandardCharsets.UTF_8)); } catch (org.bukkit.configuration.InvalidConfigurationException e) { throw new AssertionError(e); }
        ConfigurationSection perms = yml.getConfigurationSection("permissions");
        assertNotNull(perms);
        for (SetRights.Node n : SetRights.leaves()) {
            ConfigurationSection s = perms.getConfigurationSection(n.node());
            assertNotNull(s, n.node());
            assertEquals(n.adminGrade() ? "op" : "true", String.valueOf(s.get("default")), n.node());
        }
        for (var e : SetRights.parents().entrySet()) {
            ConfigurationSection s = perms.getConfigurationSection(e.getKey() + "/children");
            assertNotNull(s, e.getKey());
            assertEquals(e.getValue().size(), s.getKeys(false).size(), e.getKey());
        }
    }

    @Test void readmeHasTheGeneratedTable() throws IOException {
        String text = read(README);
        String want = readme();
        int start = text.indexOf(README_START), end = text.indexOf(README_END);
        if (regen() && start >= 0 && end > start) {
            Files.writeString(README, text.substring(0, start) + want + text.substring(end + README_END.length()), StandardCharsets.UTF_8);
            text = read(README);
            start = text.indexOf(README_START);
            end = text.indexOf(README_END);
        }
        assertTrue(start >= 0 && end > start, "README has no rights table markers");
        assertEquals(want, text.substring(start, end + README_END.length()));
    }
}
