package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Session simulée : un gestionnaire renvoie le XML RIBCL (ou lève) selon le bloc reçu. Aucun réseau. */
final class FakeSession implements IloSession {
    interface Handler {
        String respond(String block) throws IOException;
    }

    interface Mount {
        VirtualCd apply(ImageSource image, VirtualCd.Listener listener) throws IOException;
    }

    static final String HEAD = "<?xml version=\"1.0\"?><RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0000\" "
            + "MESSAGE='No error'/>";
    static final String UNSUPPORTED = "<?xml version=\"1.0\"?><RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x003C\" "
            + "MESSAGE='Feature not supported.'/></RIBCL>";

    final IloServer server;
    final Handler handler;
    final List<String> sent = new ArrayList<>();
    Mount mount = (image, listener) -> { throw new UnsupportedOperationException(); };
    boolean closed;

    FakeSession(IloServer server, Handler handler) {
        this.server = server;
        this.handler = handler;
    }

    static String ok(String inner) {
        return HEAD + inner + "</RIBCL>";
    }

    @Override
    public IloServer server() {
        return server;
    }

    @Override
    public Generation generation() {
        return server.generation;
    }

    @Override
    public RibclResult ribcl(String block) throws IOException {
        sent.add(block);
        return RibclResult.parse(handler.respond(block));
    }

    @Override
    public String webGet(String path) {
        throw new UnsupportedOperationException();
    }

    @Override
    public VirtualCd mountVirtualCd(ImageSource img, VirtualCd.Listener l) throws IOException {
        return mount.apply(img, l);
    }

    @Override
    public ConsoleSession openConsole(FrameSink sink, ConsoleMode mode) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void close() {
        closed = true;
    }
}
