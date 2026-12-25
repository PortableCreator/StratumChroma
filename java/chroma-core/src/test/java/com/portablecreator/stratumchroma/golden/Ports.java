package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Compose;
import com.portablecreator.stratumchroma.core.Quantize;
import com.portablecreator.stratumchroma.core.Denoise;
import com.portablecreator.stratumchroma.core.Despeckle;
import com.portablecreator.stratumchroma.core.Mesh;
import com.portablecreator.stratumchroma.core.Project;
import com.portablecreator.stratumchroma.core.Stl;
import com.portablecreator.stratumchroma.core.Svg;
import com.portablecreator.stratumchroma.core.ThreeMf;
import com.portablecreator.stratumchroma.core.Zip;
import com.portablecreator.stratumchroma.core.Regions;
import com.portablecreator.stratumchroma.core.Sharpen;
import com.portablecreator.stratumchroma.core.Straighten;
import com.portablecreator.stratumchroma.core.Shapes;
import com.portablecreator.stratumchroma.core.Transparent;
import com.portablecreator.stratumchroma.core.Pick;
import com.portablecreator.stratumchroma.core.Pipeline;
import com.portablecreator.stratumchroma.core.Snap;
import com.portablecreator.stratumchroma.core.Types;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.portablecreator.stratumchroma.golden.Codec.list;
import static com.portablecreator.stratumchroma.golden.Codec.opt;
import static com.portablecreator.stratumchroma.golden.Codec.read;
import static com.portablecreator.stratumchroma.golden.Codec.write;

/**
 * The Java side of each recorded function: decodes the fixture's arguments, calls the port in
 * chroma-core and encodes what it returns the way scripts/golden-rec.ts, tag v0.4.0 does (Codec). One entry per
 * ported function; GoldenTest fails a recorded function with no entry as "not ported yet".
 */
public final class Ports {
    /** What a call returned, and the arguments it changed in place (by position), encoded. */
    public record Outcome(JsonNode result, Map<Integer, JsonNode> changed) {
        public static Outcome of(Object result) { return new Outcome(result instanceof JsonNode n ? n : write(result), Map.of()); }
    }

    @FunctionalInterface
    public interface Port {
        Outcome call(List<JsonNode> args) throws Exception;
    }

    public static final Map<String, Port> PORTS = new TreeMap<>();

    /** Recorded functions that cannot be replayed, with why; GoldenTest skips them. */
    public static final Map<String, String> SKIPPED = Map.of(
            "cache.recent", "takes a WeakMap and a callback; the caches are replayed through denoise, sharpenCached and the pipeline");

    /** What a void function returns, as recorded. */
    static final JsonNode UNDEFINED = Golden.JSON.createObjectNode().put("$n", "undefined");

    static {
        // types.ts
        PORTS.put("types.letterOfId", a -> Outcome.of(Types.letterOfId(a.get(0).asText())));
        PORTS.put("types.dropIndex", a -> Outcome.of(Types.dropIndex(strings(a.get(0)), a.get(1).asText(), a.get(2).asText())));
        PORTS.put("types.addedOf", a -> Outcome.of(a.size() > 1 ? Types.addedOf(settings(a.get(0)), a.get(1).asInt()) : Types.addedOf(settings(a.get(0)))));
        PORTS.put("types.cleanupOf", a -> Outcome.of(Types.cleanupOf(settings(a.get(0)), a.get(1).asText())));
    }

    static {
        // color.ts
        PORTS.put("color.lightness", a -> Outcome.of(Color.lightness(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asDouble())));
        PORTS.put("color.toHex", a -> Outcome.of(Color.toHex(a.get(0).asInt(), a.get(1).asInt(), a.get(2).asInt())));
        PORTS.put("color.labToRgb", a -> Outcome.of(Color.labToRgb(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asDouble())));
        PORTS.put("color.snapHex", a -> Outcome.of(a.size() > 2 ? Color.snapHex(a.get(0).asText(), strings(a.get(1)), a.get(2).asDouble()) : Color.snapHex(a.get(0).asText(), strings(a.get(1)))));
        PORTS.put("color.rgbToLab", a -> {
            float[] out = read(a.get(3), float[].class);
            Color.rgbToLab(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asDouble(), out, a.get(4).asInt());
            return new Outcome(UNDEFINED, Map.of(3, write(out)));
        });
    }

