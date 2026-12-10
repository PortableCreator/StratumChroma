package com.portablecreator.stratumchroma.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Line-for-line port of three.js 0.171's Earcut (mapbox/earcut v2.2.4) and ShapeUtils.triangulateShape,
 * which mesh.ts triangulates its caps with: the same triangles in the same order, so the meshes and the
 * 3MF / STL bytes match the Electron build's.
 */
public final class Earcut {
    private Earcut() {}

    /** A 2D point (three's Vector2), compared by value. */
    public record Vec2(double x, double y) {}

    /** ShapeUtils.triangulateShape: vertex index triples into [contour, ...holes] flattened. */
    public static List<int[]> triangulateShape(List<Vec2> contour, List<List<Vec2>> holes) {
        List<Double> vertices = new ArrayList<>();
        List<Integer> holeIndices = new ArrayList<>();
        contour = removeDupEndPts(contour);
        addContour(vertices, contour);
        int holeIndex = contour.size();
        List<List<Vec2>> hs = new ArrayList<>();
        for (List<Vec2> h : holes) hs.add(removeDupEndPts(h));
        for (List<Vec2> h : hs) {
            holeIndices.add(holeIndex);
            holeIndex += h.size();
            addContour(vertices, h);
        }
        double[] data = new double[vertices.size()];
        for (int i = 0; i < data.length; i++) data[i] = vertices.get(i);
        int[] hi = holeIndices.stream().mapToInt(Integer::intValue).toArray();
        List<Integer> triangles = triangulate(data, hi, 2);
        List<int[]> faces = new ArrayList<>();
        for (int i = 0; i < triangles.size(); i += 3) faces.add(new int[]{triangles.get(i), triangles.get(i + 1), triangles.get(i + 2)});
        return faces;
    }

    private static List<Vec2> removeDupEndPts(List<Vec2> points) {
        int l = points.size();
        return l > 2 && points.get(l - 1).equals(points.get(0)) ? points.subList(0, l - 1) : points;
    }

    private static void addContour(List<Double> vertices, List<Vec2> contour) {
        for (Vec2 v : contour) { vertices.add(v.x()); vertices.add(v.y()); }
    }

    static final class Node {
        final int i;
        final double x, y;
        Node prev, next, prevZ, nextZ;
        int z;
        boolean steiner;
        Node(int i, double x, double y) { this.i = i; this.x = x; this.y = y; }
    }

    public static List<Integer> triangulate(double[] data, int[] holeIndices, int dim) {
        boolean hasHoles = holeIndices != null && holeIndices.length > 0;
        int outerLen = hasHoles ? holeIndices[0] * dim : data.length;
        Node outerNode = linkedList(data, 0, outerLen, dim, true);
        List<Integer> triangles = new ArrayList<>();
        if (outerNode == null || outerNode.next == outerNode.prev) return triangles;
        double minX = 0, minY = 0, invSize = 0; // invSize 0 is "undefined" there: both falsy
        if (hasHoles) outerNode = eliminateHoles(data, holeIndices, outerNode, dim);
        if (data.length > 80 * dim) {
            double maxX, maxY;
            minX = maxX = data[0];
            minY = maxY = data[1];
            for (int i = dim; i < outerLen; i += dim) {
                double x = data[i], y = data[i + 1];
                if (x < minX) minX = x;
                if (y < minY) minY = y;
                if (x > maxX) maxX = x;
                if (y > maxY) maxY = y;
            }
            invSize = Math.max(maxX - minX, maxY - minY);
            invSize = invSize != 0 ? 32767 / invSize : 0;
        }
        earcutLinked(outerNode, triangles, dim, minX, minY, invSize, 0);
        return triangles;
    }

