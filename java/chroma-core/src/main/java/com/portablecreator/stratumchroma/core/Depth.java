package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.DepthBand;
import com.portablecreator.stratumchroma.core.Types.DepthSettings;
import com.portablecreator.stratumchroma.core.Types.LayerPlan;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Port of src/core/depth.ts: HueForge-style layered relief for single-color printers. */
public final class Depth {
    private Depth() {}

    public static final int DEFAULT_BAND_LAYERS = 2;

    /** Default order is dark to light: darker filament underneath (a stable sort, as Array.sort). */
    public static List<Integer> defaultOrder(List<PaletteEntry> palette) {
        record L(int i, double l) {}
        List<L> ls = new ArrayList<>();
        for (PaletteEntry p : palette) ls.add(new L(p.index(), Color.lightness(p.rgb().r(), p.rgb().g(), p.rgb().b())));
        ls.sort(Comparator.comparingDouble(L::l));
        List<Integer> out = new ArrayList<>();
        for (L l : ls) out.add(l.i());
        return out;
    }

    /** Keep order / bandLayers consistent with the palette after a requantize; baseId (#52) is always the bottom band. */
    public static DepthSettings reconcileDepth(DepthSettings depth, List<PaletteEntry> palette, Integer baseId) {
        Set<Integer> valid = new HashSet<>();
        for (PaletteEntry p : palette) valid.add(p.index());
        List<Integer> kept = new ArrayList<>(), layers = new ArrayList<>();
        for (int i : depth.order()) if (valid.contains(i)) kept.add(i);
        for (int i : kept) {
            int at = depth.order().indexOf(i);
            layers.add(at < depth.bandLayers().size() && depth.bandLayers().get(at) != null ? depth.bandLayers().get(at) : DEFAULT_BAND_LAYERS);
        }
        for (PaletteEntry p : palette)
            if (!kept.contains(p.index())) { kept.add(p.index()); layers.add(DEFAULT_BAND_LAYERS); }
        int at = baseId == null ? 0 : kept.indexOf(baseId);
        if (at > 0) {
            kept.add(0, kept.remove(at));
            layers.add(0, layers.remove(at));
        }
        boolean same = kept.size() == depth.order().size();
        for (int i = 0; same && i < kept.size(); i++) same = Objects.equals(kept.get(i), depth.order().get(i));
        return new DepthSettings(depth.enabled(), depth.baseThickness(), depth.layerHeight(), same ? depth.order() : kept, layers);
    }

    public static DepthSettings reconcileDepth(DepthSettings depth, List<PaletteEntry> palette) { return reconcileDepth(depth, palette, null); }

    public static LayerPlan buildLayerPlan(DepthSettings depth, List<PaletteEntry> palette) {
        if (!depth.enabled() || palette.isEmpty()) return null;
        double lh = Math.max(0.01, depth.layerHeight());
        int baseLayers = (int) Math.max(1, Js.round(depth.baseThickness() / lh));
        List<Integer> order = !depth.order().isEmpty() ? depth.order() : defaultOrder(palette);
        Map<Integer, PaletteEntry> byIndex = new HashMap<>();
        for (PaletteEntry p : palette) byIndex.put(p.index(), p);
        List<DepthBand> bands = new ArrayList<>();
        List<String> swaps = new ArrayList<>();
        int layer = 0;
        for (int i = 0; i < order.size(); i++) {
            int colorIndex = order.get(i);
            PaletteEntry entry = byIndex.get(colorIndex);
            if (entry == null) continue;
            int layers = i == 0 ? baseLayers : Math.max(1, i < depth.bandLayers().size() && depth.bandLayers().get(i) != null ? depth.bandLayers().get(i) : DEFAULT_BAND_LAYERS);
            int startLayer = layer + 1;
            bands.add(new DepthBand(colorIndex, startLayer, layer * lh, layers, layers * lh));
            if (i > 0) swaps.add("Change to " + entry.hex().toUpperCase() + " at layer " + startLayer);
            layer += layers;
        }
        return new LayerPlan(lh, baseLayers * lh, baseLayers, bands, layer, layer * lh, swaps);
    }

    /** Rank of each palette index in the stack, bottom = 0. */
    public static Map<Integer, Integer> rankMap(LayerPlan plan) {
        Map<Integer, Integer> m = new HashMap<>();
        for (int i = 0; i < plan.bands().size(); i++) m.put(plan.bands().get(i).colorIndex(), i);
        return m;
    }
}
