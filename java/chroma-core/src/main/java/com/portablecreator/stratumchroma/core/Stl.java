package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Mesh.LatticeBody;
import com.portablecreator.stratumchroma.core.Mesh.LatticeFrame;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Port of src/core/stl.ts: binary STL of every body merged into one solid (no color). */
public final class Stl {
    private Stl() {}

    public static byte[] writeBinaryStl(List<LatticeBody> bodies, LatticeFrame frame) { return writeBinaryStl(bodies, frame, "StratumChroma"); }

    public static byte[] writeBinaryStl(List<LatticeBody> bodies, LatticeFrame frame, String header) {
        int triangles = 0;
        for (LatticeBody b : bodies) triangles += b.triangleCount();
        ByteBuffer view = ByteBuffer.allocate(84 + triangles * 50).order(ByteOrder.LITTLE_ENDIAN);
        String title = header.length() > 79 ? header.substring(0, 79) : header;
        for (int i = 0; i < title.length(); i++) view.put(i, (byte) (title.charAt(i) & 0x7f));
        view.putInt(80, triangles);
        int o = 84;
        for (LatticeBody body : bodies)
            for (int t = 0; t < body.triangleCount(); t++) {
                double[] nrm = Mesh.DIR_VECTORS[body.dirs()[t]];
                view.putFloat(o, (float) nrm[0]);
                view.putFloat(o + 4, (float) nrm[1]);
                view.putFloat(o + 8, (float) nrm[2]);
                o += 12;
                for (int v = 0; v < 3; v++) {
                    int s = t * 9 + v * 3;
                    view.putFloat(o, (float) Mesh.latticeX(frame, body.tris()[s]));
                    view.putFloat(o + 4, (float) Mesh.latticeY(frame, body.tris()[s + 1]));
                    view.putFloat(o + 8, (float) Mesh.latticeZ(frame, body.tris()[s + 2]));
                    o += 12;
                }
                view.putShort(o, (short) 0);
                o += 2;
            }
        return view.array();
    }
}