    private static Node linkedList(double[] data, int start, int end, int dim, boolean clockwise) {
        Node last = null;
        if (clockwise == (signedArea(data, start, end, dim) > 0)) {
            for (int i = start; i < end; i += dim) last = insertNode(i, data[i], data[i + 1], last);
        } else {
            for (int i = end - dim; i >= start; i -= dim) last = insertNode(i, data[i], data[i + 1], last);
        }
        if (last != null && equals(last, last.next)) {
            removeNode(last);
            last = last.next;
        }
        return last;
    }

    private static Node filterPoints(Node start, Node end) {
        if (start == null) return start;
        if (end == null) end = start;
        Node p = start;
        boolean again;
        do {
            again = false;
            if (!p.steiner && (equals(p, p.next) || area(p.prev, p, p.next) == 0)) {
                removeNode(p);
                p = end = p.prev;
                if (p == p.next) break;
                again = true;
            } else {
                p = p.next;
            }
        } while (again || p != end);
        return end;
    }

    private static void earcutLinked(Node ear, List<Integer> triangles, int dim, double minX, double minY, double invSize, int pass) {
        if (ear == null) return;
        if (pass == 0 && invSize != 0) indexCurve(ear, minX, minY, invSize);
        Node stop = ear, prev, next;
        while (ear.prev != ear.next) {
            prev = ear.prev;
            next = ear.next;
            if (invSize != 0 ? isEarHashed(ear, minX, minY, invSize) : isEar(ear)) {
                triangles.add(prev.i / dim);
                triangles.add(ear.i / dim);
                triangles.add(next.i / dim);
                removeNode(ear);
                ear = next.next;
                stop = next.next;
                continue;
            }
            ear = next;
            if (ear == stop) {
                if (pass == 0) {
                    earcutLinked(filterPoints(ear, null), triangles, dim, minX, minY, invSize, 1);
                } else if (pass == 1) {
                    ear = cureLocalIntersections(filterPoints(ear, null), triangles, dim);
                    earcutLinked(ear, triangles, dim, minX, minY, invSize, 2);
                } else if (pass == 2) {
                    splitEarcut(ear, triangles, dim, minX, minY, invSize);
                }
                break;
            }
        }
    }

