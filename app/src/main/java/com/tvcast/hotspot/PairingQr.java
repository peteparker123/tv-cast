package com.tvcast.hotspot;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.IOException;
import java.util.Locale;

final class PairingQr {
    private static final String PREFIX = "hotspotcast:1:";

    final String address;
    final String code;

    private PairingQr(String address, String code) {
        this.address = address;
        this.code = code;
    }

    static BitMatrix encode(String address, int code, int size) throws WriterException {
        String payload = String.format(Locale.US, "%s%s:%06d", PREFIX, address, code);
        return new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size);
    }

    static PairingQr scan(byte[] frame, int width, int height) {
        try {
            PlanarYUVLuminanceSource luminance = new PlanarYUVLuminanceSource(
                    frame, width, height, 0, 0, width, height, false);
            String payload = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance))).getText();
            if (!payload.startsWith(PREFIX)) return null;
            String[] fields = payload.substring(PREFIX.length()).split(":", -1);
            if (fields.length != 2 || !fields[1].matches("[0-9]{6}")) return null;
            return new PairingQr(Wire.ipv4(fields[0]).getHostAddress(), fields[1]);
        } catch (ReaderException | IOException ignored) {
            return null;
        }
    }
}
