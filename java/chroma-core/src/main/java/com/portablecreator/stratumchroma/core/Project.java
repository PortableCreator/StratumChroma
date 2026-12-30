package com.portablecreator.stratumchroma.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.Transform;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Port of src/core/project.ts: the .scproj file, one JSON document with the source images embedded.
 * Opening one is a trust boundary: every setting is checked against its default at every depth, by
 * type, range and allowed value (#91), and a bad one takes the default.
 */
public final class Project {
    private Project() {}

    /** 2 (#74): settings.added and images.added lists. A file is still written as 2 without pixel edits, so older apps open it. */
    public static final int PROJECT_VERSION = 2;
    /** 3 (#76): an edited image's PNG as `edited` beside its original's `data`. */
    public static final int EDITED_VERSION = 3;

    public record ProjectImage(String name, byte[] bytes) {}

    public record AddedProjectImage(String name, byte[] bytes, String id) {}

    public record Images(ProjectImage a, List<AddedProjectImage> added) {}

    /** overrides: cluster id -> hex; faceFromCanvas: saved before #72 (see fromCanvasFace); edited: image key
     *  ('a' or a layer id) -> its edited PNG (#76), null when nothing is edited; effects: the same keys -> the
     *  effects the edit applied, in order (#76 E8), null when none; written only beside an edit. */
    public record ProjectFile(String name, Settings settings, Map<Integer, String> overrides, Images images,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Boolean faceFromCanvas,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, byte[]> edited,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, List<Effects.Effect>> effects) {
        public ProjectFile(String name, Settings settings, Map<Integer, String> overrides, Images images, Boolean faceFromCanvas, Map<String, byte[]> edited) {
            this(name, settings, overrides, images, faceFromCanvas, edited, null);
        }
    }

    /** A file that cannot be opened; the message is fit to show the user. */
    public static final class ProjectException extends Exception {
        public ProjectException(String message) { super(message); }
    }

    /** Images embed as base64 strings, past Jackson's default 20M chars from a ~15 MB image (#262); a Java String's own limit is the cap. */
    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build()).build())
            .disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /** Before #72 the face was A's whole canvas; this keeps B where it was against the art (#97). */
    public static Settings fromCanvasFace(Settings settings, RawImage a, int bWidth, int bHeight) {
        AddedImage s = Types.addedOf(settings);
        if (!settings.shape().kind().equals("image") || s.placement().equals("back")) return settings;
        Compose.PixelBox box = Compose.alphaBox(a);
        double wc = a.width(), hc = a.height(), wb = box.x1() - box.x0(), hb = box.y1() - box.y0();
        if (wb == wc && hb == hc) return settings;
        double oldMm = settings.size().widthMm() / wc, newMm = settings.size().widthMm() / wb;
        boolean layer = bWidth == wc && bHeight == hc;
        double dx = layer ? 0 : (box.x0() + box.x1()) / 2.0 - wc / 2, dy = layer ? 0 : (box.y0() + box.y1()) / 2.0 - hc / 2;
        Transform t = s.transform();
        double scale = layer ? t.scale() : (t.scale() * Math.min(wc / bWidth, hc / bHeight)) / Math.min(wb / bWidth, hb / bHeight);
        Transform transform = new Transform((t.xMm() / oldMm - dx) * newMm, (t.yMm() / oldMm - dy) * newMm, scale, t.rotationDeg());
        if (settings.added().isEmpty() || transform.equals(settings.added().get(0).transform())) return settings; // withAdded: no entry, or no change
        List<AddedImage> added = new ArrayList<>(settings.added());
        AddedImage e = added.get(0);
        added.set(0, new AddedImage(e.id(), e.placement(), e.mirror(), e.mergeOpacity(), transform, e.cleanup()));
        return withAdded(settings, added);
    }

    static Settings withAdded(Settings s, List<AddedImage> added) {
        return new Settings(s.mode(), s.transparent(), s.backgroundOnly(), s.maxColors(), s.removedColors(), s.mergeDE(), s.contrast(), s.noise(),
                s.noiseMethod(), s.sharpen(), s.regions(), s.smoothing(), s.straighten(), s.detail(), s.lineWidth(), added, s.depth(), s.size(),
                s.shape(), s.backing(), s.resolution(), s.guides());
    }

    /** The file's text: app, version, name, settings, overrides, images (base64), as JSON.stringify writes it.
     *  Version 2 unless an image is edited. */
    public static String buildProject(ProjectFile p) {
        Map<String, byte[]> edited = p.edited() == null ? Map.of() : p.edited();
        Map<String, List<Effects.Effect>> effects = p.effects() == null ? Map.of() : p.effects();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("app", "StratumChroma");
        doc.put("version", PROJECT_VERSION);
        doc.put("name", p.name());
        doc.put("settings", p.settings());
        Map<String, String> overrides = new LinkedHashMap<>();
        // A JS object writes integer keys in ascending order.
        p.overrides().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> overrides.put(String.valueOf(e.getKey()), e.getValue()));
        doc.put("overrides", overrides);
        Map<String, Object> images = new LinkedHashMap<>();
        Map<String, Object> a = image(p.images().a());
        if (a != null && edited.containsKey("a")) putEdit(a, edited.get("a"), effects.get("a"));
        images.put("a", a);
        List<Object> added = new ArrayList<>();
        for (AddedProjectImage x : p.images().added()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", x.id());
            m.put("name", x.name());
            m.put("data", Base64.getEncoder().encodeToString(x.bytes()));
            if (edited.containsKey(x.id())) putEdit(m, edited.get(x.id()), effects.get(x.id()));
            added.add(m);
        }
        images.put("added", added);
        // Version 3 only when an edit was written: an edit of an image not in the file changes nothing.
        if (a != null && a.containsKey("edited") || added.stream().anyMatch(m -> ((Map<?, ?>) m).containsKey("edited")))
            doc.put("version", EDITED_VERSION);
        doc.put("images", images);
        return Json.stringify(doc);
    }

    /** An image's edit: its PNG, then its effects when it has any (#76 E8). */
    private static void putEdit(Map<String, Object> m, byte[] png, List<Effects.Effect> effects) {
        m.put("edited", Base64.getEncoder().encodeToString(png));
        if (effects == null || effects.isEmpty()) return;
        List<Object> list = new ArrayList<>();
        for (Effects.Effect e : effects) {
            // Only the fields the kind uses, as an optional TypeScript field is left out.
            Map<String, Object> o = new LinkedHashMap<>();
            for (var rc : Effects.Effect.class.getRecordComponents()) {
                try {
                    Object v = rc.getAccessor().invoke(e);
                    if (v != null) o.put(rc.getName(), v);
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException(ex);
                }
            }
            list.add(o);
        }
        m.put("effects", list);
    }

    /** A saved effects list, each step checked (a file is a trust boundary); a step that isn't one is left out. */
    static List<Effects.Effect> effects(JsonNode v) {
        List<Effects.Effect> out = new ArrayList<>();
        if (v == null || !v.isArray()) return out;
        for (JsonNode e : v) {
            if (!isObject(e) || !e.path("kind").isTextual()) continue;
            String kind = e.get("kind").asText();
            String label = e.path("label").isTextual() ? e.get("label").asText() : null;
            Effects.Effect out1 = switch (kind) {
                case "noise" -> number(e, "level", 0, 100) == null || !(e.path("method").isTextual() && ENUMS.get("noiseMethod").contains(e.get("method").asText()))
                        ? null : Effects.Effect.noise(number(e, "level", 0, 100), e.get("method").asText());
                case "sharpen" -> number(e, "level", 0, 100) == null ? null : Effects.Effect.sharpen(number(e, "level", 0, 100));
                case "contrast" -> number(e, "level", 0, 100) == null ? null : Effects.Effect.contrast(number(e, "level", 0, 100));
                case "flatten" -> number(e, "level", 0, 20) == null ? null : Effects.Effect.flatten(number(e, "level", 0, 20));
                case "transparent" -> !isHex(e.get("hex")) || hexes(e) == null || number(e, "tolerance", 0, 100) == null || !e.path("backgroundOnly").isBoolean() ? null
                        : Effects.Effect.transparent(hexes(e), number(e, "tolerance", 0, 100), e.get("backgroundOnly").asBoolean());
                case "replace" -> !isHex(e.get("hex")) || !isHex(e.get("toHex")) || number(e, "tolerance", 0, 100) == null ? null
                        : Effects.Effect.replace(e.get("hex").asText(), e.get("toHex").asText(), number(e, "tolerance", 0, 100));
                default -> null;
            };
            if (out1 != null) out.add(label == null ? out1 : out1.labelled(label));
        }
        return out;
    }

    /** A transparent step's colors, hex then its optional hexes; null when hexes is there but not a list of hexes. */
    private static List<String> hexes(JsonNode e) {
        List<String> out = new ArrayList<>(List.of(e.get("hex").asText()));
        JsonNode more = e.get("hexes");
        if (more == null || more.isNull()) return out;
        if (!more.isArray()) return null;
        for (JsonNode h : more) { if (!isHex(h)) return null; out.add(h.asText()); }
        return out;
    }

    private static Double number(JsonNode e, String key, double lo, double hi) {
        JsonNode v = e.get(key);
        return v != null && v.isNumber() && v.asDouble() >= lo && v.asDouble() <= hi ? v.asDouble() : null;
    }

    private static Map<String, Object> image(ProjectImage img) {
        if (img == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", img.name());
        m.put("data", Base64.getEncoder().encodeToString(img.bytes()));
        return m;
    }

    private static final Pattern HEX = Pattern.compile("^#[0-9a-f]{6}$", Pattern.CASE_INSENSITIVE);

    private static boolean isHex(JsonNode v) { return v != null && v.isTextual() && HEX.matcher(v.asText()).find(); }

    private static boolean isObject(JsonNode v) { return v != null && v.isObject(); }

    /** Settings holding ints (Types' Integer fields): a number past an int takes the default rather than failing the open (#262). */
    private static final Set<String> INTS = Set.of("removedColors", "order", "bandLayers", "colorIndex");

    private static final Map<String, Set<String>> ENUMS = Map.of(
            "placement", Set.of("none", "merge", "back"),
            "mirror", Set.of("none", "horizontal", "vertical"),
            "noiseMethod", Set.of("bilateral", "guided", "median", "nlmeans"),
            "kind", Set.of("image", "rect", "rounded-rect", "circle", "hexagon", "tag"),
            "fit", Set.of("cover", "contain"),
            "edge", Set.of("left", "right", "top", "bottom"));

    private static final Map<String, double[]> RANGES = Map.ofEntries(
            Map.entry("maxColors", new double[]{2, 16}), Map.entry("mergeDE", new double[]{0, 20}), Map.entry("contrast", new double[]{0, 100}),
            Map.entry("noise", new double[]{0, 100}), Map.entry("sharpen", new double[]{0, 100}), Map.entry("regions", new double[]{0, 20}),
            Map.entry("smoothing", new double[]{0, 100}), Map.entry("straighten", new double[]{0, 100}), Map.entry("detail", new double[]{0, 100}),
            Map.entry("lineWidth", new double[]{0, 1.2}), Map.entry("mergeOpacity", new double[]{0, 100}), Map.entry("resolution", new double[]{128, 2048}),
            Map.entry("widthMm", new double[]{Double.MIN_VALUE, Double.POSITIVE_INFINITY}), Map.entry("heightMm", new double[]{Double.MIN_VALUE, Double.POSITIVE_INFINITY}),
            Map.entry("slabMm", new double[]{Double.MIN_VALUE, Double.POSITIVE_INFINITY}), Map.entry("layerHeight", new double[]{Double.MIN_VALUE, Double.POSITIVE_INFINITY}),
            Map.entry("scale", new double[]{Double.MIN_VALUE, Double.POSITIVE_INFINITY}), Map.entry("baseThickness", new double[]{0, Double.POSITIVE_INFINITY}),
            Map.entry("thicknessMm", new double[]{0, Double.POSITIVE_INFINITY}), Map.entry("cornerMm", new double[]{0, Double.POSITIVE_INFINITY}),
            Map.entry("diameterMm", new double[]{0, Double.POSITIVE_INFINITY}), Map.entry("insetMm", new double[]{0, Double.POSITIVE_INFINITY}));

    private static String typeOf(JsonNode v) {
        if (v == null || v.isMissingNode()) return "undefined";
        if (v.isNumber()) return "number";
        if (v.isTextual()) return "string";
        if (v.isBoolean()) return "boolean";
        return "object"; // object, array, null
    }

    /** One saved value, or the default when it isn't one this setting can hold. */
    private static JsonNode checked(String key, JsonNode def, JsonNode v) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        if (def.isArray()) {
            ArrayNode out = f.arrayNode();
            if (v != null && v.isArray())
                for (JsonNode x : v) if (key.equals("transparent") ? isHex(x) : x.isNumber() && (!INTS.contains(key) || x.canConvertToInt())) out.add(x);
            return out;
        }
        if (def.isObject()) return overDefaults(def, v);
        if (def.isNull()) return v != null && v.isNumber() && (!INTS.contains(key) || v.canConvertToInt()) ? v : NullNode.getInstance(); // backing.colorIndex
        if (!typeOf(v).equals(typeOf(def))) return def;
        if (v.isNumber()) {
            double[] r = RANGES.getOrDefault(key, new double[]{Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY});
            double d = v.asDouble();
            return d >= r[0] && d <= r[1] ? v : def;
        }
        if (v.isTextual() && ENUMS.containsKey(key) && !ENUMS.get(key).contains(v.asText())) return def;
        return v;
    }

    /** Every key of def, checked against the saved value at every depth; keys it doesn't have are dropped. */
    private static ObjectNode overDefaults(JsonNode def, JsonNode saved) {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        JsonNode from = isObject(saved) ? saved : JsonNodeFactory.instance.objectNode();
        def.properties().forEach(e -> out.set(e.getKey(), checked(e.getKey(), e.getValue(), from.get(e.getKey()))));
        return out;
    }

    private static ObjectNode mergeSettings(JsonNode saved) {
        ObjectNode defaults = MAPPER.valueToTree(Types.DEFAULT_SETTINGS);
        if (!isObject(saved)) return defaults;
        ObjectNode out = overDefaults(defaults, saved);
        JsonNode mode = saved.get("mode");
        if (mode == null || !(mode.asText("").equals("svg") || mode.asText("").equals("3d")) || !mode.isTextual()) out.put("mode", "3d");
        ObjectNode shape = (ObjectNode) out.get("shape");
        if (!isHex(shape.get("baseHex"))) shape.put("baseHex", Types.DEFAULT_SETTINGS.shape().baseHex());
        JsonNode oldH = isObject(saved.get("shape")) ? saved.get("shape").get("heightMm") : null;
        boolean sizeH = isObject(saved.get("size")) && saved.get("size").has("heightMm") && saved.get("size").get("heightMm").isNumber();
        if (!sizeH && oldH != null && oldH.isNumber() && oldH.asDouble() > 0) ((ObjectNode) out.get("size")).set("heightMm", oldH);
        return out;
    }

    private static ProjectImage image(JsonNode v) {
        if (!isObject(v) || !v.has("name") || !v.get("name").isTextual()) return null;
        byte[] data = base64(v.get("data"));
        return data == null ? null : new ProjectImage(v.get("name").asText(), data);
    }

    /** atob: ASCII whitespace dropped, any other character outside base64 rejected (null). */
    private static byte[] base64(JsonNode v) {
        if (v == null || !v.isTextual()) return null;
        try {
            return Base64.getDecoder().decode(v.asText().replaceAll("[\t\n\f\r ]", ""));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String idOf(JsonNode v) { return isObject(v) && v.has("id") && v.get("id").isTextual() ? v.get("id").asText() : ""; }

    /** The file's version field, read without building the document; PROJECT_VERSION when it has none. */
    public static int versionOf(String text) {
        try (JsonParser p = MAPPER.getFactory().createParser(text)) {
            if (p.nextToken() != JsonToken.START_OBJECT) return PROJECT_VERSION;
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                String key = p.currentName();
                p.nextToken();
                if (key.equals("version")) return p.getValueAsInt(PROJECT_VERSION);
                p.skipChildren();
            }
        } catch (IOException e) {
            return PROJECT_VERSION;
        }
        return PROJECT_VERSION;
    }

    /** Parses a project file; throws with a message fit to show the user. */
    public static ProjectFile parseProject(String text, String fileName) throws ProjectException {
        ProjectException bad = new ProjectException("Couldn't open " + fileName + ". It isn't a StratumChroma project.");
        JsonNode doc;
        try {
            doc = MAPPER.readTree(text);
        } catch (Exception e) {
            throw bad;
        }
        if (!isObject(doc) || !"StratumChroma".equals(doc.path("app").asText(null)) || !doc.path("app").isTextual() || !doc.path("version").isNumber()) throw bad;
        if (doc.get("version").asDouble() > EDITED_VERSION)
            throw new ProjectException(fileName + " was saved by a newer StratumChroma. Update the app to open it.");
        JsonNode images = isObject(doc.get("images")) ? doc.get("images") : JsonNodeFactory.instance.objectNode();
        // Refused before any image is decoded: the app holds MAX_ADDED layers over A (#262).
        JsonNode list = images.has("added") && images.get("added").isArray() ? images.get("added") : JsonNodeFactory.instance.arrayNode();
        int count = 0;
        for (JsonNode x : list) if (isObject(x)) count++;
        if (count > Types.MAX_ADDED)
            throw new ProjectException("Couldn't open " + fileName + ". It holds " + (count + 1) + " images, and a project holds at most " + (Types.MAX_ADDED + 1) + ".");
        ProjectImage a = image(images.get("a"));
        if (a == null) throw bad;
        boolean v3 = doc.get("version").asDouble() >= EDITED_VERSION;
        // An edit that isn't base64 is left out here; one that isn't an image, by the app's decoder.
        Map<String, byte[]> edited = new LinkedHashMap<>();
        byte[] aEdited = v3 ? base64(images.get("a").get("edited")) : null;
        if (aEdited != null) edited.put("a", aEdited);
        // Effects are read beside an edit only; a v3 file from before E8 has none (#224).
        Map<String, List<Effects.Effect>> effects = new LinkedHashMap<>();
        if (aEdited != null && !effects(images.get("a").get("effects")).isEmpty()) effects.put("a", effects(images.get("a").get("effects")));
        Map<Integer, String> overrides = new LinkedHashMap<>();
        if (isObject(doc.get("overrides")))
            doc.get("overrides").properties().forEach(e -> {
                if (isHex(e.getValue())) {
                    try { overrides.put(Integer.parseInt(e.getKey()), e.getValue().asText()); } catch (NumberFormatException ignored) { }
                }
            });
        JsonNode saved = isObject(doc.get("settings")) ? doc.get("settings") : JsonNodeFactory.instance.objectNode();
        List<JsonNode> entries = new ArrayList<>();
        if (saved.has("added") && saved.get("added").isArray()) saved.get("added").forEach(entries::add);
        else entries.add(saved.get("secondary"));
        ObjectNode settingsNode = mergeSettings(doc.get("settings"));
        List<JsonNode> files = new ArrayList<>();
        if (images.has("added") && images.get("added").isArray()) images.get("added").forEach(files::add);
        else files.add(images.get("b"));
        record Pair(ProjectImage img, String id, int at, byte[] edited, List<Effects.Effect> effects) {}
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            JsonNode fl = files.get(i);
            int at = -1;
            if (!idOf(fl).isEmpty()) for (int j = 0; j < entries.size(); j++) if (idOf(entries.get(j)).equals(idOf(fl))) { at = j; break; }
            byte[] ed = v3 && isObject(fl) ? base64(fl.get("edited")) : null;
            pairs.add(new Pair(image(fl), idOf(fl), at >= 0 ? at : i, ed, ed != null ? effects(fl.get("effects")) : List.of()));
        }
        pairs.sort(java.util.Comparator.comparingInt(Pair::at)); // stable
        ObjectNode defAdded = MAPPER.valueToTree(Types.DEFAULT_ADDED);
        List<AddedImage> addedSettings = new ArrayList<>();
        List<AddedProjectImage> added = new ArrayList<>();
        for (Pair pr : pairs) {
            if (pr.img() == null) continue;
            ObjectNode e = overDefaults(defAdded, pr.at() < entries.size() ? entries.get(pr.at()) : null);
            if (e.get("id").asText().isEmpty()) e.put("id", pr.id());
            String id = e.get("id").asText();
            boolean repeated = addedSettings.stream().anyMatch(x -> x.id().equals(id));
            if (id.isEmpty() || id.equals("a") || repeated) {
                List<String> taken = new ArrayList<>();
                addedSettings.forEach(x -> taken.add(x.id()));
                pairs.forEach(x -> taken.add(x.id()));
                entries.forEach(x -> taken.add(idOf(x)));
                e.put("id", Types.newLayerId(taken));
            }
            AddedImage entry = MAPPER.convertValue(e, AddedImage.class);
            added.add(new AddedProjectImage(pr.img().name(), pr.img().bytes(), entry.id()));
            if (pr.edited() != null) edited.put(entry.id(), pr.edited());
            if (pr.edited() != null && !pr.effects().isEmpty()) effects.put(entry.id(), pr.effects());
            addedSettings.add(entry);
        }
        settingsNode.set("added", MAPPER.valueToTree(addedSettings));
        Settings settings = MAPPER.convertValue(settingsNode, Settings.class);
        String name = doc.path("name").isTextual() && !doc.get("name").asText().isEmpty() ? doc.get("name").asText() : "untitled";
        JsonNode ds = doc.get("settings");
        boolean faceFromCanvas = !(isObject(ds) && isObject(ds.get("size")) && ds.get("size").has("linked"));
        return new ProjectFile(name, settings, overrides, new Images(a, added), faceFromCanvas, edited.isEmpty() ? null : edited,
                effects.isEmpty() ? null : effects);
    }
}
