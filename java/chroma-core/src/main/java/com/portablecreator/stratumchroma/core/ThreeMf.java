package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Mesh.LatticeBody;
import com.portablecreator.stratumchroma.core.Mesh.LatticeFrame;
import com.portablecreator.stratumchroma.core.Mesh.WeldedBody;
import com.portablecreator.stratumchroma.core.Types.LayerPlan;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of src/core/threemf.ts: the 3MF part files. One object per body under a parent with a component
 * each, and Metadata/model_settings.config with each part's extruder for OrcaSlicer / Bambu Studio.
 */
public final class ThreeMf {
    private ThreeMf() {}

    public static final String MODEL_PART = "3D/3dmodel.model";
    static final String CF_NS = "https://stratumchroma.app/3mf/2026/01";

    public record PackagePart(String path, String text) {}

    public record ModelPartOptions(List<LatticeBody> bodies, LatticeFrame frame, List<PaletteEntry> palette, LayerPlan plan, String title, String appVersion) {}

    /** 4 decimals, trailing zeros dropped (v.toFixed(4).replace(/\.?0+$/, '') || '0'). */
    static String num(double v) {
        String s = Js.toFixed(v, 4).replaceFirst("\\.?0+$", "");
        return s.isEmpty() ? "0" : s;
    }

    static String xmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    public static PackagePart contentTypesPart() {
        return new PackagePart("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"model\" ContentType=\"application/vnd.ms-package.3dmanufacturing-3dmodel+xml\"/>"
                + "<Default Extension=\"config\" ContentType=\"application/xml\"/>"
                + "</Types>\n");
    }

    public static PackagePart relsPart() {
        return new PackagePart("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rel0\" Target=\"/" + MODEL_PART + "\" "
                + "Type=\"http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel\"/>"
                + "</Relationships>\n");
    }

    private static Map<Integer, PaletteEntry> byIndex(List<PaletteEntry> palette) {
        Map<Integer, PaletteEntry> m = new HashMap<>();
        for (PaletteEntry p : palette) m.put(p.index(), p);
        return m;
    }

    public static PackagePart modelPart(ModelPartOptions opts) {
        Map<Integer, PaletteEntry> byIndex = byIndex(opts.palette());
        StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        out.append("<model unit=\"millimeter\" xml:lang=\"en-US\" xmlns=\"http://schemas.microsoft.com/3dmanufacturing/core/2015/02\" xmlns:cf=\"").append(CF_NS).append("\">");
        out.append("<metadata name=\"Application\">StratumChroma ").append(xmlEscape(opts.appVersion())).append("</metadata>");
        out.append("<metadata name=\"Title\">").append(xmlEscape(opts.title())).append("</metadata>");
        LayerPlan plan = opts.plan();
        if (plan != null) {
            out.append("<metadata name=\"Description\">").append(xmlEscape("Depth mode, " + plan.totalLayers() + " layers at " + Js.str(plan.layerHeight()) + " mm. "
                    + String.join(". ", plan.swaps()))).append("</metadata>");
            out.append("<metadata name=\"cf:LayerHeight\">").append(num(plan.layerHeight())).append("</metadata>");
            out.append("<metadata name=\"cf:BaseThickness\">").append(num(plan.baseThickness())).append("</metadata>");
            out.append("<metadata name=\"cf:FilamentSwaps\">").append(xmlEscape(String.join(" | ", plan.swaps()))).append("</metadata>");
        }
        out.append("<resources>");
        out.append("<basematerials id=\"1\">");
        for (LatticeBody body : opts.bodies()) {
            PaletteEntry entry = byIndex.get(body.colorIndex());
            String hex = (entry != null ? entry.hex() : "#808080").replaceFirst("#", "").toUpperCase();
            String name = (entry != null ? "T" + entry.slot() + " #" + hex : "#" + hex) + (Boolean.TRUE.equals(body.back()) ? " back" : "");
            out.append("<base name=\"").append(xmlEscape(name)).append("\" displaycolor=\"#").append(hex).append("FF\"/>");
        }
        out.append("</basematerials>");
        int firstObjectId = 2;
        for (int i = 0; i < opts.bodies().size(); i++) {
            WeldedBody wb = Mesh.weld(opts.bodies().get(i), opts.frame());
            out.append("<object id=\"").append(firstObjectId + i).append("\" type=\"model\" pid=\"1\" pindex=\"").append(i).append("\">").append("<mesh><vertices>");
            double[] v = wb.vertices();
            for (int k = 0; k < v.length; k += 3)
                out.append("<vertex x=\"").append(num(v[k])).append("\" y=\"").append(num(v[k + 1])).append("\" z=\"").append(num(v[k + 2])).append("\"/>");
            out.append("</vertices><triangles>");
            int[] t = wb.triangles();
            for (int k = 0; k < t.length; k += 3)
                out.append("<triangle v1=\"").append(Integer.toUnsignedString(t[k])).append("\" v2=\"").append(Integer.toUnsignedString(t[k + 1])).append("\" v3=\"").append(Integer.toUnsignedString(t[k + 2])).append("\"/>");
            out.append("</triangles></mesh></object>");
        }
        int parentId = firstObjectId + opts.bodies().size();
        out.append("<object id=\"").append(parentId).append("\" type=\"model\"><components>");
        for (int i = 0; i < opts.bodies().size(); i++) out.append("<component objectid=\"").append(firstObjectId + i).append("\"/>");
        out.append("</components></object>");
        out.append("</resources><build><item objectid=\"").append(parentId).append("\"/></build></model>\n");
        return new PackagePart(MODEL_PART, out.toString());
    }

    /**
     * Per-part filament for Orca / Bambu Studio: each body named after its color, on its own extruder (T1 -> 1).
     * No Metadata/project_settings.config: Orca applies one as a whole project, so a partial one listing only
     * filament_colour set the colors but made a printer of its own; Orca counts the filaments from the parts.
     */
    public static PackagePart slicerSettingsPart(ModelPartOptions opts) {
        Map<Integer, PaletteEntry> byIndex = byIndex(opts.palette());
        int parentId = 2 + opts.bodies().size();
        StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>");
        out.append("<object id=\"").append(parentId).append("\">");
        out.append("<metadata key=\"name\" value=\"").append(xmlEscape(opts.title())).append("\"/>");
        out.append("<metadata key=\"extruder\" value=\"1\"/>");
        for (int i = 0; i < opts.bodies().size(); i++) {
            LatticeBody body = opts.bodies().get(i);
            PaletteEntry entry = byIndex.get(body.colorIndex());
            String name = (entry != null ? "T" + entry.slot() + " " + entry.hex().toUpperCase() : "body " + (i + 1)) + (Boolean.TRUE.equals(body.back()) ? " back" : "");
            out.append("<part id=\"").append(2 + i).append("\" subtype=\"normal_part\">");
            out.append("<metadata key=\"name\" value=\"").append(xmlEscape(name)).append("\"/>");
            out.append("<metadata key=\"extruder\" value=\"").append(entry != null ? entry.slot() : 1).append("\"/>");
            out.append("</part>");
        }
        out.append("</object>").append("</config>\n");
        return new PackagePart("Metadata/model_settings.config", out.toString());
    }

    public static List<PackagePart> buildPackage(ModelPartOptions opts) {
        return List.of(contentTypesPart(), relsPart(), modelPart(opts), slicerSettingsPart(opts));
    }
}
