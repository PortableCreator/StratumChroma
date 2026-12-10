package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.PaletteEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of src/core/svg.ts: the color-separated SVG (#9), one group per filament traced with the mesh's
 * own polygons, in half-pixel lattice units, sized in mm.
 */
public final class Svg {
    private Svg() {}

    /** viewBox size in half-pixels; groups by filament order, T1 first. */
    public record SvgArt(int width, int height, double widthMm, double heightMm, List<SvgGroup> groups) {}

    /** id e.g. T1-3D5A80; d: every region of the color as closed subpaths, for fill-rule evenodd. */
    public record SvgGroup(String id, String fill, String d) {}

    public static SvgArt traceSvg(byte[] labels, int w, int h, List<PaletteEntry> palette, double widthMm, double heightMm) {
        Map<Integer, List<String>> paths = new HashMap<>();
        Mesh.traceLabels(labels, w, h, (label, polys) -> {
            List<String> list = paths.computeIfAbsent(label, k -> new ArrayList<>());
            for (int[] p : polys) {
                StringBuilder s = new StringBuilder("M").append(p[0]).append(' ').append(p[1]);
                for (int i = 2; i < p.length; i += 2) s.append('L').append(p[i]).append(' ').append(p[i + 1]);
                list.add(s.append('Z').toString());
            }
        });
        List<PaletteEntry> sorted = new ArrayList<>(palette);
        sorted.sort(Comparator.comparingInt(PaletteEntry::slot));
        List<SvgGroup> groups = new ArrayList<>();
        for (PaletteEntry p : sorted)
            if (paths.containsKey(p.index()))
                groups.add(new SvgGroup("T" + p.slot() + "-" + p.hex().substring(1).toUpperCase(), p.hex(), String.join("", paths.get(p.index()))));
        return new SvgArt(2 * w, 2 * h, widthMm, heightMm, groups);
    }

    public static String svgDocument(SvgArt art) { return svgDocument(art, art.groups()); }

    /** The SVG file: all groups, or only those given (one file per color). */
    public static String svgDocument(SvgArt art, List<SvgGroup> groups) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(mm(art.widthMm())).append("mm\" height=\"").append(mm(art.heightMm()))
                .append("mm\" viewBox=\"0 0 ").append(art.width()).append(' ').append(art.height()).append("\" preserveAspectRatio=\"none\">\n");
        for (SvgGroup g : groups)
            s.append("<g id=\"").append(g.id()).append("\" fill=\"").append(g.fill()).append("\" fill-rule=\"evenodd\"><path d=\"").append(g.d()).append("\"/></g>\n");
        return s.append("</svg>\n").toString();
    }

    /** +v.toFixed(3), written as JavaScript writes a number. */
    private static String mm(double v) { return Js.str(Double.parseDouble(Js.toFixed(v, 3))); }
}
