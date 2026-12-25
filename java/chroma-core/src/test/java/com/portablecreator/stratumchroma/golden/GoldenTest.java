package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Every call scripts/verify.ts makes into src/core, replayed against the Java port: the same
 * arguments must give the same result and change the same arguments in place. Red until #163 ports
 * each function into {@link Ports#PORTS}. The fixtures were recorded from Electron 0.4.0's verify (tag v0.4.0) and
 * are frozen: Java is the reference now. A deliberate change re-records the functions it moves, in the same PR:
 * {@code ./gradlew :chroma-core:test -Pgolden.rerecord=quantize.kmeans,despeckle.despeckle}.
 */
class GoldenTest {
    static final AtomicInteger passed = new AtomicInteger(), failed = new AtomicInteger();

    @TestFactory
    Stream<DynamicContainer> verifyCalls() throws Exception {
        List<String> fns = new ArrayList<>();
        Golden.index().get("functions").fieldNames().forEachRemaining(fns::add);
        List<String> rerecord = Arrays.stream(System.getProperty("golden.rerecord", "").split(",")).filter(f -> !f.isBlank()).toList();
        for (String fn : rerecord) {
            if (!fns.contains(fn) || !Ports.PORTS.containsKey(fn) || Ports.SKIPPED.containsKey(fn)) throw new IllegalArgumentException("not replayable: " + fn);
            rerecord(fn);
        }
        return fns.stream().map(fn -> DynamicContainer.dynamicContainer(fn,
                Golden.load(fn).stream().map(call -> DynamicTest.dynamicTest(call.toString(), () -> {
                    try {
                        replay(call);
                        passed.incrementAndGet();
                    } catch (org.opentest4j.TestAbortedException skip) {
                        throw skip;
                    } catch (Throwable t) {
                        failed.incrementAndGet();
                        throw t;
                    }
                }))));
    }

    static void replay(Golden.Call call) throws Exception {
        if (Ports.SKIPPED.containsKey(call.fn())) org.junit.jupiter.api.Assumptions.abort(Ports.SKIPPED.get(call.fn()));
        Ports.Port port = Ports.PORTS.get(call.fn());
        if (port == null) fail("not ported yet: " + call.fn() + " (#163)");
        Compare.Tolerance tol = Compare.of(call.fn());
        Ports.Outcome out;
        try {
            out = port.call(call.args());
        } catch (Exception e) {
            if (call.threw() != null) return; // it threw there too
            throw e;
        }
        if (call.threw() != null) fail(call + " should throw: " + call.threw());
        Compare.assertMatches("result", call.result(), out.result(), tol);
        // A port hands back every argument it may write; one equal to what went in did not change.
        Map<Integer, JsonNode> changed = new java.util.TreeMap<>(out.changed());
        changed.entrySet().removeIf(e -> e.getValue().equals(call.args().get(e.getKey())));
        assertEquals(call.changed().keySet(), changed.keySet(), "arguments changed in place");
        for (Map.Entry<Integer, JsonNode> e : call.changed().entrySet())
            Compare.assertMatches("args[" + e.getKey() + "]", e.getValue(), changed.get(e.getKey()), tol);
    }

    /** Rewrites fn's fixture with the port's results for the same recorded arguments (the inputs stay verify's). */
    static void rerecord(String fn) throws Exception {
        Path f = Golden.fixtures().resolve(fn + ".json.gz");
        ObjectNode root;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f))) { root = (ObjectNode) Golden.JSON.readTree(in); }
        for (JsonNode n : root.get("calls")) {
            ObjectNode c = (ObjectNode) n;
            List<JsonNode> args = new ArrayList<>();
            c.get("args").forEach(args::add);
            Ports.Outcome out;
            try {
                out = Ports.PORTS.get(fn).call(args);
            } catch (Exception e) {
                if (c.has("threw")) continue; // still throws, as recorded
                throw e;
            }
            c.remove("threw");
            c.set("result", out.result());
            ObjectNode changed = Golden.JSON.createObjectNode();
            new java.util.TreeMap<>(out.changed()).forEach((i, v) -> { if (!v.equals(args.get(i))) changed.set(String.valueOf(i), v); });
            if (changed.isEmpty()) c.remove("changed"); else c.set("changed", changed);
        }
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(f))) { Golden.JSON.writeValue(o, root); }
        System.out.println("golden: re-recorded " + fn + ", " + root.get("calls").size() + " calls");
    }

    @AfterAll
    static void summary() {
        System.out.printf("golden: %d of %d recorded calls pass, %d of %d functions ported%n",
                passed.get(), passed.get() + failed.get(), Ports.PORTS.size(), Golden.index().get("functions").size());
    }
}
