package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.vmedia.ChannelImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import eu.lerenard.ilo.core.vmedia.lo100.Lo100VirtualMedia;
import eu.lerenard.ilo.core.vmedia.lo100.TestIso;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Média virtuel du LO100 : monte une mini-ISO générée dans le dossier temporaire, laisse le BMC la lire, puis la
 * démonte. Seule écriture faite sur le serveur : ce montage et ce démontage ; aucune commande d'alimentation,
 * de réinitialisation ni de configuration n'existe dans ce chemin de code (messages Mahogany 153 et 154 seulement).
 * Nécessite {@code ILO_LIVE=1}, {@code LO100_HOST}, {@code LO100_USER}, {@code LO100_PASSWORD}.
 */
public class LiveLo100MediaTest {
    private static final int ISO_BYTES = 2 * 1024 * 1024;
    private static final long READ_WAIT_MS = 30_000;

    private static String host;
    private static String user;
    private static String password;

    @BeforeClass
    public static void gate() {
        Assume.assumeTrue("ILO_LIVE != 1 : tests en direct ignorés", LiveSupport.enabled());
        Assume.assumeTrue("LO100_LIVE_MEDIA != 1 : montage réel ignoré",
                "1".equals(System.getenv("LO100_LIVE_MEDIA")));
        host = env("LO100_HOST");
        user = env("LO100_USER");
        password = env("LO100_PASSWORD");
        Assume.assumeTrue("LO100_HOST / LO100_USER / LO100_PASSWORD non définis",
                host != null && user != null && password != null);
    }

    private static String env(String name) {
        String v = System.getenv(name);
        return v == null || v.isEmpty() ? null : v;
    }

    private static IloSessionContext context() {
        return new IloSessionContext() {
            @Override
            public String host() {
                return host;
            }

            @Override
            public String user() {
                return user;
            }

            @Override
            public String password() {
                return password;
            }

            @Override
            public Generation generation() {
                return Generation.LO100;
            }

            @Override
            public CertificatePin pin() {
                return CertificatePin.trustOnce();
            }

            @Override
            public Socket openTcp(int port, int timeoutMs) throws IOException {
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress(host, port), timeoutMs);
                    s.setSoTimeout(timeoutMs);
                    s.setTcpNoDelay(true);
                } catch (IOException e) {
                    s.close();
                    throw e;
                }
                return s;
            }

            @Override
            public Socket openTls(int port, int timeoutMs) throws IOException {
                throw new IOException("Le LO100 n'a pas de TLS");
            }

            @Override
            public HttpWire.Opener httpsOpener() {
                return () -> openTls(443, 1000);
            }

            @Override
            public WebSession newWebSession() {
                return new Lo100Web(() -> openTcp(80, 20_000), host, user, password);
            }
        };
    }

    @Test
    public void mountsAGeneratedIsoLetsTheBmcReadItAndUnmounts() throws Exception {
        Path iso = Files.createTempFile("ilo-renard-lo100-", ".iso");
        try {
            TestIso.write(iso, ISO_BYTES);
            List<String> events = new CopyOnWriteArrayList<>();
            VirtualCd.Listener l = new VirtualCd.Listener() {
                @Override
                public void onConnected() {
                    events.add("connected");
                }

                @Override
                public void onProgress(long bytesRead) {
                    // compteur lu directement sur le média
                }

                @Override
                public void onClosed(String reasonOrNull) {
                    events.add("closed:" + reasonOrNull);
                }
            };
            FileChannel ch = FileChannel.open(iso, StandardOpenOption.READ);
            Lo100VirtualMedia m = Lo100VirtualMedia.mount(context(), new ChannelImageSource(ch),
                    "ilo-renard-test.iso", Lo100VirtualMedia.DEFAULT_PORT, l,
                    line -> System.out.println("LO100 média : " + line));
            try {
                assertTrue(m.isOpen());
                assertTrue("état « connecté » du BMC", events.contains("connected"));
                System.out.println("LO100 média : monté, écoute sur le port " + m.listenPort());
                long deadline = System.currentTimeMillis() + READ_WAIT_MS;
                while (m.bytesRead() == 0 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(250);
                }
                System.out.println("LO100 média : " + m.commands() + " commandes SCSI, " + m.bytesRead() / 2048
                        + " secteurs servis");
                // état du protocole : « connecté » + au moins une commande SCSI du BMC ; les secteurs servis dépendent
                // de ce que l'hôte lit sur le CD (affichés ci-dessus)
                assertTrue("le BMC n'a émis aucune commande SCSI en " + READ_WAIT_MS / 1000 + " s", m.commands() > 0);
                assertNotNull(m);
            } finally {
                m.close();
            }
            assertFalse(m.isOpen());
            assertEquals(1, events.stream().filter(e -> e.startsWith("closed:")).count());
            assertTrue(events.contains("closed:null"));
        } finally {
            Files.deleteIfExists(iso);
        }
    }
}
