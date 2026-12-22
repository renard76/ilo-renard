package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.kvm.ConsoleFactory;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.HttpRibclTransport;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.ribcl.RawRibclTransport;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.ribcl.RibclTransport;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.vmedia.Ilo2VirtualCdFactory;
import eu.lerenard.ilo.core.vmedia.Ilo3VirtualCdFactory;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import eu.lerenard.ilo.core.vmedia.lo100.Lo100VirtualMedia;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;

/**
 * Session vers un iLO. Chaque appel RIBCL ouvre sa propre connexion TLS (le certificat est donc vérifié
 * par l'épinglage à chaque fois) ; la session web n'est ouverte qu'à la première lecture {@code webGet}.
 */
final class IloSessionImpl implements IloSession {
    static final String ILO2_CONSOLE = "eu.lerenard.ilo.core.kvm.ilo2.Ilo2Console";
    static final String ILO3_CONSOLE = "eu.lerenard.ilo.core.kvm.ilo3.Ilo3Console";
    static final String LO100_CONSOLE = "eu.lerenard.ilo.core.kvm.lo100.Lo100Console";

    private final IloServer server;
    private final IloContext ctx;
    private final RibclClient ribcl;
    private WebSession web;
    private boolean closed;

    IloSessionImpl(IloServer server, IloContext ctx) {
        this.server = server;
        this.ctx = ctx;
        if (ctx.generation() == Generation.LO100) {
            this.ribcl = null;
        } else {
            HttpWire.Opener opener = ctx.httpsOpener();
            RibclTransport transport = ctx.generation() == Generation.ILO2
                    ? new RawRibclTransport(opener)
                    : new HttpRibclTransport(opener, server.host);
            this.ribcl = new RibclClient(transport, server.user, server.password);
        }
    }

    @Override
    public IloServer server() {
        return server;
    }

    @Override
    public Generation generation() {
        return ctx.generation();
    }

    @Override
    public RibclResult ribcl(String block) throws IOException {
        checkOpen();
        if (ribcl == null) {
            throw new IloException("Le LO100 ne prend pas en charge RIBCL");
        }
        try {
            return ribcl.call(block);
        } catch (IOException e) {
            throw unwrapPin(e);
        }
    }

    @Override
    public synchronized String webGet(String path) throws IOException {
        checkOpen();
        try {
            HttpWire.Response r = webSession().get(path);
            if (r.status == 403 || r.status == 401) {
                // session expirée côté iLO : une seule reconnexion
                closeWeb();
                r = webSession().get(path);
            }
            if (r.status < 200 || r.status > 299) {
                throw new IloException("HTTP " + r.status + " sur " + path);
            }
            return r.text();
        } catch (IOException e) {
            throw unwrapPin(e);
        }
    }

    /**
     * Ouvre la console. La session web propre à cette session est d'abord fermée : l'iLO 2 n'accepte qu'une
     * session web à la fois et la console ouvre la sienne ({@link IloSessionContext#newWebSession()}).
     */
    @Override
    public synchronized ConsoleSession openConsole(FrameSink sink, ConsoleMode mode) throws IOException {
        checkOpen();
        ConsoleFactory factory = loadFactory(consoleClass(ctx.generation()));
        closeWeb();
        try {
            return factory.open(ctx, sink, mode);
        } catch (IOException e) {
            throw unwrapPin(e);
        }
    }

    @Override
    public synchronized VirtualCd mountVirtualCd(ImageSource img, VirtualCd.Listener l) throws IOException {
        checkOpen();
        closeWeb();
        try {
            return switch (ctx.generation()) {
                case ILO2 -> new Ilo2VirtualCdFactory().mount(ctx, img, l);
                case ILO3 -> new Ilo3VirtualCdFactory().mount(ctx, img, l);
                case LO100 -> Lo100VirtualMedia.mount(ctx, img, l);
            };
        } catch (IOException e) {
            throw unwrapPin(e);
        }
    }

    private static String consoleClass(Generation g) {
        switch (g) {
            case ILO2:
                return ILO2_CONSOLE;
            case LO100:
                return LO100_CONSOLE;
            default:
                return ILO3_CONSOLE;
        }
    }

    static ConsoleFactory loadFactory(String className) throws IloException {
        try {
            Object o = Class.forName(className).getDeclaredConstructor().newInstance();
            if (!(o instanceof ConsoleFactory)) {
                throw new IloException("console non disponible");
            }
            return (ConsoleFactory) o;
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new IloException("console non disponible", e);
        } catch (ReflectiveOperationException e) {
            throw new IloException("console non disponible : " + e, e);
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        closeWeb();
    }

    private void checkOpen() throws IloException {
        if (closed) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.session.closed"));
        }
    }

    private WebSession webSession() throws IOException {
        if (web == null) {
            web = ctx.newWebSession();
        }
        return web;
    }

    private void closeWeb() {
        if (web != null) {
            web.close();
            web = null;
        }
    }

    /** Remonte un refus d'épinglage de certificat tel quel (l'UI le traite à part). */
    private static IOException unwrapPin(IOException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CertificatePin.CertificateMismatchException) {
                return (IOException) t;
            }
        }
        return e;
    }
}
