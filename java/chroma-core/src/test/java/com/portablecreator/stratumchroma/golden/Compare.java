package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Compares a port's encoded output with the recorded one: exact unless golden/tolerances.json names
 * the function, and then only typed arrays get the allowance (OpenCV 4.9 in Java against OpenCV.js
 * 5.0: Bilateral, Canny and contours differ by a level here and there). Numbers are exact: V8 and the
 * JVM agree on IEEE doubles when the operations run in the same order, which the port keeps.
 */
public final class Compare {
    /** maxAbsDiff per element; maxShare of the elements that may differ at all. Exact is (0, 0). */
    /** as: "zip" compares a zip archive by its entries (names, times, contents), not its deflated bytes. */
    public record Tolerance(double maxAbsDiff, double maxShare, String as, String why) {
        static final Tolerance EXACT = new Tolerance(0, 0, null, "exact");

        public Tolerance(double maxAbsDiff, double maxShare, String why) { this(maxAbsDiff, maxShare, null, why); }
    }

    /** A run's own timing: not recorded, so not compared. */
    static final java.util.Set<String> VOLATILE = java.util.Set.of("elapsedMs");

    private static Map<String, Tolerance> tolerances;

    private Compare() {}

    public static synchronized Tolerance of(String fn) {
        if (tolerances == null) {
            try {
                tolerances = new java.util.HashMap<>();
                JsonNode root = Golden.JSON.readTree(Golden.dir().resolve("tolerances.json").toFile());
                root.properties().forEach(e -> {
                    if (e.getKey().startsWith("$")) return;
                    JsonNode t = e.getValue();
                    tolerances.put(e.getKey(), new Tolerance(t.path("maxAbsDiff").asDouble(), t.path("maxShare").asDouble(), t.path("as").asText(null), t.path("why").asText()));
                });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return tolerances.getOrDefault(fn, Tolerance.EXACT);
    }

    public static void assertMatches(String path, JsonNode expected, JsonNode actual, Tolerance tol) {
        if (Golden.isTyped(expected)) { typed(path, expected, actual, tol); return; }
        if (expected == null || actual == null || expected.getNodeType() != actual.getNodeType())
            fail(path + ": expected " + brief(expected) + ", got " + brief(actual));
        if (expected.isObject()) {
            TreeSet<String> ek = new TreeSet<>(), ak = new TreeSet<>();
            expected.fieldNames().forEachRemaining(ek::add);
            actual.fieldNames().forEachRemaining(ak::add);
            ak.removeAll(VOLATILE); // left out of the recording (scripts/golden-rec.ts, tag v0.4.0)
            // A key set to undefined there is an absent or null field here.
            for (String k : java.util.List.copyOf(ek))
                if (Codec.isUndefined(expected.get(k)) && (!ak.contains(k) || actual.get(k).isNull())) { ek.remove(k); ak.remove(k); }
            if (!ek.equals(ak)) fail(path + ": keys " + ak + ", expected " + ek);
            for (String k : ek) assertMatches(path + "." + k, expected.get(k), actual.get(k), tol);
        } else if (expected.isArray()) {
            if (expected.size() != actual.size()) fail(path + ": length " + actual.size() + ", expected " + expected.size());
            Iterator<JsonNode> e = expected.iterator(), a = actual.iterator();
            for (int i = 0; e.hasNext(); i++) assertMatches(path + "[" + i + "]", e.next(), a.next(), tol);
        } else if (expected.isNumber()) {
            // != not Double.compare: JSON cannot write -0, so the recording has 0 where Java may have -0.0.
            if (expected.asDouble() != actual.asDouble()) fail(path + ": " + actual.asDouble() + ", expected " + expected.asDouble());
        } else if (expected.isTextual() && !expected.equals(actual)) {
            String e = expected.asText(), a = actual.asText();
            int i = 0;
            while (i < Math.min(e.length(), a.length()) && e.charAt(i) == a.charAt(i)) i++;
            int from = Math.max(0, i - 40);
            fail(path + ": text differs at " + i + " of " + e.length() + ": ..." + a.substring(from, Math.min(a.length(), i + 60)) + "... expected ..." + e.substring(from, Math.min(e.length(), i + 60)) + "...");
        } else if (!expected.equals(actual)) {
            fail(path + ": " + brief(actual) + ", expected " + brief(expected));
        }
    }

    static void typed(String path, JsonNode expected, JsonNode actual, Tolerance tol) {
        if ("zip".equals(tol.as())) { zip(path, Golden.u8(expected), Golden.u8(actual)); return; }
        if (!Golden.isTyped(actual) || !sameKind(expected.get("$t").asText(), actual.get("$t").asText()))
            fail(path + ": expected a " + expected.get("$t").asText() + ", got " + brief(actual));
        ByteBuffer e = Golden.bytes(expected), a = Golden.bytes(actual);
        if (e.remaining() != a.remaining()) fail(path + ": " + a.remaining() + " bytes, expected " + e.remaining());
        if (e.equals(a)) return;
        String kind = expected.get("$t").asText();
        int width = switch (kind) { case "Float64Array" -> 8; case "Float32Array", "Int32Array", "Uint32Array" -> 4; case "Int16Array", "Uint16Array" -> 2; default -> 1; };
        int n = e.remaining() / width, differ = 0, first = -1;
        double worst = 0;
        for (int i = 0; i < n; i++) {
            double x = value(e, kind, i), y = value(a, kind, i);
            if (Double.compare(x, y) == 0) continue;
            differ++;
            if (first < 0) first = i;
            worst = Math.max(worst, Math.abs(x - y));
        }
        if (differ == 0) return;
        if (worst > tol.maxAbsDiff() || differ > tol.maxShare() * n)
            fail(String.format("%s: %d of %d elements differ (first at %d: %s, expected %s), worst by %s; allowed %s by %s (%s)",
                    path, differ, n, first, value(a, kind, first), value(e, kind, first), worst, tol.maxShare() * n, tol.maxAbsDiff(), tol.why()));
    }

    /** Two zip archives with the same entries in the same order: names, DOS times and uncompressed bytes. */
    static void zip(String path, byte[] expected, byte[] actual) {
        java.util.List<String> e = entries(expected), a = entries(actual);
        if (!e.equals(a)) fail(path + ": zip entries " + a + ", expected " + e);
    }

    private static java.util.List<String> entries(byte[] zip) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry z; (z = in.getNextEntry()) != null; ) {
                byte[] data = in.readAllBytes();
                out.add(z.getName() + " " + z.getTimeLocal() + " " + data.length + " " + java.util.Arrays.hashCode(data) + " crc " + Long.toHexString(crc(data)));
            }
        } catch (IOException ex) {
            fail("not a zip: " + ex.getMessage());
        }
        return out;
    }

    private static long crc(byte[] data) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(data);
        return c.getValue();
    }

    /** Kinds Java keeps in one array type, compared by their bytes: byte[] and int[] (Types' conventions). */
    static boolean sameKind(String a, String b) {
        return a.equals(b) || (eight(a) && eight(b)) || (int32(a) && int32(b));
    }

    static boolean eight(String k) { return k.equals("Uint8Array") || k.equals("Uint8ClampedArray") || k.equals("ArrayBuffer"); }

    static boolean int32(String k) { return k.equals("Int32Array") || k.equals("Uint32Array"); }

    static double value(ByteBuffer b, String kind, int i) {
        return switch (kind) {
            case "Float64Array" -> b.getDouble(i * 8);
            case "Float32Array" -> b.getFloat(i * 4);
            case "Int32Array" -> b.getInt(i * 4);
            case "Uint32Array" -> Integer.toUnsignedLong(b.getInt(i * 4));
            case "Int16Array" -> b.getShort(i * 2);
            case "Uint16Array" -> b.getShort(i * 2) & 0xffff;
            case "Int8Array" -> b.get(i);
            default -> b.get(i) & 0xff;
        };
    }

    static String brief(JsonNode n) {
        if (n == null) return "nothing";
        String s = n.toString();
        return s.length() > 120 ? s.substring(0, 117) + "..." : s;
    }
}