    static {
        // snap.ts
        PORTS.put("snap.snapAngle", a -> Outcome.of(opt(a, 1) != null ? Snap.snapAngle(a.get(0).asDouble(), a.get(1).asDouble()) : Snap.snapAngle(a.get(0).asDouble())));
        PORTS.put("snap.snapBox", a -> Outcome.of(Snap.snapBox(read(a.get(0), Snap.Box.class), list(a.get(1), Snap.SnapLine.class), list(a.get(2), Snap.SnapLine.class), a.get(3).asDouble())));
        PORTS.put("snap.boxLines", a -> Outcome.of(Snap.boxLines(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asText())));
        // pick.ts
        PORTS.put("pick.cellAt", a -> Outcome.of(Pick.cellAt(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asDouble(), a.get(3).asDouble(), a.get(4).asDouble(), a.get(5).asDouble())));
        PORTS.put("pick.pickResult", a -> Outcome.of(Pick.pickResult(read(a.get(0), byte[].class), a.get(1).asInt(), list(a.get(2), Types.PaletteEntry.class))));
        PORTS.put("pick.pickOriginal", a -> Outcome.of(Pick.pickOriginal(read(a.get(0), byte[].class), a.get(1).asInt(), strings(a.get(2)))));
        PORTS.put("pick.rowOf", a -> Outcome.of(Pick.rowOf(list(a.get(0), Types.PaletteEntry.class), opt(a, 1) == null ? null : a.get(1).asText())));
        PORTS.put("pick.loupeAt", a -> Outcome.of(Pick.loupeAt(a.get(0).asDouble(), a.get(1).asDouble(), a.get(2).asDouble(), a.get(3).asDouble(), a.get(4).asDouble(), a.get(5).asDouble())));
        PORTS.put("pick.edgeCells", a -> Outcome.of(Pick.edgeCells(read(a.get(0), byte[].class), a.get(1).asInt(), read(a.get(2), Types.RGB.class),
                opt(a, 3) == null ? List.of() : list(a.get(3), Types.RGB.class))));
    }

    static {
        // compose.ts
        PORTS.put("compose.bleedEdges", a -> Outcome.of(opt(a, 1) != null ? Compose.bleedEdges(raw(a.get(0)), a.get(1).asInt()) : Compose.bleedEdges(raw(a.get(0)))));
        PORTS.put("compose.fittedSize", a -> Outcome.of(Compose.fittedSize(a.get(0).asDouble(), a.get(1).asDouble(), read(a.get(2), Compose.Grid.class), a.get(3).asText())));
        PORTS.put("compose.mirrorRgba", a -> Outcome.of(Compose.mirrorRgba(read(a.get(0), byte[].class), a.get(1).asInt(), a.get(2).asInt(), a.get(3).asText())));
        PORTS.put("compose.placeImage", a -> Outcome.of(Compose.placeImage(raw(a.get(0)), read(a.get(1), Compose.Grid.class), read(a.get(2), Compose.Placed.class))));
        // shapes.ts
        PORTS.put("shapes.shapeMask", a -> Outcome.of(Shapes.shapeMask(read(a.get(0), Types.ShapeSettings.class), read(a.get(1), Compose.Grid.class), a.get(2).asDouble(), a.get(3).asDouble())));
        PORTS.put("shapes.shapeAreaMm2", a -> Outcome.of(Shapes.shapeAreaMm2(read(a.get(0), Types.ShapeSettings.class), a.get(1).asDouble(), a.get(2).asDouble())));
    }

    static {
        // quantize.ts
        PORTS.put("quantize.quantize", a -> Outcome.of(Quantize.quantize(read(a.get(0), Quantize.QuantizeInput.class))));
    }

