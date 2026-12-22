package eu.lerenard.ilo.core.capture;

import static org.junit.Assert.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.Test;

public class AviMjpegWriterTest {
    @Test public void writesValidPaddedMjpegAviAndIndex() throws Exception {
        File avi = File.createTempFile("ilo-capture", ".avi");
        List<byte[]> frames = new ArrayList<>();
        try (AviMjpegWriter writer = new AviMjpegWriter(avi, 10_000_000, 10_000)) {
            for (int i = 0; i < 3; i++) {
                BufferedImage image = new BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB);
                image.setRGB(i, i, 0xff00ff);
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                ImageIO.write(image, "jpeg", bytes);
                byte[] jpeg = bytes.toByteArray(); frames.add(jpeg);
                assertTrue(writer.addFrame(jpeg, 16, 12, 1000 + i * 40));
            }
        }
        try (RandomAccessFile f = new RandomAccessFile(avi, "r")) {
            assertEquals("RIFF", fourcc(f, 0));
            assertEquals(f.length() - 8, u32(f, 4));
            assertEquals("AVI ", fourcc(f, 8));
            assertEquals(3, u32(f, 48));
            assertEquals(1, u32(f, 128));
            assertEquals(25, u32(f, 132));
            assertEquals(3, u32(f, 140));
            assertEquals(16, u32(f, 176)); assertEquals(12, u32(f, 180));
            long movi = find(f, "movi");
            long p = movi + 4;
            List<Long> chunkPositions = new ArrayList<>();
            for (byte[] bytes : frames) {
                chunkPositions.add(p);
                assertEquals("00dc", fourcc(f, p));
                assertEquals(bytes.length, u32(f, p + 4));
                byte[] encoded = new byte[bytes.length]; f.seek(p + 8); f.readFully(encoded); assertArrayEquals(bytes, encoded);
                p += 8 + bytes.length + (bytes.length & 1);
            }
            assertEquals("idx1", fourcc(f, p));
            assertEquals(48, u32(f, p + 4));
            for (int i = 0; i < 3; i++) {
                long row = p + 8 + i * 16L;
                assertEquals("00dc", fourcc(f, row));
                assertEquals(0x10, u32(f, row + 4));
                assertEquals(chunkPositions.get(i) - (movi + 4), u32(f, row + 8));
                assertEquals(frames.get(i).length, u32(f, row + 12));
            }
            if (hasCommand("ffprobe")) {
                Process process = new ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v:0",
                        "-show_entries", "stream=codec_name,width,height,nb_frames", "-of", "default=nw=1",
                        avi.getAbsolutePath()).redirectErrorStream(true).start();
                String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(output, 0, process.waitFor());
                assertTrue(output, output.contains("codec_name=mjpeg"));
                assertTrue(output, output.contains("width=16"));
                assertTrue(output, output.contains("height=12"));
            }
        } finally { avi.delete(); }
    }

    @Test public void stopsWhenConfiguredLimitIsReached() throws Exception {
        File avi = File.createTempFile("ilo-limit", ".avi");
        try (AviMjpegWriter writer = new AviMjpegWriter(avi, 1024, 50)) {
            assertTrue(writer.addFrame(new byte[] {1, 2}, 1, 1, 100));
            assertFalse(writer.addFrame(new byte[] {1, 2}, 1, 1, 151));
            assertTrue(writer.isStopped());
            assertFalse(writer.addFrame(new byte[] {1}, 1, 1, 152));
        } finally { avi.delete(); }
    }

    @Test public void stopsWhenConfiguredSizeIsReached() throws Exception {
        File avi = File.createTempFile("ilo-size", ".avi");
        try (AviMjpegWriter writer = new AviMjpegWriter(avi, 1024, 0)) {
            assertFalse(writer.addFrame(new byte[900], 1, 1, 0));
            assertTrue(writer.isStopped());
        } finally { avi.delete(); }
    }

    private static String fourcc(RandomAccessFile f, long pos) throws Exception { byte[] b=new byte[4]; f.seek(pos); f.readFully(b); return new String(b, StandardCharsets.US_ASCII); }
    private static long u32(RandomAccessFile f,long p) throws Exception { f.seek(p); return Integer.toUnsignedLong(Integer.reverseBytes(f.readInt())); }
    private static long find(RandomAccessFile f,String s) throws Exception { for(long p=12;p<f.length()-4;p++) if(fourcc(f,p).equals(s)) return p; throw new AssertionError(s); }
    private static boolean hasCommand(String command) {
        try { return new ProcessBuilder("sh", "-c", "command -v " + command).start().waitFor() == 0; }
        catch (Exception unavailable) { return false; }
    }
}
