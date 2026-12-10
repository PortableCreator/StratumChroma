package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;

/**
 * Port of src/core/despeckle.ts: the Detail slider. Islands under a minimum area in mm² fold into the
 * color bordering them most; small features in several shades and letter holes are kept (#140). The
 * walks keep the source's stack order: which border color counts as "around" depends on it.
 */
public final class Despeckle {
    private Despeckle() {}

    /** mm² merged at detail 0. */
    static final double MAX_SPECK_MM2 = 2;
    /** Islands under this many source pixels square are merged at any Detail. */
    public static final double SPECK_FLOOR_SRC_PX = 2;
    /** Of a group's border, the share the one color around it must hold. */
    static final double ENCLOSED_SHARE = 0.8;
    /** A hole wholly inside one color is kept down to this share of Detail's minimum area. */
    static final double HOLE_SHARE = 0.2;

    /** Islands below this many cells are merged, for cells cellMm wide. */
    public static double minIslandArea(double detail, double cellMm) {
        double d = Math.max(0, Math.min(100, detail)) / 100;
        if (d >= 1) return 0;
        double mm2 = MAX_SPECK_MM2 * StrictMath.pow(1 - d, 2);
        return Math.max(0, Math.floor(mm2 / (cellMm * cellMm)));
    }

    private record Island(int id, int color, int area, int seed) {}

    public static int despeckle(byte[] index, int width, int height, double detail, double cellMm, double scale) {
        return despeckle(index, width, height, detail, cellMm, scale, List.of());
    }

    public static int despeckle(byte[] index, int width, int height, double detail, double cellMm, double scale, List<RGB> colors) {
        double fs = SPECK_FLOOR_SRC_PX * scale;
        double floor = Math.ceil(fs * fs);
        double detailArea = minIslandArea(detail, cellMm);
        double minArea = Math.max(detailArea, floor);
        if (minArea <= 1) return 0;
        double holeArea = Math.max(floor, Math.ceil(HOLE_SHARE * detailArea));
        float[] lab = new float[colors.size() * 3];
        for (int i = 0; i < colors.size(); i++) Color.rgbToLab(colors.get(i).r(), colors.get(i).g(), colors.get(i).b(), lab, i * 3);
        int total = 0;
        for (int pass = 0; pass < 8; pass++) {
            int merged = despeckleOnce(index, width, height, minArea, holeArea, lab);
            total += merged;
            if (merged == 0) break;
        }
        return total;
    }

    private static final class Reach {
        final Map<Integer, Boolean> open = new HashMap<>();
        final int[] mark;
        Reach(int n) { mark = new int[n]; }
    }

    private static int despeckleOnce(byte[] index, int width, int height, double minArea, double holeArea, float[] lab) {
        int n = width * height;
        int[] label = new int[n];
        java.util.Arrays.fill(label, -1);
        List<Island> islands = new ArrayList<>();
        int[] stack = new int[n];
        for (int start = 0; start < n; start++) {
            if (label[start] != -1) continue;
            int color = index[start] & 0xff;
            if (color == NO_MATERIAL) { label[start] = -2; continue; }
            int id = islands.size(), area = 0, sp = 0;
            stack[sp++] = start;
            label[start] = id;
            while (sp > 0) {
                int p = stack[--sp];
                area++;
                int x = p % width, y = p / width;
                if (x > 0 && label[p - 1] == -1 && (index[p - 1] & 0xff) == color) { label[p - 1] = id; stack[sp++] = p - 1; }
                if (x < width - 1 && label[p + 1] == -1 && (index[p + 1] & 0xff) == color) { label[p + 1] = id; stack[sp++] = p + 1; }
                if (y > 0 && label[p - width] == -1 && (index[p - width] & 0xff) == color) { label[p - width] = id; stack[sp++] = p - width; }
                if (y < height - 1 && label[p + width] == -1 && (index[p + width] & 0xff) == color) { label[p + width] = id; stack[sp++] = p + width; }
            }
            islands.add(new Island(id, color, area, start));
        }
        List<Island> doomed = new ArrayList<>();
        for (Island s : islands) if (s.area() < minArea) doomed.add(s);
        doomed.sort(Comparator.comparingInt(Island::area)); // stable, as Array.sort
        if (doomed.isEmpty()) return 0;
        byte[] gone = new byte[islands.size()], small = new byte[islands.size()], judged = new byte[islands.size()];
        Reach reach = new Reach(n);
        for (Island s : doomed) small[s.id()] = 1;
        Map<Integer, Integer> tally = new LinkedHashMap<>();
        int merged = 0;
        for (Island island : doomed) {
            if (gone[island.id()] != 0) continue;
            int group = keepGroup(island, islands, small, gone, judged, reach, label, index, width, height, minArea, holeArea, lab, stack);
            if (group >= 0) { merged += group; continue; }
            tally.clear();
            int sp = 0;
            Set<Integer> seen = new HashSet<>();
            stack[sp++] = island.seed();
            seen.add(island.seed());
            List<Integer> cells = new ArrayList<>();
            while (sp > 0) {
                int p = stack[--sp];
                cells.add(p);
                int x = p % width, y = p / width;
                for (int q : neighbours(p, x, y, width, height)) {
                    if (q < 0) continue;
                    if (label[q] == island.id()) {
                        if (seen.add(q)) stack[sp++] = q;
                    } else if ((index[q] & 0xff) != NO_MATERIAL) tally.merge(index[q] & 0xff, 1, Integer::sum);
                }
            }
            int bestColor = -1, bestCount = 0;
            for (Map.Entry<Integer, Integer> e : tally.entrySet()) {
                int color = e.getKey(), count = e.getValue();
                if (count > bestCount || (count == bestCount && color < bestColor)) { bestColor = color; bestCount = count; }
            }
            if (bestColor < 0) continue; // fully surrounded by holes
            for (int p : cells) index[p] = (byte) bestColor;
            gone[island.id()] = 1;
            merged++;
        }
        return merged;
    }

