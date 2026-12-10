package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The harness itself: green while the golden suite is red, so a broken harness can't hide. */
class HarnessTest {
    @Test
    void everyFixtureLoadsWithItsIndexedCallCount() {
        JsonNode fns = Golden.index().get("functions");
        assertEquals(0, Golden.index().get("verifyExit").asInt(), "fixtures recorded from a passing verify");
        assertTrue(fns.size() > 40, "functions recorded: " + fns.size());
        fns.properties().forEach(e -> assertEquals(e.getValue().get("kept").asInt(), Golden.load(e.getKey()).size(), e.getKey()));
    }

    @Test
    void aRecordedResultMatchesItself() {
        for (Golden.Call c : Golden.load("pipeline.runPipeline"))
            Compare.assertMatches("result", c.result(), c.result(), Compare.Tolerance.EXACT);
    }

    @Test
    void typedArraysRoundTripLittleEndian() {
        int[] ints = {0, 1, -1, 1 << 30};
        assertArrayEquals(ints, Golden.i32(Golden.i32("Int32Array", ints)));
        double[] ds = {0.5, -1e300, Double.MIN_VALUE};
        assertArrayEquals(ds, Golden.f64(Golden.f64(ds)));
        assertEquals("AQAAAA==", Golden.i32("Int32Array", new int[]{1}).get("b64").asText());
    }

    @Test
    void toleranceAllowsOnlyWhatItSays() {
        JsonNode e = Golden.u8("Uint8Array", new byte[]{10, 20, 30, 40}), off = Golden.u8("Uint8Array", new byte[]{11, 20, 30, 40});
        Compare.assertMatches("x", e, off, new Compare.Tolerance(1, 0.25, "test"));
        assertThrows(AssertionError.class, () -> Compare.assertMatches("x", e, off, Compare.Tolerance.EXACT));
        JsonNode far = Golden.u8("Uint8Array", new byte[]{13, 20, 30, 40});
        assertThrows(AssertionError.class, () -> Compare.assertMatches("x", e, far, new Compare.Tolerance(1, 0.25, "test")));
    }

    @Test
    void numbersAreExact() {
        assertThrows(AssertionError.class, () -> Compare.assertMatches("n", Golden.JSON.valueToTree(0.1 + 0.2), Golden.JSON.valueToTree(0.3), Compare.Tolerance.EXACT));
    }
}
