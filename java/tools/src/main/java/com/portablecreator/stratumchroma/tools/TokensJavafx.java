package com.portablecreator.stratumchroma.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code ./gradlew :tools:tokens}: design/tokens.json to the JavaFX app's tokens (#152, #164). The app copies the
 * design system and never re-styles it, so these files are generated, not edited.
 * <ul>
 *   <li>tokens.css: every color as a looked-up color on .root (dark) and .root.light, and a class per type style
 *       (.t-column-header, ...). JavaFX CSS has no variables for sizes or fonts.</li>
 *   <li>Motion (#235): a token with a "javafx" list of selectors becomes their {@code transition} of
 *       -fx-background-color, inside {@code @media (prefers-reduced-motion: no-preference)}, so reduced motion
 *       has none. JavaFX CSS cannot look a duration up, so the rule is generated here rather than in app.css.</li>
 *   <li>Tokens.java: spacing, radii and sizes in px, and motion in ms, for layout code.</li>
 * </ul>
 * Font families stay the system faces (design/README.md): the app sets them per OS at start-up. letterSpacing has
 * no JavaFX CSS property; column headers render without it.
 */
public final class TokensJavafx {
    static final String CSS = "java/chroma-app/src/main/resources/com/portablecreator/stratumchroma/app/tokens.css";
    static final String JAVA = "java/chroma-app/src/main/java/com/portablecreator/stratumchroma/app/Tokens.java";
    static final String HEADER = "Generated from design/tokens.json by java/tools (./gradlew :tools:tokens). Do not edit.";
    private static final Pattern REF = Pattern.compile("^\\{(.+)\\}$"); // "{ink}": a reference to another token

    private TokensJavafx() {}

    public static void main(String[] args) throws IOException {
        Path repo = Path.of(args[0]);
        String[] out = generate(repo);
        write(repo.resolve(CSS), out[0]);
        write(repo.resolve(JAVA), out[1]);
        System.out.println("tokens: " + CSS + ", " + JAVA);
    }

    /** The two files' text, LF line ends: {tokens.css, Tokens.java}. */
    static String[] generate(Path repo) throws IOException {
        JsonNode t = new ObjectMapper().readTree(repo.resolve("design/tokens.json").toFile());
        JsonNode colors = t.at("/color/tokens");
        // JavaFX takes one family per rule and looks up colors only: the design's first face; the app swaps it per OS.
        String mono = t.at("/type/families/mono").asText().split(",")[0].trim();
        List<String> types = new ArrayList<>();
        for (JsonNode g : t.at("/type/groups"))
            for (JsonNode s : g.get("styles"))
                types.add(".t-" + s.get("name").asText() + " { -fx-font-size: " + s.get("fontSize").asText()
                        + "; -fx-font-weight: " + s.get("fontWeight").asText() + ";"
                        + ("mono".equals(g.get("family").asText()) ? " -fx-font-family: " + mono + ";" : "") + " }");
        List<String> motion = new ArrayList<>();
        for (JsonNode tok : t.at("/motion/tokens"))
            if (tok.has("javafx")) {
                List<String> sel = new ArrayList<>();
                tok.get("javafx").forEach(n -> sel.add(n.asText()));
                motion.add("@media (prefers-reduced-motion: no-preference) {\n    " + String.join(", ", sel)
                        + " { transition: -fx-background-color " + tok.get("value").asText() + " " + tok.get("easing").asText() + "; }\n}\n");
            }
        String css = "/* " + HEADER + " */\n\n" + block(colors, ".root", "dark") + "\n" + block(colors, ".root.light", "light")
                + "\n" + String.join("\n", types) + "\n" + (motion.isEmpty() ? "" : "\n" + String.join("\n", motion));

        List<String> consts = new ArrayList<>();
        for (String group : List.of("spacing", "radius", "size", "motion"))
            for (JsonNode tok : t.get(group).get("tokens"))
                consts.add("    /** " + tok.get("usage").asText() + " */\n    public static final double "
                        + tok.get("name").asText().replace('-', '_').toUpperCase(Locale.ROOT) + " = "
                        // as JS's Number("4px".replace("px", "")) prints: 4, 1.5; motion in ms
                        + new BigDecimal(tok.get("value").asText().replaceAll("(px|ms)$", "")).stripTrailingZeros().toPlainString() + ";");
        String java = "package com.portablecreator.stratumchroma.app;\n\n/** " + HEADER + " */\npublic final class Tokens {\n"
                + "    private Tokens() {}\n\n" + String.join("\n\n", consts) + "\n}\n";
        return new String[] {css, java};
    }

    private static String block(JsonNode colors, String selector, String theme) {
        List<String> lines = new ArrayList<>();
        for (JsonNode c : colors) {
            JsonNode v = c.get("value");
            String s = v.isTextual() ? v.asText() : v.get(theme).asText();
            Matcher m = REF.matcher(s);
            lines.add("    -" + c.get("name").asText() + ": " + (m.matches() ? "-" + m.group(1) : s) + ";");
        }
        return selector + " {\n" + String.join("\n", lines) + "\n}\n";
    }

    private static void write(Path p, String s) throws IOException {
        Files.createDirectories(p.getParent());
        Files.writeString(p, s, StandardCharsets.UTF_8);
    }
}
