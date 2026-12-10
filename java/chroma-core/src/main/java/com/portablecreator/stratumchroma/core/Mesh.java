package com.portablecreator.stratumchroma.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.portablecreator.stratumchroma.core.Earcut.Vec2;
import com.portablecreator.stratumchroma.core.Types.LayerPlan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;

/**
 * Port of src/core/mesh.ts: the voxel-grid mesher on an integer half-pixel lattice. Each region is
 * traced as a polygon with its stair corners cut, caps triangulated by {@link Earcut} (three's), walls
 * from the polygon edges. Every body is closed and two-manifold.
 */
public final class Mesh {
    private Mesh() {}

    public static final int DIR_PX = 0, DIR_NX = 1, DIR_PY = 2, DIR_NY = 3, DIR_PZ = 4, DIR_NZ = 5;
    public static final int DIR_PXPY = 6, DIR_PXNY = 7, DIR_NXPY = 8, DIR_NXNY = 9;
    static final double S = Math.sqrt(0.5); // Math.SQRT1_2
    public static final double[][] DIR_VECTORS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}, {S, S, 0}, {S, -S, 0}, {-S, S, 0}, {-S, -S, 0}};

    /** Maps lattice coordinates to millimetres. */
    public record LatticeFrame(int gridW, int gridH, double cellMm, double cellYMm, double[] zLevels, double originX, double originY) {}

    /** 9 ints per triangle (three lattice vertices), one direction per triangle; back marks a slab's lower layer. */
    public record LatticeBody(int colorIndex, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean back, int[] tris, byte[] dirs, int triangleCount) {}

    public record MeshOutput(List<LatticeBody> bodies, LatticeFrame frame, int triangleCount) {}

    /** A solid single-color layer behind a single image. */
    public record Backing(int colorIndex, double thicknessMm) {}

    public record WeldedBody(int colorIndex, double[] vertices, int[] triangles) {}

    static final class TriSink {
        int[] tris;
        byte[] dirs;
        int count;

        TriSink() { tris = new int[1024 * 9]; dirs = new byte[1024]; }

        void push(int dir, int ax, int ay, int az, int bx, int by, int bz, int cx, int cy, int cz) {
            if (count == dirs.length) {
                tris = java.util.Arrays.copyOf(tris, dirs.length * 2 * 9);
                dirs = java.util.Arrays.copyOf(dirs, dirs.length * 2);
            }
            int o = count * 9;
            tris[o] = ax; tris[o + 1] = ay; tris[o + 2] = az;
            tris[o + 3] = bx; tris[o + 4] = by; tris[o + 5] = bz;
            tris[o + 6] = cx; tris[o + 7] = cy; tris[o + 8] = cz;
            dirs[count] = (byte) dir;
            count++;
        }

        void quad(int dir, int x0, int y0, int z0, int x1, int y1, int z1, int x2, int y2, int z2, int x3, int y3, int z3) {
            push(dir, x0, y0, z0, x1, y1, z1, x2, y2, z2);
            push(dir, x0, y0, z0, x2, y2, z2, x3, y3, z3);
        }

        LatticeBody finish(int colorIndex, boolean back) {
            return new LatticeBody(colorIndex, back ? Boolean.TRUE : null, java.util.Arrays.copyOf(tris, count * 9), java.util.Arrays.copyOf(dirs, count), count);
        }
    }

    @FunctionalInterface
    public interface RegionSink { void accept(int label, List<int[]> polys); }

    /**
     * Trace each 4-connected region as smoothed polygons (half-pixel units): corners cut where exactly two
     * regions meet, pinch corners cut on every side (#82), collinear points merged.
     */
    public static void traceLabels(byte[] labels, int w, int h, RegionSink onRegion) {
        int[] comp = new int[w * h];
        java.util.Arrays.fill(comp, -1);
        List<Integer> stack = new ArrayList<>(), pixels = new ArrayList<>();
        int vw = w + 1;
        Map<Integer, List<Integer>> out = new LinkedHashMap<>();
        for (int seed = 0; seed < w * h; seed++) {
            int label = labels[seed] & 0xff;
            if (label == NO_MATERIAL || comp[seed] >= 0) continue;
            pixels.clear();
            stack.add(seed);
            comp[seed] = seed;
            while (!stack.isEmpty()) {
                int q = stack.remove(stack.size() - 1);
                pixels.add(q);
                int qx = q % w, qy = q / w;
                if (qx > 0 && comp[q - 1] < 0 && (labels[q - 1] & 0xff) == label) { comp[q - 1] = seed; stack.add(q - 1); }
                if (qx < w - 1 && comp[q + 1] < 0 && (labels[q + 1] & 0xff) == label) { comp[q + 1] = seed; stack.add(q + 1); }
                if (qy > 0 && comp[q - w] < 0 && (labels[q - w] & 0xff) == label) { comp[q - w] = seed; stack.add(q - w); }
                if (qy < h - 1 && comp[q + w] < 0 && (labels[q + w] & 0xff) == label) { comp[q + w] = seed; stack.add(q + w); }
            }
            out.clear();
            for (int q : pixels) {
                int x = q % w, y = q / w;
                if (at(labels, w, h, x, y - 1) != label) edge(out, vw, x, y, x + 1, y);
                if (at(labels, w, h, x + 1, y) != label) edge(out, vw, x + 1, y, x + 1, y + 1);
                if (at(labels, w, h, x, y + 1) != label) edge(out, vw, x + 1, y + 1, x, y + 1);
                if (at(labels, w, h, x - 1, y) != label) edge(out, vw, x, y + 1, x, y);
            }
            // Link the edges into loops; where a vertex has two ways out, take the tightest turn.
            List<List<Integer>> loops = new ArrayList<>();
            for (Map.Entry<Integer, List<Integer>> e : out.entrySet()) {
                int startKey = e.getKey();
                List<Integer> firstList = e.getValue();
                while (!firstList.isEmpty()) {
                    List<Integer> loop = new ArrayList<>(List.of(startKey));
                    int from = startKey, to = firstList.remove(firstList.size() - 1);
                    while (to != startKey) {
                        loop.add(to);
                        List<Integer> list = out.get(to);
                        int pick = 0;
                        if (list.size() > 1) {
                            int dx = (to % vw) - (from % vw), dy = (to / vw) - (from / vw);
                            double best = Double.NEGATIVE_INFINITY;
                            for (int i = 0; i < list.size(); i++) {
                                int nn = list.get(i), nx = (nn % vw) - (to % vw), ny = (nn / vw) - (to / vw);
                                double score = dx * ny - dy * nx;
                                if (score > best) { best = score; pick = i; }
                            }
                        }
                        from = to;
                        to = list.remove(pick);
                    }
                    loops.add(loop);
                }
            }
            List<int[]> polys = new ArrayList<>();
            for (List<Integer> loop : loops) {
                List<Integer> pts = new ArrayList<>();
                int n = loop.size();
                for (int i = 0; i < n; i++) {
                    int v = loop.get(i), nx = loop.get((i + 1) % n), vx = v % vw, vy = v / vw;
                    if (!canCut(labels, w, h, vx, vy) && !pinchAt(labels, w, h, vx, vy)) { pts.add(2 * vx); pts.add(2 * vy); }
                    pts.add(vx + (nx % vw));
                    pts.add(vy + (nx / vw));
                }
                int[] simple = dropCollinear(pts);
                if (simple.length >= 6) polys.add(simple);
            }
            if (!polys.isEmpty()) onRegion.accept(label, polys);
        }
    }

    private static void edge(Map<Integer, List<Integer>> out, int vw, int ax, int ay, int bx, int by) {
        out.computeIfAbsent(ay * vw + ax, k -> new ArrayList<>()).add(by * vw + bx);
    }

    private static int at(byte[] labels, int w, int h, int x, int y) {
        return x < 0 || y < 0 || x >= w || y >= h ? NO_MATERIAL : labels[y * w + x] & 0xff;
    }

    /** May the pixel-corner vertex (vx, vy) be cut? Exactly two regions, no checkerboard. */
    private static boolean canCut(byte[] labels, int w, int h, int vx, int vy) {
        int a = at(labels, w, h, vx - 1, vy - 1), b = at(labels, w, h, vx, vy - 1), c = at(labels, w, h, vx - 1, vy), d = at(labels, w, h, vx, vy);
        int other = -1;
        for (int v : new int[]{b, c, d}) {
            if (v == a) continue;
            if (other == -1) other = v;
            else if (v != other) return false;
        }
        if (other == -1) return false;
        return !(a == d && b == c);
    }

    /** A label on exactly one diagonal of the corner: its two pixels meet only there (#82). */
    private static boolean pinchAt(byte[] labels, int w, int h, int vx, int vy) {
        int a = at(labels, w, h, vx - 1, vy - 1), b = at(labels, w, h, vx, vy - 1), c = at(labels, w, h, vx - 1, vy), d = at(labels, w, h, vx, vy);
        return (a == d && a != b && a != c) || (b == c && b != a && b != d);
    }

    /** Packs a cap vertex (x, and y <= 0, both under 2^14 half-pixels) into one number. */
    static final int VKEY = 1 << 15;

    /** Each traced region as a prism from izBottom to izTop: caps and walls. */
    public static void extrudeLabels(byte[] labels, int w, int h, int izBottom, int izTop, IntFunction<TriSink> sinkFor) {
        traceLabels(labels, w, h, (label, polys) -> {
            int outer = 0;
            double outerArea = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < polys.size(); i++) {
                double a = Math.abs(modelArea(polys.get(i)));
                if (a > outerArea) { outerArea = a; outer = i; }
            }
            TriSink sink = sinkFor.apply(label);
            List<Vec2> contour = toVec(polys.get(outer));
            List<List<Vec2>> holes = new ArrayList<>();
            for (int i = 0; i < polys.size(); i++) if (i != outer) holes.add(toVec(polys.get(i)));
            List<Vec2> all = new ArrayList<>(contour);
            holes.forEach(all::addAll);
            Set<Long> verts = new HashSet<>();
            for (Vec2 v : all) verts.add((long) (v.x() * VKEY - v.y()));
            for (int[] t : Earcut.triangulateShape(contour, holes)) {
                Vec2 a = all.get(t[0]), b = all.get(t[1]), c = all.get(t[2]);
                // Top faces counter-clockwise from above (+Z), bottom faces the reverse.
                if ((b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x()) < 0) { Vec2 s = a; a = b; b = s; }
                emit(sink, verts, a, b, c, izBottom, izTop);
            }
            // Walls along every polygon edge, facing out of the region (to each edge's left).
            for (int[] poly : polys)
                for (int i = 0; i < poly.length; i += 2) {
                    int ax = poly[i], ay = poly[i + 1], bx = poly[(i + 2) % poly.length], by = poly[(i + 3) % poly.length];
                    int dX = bx - ax, dY = -(by - ay);
                    sink.quad(wallDir(-dY, dX), ax, ay, izBottom, ax, ay, izTop, bx, by, izTop, bx, by, izBottom);
                }
        });
    }

    /** A cap triangle, split on the first vertex lying inside one of its edges (#88), winding kept. */
    private static void emit(TriSink sink, Set<Long> verts, Vec2 a, Vec2 b, Vec2 c, int izBottom, int izTop) {
        for (Vec2[] pqr : new Vec2[][]{{a, b, c}, {b, c, a}, {c, a, b}}) {
            Vec2 v = between(verts, pqr[0], pqr[1]);
            if (v != null) {
                emit(sink, verts, pqr[0], v, pqr[2], izBottom, izTop);
                emit(sink, verts, v, pqr[1], pqr[2], izBottom, izTop);
                return;
            }
        }
        sink.push(DIR_PZ, (int) a.x(), (int) -a.y(), izTop, (int) b.x(), (int) -b.y(), izTop, (int) c.x(), (int) -c.y(), izTop);
        sink.push(DIR_NZ, (int) a.x(), (int) -a.y(), izBottom, (int) c.x(), (int) -c.y(), izBottom, (int) b.x(), (int) -b.y(), izBottom);
    }

    private static Vec2 between(Set<Long> verts, Vec2 a, Vec2 b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y();
        double g = gcd(Math.abs(dx), Math.abs(dy));
        for (int i = 1; i < g; i++) {
            double x = a.x() + (dx / g) * i, y = a.y() + (dy / g) * i;
            if (verts.contains((long) (x * VKEY - y))) return new Vec2(x, y);
        }
        return null;
    }

    private static List<Vec2> toVec(int[] poly) {
        List<Vec2> v = new ArrayList<>();
        for (int i = 0; i < poly.length; i += 2) v.add(new Vec2(poly[i], -poly[i + 1]));
        return v;
    }

    private static double gcd(double a, double b) {
        while (b != 0) { double t = a % b; a = b; b = t; }
        return a;
    }

    /** Twice the signed area in model space (y up): positive is counter-clockwise. */
    private static double modelArea(int[] poly) {
        double a = 0;
        for (int i = 0; i < poly.length; i += 2) {
            int j = (i + 2) % poly.length;
            a += (double) poly[i] * -poly[j + 1] - (double) poly[j] * -poly[i + 1];
        }
        return a;
    }

    /** Drop points on the straight line between their neighbours, across the seam too. */
    static int[] dropCollinear(List<Integer> pts) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < pts.size(); i += 2) {
            int x = pts.get(i), y = pts.get(i + 1);
            while (out.size() >= 4 && collinear(out.get(out.size() - 4), out.get(out.size() - 3), out.get(out.size() - 2), out.get(out.size() - 1), x, y)) {
                out.remove(out.size() - 1);
                out.remove(out.size() - 1);
            }
            out.add(x);
            out.add(y);
        }
        boolean changed = true;
        while (changed && out.size() >= 6) {
            changed = false;
            int n = out.size();
            if (collinear(out.get(n - 4), out.get(n - 3), out.get(n - 2), out.get(n - 1), out.get(0), out.get(1))) {
                out.remove(n - 1);
                out.remove(n - 2);
                changed = true;
            } else if (collinear(out.get(n - 2), out.get(n - 1), out.get(0), out.get(1), out.get(2), out.get(3))) {
                out.remove(0);
                out.remove(0);
                changed = true;
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static boolean collinear(long ax, long ay, long bx, long by, long cx, long cy) {
        return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax) == 0;
    }

    /** Direction index for an outward wall normal (nx, ny) in model space. */
    static int wallDir(double nx, double ny) {
        double sx = Math.signum(nx), sy = Math.signum(ny);
        if (sy == 0) return sx > 0 ? DIR_PX : DIR_NX;
        if (sx == 0) return sy > 0 ? DIR_PY : DIR_NY;
        return sx > 0 ? (sy > 0 ? DIR_PXPY : DIR_PXNY) : sy > 0 ? DIR_NXPY : DIR_NXNY;
    }

    static LatticeFrame frameFor(int gridW, int gridH, double widthMm, double heightMm, double[] zLevels) {
        return new LatticeFrame(gridW, gridH, widthMm / gridW, heightMm / gridH, zLevels, -widthMm / 2, heightMm / 2);
    }

    /** Flat slab: one prism per color and layer (a back-face image or a backing makes two layers). */
    public static MeshOutput buildFlatBodies(byte[] indexA, byte[] indexB, int gridW, int gridH, int paletteSize, double widthMm, double heightMm, double slabMm, Backing backing) {
        Backing back = indexB != null ? null : backing;
        double[] zLevels = indexB != null ? new double[]{0, slabMm / 2, slabMm} : back != null ? new double[]{0, back.thicknessMm(), slabMm} : new double[]{0, slabMm};
        LatticeFrame frame = frameFor(gridW * 2, gridH * 2, widthMm, heightMm, zLevels);
        int n = gridW * gridH, triangleCount = 0;
        Map<Integer, TriSink> sinks = new HashMap<>(), backSinks = new HashMap<>();
        int aBottom = indexB != null || back != null ? 1 : 0, aTop = zLevels.length - 1;
        extrudeLabels(indexA, gridW, gridH, aBottom, aTop, c -> sinks.computeIfAbsent(c, k -> new TriSink()));
        if (indexB != null) extrudeLabels(indexB, gridW, gridH, 0, 1, c -> backSinks.computeIfAbsent(c, k -> new TriSink()));
        if (back != null) {
            byte[] blank = new byte[n];
            for (int p = 0; p < n; p++) blank[p] = (indexA[p] & 0xff) == NO_MATERIAL ? (byte) NO_MATERIAL : (byte) back.colorIndex();
            extrudeLabels(blank, gridW, gridH, 0, 1, c -> backSinks.computeIfAbsent(c, k -> new TriSink()));
        }
        List<LatticeBody> bodies = new ArrayList<>();
        for (int layer = 0; layer < 2; layer++) {
            Map<Integer, TriSink> map = layer == 0 ? sinks : backSinks;
            for (int c = 0; c < paletteSize; c++) {
                TriSink sink = map.get(c);
                if (sink == null || sink.count == 0) continue;
                bodies.add(sink.finish(c, layer == 1));
                triangleCount += sink.count;
            }
        }
        return new MeshOutput(bodies, frame, triangleCount);
    }

    /** Depth mode: each color a height band over every pixel at or above its rank. Front face only. */
    public static MeshOutput buildDepthBodies(byte[] indexA, int gridW, int gridH, LayerPlan plan, double widthMm, double heightMm) {
        double[] zLevels = new double[plan.bands().size() + 1];
        int acc = 0;
        for (int i = 0; i < plan.bands().size(); i++) { acc += plan.bands().get(i).layers(); zLevels[i + 1] = acc * plan.layerHeight(); }
        LatticeFrame frame = frameFor(gridW * 2, gridH * 2, widthMm, heightMm, zLevels);
        int n = gridW * gridH, triangleCount = 0;
        Map<Integer, Integer> ranks = Depth.rankMap(plan);
        int[] rank = new int[n];
        for (int p = 0; p < n; p++) { int ci = indexA[p] & 0xff; rank[p] = ci == NO_MATERIAL ? -1 : ranks.getOrDefault(ci, -1); }
        byte[] band = new byte[n];
        List<LatticeBody> bodies = new ArrayList<>();
        for (int i = 0; i < plan.bands().size(); i++) {
            TriSink sink = new TriSink();
            boolean any = false;
            for (int p = 0; p < n; p++) { band[p] = rank[p] >= i ? 0 : (byte) NO_MATERIAL; if (rank[p] >= i) any = true; }
            if (any) {
                extrudeLabels(band, gridW, gridH, i, i + 1, c -> sink);
                bodies.add(sink.finish(plan.bands().get(i).colorIndex(), false));
                triangleCount += sink.count;
            }
        }
        return new MeshOutput(bodies, frame, triangleCount);
    }

    public static double latticeX(LatticeFrame f, int ix) { return f.originX() + ix * f.cellMm(); }

    public static double latticeY(LatticeFrame f, int iy) { return f.originY() - iy * f.cellYMm(); }

    public static double latticeZ(LatticeFrame f, int iz) { return f.zLevels()[iz]; }

    /** Weld a lattice body for export: a packed integer key per vertex, exact. */
    public static WeldedBody weld(LatticeBody body, LatticeFrame frame) {
        long strideY = frame.gridH() + 2, strideZ = frame.zLevels().length + 1;
        Map<Long, Integer> map = new HashMap<>();
        List<Double> vx = new ArrayList<>();
        int[] triangles = new int[body.triangleCount() * 3];
        int[] t9 = body.tris();
        for (int t = 0; t < body.triangleCount(); t++)
            for (int v = 0; v < 3; v++) {
                int s = t * 9 + v * 3, ix = t9[s], iy = t9[s + 1], iz = t9[s + 2];
                long key = (ix * strideY + iy) * strideZ + iz;
                Integer at = map.get(key);
                if (at == null) {
                    at = vx.size() / 3;
                    map.put(key, at);
                    vx.add(latticeX(frame, ix));
                    vx.add(latticeY(frame, iy));
                    vx.add(latticeZ(frame, iz));
                }
                triangles[t * 3 + v] = at;
            }
        double[] vertices = new double[vx.size()];
        for (int i = 0; i < vertices.length; i++) vertices[i] = vx.get(i);
        return new WeldedBody(body.colorIndex(), vertices, triangles);
    }
}
