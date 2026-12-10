package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Every call scripts/verify.ts makes into src/core, replayed against the Java port: the same
 * arguments must give the same result and change the same arguments in place. Red until #163 ports
 * each function into {@link Ports#PORTS}. Re-record with {@code npm run golden} when src/core changes.
 */
class GoldenTest {
    static final AtomicInteger passed = new AtomicInteger(), failed = new AtomicInteger();

    @TestFactory
    Stream<DynamicContainer> verifyCalls() {
        List<String> fns = new ArrayList<>();
        Golden.index().get("functions").fieldNames().forEachRemaining(fns::add);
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

    @AfterAll
    static void summary() {
        System.out.printf("golden: %d of %d recorded calls pass, %d of %d functions ported%n",
                passed.get(), passed.get() + failed.get(), Ports.PORTS.size(), Golden.index().get("functions").size());
    }
}
