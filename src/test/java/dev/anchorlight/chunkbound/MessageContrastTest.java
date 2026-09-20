package dev.anchorlight.chunkbound;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That {@code dark_gray} never carries information.
 *
 * <p>MiniMessage dark_gray is #555555. On Minecraft's translucent chat background that is already
 * marginal; over the world border warning overlay - bright, full-screen, and showing at exactly
 * the moments this plugin talks most - it is unreadable. It was being used for the points balance
 * on every payout, every progress count, and the list of materials a tier still wanted, which is
 * to say for the part of each message the player actually needed.
 *
 * <p>A style rule in a comment is a rule that comes back, because the next message anyone writes
 * will be copied from the one above it. This is the rule with teeth: after a {@code dark_gray} the
 * next thing may be punctuation, and nothing else, until some other colour takes over.
 */
class MessageContrastTest {

    /**
     * Keys whose text renders somewhere dark_gray is legible and deliberate: item lore and
     * inventory GUI titles both draw on a solid background, not over the world.
     */
    private static final Set<String> EXEMPT = Set.of(
            "menu_title", "category_title", "lore_unpriced", "gadget_single_use",
            "lore_price_discounted", "fog_title");

    /** What may follow a dark_gray tag: whitespace and punctuation, nothing that reads as content. */
    private static final Pattern PUNCTUATION_ONLY = Pattern.compile("[\\s\\-/|()\\[\\].,:+]*");

    private static final Pattern TAG = Pattern.compile("<([a-z_]+)>");

    private YamlConfiguration messages() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("messages.yml")) {
            assertNotNull(in, "messages.yml is missing from the jar resources");
            return YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void darkGrayCarriesNoInformation() throws IOException {
        List<String> offenders = new ArrayList<>();
        YamlConfiguration messages = messages();

        for (String path : messages.getKeys(true)) {
            if (messages.get(path) instanceof ConfigurationSection) {
                continue;
            }
            Object value = messages.get(path);
            if (!(value instanceof String template)) {
                continue;
            }
            String key = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
            if (EXEMPT.contains(key)) {
                continue;
            }
            String bad = firstDarkGrayContent(template);
            if (bad != null) {
                offenders.add(path + "  ->  dark_gray is carrying \"" + bad + "\"");
            }
        }
        assertTrue(offenders.isEmpty(),
                "dark_gray (#555555) must only colour punctuation - it is unreadable over the"
                        + " border warning overlay:\n  " + String.join("\n  ", offenders));
    }

    /**
     * The text a dark_gray tag colours, up to the next tag that changes colour.
     *
     * @return the offending run, or null when it is punctuation only
     */
    private static String firstDarkGrayContent(String template) {
        int from = 0;
        while (true) {
            int start = template.indexOf("<dark_gray>", from);
            if (start < 0) {
                return null;
            }
            int textStart = start + "<dark_gray>".length();
            // The run ends at whatever tag comes next - a colour change, or a placeholder, which
            // is itself content and so proves the run is not punctuation.
            Matcher matcher = TAG.matcher(template);
            int end = template.length();
            if (matcher.find(textStart)) {
                end = matcher.start();
                String next = matcher.group(1);
                // A placeholder is not a colour, so the dark_gray still applies to it.
                if (!isColour(next)) {
                    return template.substring(textStart, matcher.end());
                }
            }
            String run = template.substring(textStart, end);
            if (!PUNCTUATION_ONLY.matcher(run).matches()) {
                return run;
            }
            from = textStart;
        }
    }

    private static boolean isColour(String tag) {
        return switch (tag) {
            case "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
                 "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
                 "yellow", "white", "reset" -> true;
            default -> false;
        };
    }

    @Test
    void everyMessageIsNonEmpty() throws IOException {
        YamlConfiguration messages = messages();
        List<String> empty = new ArrayList<>();
        for (String path : messages.getKeys(true)) {
            Object value = messages.get(path);
            if (value instanceof String template && template.isBlank()) {
                empty.add(path);
            }
        }
        assertTrue(empty.isEmpty(), "blank messages render as a bare prefix: " + empty);
    }
}
