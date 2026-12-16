package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * No write path skips the rights check: areas.yml is written in one method only ({@link ProtectPlugin#commit}), that
 * method asks {@link SetRights#check} before it writes, and the live maps of areas and global groups change only there
 * (and when areas.yml is loaded). Every menu, prompt, picker and command change goes through it; SetRightsTest shows
 * that the check sees every kind of change.
 */
class RightsWritePathsTest {
    static final Path MAIN = Path.of("src/main/java/at/esoren/vystormprotect");

    static String source(String file) throws IOException { return Files.readString(MAIN.resolve(file)).replace("\r\n", "\n"); }

    /** The body of the first method whose declaration contains {@code signature}. */
    static String body(String text, String signature) {
        int at = text.indexOf(signature);
        assertTrue(at >= 0, "no method " + signature);
        int open = text.indexOf('{', at), depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return text.substring(open, i + 1);
        }
        throw new AssertionError("unbalanced " + signature);
    }

    /** The names of the methods (declarations in this file) whose bodies contain the pattern. */
    static List<String> methodsWith(String text, Pattern p) {
        List<String> out = new ArrayList<>();
        Matcher decl = Pattern.compile("\\n    (?:static |private |public |final |synchronized )*[\\w<>, .?\\[\\]]+ (\\w+)\\(([^)]*)\\)[^;{]*\\{").matcher(text);
        while (decl.find()) {
            String b = body(text, decl.group(0).substring(1));
            if (p.matcher(b).find()) out.add(decl.group(1) + "(" + decl.group(2).replaceAll("\\s+", " ") + ")");
        }
        return out;
    }

    @Test void areasYmlIsWrittenInCommitOnlyAndOnlyAfterTheCheck() throws IOException {
        List<String> savers = new ArrayList<>();
        try (Stream<Path> files = Files.list(MAIN)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                String text = Files.readString(f);
                Matcher m = Pattern.compile("\\bstore\\.save\\(").matcher(text);
                while (m.find()) savers.add(f.getFileName().toString());
            }
        }
        assertEquals(List.of("ProtectPlugin.java"), savers, "one place writes areas.yml");
        String plugin = source("ProtectPlugin.java");
        String commit = body(plugin, "boolean commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups, Map<String, PublicRegion> nextPublics)");
        int check = commit.indexOf("SetRights.check("), save = commit.indexOf("store.save(");
        assertTrue(check >= 0 && save > check, "commit checks before it writes");
        assertTrue(commit.substring(check, save).contains("return false"), "a refusal stops the write");
        // 0.7.0: the public regions are checked in the same place, before the write
        int publicCheck = commit.indexOf("SetRights.checkPublic(");
        assertTrue(publicCheck > check && publicCheck < save, "public regions are checked before the write");
        // the three-argument form passes the public regions in use, so it is checked too
        assertTrue(body(plugin, "boolean commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups) ").contains("commit(sender, next, nextGroups, "));
        // the short form passes the global groups in use, so it is checked too
        assertTrue(body(plugin, "boolean commit(CommandSender sender, Map<String, Area> next) ").contains("commit(sender, next, "));
    }

    @Test void theLiveAreasAndGroupsChangeOnlyInCommitAndLoad() throws IOException {
        String plugin = source("ProtectPlugin.java");
        // 1.x Folia: the live maps are read-only snapshots, replaced as a whole ("areas = snapshot(...)"); edits in place count too
        Pattern writes = Pattern.compile("(?<![\\w.])(areas|groups|publics)\\.(put|putAll|clear|remove|replaceAll|compute\\w*|merge)\\(|(?<![\\w.])(areas|groups|publics) = ");
        List<String> where = methodsWith(plugin, writes);
        // stampAreas: only the creation numbers of a freshly loaded file, kept in memory when areas.yml cannot be written
        assertEquals(List.of("loadAreas(CommandSender reporter)", "stampAreas()", "commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups, Map<String, PublicRegion> nextPublics)"), where);
        String stamp = body(plugin, "private synchronized void stampAreas()");
        assertTrue(stamp.contains("AreaIndex.stamp(areas.values())") && stamp.indexOf("commit(") < stamp.indexOf("areas = snapshot("), "write through commit first");
        // no other class holds the store or the maps
        try (Stream<Path> files = Files.list(MAIN)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java") && !x.getFileName().toString().equals("ProtectPlugin.java")).toList()) {
                String text = Files.readString(f);
                assertFalse(text.contains("AreaStore store") || text.contains(".commit("), f.getFileName() + " must go through change/commit of the plugin");
            }
        }
    }

    @Test void everyCallerOfCommitIsAKnownPath() throws IOException {
        String plugin = source("ProtectPlugin.java");
        List<String> callers = methodsWith(plugin, Pattern.compile("(?<![\\w.])commit(Groups)?\\("));
        // all of them end in the checked commit; the list documents the paths (menus, prompts, picker and commands call these)
        assertEquals(List.of("stampAreas()", "commitGroups(CommandSender sender, Map<String, Group> next)", "changeGroup(CommandSender sender, String name, UnaryOperator<Group> change)",
                "createGroup(CommandSender sender, String name, String preset)",
                "deleteGroup(CommandSender sender, String name)", "commit(CommandSender sender, Map<String, Area> next)",
                "commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups)",
                "change(CommandSender sender, String name, UnaryOperator<Area> change)", "add(CommandSender sender, Area a)", "remove(CommandSender sender, String name)",
                "rename(CommandSender sender, String from, String to)",
                // 0.7.0: the public regions
                "changePublic(CommandSender sender, String world, UnaryOperator<PublicRegion> change)", "copyPublic(CommandSender sender, String world)"), callers);
    }
}