    static {
        // despeckle.ts: the index map is changed in place
        PORTS.put("despeckle.despeckle", a -> {
            byte[] index = read(a.get(0), byte[].class);
            List<Types.RGB> colors = opt(a, 6) == null ? List.of() : list(a.get(6), Types.RGB.class);
            int merged = Despeckle.despeckle(index, a.get(1).asInt(), a.get(2).asInt(), a.get(3).asDouble(), a.get(4).asDouble(), a.get(5).asDouble(), colors);
            return new Outcome(write(merged), Map.of(0, write(index)));
        });
        // transparent.ts: a Set, recorded as {$set: [...]} in its insertion order
        PORTS.put("transparent.keyedClusters", a -> Outcome.of(set(Transparent.keyedClusters(list(a.get(0), Types.RGB.class), strings(a.get(1))))));
    }

    static {
        // denoise.ts, sharpen.ts (OpenCV; tolerances.json allows OpenCV 4.9 vs 5.0 rounding)
        PORTS.put("denoise.denoise", a -> Outcome.of(opt(a, 2) != null ? Denoise.denoise(raw(a.get(0)), a.get(1).asDouble(), a.get(2).asText()) : Denoise.denoise(raw(a.get(0)), a.get(1).asDouble())));
        PORTS.put("sharpen.sharpen", a -> Outcome.of(Sharpen.sharpen(raw(a.get(0)), a.get(1).asDouble())));
        PORTS.put("regions.flattenRegions", a -> Outcome.of(Regions.flattenRegions(raw(a.get(0)), a.get(1).asDouble())));
        PORTS.put("straighten.straightenLabels", a -> {
            byte[] index = read(a.get(0), byte[].class);
            Straighten.straightenLabels(index, a.get(1).asInt(), a.get(2).asInt(), a.get(3).asInt(), a.get(4).asDouble(), a.get(5).asDouble());
            return new Outcome(UNDEFINED, Map.of(0, write(index)));
        });
        PORTS.put("sharpen.sharpenCached", a -> Outcome.of(Sharpen.sharpenCached(raw(a.get(0)), a.get(1).asDouble())));
    }

    static {
        // mesh.ts
        PORTS.put("mesh.buildFlatBodies", a -> Outcome.of(Mesh.buildFlatBodies(read(a.get(0), byte[].class), opt(a, 1) == null ? null : read(a.get(1), byte[].class),
                a.get(2).asInt(), a.get(3).asInt(), a.get(4).asInt(), a.get(5).asDouble(), a.get(6).asDouble(), a.get(7).asDouble(),
                opt(a, 8) == null ? null : read(a.get(8), Mesh.Backing.class))));
        PORTS.put("mesh.weld", a -> Outcome.of(Mesh.weld(read(a.get(0), Mesh.LatticeBody.class), read(a.get(1), Mesh.LatticeFrame.class))));
    }

    static {
        // svg.ts, stl.ts, threemf.ts, electron/zip.ts
        PORTS.put("svg.traceSvg", a -> Outcome.of(Svg.traceSvg(read(a.get(0), byte[].class), a.get(1).asInt(), a.get(2).asInt(), list(a.get(3), Types.PaletteEntry.class), a.get(4).asDouble(), a.get(5).asDouble())));
        PORTS.put("svg.svgDocument", a -> {
            Svg.SvgArt art = read(a.get(0), Svg.SvgArt.class);
            return Outcome.of(opt(a, 1) != null ? Svg.svgDocument(art, list(a.get(1), Svg.SvgGroup.class)) : Svg.svgDocument(art));
        });
        PORTS.put("stl.writeBinaryStl", a -> Outcome.of(opt(a, 2) != null
                ? Stl.writeBinaryStl(list(a.get(0), Mesh.LatticeBody.class), read(a.get(1), Mesh.LatticeFrame.class), a.get(2).asText())
                : Stl.writeBinaryStl(list(a.get(0), Mesh.LatticeBody.class), read(a.get(1), Mesh.LatticeFrame.class))));
        PORTS.put("threemf.buildPackage", a -> Outcome.of(ThreeMf.buildPackage(read(a.get(0), ThreeMf.ModelPartOptions.class))));
        // The recording pins the clock and runs in UTC: the same wall time here.
        PORTS.put("zip.makeZip", a -> Outcome.of(Zip.makeZip(list(a.get(0), Zip.ZipEntry.class),
                java.time.LocalDateTime.ofInstant(java.time.Instant.parse(a.get(1).get("$date").asText()), java.time.ZoneOffset.UTC))));
    }