    /** The source's visit order: left, right, up, down; -1 where off the grid. */
    private static int[] neighbours(int p, int x, int y, int width, int height) {
        return new int[]{x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, y > 0 ? p - width : -1, y < height - 1 ? p + width : -1};
    }

    /**
     * The small islands of other colors touching `island`, through each other: kept, painted their largest
     * color, when they reach minArea together with one color around most of them, or when one color
     * surrounds them off the edge and they reach holeArea. How many islands merged, or -1.
     */
    private static int keepGroup(Island island, List<Island> islands, byte[] small, byte[] gone, byte[] judged, Reach reach, int[] label,
                                 byte[] index, int width, int height, double minArea, double holeArea, float[] lab, int[] stack) {
        if (judged[island.id()] != 0) return -1;
        Set<Integer> members = new LinkedHashSet<>(List.of(island.id()));
        List<Integer> cells = new ArrayList<>();
        Map<Integer, Integer> border = new LinkedHashMap<>();
        Set<Integer> seen = new HashSet<>(List.of(island.seed()));
        boolean open = false;
        int encloser = -1, sp = 0;
        stack[sp++] = island.seed();
        while (sp > 0) {
            int p = stack[--sp];
            cells.add(p);
            int x = p % width, y = p / width;
            for (int q : neighbours(p, x, y, width, height)) {
                if (q < 0) continue;
                int l = label[q];
                if (l >= 0 && small[l] != 0 && gone[l] == 0) {
                    if (seen.add(q)) { members.add(l); stack[sp++] = q; }
                } else if ((index[q] & 0xff) != NO_MATERIAL) {
                    border.merge(index[q] & 0xff, 1, Integer::sum);
                    encloser = l;
                } else open = true;
            }
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) open = true;
        }
        for (int id : members) judged[id] = 1;
        int total = 0, most = 0;
        for (int c : border.values()) { total += c; most = Math.max(most, c); }
        boolean hole = !open && border.size() == 1 && cells.size() >= holeArea && !reaches(encloser, islands, label, index, width, height, reach, stack);
        boolean feature = members.size() > 1 && cells.size() >= minArea && total > 0 && most >= ENCLOSED_SHARE * total;
        if (!hole && !feature) return -1;
        int around = -1;
        for (Map.Entry<Integer, Integer> e : border.entrySet()) if (e.getValue() == most) around = e.getKey(); // the last of the most
        Map<Integer, Integer> area = new LinkedHashMap<>();
        for (int id : members) area.merge(islands.get(id).color(), islands.get(id).area(), Integer::sum);
        int keep = -1;
        double keepScore = -1;
        for (Map.Entry<Integer, Integer> e : area.entrySet()) {
            int color = e.getKey();
            double score = e.getValue() * far(lab, color, around);
            if (score > keepScore || (score == keepScore && color < keep)) { keep = color; keepScore = score; }
        }
        for (int p : cells) index[p] = (byte) keep;
        for (int id : members) gone[id] = 1;
        return members.size() - 1;
    }

    private static double far(float[] lab, int c, int around) {
        return c * 3 + 2 < lab.length && around * 3 + 2 < lab.length
                ? Js.hypot((double) lab[c * 3] - lab[around * 3], (double) lab[c * 3 + 1] - lab[around * 3 + 1], (double) lab[c * 3 + 2] - lab[around * 3 + 2])
                : 1;
    }

    /** Whether island id touches the canvas edge or a clear cell (cached in reach). */
    private static boolean reaches(int id, List<Island> islands, int[] label, byte[] index, int width, int height, Reach reach, int[] stack) {
        Boolean known = reach.open.get(id);
        if (known != null) return known;
        int[] mark = reach.mark;
        boolean open = false;
        int sp = 0, seed = islands.get(id).seed();
        stack[sp++] = seed;
        mark[seed] = id + 1;
        while (sp > 0 && !open) {
            int p = stack[--sp], x = p % width, y = p / width;
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) open = true;
            for (int q : neighbours(p, x, y, width, height)) {
                if (q < 0 || mark[q] == id + 1) continue;
                if ((index[q] & 0xff) == NO_MATERIAL) open = true;
                else if (label[q] == id) { mark[q] = id + 1; stack[sp++] = q; }
            }
        }
        reach.open.put(id, open);
        return open;
    }
}
