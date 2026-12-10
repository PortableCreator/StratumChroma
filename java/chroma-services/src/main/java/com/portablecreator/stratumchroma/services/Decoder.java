package com.portablecreator.stratumchroma.services;

import com.portablecreator.stratumchroma.core.Types.RawImage;

/** Image file bytes to RGBA pixels (client.ts's decodeImage); chroma-core has no decoder, the app passes JavaFX's. */
public interface Decoder {
    /** Throws with a message fit to show the user when the file is not an image it reads. */
    RawImage decode(byte[] bytes, String name);

    /** A small PNG data: URL of side A for the recent list, or null (store.ts's thumbnail). */
    default String thumbnail(RawImage a) { return null; }
}