    private static boolean isEar(Node ear) {
        Node a = ear.prev, b = ear, c = ear.next;
        if (area(a, b, c) >= 0) return false;
        double ax = a.x, bx = b.x, cx = c.x, ay = a.y, by = b.y, cy = c.y;
        double x0 = ax < bx ? (ax < cx ? ax : cx) : (bx < cx ? bx : cx), y0 = ay < by ? (ay < cy ? ay : cy) : (by < cy ? by : cy);
        double x1 = ax > bx ? (ax > cx ? ax : cx) : (bx > cx ? bx : cx), y1 = ay > by ? (ay > cy ? ay : cy) : (by > cy ? by : cy);
        Node p = c.next;
        while (p != a) {
            if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1 && pointInTriangle(ax, ay, bx, by, cx, cy, p.x, p.y) && area(p.prev, p, p.next) >= 0) return false;
            p = p.next;
        }
        return true;
    }

    private static boolean isEarHashed(Node ear, double minX, double minY, double invSize) {
        Node a = ear.prev, b = ear, c = ear.next;
        if (area(a, b, c) >= 0) return false;
        double ax = a.x, bx = b.x, cx = c.x, ay = a.y, by = b.y, cy = c.y;
        double x0 = ax < bx ? (ax < cx ? ax : cx) : (bx < cx ? bx : cx), y0 = ay < by ? (ay < cy ? ay : cy) : (by < cy ? by : cy);
        double x1 = ax > bx ? (ax > cx ? ax : cx) : (bx > cx ? bx : cx), y1 = ay > by ? (ay > cy ? ay : cy) : (by > cy ? by : cy);
        int minZ = zOrder(x0, y0, minX, minY, invSize), maxZ = zOrder(x1, y1, minX, minY, invSize);
        Node p = ear.prevZ, n = ear.nextZ;
        while (p != null && p.z >= minZ && n != null && n.z <= maxZ) {
            if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1 && p != a && p != c && pointInTriangle(ax, ay, bx, by, cx, cy, p.x, p.y) && area(p.prev, p, p.next) >= 0) return false;
            p = p.prevZ;
            if (n.x >= x0 && n.x <= x1 && n.y >= y0 && n.y <= y1 && n != a && n != c && pointInTriangle(ax, ay, bx, by, cx, cy, n.x, n.y) && area(n.prev, n, n.next) >= 0) return false;
            n = n.nextZ;
        }
        while (p != null && p.z >= minZ) {
            if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1 && p != a && p != c && pointInTriangle(ax, ay, bx, by, cx, cy, p.x, p.y) && area(p.prev, p, p.next) >= 0) return false;
            p = p.prevZ;
        }
        while (n != null && n.z <= maxZ) {
            if (n.x >= x0 && n.x <= x1 && n.y >= y0 && n.y <= y1 && n != a && n != c && pointInTriangle(ax, ay, bx, by, cx, cy, n.x, n.y) && area(n.prev, n, n.next) >= 0) return false;
            n = n.nextZ;
        }
        return true;
    }

    private static Node cureLocalIntersections(Node start, List<Integer> triangles, int dim) {
        Node p = start;
        do {
            Node a = p.prev, b = p.next.next;
            if (!equals(a, b) && intersects(a, p, p.next, b) && locallyInside(a, b) && locallyInside(b, a)) {
                triangles.add(a.i / dim);
                triangles.add(p.i / dim);
                triangles.add(b.i / dim);
                removeNode(p);
                removeNode(p.next);
                p = start = b;
            }
            p = p.next;
        } while (p != start);
        return filterPoints(p, null);
    }

    private static void splitEarcut(Node start, List<Integer> triangles, int dim, double minX, double minY, double invSize) {
        Node a = start;
        do {
            Node b = a.next.next;
            while (b != a.prev) {
                if (a.i != b.i && isValidDiagonal(a, b)) {
                    Node c = splitPolygon(a, b);
                    a = filterPoints(a, a.next);
                    c = filterPoints(c, c.next);
                    earcutLinked(a, triangles, dim, minX, minY, invSize, 0);
                    earcutLinked(c, triangles, dim, minX, minY, invSize, 0);
                    return;
                }
                b = b.next;
            }
            a = a.next;
        } while (a != start);
    }

    private static Node eliminateHoles(double[] data, int[] holeIndices, Node outerNode, int dim) {
        List<Node> queue = new ArrayList<>();
        for (int i = 0, len = holeIndices.length; i < len; i++) {
            int start = holeIndices[i] * dim, end = i < len - 1 ? holeIndices[i + 1] * dim : data.length;
            Node list = linkedList(data, start, end, dim, false);
            if (list == list.next) list.steiner = true;
            queue.add(getLeftmost(list));
        }
        queue.sort((a, b) -> Double.compare(a.x - b.x, 0)); // compareX, a stable sort
        for (Node hole : queue) outerNode = eliminateHole(hole, outerNode);
        return outerNode;
    }

    private static Node eliminateHole(Node hole, Node outerNode) {
        Node bridge = findHoleBridge(hole, outerNode);
        if (bridge == null) return outerNode;
        Node bridgeReverse = splitPolygon(bridge, hole);
        filterPoints(bridgeReverse, bridgeReverse.next);
        return filterPoints(bridge, bridge.next);
    }

    private static Node findHoleBridge(Node hole, Node outerNode) {
        Node p = outerNode, m = null;
        double qx = Double.NEGATIVE_INFINITY, hx = hole.x, hy = hole.y;
        do {
            if (hy <= p.y && hy >= p.next.y && p.next.y != p.y) {
                double x = p.x + (hy - p.y) * (p.next.x - p.x) / (p.next.y - p.y);
                if (x <= hx && x > qx) {
                    qx = x;
                    m = p.x < p.next.x ? p : p.next;
                    if (x == hx) return m;
                }
            }
            p = p.next;
        } while (p != outerNode);
        if (m == null) return null;
        Node stop = m;
        double mx = m.x, my = m.y, tanMin = Double.POSITIVE_INFINITY;
        p = m;
        do {
            if (hx >= p.x && p.x >= mx && hx != p.x && pointInTriangle(hy < my ? hx : qx, hy, mx, my, hy < my ? qx : hx, hy, p.x, p.y)) {
                double tan = Math.abs(hy - p.y) / (hx - p.x);
                if (locallyInside(p, hole) && (tan < tanMin || (tan == tanMin && (p.x > m.x || (p.x == m.x && sectorContainsSector(m, p)))))) {
                    m = p;
                    tanMin = tan;
                }
            }
            p = p.next;
        } while (p != stop);
        return m;
    }

    private static boolean sectorContainsSector(Node m, Node p) {
        return area(m.prev, m, p.prev) < 0 && area(p.next, m, m.next) < 0;
    }

    private static void indexCurve(Node start, double minX, double minY, double invSize) {
        Node p = start;
        do {
            if (p.z == 0) p.z = zOrder(p.x, p.y, minX, minY, invSize);
            p.prevZ = p.prev;
            p.nextZ = p.next;
            p = p.next;
        } while (p != start);
        p.prevZ.nextZ = null;
        p.prevZ = null;
        sortLinked(p);
    }

    private static Node sortLinked(Node list) {
        int inSize = 1, numMerges;
        do {
            Node p = list, tail = null;
            list = null;
            numMerges = 0;
            while (p != null) {
                numMerges++;
                Node q = p;
                int pSize = 0;
                for (int i = 0; i < inSize; i++) {
                    pSize++;
                    q = q.nextZ;
                    if (q == null) break;
                }
                int qSize = inSize;
                while (pSize > 0 || (qSize > 0 && q != null)) {
                    Node e;
                    if (pSize != 0 && (qSize == 0 || q == null || p.z <= q.z)) {
                        e = p;
                        p = p.nextZ;
                        pSize--;
                    } else {
                        e = q;
                        q = q.nextZ;
                        qSize--;
                    }
                    if (tail != null) tail.nextZ = e;
                    else list = e;
                    e.prevZ = tail;
                    tail = e;
                }
                p = q;
            }
            tail.nextZ = null;
            inSize *= 2;
        } while (numMerges > 1);
        return list;
    }

    private static int zOrder(double xd, double yd, double minX, double minY, double invSize) {
        int x = Js.toInt32((xd - minX) * invSize), y = Js.toInt32((yd - minY) * invSize);
        x = (x | (x << 8)) & 0x00FF00FF;
        x = (x | (x << 4)) & 0x0F0F0F0F;
        x = (x | (x << 2)) & 0x33333333;
        x = (x | (x << 1)) & 0x55555555;
        y = (y | (y << 8)) & 0x00FF00FF;
        y = (y | (y << 4)) & 0x0F0F0F0F;
        y = (y | (y << 2)) & 0x33333333;
        y = (y | (y << 1)) & 0x55555555;
        return x | (y << 1);
    }

    private static Node getLeftmost(Node start) {
        Node p = start, leftmost = start;
        do {
            if (p.x < leftmost.x || (p.x == leftmost.x && p.y < leftmost.y)) leftmost = p;
            p = p.next;
        } while (p != start);
        return leftmost;
    }

    private static boolean pointInTriangle(double ax, double ay, double bx, double by, double cx, double cy, double px, double py) {
        return (cx - px) * (ay - py) >= (ax - px) * (cy - py) && (ax - px) * (by - py) >= (bx - px) * (ay - py) && (bx - px) * (cy - py) >= (cx - px) * (by - py);
    }

    private static boolean isValidDiagonal(Node a, Node b) {
        return a.next.i != b.i && a.prev.i != b.i && !intersectsPolygon(a, b)
                && (locallyInside(a, b) && locallyInside(b, a) && middleInside(a, b) && (area(a.prev, a, b.prev) != 0 || area(a, b.prev, b) != 0)
                || equals(a, b) && area(a.prev, a, a.next) > 0 && area(b.prev, b, b.next) > 0);
    }

    private static double area(Node p, Node q, Node r) {
        return (q.y - p.y) * (r.x - q.x) - (q.x - p.x) * (r.y - q.y);
    }

    private static boolean equals(Node p1, Node p2) { return p1.x == p2.x && p1.y == p2.y; }

    private static boolean intersects(Node p1, Node q1, Node p2, Node q2) {
        int o1 = sign(area(p1, q1, p2)), o2 = sign(area(p1, q1, q2)), o3 = sign(area(p2, q2, p1)), o4 = sign(area(p2, q2, q1));
        if (o1 != o2 && o3 != o4) return true;
        if (o1 == 0 && onSegment(p1, p2, q1)) return true;
        if (o2 == 0 && onSegment(p1, q2, q1)) return true;
        if (o3 == 0 && onSegment(p2, p1, q2)) return true;
        return o4 == 0 && onSegment(p2, q1, q2);
    }

    private static boolean onSegment(Node p, Node q, Node r) {
        return q.x <= Math.max(p.x, r.x) && q.x >= Math.min(p.x, r.x) && q.y <= Math.max(p.y, r.y) && q.y >= Math.min(p.y, r.y);
    }

    private static int sign(double num) { return num > 0 ? 1 : num < 0 ? -1 : 0; }

    private static boolean intersectsPolygon(Node a, Node b) {
        Node p = a;
        do {
            if (p.i != a.i && p.next.i != a.i && p.i != b.i && p.next.i != b.i && intersects(p, p.next, a, b)) return true;
            p = p.next;
        } while (p != a);
        return false;
    }

    private static boolean locallyInside(Node a, Node b) {
        return area(a.prev, a, a.next) < 0 ? area(a, b, a.next) >= 0 && area(a, a.prev, b) >= 0 : area(a, b, a.prev) < 0 || area(a, a.next, b) < 0;
    }

    private static boolean middleInside(Node a, Node b) {
        Node p = a;
        boolean inside = false;
        double px = (a.x + b.x) / 2, py = (a.y + b.y) / 2;
        do {
            if (((p.y > py) != (p.next.y > py)) && p.next.y != p.y && (px < (p.next.x - p.x) * (py - p.y) / (p.next.y - p.y) + p.x)) inside = !inside;
            p = p.next;
        } while (p != a);
        return inside;
    }

    private static Node splitPolygon(Node a, Node b) {
        Node a2 = new Node(a.i, a.x, a.y), b2 = new Node(b.i, b.x, b.y), an = a.next, bp = b.prev;
        a.next = b;
        b.prev = a;
        a2.next = an;
        an.prev = a2;
        b2.next = a2;
        a2.prev = b2;
        bp.next = b2;
        b2.prev = bp;
        return b2;
    }

    private static Node insertNode(int i, double x, double y, Node last) {
        Node p = new Node(i, x, y);
        if (last == null) {
            p.prev = p;
            p.next = p;
        } else {
            p.next = last.next;
            p.prev = last;
            last.next.prev = p;
            last.next = p;
        }
        return p;
    }

    private static void removeNode(Node p) {
        p.next.prev = p.prev;
        p.prev.next = p.next;
        if (p.prevZ != null) p.prevZ.nextZ = p.nextZ;
        if (p.nextZ != null) p.nextZ.prevZ = p.prevZ;
    }

    private static double signedArea(double[] data, int start, int end, int dim) {
        double sum = 0;
        for (int i = start, j = end - dim; i < end; i += dim) {
            sum += (data[j] - data[i]) * (data[i + 1] + data[j + 1]);
            j = i;
        }
        return sum;
    }
}
