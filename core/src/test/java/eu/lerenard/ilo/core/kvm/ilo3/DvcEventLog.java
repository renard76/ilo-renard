package eu.lerenard.ilo.core.kvm.ilo3;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Journal canonique des événements d'un décodeur, identique ligne à ligne à celui du programme de
 * référence Go : {@code B x y w h crc} (bloc rogné, CRC-32 des pixels en ARGB gros-boutiste), {@code R w h},
 * {@code C} (effacement), {@code K mode} (chiffrement), {@code T canal texte}.
 */
final class DvcEventLog implements Ilo3VideoDecoder.Events {
    final List<String> lines = new ArrayList<>();
    private boolean firstResize = true;

    @Override
    public void onResize(int width, int height) {
        // la référence ne signale pas un premier mode identique à la taille initiale 800×600
        boolean skip = firstResize && width == 800 && height == 600;
        firstResize = false;
        if (!skip) {
            lines.add("R " + width + " " + height);
        }
    }

    @Override
    public void onNoVideo() {
        lines.add("N");
    }

    @Override
    public void onBlock(int x, int y, int w, int h, int[] argb) {
        CRC32 crc = new CRC32();
        for (int i = 0; i < w * h; i++) {
            int p = argb[i];
            crc.update(p >>> 24);
            crc.update(p >>> 16);
            crc.update(p >>> 8);
            crc.update(p);
        }
        lines.add(String.format("B %d %d %d %d %08x", x, y, w, h, crc.getValue()));
    }

    @Override
    public void onClear() {
        lines.add("C");
    }

    @Override
    public void onAckRequested() {
    }

    @Override
    public void onRefreshRequested() {
    }

    @Override
    public void onCipher(int mode) {
        lines.add("K " + mode);
    }

    @Override
    public void onHeader(int bitsPerColor, int cipher, int licenseBits, int flags) {
    }

    @Override
    public void onPower(boolean on) {
    }

    @Override
    public void onFrameRate(int fps) {
    }

    @Override
    public void onPrint(int channel, String text) {
        if (!text.isEmpty()) {
            lines.add("T " + channel + " " + hex(text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), text.length()));
        }
    }

    @Override
    public void onSeize() {
    }

    @Override
    public void onExit() {
    }

    String digest() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            return hex(d, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] d, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(String.format("%02x", d[i] & 0xFF));
        }
        return sb.toString();
    }
}
