package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Reads the fixtures recorded from Electron 0.4.0's scripts/verify.ts (scripts/golden-rec.ts, tag v0.4.0):
 * one {@code <module>.<function>.json.gz} per core function, each call's arguments, result, and the
 * arguments it changed in place. JSON as written there: typed arrays are {@code {$t, b64}} with the
 * bytes little-endian, {@code {$n}} is undefined / NaN / Infinity, {@code {$map}} / {@code {$set}},
 * {@code {$fn}} a function, {@code $class} a class instance's name beside its fields.
 */
public final class Golden {
    public static final ObjectMapper JSON = new ObjectMapper();

    public record Call(String fn, int index, List<JsonNode> args, JsonNode result, String threw, Map<Integer, JsonNode> changed) {
        @Override public String toString() { return fn + " #" + index; }
    }

    private Golden() {}

    public static Path dir() {
        return Path.of(System.getProperty("golden.dir", "../golden"));
    }

    public static Path fixtures() { return dir().resolve("fixtures"); }

    /** index.json: the functions recorded, how many calls each made and how many were kept. */
    public static JsonNode index() {
        try {
            return JSON.readTree(fixtures().resolve("index.json").toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static List<Call> load(String fn) {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(fixtures().resolve(fn + ".json.gz")))) {
            JsonNode root = JSON.readTree(in);
            List<Call> out = new ArrayList<>();
            int i = 0;
            for (JsonNode c : root.get("calls")) {
                List<JsonNode> args = new ArrayList<>();
                c.get("args").forEach(args::add);
                Map<Integer, JsonNode> changed = new LinkedHashMap<>();
                if (c.has("changed")) c.get("changed").properties().forEach(e -> changed.put(Integer.parseInt(e.getKey()), e.getValue()));
                out.add(new Call(fn, i++, args, c.get("result"), c.has("threw") ? c.get("threw").asText() : null, changed));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- typed arrays, for ports to read arguments and write results ----

    public static boolean isTyped(JsonNode n) { return n != null && n.isObject() && n.has("$t") && n.has("b64"); }

    public static ByteBuffer bytes(JsonNode typed) {
        return ByteBuffer.wrap(Base64.getDecoder().decode(typed.get("b64").asText())).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Uint8Array and Uint8ClampedArray as bytes (read each with {@code & 0xff}). */
    public static byte[] u8(JsonNode typed) { return Base64.getDecoder().decode(typed.get("b64").asText()); }

    public static int[] i32(JsonNode typed) { ByteBuffer b = bytes(typed); int[] a = new int[b.remaining() / 4]; b.asIntBuffer().get(a); return a; }

    public static float[] f32(JsonNode typed) { ByteBuffer b = bytes(typed); float[] a = new float[b.remaining() / 4]; b.asFloatBuffer().get(a); return a; }

    public static double[] f64(JsonNode typed) { ByteBuffer b = bytes(typed); double[] a = new double[b.remaining() / 8]; b.asDoubleBuffer().get(a); return a; }

    public static ObjectNode typed(String kind, byte[] littleEndian) {
        ObjectNode n = JSON.createObjectNode();
        n.put("$t", kind);
        n.put("b64", Base64.getEncoder().encodeToString(littleEndian));
        return n;
    }

    public static ObjectNode u8(String kind, byte[] a) { return typed(kind, a); }

    public static ObjectNode i32(String kind, int[] a) {
        ByteBuffer b = ByteBuffer.allocate(a.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.asIntBuffer().put(a);
        return typed(kind, b.array());
    }

    public static ObjectNode f32(float[] a) {
        ByteBuffer b = ByteBuffer.allocate(a.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.asFloatBuffer().put(a);
        return typed("Float32Array", b.array());
    }

    public static ObjectNode f64(double[] a) {
        ByteBuffer b = ByteBuffer.allocate(a.length * 8).order(ByteOrder.LITTLE_ENDIAN);
        b.asDoubleBuffer().put(a);
        return typed("Float64Array", b.array());
    }
}
