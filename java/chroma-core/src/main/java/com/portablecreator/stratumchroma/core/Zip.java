package com.portablecreator.stratumchroma.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Port of electron/zip.ts: the minimal ZIP writer for an OPC package (a 3MF). Each entry deflated at
 * level 9, or stored when that is not smaller; DOS time stamps in local time; no zip64.
 */
public final class Zip {
    private Zip() {}

    public record ZipEntry(String path, byte[] data) {}

    public static byte[] makeZip(List<ZipEntry> entries) { return makeZip(entries, LocalDateTime.now()); }

    public static byte[] makeZip(List<ZipEntry> entries, LocalDateTime now) {
        int time = ((now.getHour() & 31) << 11) | ((now.getMinute() & 63) << 5) | ((now.getSecond() / 2) & 31);
        int date = (((now.getYear() - 1980) & 127) << 9) | ((now.getMonthValue() & 15) << 5) | (now.getDayOfMonth() & 31);
        ByteArrayOutputStream locals = new ByteArrayOutputStream(), centrals = new ByteArrayOutputStream();
        int offset = 0;
        for (ZipEntry entry : entries) {
            byte[] name = entry.path().getBytes(StandardCharsets.UTF_8), raw = entry.data(), deflated = deflate(raw);
            boolean useDeflate = deflated.length < raw.length;
            byte[] body = useDeflate ? deflated : raw;
            int method = useDeflate ? 8 : 0;
            CRC32 crc32 = new CRC32();
            crc32.update(raw);
            int crc = (int) crc32.getValue();
            ByteBuffer local = ByteBuffer.allocate(30 + name.length).order(ByteOrder.LITTLE_ENDIAN);
            local.putInt(0x04034b50).putShort((short) 20).putShort((short) 0x0800).putShort((short) method).putShort((short) time).putShort((short) date)
                    .putInt(crc).putInt(body.length).putInt(raw.length).putShort((short) name.length).putShort((short) 0).put(name);
            locals.writeBytes(local.array());
            locals.writeBytes(body);
            ByteBuffer central = ByteBuffer.allocate(46 + name.length).order(ByteOrder.LITTLE_ENDIAN);
            central.putInt(0x02014b50).putShort((short) 20).putShort((short) 20).putShort((short) 0x0800).putShort((short) method).putShort((short) time)
                    .putShort((short) date).putInt(crc).putInt(body.length).putInt(raw.length).putShort((short) name.length).putShort((short) 0)
                    .putShort((short) 0).putShort((short) 0).putShort((short) 0).putInt(0).putInt(offset).put(name);
            centrals.writeBytes(central.array());
            offset += 30 + name.length + body.length;
        }
        byte[] centralBuf = centrals.toByteArray();
        ByteBuffer end = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        end.putInt(0x06054b50).putShort((short) 0).putShort((short) 0).putShort((short) entries.size()).putShort((short) entries.size())
                .putInt(centralBuf.length).putInt(offset).putShort((short) 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(locals.toByteArray());
        out.writeBytes(centralBuf);
        out.writeBytes(end.array());
        return out.toByteArray();
    }

    /** Raw deflate (no zlib header), level 9, as Node's deflateRawSync. */
    static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater(9, true);
        try {
            d.setInput(raw);
            d.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!d.finished()) out.write(buf, 0, d.deflate(buf));
            return out.toByteArray();
        } finally {
            d.end();
        }
    }
}
