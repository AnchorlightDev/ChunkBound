package dev.anchorlight.chunkbound;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That every StoneLib module this plugin imports actually survives into the shaded jar.
 *
 * <p>This exists because of a failure the entire test suite was structurally unable to see. The
 * pom shades StoneLib in and <em>excludes</em> several of its modules by path - the database
 * module deliberately, so "no database, nothing leaves this world" is true of the artifact and not
 * only of the code; others simply because nothing used them.
 *
 * <p>Those exclusions are invisible at compile time and at test time, because the full StoneLib
 * jar is on both classpaths. Only the shaded artifact drops them. So a new import of an excluded
 * module compiles, passes 239 tests, builds a jar - and then throws
 * {@code NoClassDefFoundError} on plugin enable, on the server, in front of players. Which is
 * exactly what happened when the post hologram started using
 * {@code stonelib.hologram.HologramService} while the pom still called it unused.
 *
 * <p>The check is a text one on purpose. Reading the pom and the sources is something a unit test
 * can do in milliseconds; unpacking the shaded jar would be a truer check but only exists after
 * {@code package}, which is after the point where this needs to fail.
 */
class ShadedDependenciesTest {

    private static final Pattern IMPORT =
            Pattern.compile("^import\\s+dev\\.anchorlight\\.stonelib\\.([a-z0-9]+)\\.", Pattern.MULTILINE);

    private static final Pattern EXCLUDE =
            Pattern.compile("<exclude>dev/anchorlight/stonelib/([a-z0-9]+)/\\*\\*</exclude>");

    private static Path root() {
        // Tests run from the module directory.
        return Path.of("").toAbsolutePath();
    }

    /** Module names the pom drops from the shaded jar. */
    private Set<String> excludedModules() throws IOException {
        String pom = Files.readString(root().resolve("pom.xml"), StandardCharsets.UTF_8);
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = EXCLUDE.matcher(pom);
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
        return out;
    }

    /** Module names imported anywhere in main sources, with the file that imports them. */
    private List<String[]> importedModules() throws IOException {
        Path sources = root().resolve("src/main/java");
        List<String[]> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String body = Files.readString(file, StandardCharsets.UTF_8);
                Matcher matcher = IMPORT.matcher(body);
                while (matcher.find()) {
                    out.add(new String[]{matcher.group(1), sources.relativize(file).toString()});
                }
            }
        }
        return out;
    }

    @Test
    void nothingImportsAModuleTheJarExcludes() throws IOException {
        Set<String> excluded = excludedModules();
        assertTrue(!excluded.isEmpty(), "found no shade exclusions - has the pom changed shape?");

        List<String> broken = new ArrayList<>();
        for (String[] hit : importedModules()) {
            if (excluded.contains(hit[0])) {
                broken.add(hit[1] + " imports stonelib." + hit[0]);
            }
        }
        assertTrue(broken.isEmpty(),
                "these compile and test fine but throw NoClassDefFoundError on plugin enable,"
                        + " because the pom shades the module out:\n  "
                        + String.join("\n  ", broken)
                        + "\n\nEither drop the exclusion, or do not use that module. Note the"
                        + " storage exclusion is deliberate - it is the database path, and pulling"
                        + " it back in for a small utility returns the SQL drivers with it.");
    }

    @Test
    void theStorageModuleStaysExcluded() throws IOException {
        // The one exclusion that is a design decision rather than a size saving: no database, and
        // that being true of the artifact rather than only of the code that calls into it.
        assertTrue(excludedModules().contains("storage"),
                "stonelib.storage must stay out of the shaded jar - it carries the SQLite and"
                        + " MySQL drivers. Flat-file state goes through stonelib.yaml.");
    }
}