    static {
        // project.ts
        PORTS.put("project.buildProject", a -> {
            List<String> gaps = Codec.missing(a.get(0), Project.ProjectFile.class);
            if (!gaps.isEmpty()) org.junit.jupiter.api.Assumptions.abort("input without " + gaps + ": a TypeScript-only input (verify's old or hand-made file); a Java record always has every field, and parseProject covers such files");
            return Outcome.of(Project.buildProject(read(a.get(0), Project.ProjectFile.class)));
        });
        PORTS.put("project.parseProject", a -> Outcome.of(Project.parseProject(a.get(0).asText(), a.get(1).asText())));
        PORTS.put("project.fromCanvasFace", a -> Outcome.of(Project.fromCanvasFace(settings(a.get(0)), raw(a.get(1)), a.get(2).get("width").asInt(), a.get(2).get("height").asInt())));
    }

    static {
        // pipeline.ts
        PORTS.put("pipeline.isIdentity", a -> Outcome.of(Pipeline.isIdentity(read(a.get(0), Types.Transform.class))));
        PORTS.put("pipeline.placedFrom", a -> Outcome.of(Pipeline.placedFrom(read(a.get(0), Types.Transform.class), read(a.get(1), Compose.Size.class),
                read(a.get(2), Compose.Grid.class), a.get(3).asDouble())));
        PORTS.put("pipeline.runPipeline", a -> Outcome.of(Pipeline.runPipeline(pipelineInput(a.get(0)))));
        // The recorded `early` callback ({$fn}) is a no-op here: it only sees an earlier result.
        PORTS.put("pipeline.runImageStage", a -> Outcome.of(Pipeline.runImageStage(pipelineInput(a.get(0)), opt(a, 1) == null ? null : r -> {})));
        PORTS.put("pipeline.buildModel", a -> Outcome.of(Pipeline.buildModel(read(a.get(0), Pipeline.ImageResult.class), settings(a.get(1)))));
        PORTS.put("pipeline.suggestColors", a -> Outcome.of(opt(a, 2) != null
                ? Pipeline.suggestColors(raw(a.get(0)), settings(a.get(1)), images(a.get(2)))
                : Pipeline.suggestColors(raw(a.get(0)), settings(a.get(1)))));
    }

    static Map<String, Types.RawImage> images(JsonNode n) {
        Map<String, Types.RawImage> out = new java.util.LinkedHashMap<>();
        n.properties().forEach(e -> out.put(e.getKey(), raw(e.getValue())));
        return out;
    }

    static Pipeline.PipelineInput pipelineInput(JsonNode n) {
        JsonNode b = n.get("b"), added = n.get("added"), overrides = n.get("overrides"), s = n.get("settings");
        // verify hands one run settings from before Sharpen (#17), without the field: the pipeline only
        // tests `sharpen > 0`, where undefined is 0, so 0 replays it exactly.
        if (!s.has("sharpen")) s = ((com.fasterxml.jackson.databind.node.ObjectNode) s.deepCopy()).put("sharpen", 0);
        Pipeline.PipelineInput in = new Pipeline.PipelineInput(raw(n.get("a")), added == null || added.isNull() ? null : images(added),
                b == null || b.isNull() || Codec.isUndefined(b) ? null : raw(b), settings(s));
        if (overrides != null && overrides.isObject() && !Codec.isUndefined(overrides)) {
            in.overrides = new java.util.LinkedHashMap<>();
            overrides.properties().forEach(e -> in.overrides.put(Integer.valueOf(e.getKey()), e.getValue().asText()));
        }
        return in;
    }

    static JsonNode set(java.util.Collection<?> s) {
        com.fasterxml.jackson.databind.node.ObjectNode o = Golden.JSON.createObjectNode();
        o.set("$set", write(List.copyOf(s)));
        return o;
    }

    static Types.RawImage raw(JsonNode n) { return read(n, Types.RawImage.class); }

    static Types.Settings settings(JsonNode n) { return read(n, Types.Settings.class); }

    static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        n.forEach(x -> out.add(x.asText()));
        return out;
    }

    private Ports() {}
}
