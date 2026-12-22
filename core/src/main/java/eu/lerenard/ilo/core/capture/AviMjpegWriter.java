package eu.lerenard.ilo.core.capture;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/** Écrit un conteneur AVI MJPEG à partir de trames JPEG déjà encodées. */
public final class AviMjpegWriter implements Closeable {
    private static final long HEADER_RATE_OFFSET = 32;
    private static final long STREAM_RATE_OFFSET = 132;
    private final RandomAccessFile file;
    private final long maxBytes;
    private final long maxDurationMillis;
    private final List<Index> index = new ArrayList<>();
    private long riffSizeOffset;
    private long moviSizeOffset;
    private long moviDataOffset;
    private long firstTimestamp = -1;
    private long lastTimestamp = -1;
    private int width;
    private int height;
    private boolean stopped;
    private boolean closed;

    public AviMjpegWriter(File destination, long maxBytes, long maxDurationMillis) throws IOException {
        if (maxBytes < 1024 || maxDurationMillis < 0) throw new IllegalArgumentException(Messages.t("media.avi.invalid_limits"));
        this.maxBytes = maxBytes;
        this.maxDurationMillis = maxDurationMillis;
        file = new RandomAccessFile(destination, "rw");
        file.setLength(0);
        writeHeader();
    }

    /** @return faux si les limites configurées ont arrêté l’enregistrement. */
    public synchronized boolean addFrame(byte[] jpeg, int frameWidth, int frameHeight, long timestampMillis) throws IOException {
        ensureOpen();
        if (stopped) return false;
        if (jpeg == null || jpeg.length == 0 || frameWidth <= 0 || frameHeight <= 0) throw new IllegalArgumentException(Messages.t("media.avi.invalid_frame"));
        if (width == 0) { width = frameWidth; height = frameHeight; patch32(176, width); patch32(180, height); }
        if (frameWidth != width || frameHeight != height) { stopped = true; return false; }
        if (firstTimestamp >= 0 && maxDurationMillis > 0 && timestampMillis - firstTimestamp > maxDurationMillis) { stopped = true; return false; }
        long needed = 32L + jpeg.length + (jpeg.length & 1) + 16L * index.size();
        if (file.getFilePointer() + needed > maxBytes) { stopped = true; return false; }
        long offset = file.getFilePointer() - moviDataOffset;
        fourcc("00dc"); u32(jpeg.length); file.write(jpeg); if ((jpeg.length & 1) != 0) file.write(0);
        index.add(new Index(offset, jpeg.length));
        if (firstTimestamp < 0) firstTimestamp = timestampMillis;
        lastTimestamp = Math.max(lastTimestamp, timestampMillis);
        return true;
    }

    public synchronized boolean isStopped() { return stopped; }
    public synchronized int frameCount() { return index.size(); }

    private void writeHeader() throws IOException {
        fourcc("RIFF"); riffSizeOffset = file.getFilePointer(); u32(0); fourcc("AVI ");
        fourcc("LIST"); long hdrlSize = file.getFilePointer(); u32(0); long hdrlStart = file.getFilePointer(); fourcc("hdrl");
        fourcc("avih"); u32(56); u32(40000); u32(0); u32(0x10); u32(0); u32(0); u32(1); u32(0); u32(0); u32(0); u32(0); u32(0); u32(0); u32(0); u32(0);
        fourcc("LIST"); long strlSize = file.getFilePointer(); u32(0); long strlStart = file.getFilePointer(); fourcc("strl");
        fourcc("strh"); u32(56); fourcc("vids"); fourcc("MJPG"); u32(0); u16(0); u16(0); u32(0); u32(1); u32(25); u32(0); u32(0); u32(0); u32(0xffffffffL); u32(0); u16(0); u16(0); u16(0); u16(0);
        fourcc("strf"); u32(40); u32(40); u32(0); u32(0); u16(1); u16(24); fourcc("MJPG"); u32(0); u32(0); u32(0); u32(0); u32(0);
        patch32(strlSize, file.getFilePointer() - strlStart); patch32(hdrlSize, file.getFilePointer() - hdrlStart);
        fourcc("LIST"); moviSizeOffset = file.getFilePointer(); u32(0); fourcc("movi"); moviDataOffset = file.getFilePointer();
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        long endMovi = file.getFilePointer();
        patch32(moviSizeOffset, endMovi - (moviSizeOffset + 4));
        fourcc("idx1"); u32((long) index.size() * 16);
        for (Index e : index) { fourcc("00dc"); u32(0x10); u32(e.offset); u32(e.size); }
        long end = file.getFilePointer();
        long duration = index.size() < 2 ? 0 : Math.max(1, lastTimestamp - firstTimestamp);
        long rate = duration == 0 ? 25 : Math.max(1, Math.round((index.size() - 1) * 1000.0 / duration));
        patch32(HEADER_RATE_OFFSET, 1000000 / rate);
        patch32(STREAM_RATE_OFFSET, rate);
        patch32(140, index.size()); // dwLength dans strh
        patch32(48, index.size()); // dwTotalFrames dans avih
        patch32(riffSizeOffset, end - 8);
        file.getFD().sync();
        file.close();
    }

    private void ensureOpen() throws IOException { if (closed) throw new IOException(Messages.t("media.avi.closed")); }
    private void fourcc(String s) throws IOException { file.write(s.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
    private void u16(long n) throws IOException { file.write((int)n); file.write((int)(n >>> 8)); }
    private void u32(long n) throws IOException { for (int i=0;i<4;i++) file.write((int)(n >>> (8*i))); }
    private void patch32(long at, long n) throws IOException { long p=file.getFilePointer(); file.seek(at); u32(n); file.seek(p); }
    private static final class Index { final long offset; final int size; Index(long o,int s){offset=o;size=s;} }
}
