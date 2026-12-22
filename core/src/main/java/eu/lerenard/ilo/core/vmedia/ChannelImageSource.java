package eu.lerenard.ilo.core.vmedia;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Image lue depuis un {@link FileChannel} (fichier local, ou descripteur Android ouvert via
 * {@code new FileInputStream(pfd.getFileDescriptor()).getChannel()}). Les lectures positionnées ne modifient pas
 * la position du canal.
 */
public final class ChannelImageSource implements ImageSource {
    private final FileChannel channel;
    private final long length;

    public ChannelImageSource(FileChannel channel) throws IOException {
        this.channel = channel;
        this.length = channel.size();
    }

    @Override
    public long length() {
        return length;
    }

    @Override
    public int read(long pos, byte[] b, int off, int len) throws IOException {
        if (pos < 0 || pos >= length) {
            return -1;
        }
        return channel.read(ByteBuffer.wrap(b, off, len), pos);
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
