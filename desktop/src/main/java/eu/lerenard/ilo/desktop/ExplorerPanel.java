package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.catalog.Catalog;
import eu.lerenard.ilo.core.catalog.CatalogCommand;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.awt.BorderLayout;
import java.awt.Font;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Explorateur RIBCL : l'utilisateur saisit un bloc ({@code <SERVER_INFO MODE="read">…}), l'application l'enveloppe avec
 * les identifiants du profil, l'envoie et affiche les réponses. Toute commande qui modifie l'état passe par la
 * confirmation à deux temps.
 */
final class ExplorerPanel implements DashboardPanel {
    private static final Pattern WRITE_MODE = Pattern.compile("MODE\\s*=\\s*[\"']\\s*write\\s*[\"']",
            Pattern.CASE_INSENSITIVE);
    /** Commandes qui modifient l'état même hors {@code MODE="write"} (garde supplémentaire). */
    private static final Pattern MUTATING = Pattern.compile(
            "<\\s*(SET_|MOD_|ADD_|DELETE_|CLEAR_|RESET_|FACTORY_|PRESS_|HOLD_|COLD_|WARM_|INSERT_|EJECT_|UPDATE_"
                    + "|IMPORT_|FIPS_ENABLE|UID_CONTROL|LICENSE|CERTIFICATE_SIGNING|HOTKEY_CONFIG|COMPUTER_LOCK"
                    + "|SERVER_AUTO_PWR)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ENVELOPE = Pattern.compile(
            "<\\?xml[^>]*\\?>|</?\\s*RIBCL\\b[^>]*>|</?\\s*LOGIN\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private final ServerContext ctx;
    private final JTextArea input = new JTextArea(8, 60);
    private final JTextArea output = new JTextArea(14, 60);
    private final JPanel root = new JPanel(new BorderLayout(6, 6));
    private final List<String[]> examples;

    ExplorerPanel(ServerContext ctx) {
        this.ctx = ctx;
        this.examples = readExamples(ctx);
        JComboBox<String> combo = new JComboBox<>();
        combo.addItem(I18n.f("Exemples de lectures du catalogue…"));
        for (String[] e : examples) {
            combo.addItem(e[0]);
        }
        combo.addActionListener(e -> {
            int i = combo.getSelectedIndex();
            if (i > 0) {
                input.setText(examples.get(i - 1)[1]);
            }
        });
        JButton send = new JButton(I18n.f("Envoyer"));
        send.addActionListener(e -> send());
        JPanel top = new JPanel(new BorderLayout(6, 6));
        top.add(combo, BorderLayout.NORTH);
        input.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        output.setEditable(false);
        top.add(new JScrollPane(input), BorderLayout.CENTER);
        JPanel sendRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        sendRow.add(send);
        sendRow.add(new JLabel(I18n.f("Les identifiants du profil sont ajoutés ; toute écriture demande deux confirmations.")));
        top.add(sendRow, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, new JScrollPane(output));
        split.setResizeWeight(0.4);
        root.add(split, BorderLayout.CENTER);
    }

    private static List<String[]> readExamples(ServerContext ctx) {
        List<String[]> out = new ArrayList<>();
        for (CatalogCommand c : Catalog.load().forGeneration(ctx.generation())) {
            if (c.isWrite()) {
                continue;
            }
            try {
                out.add(new String[] {c.name() + " — " + c.titleFr(), c.buildBlock(Collections.emptyMap())});
            } catch (IllegalArgumentException needsValues) {
                // commande de lecture qui exige un champ (ex. GET_VM_STATUS DEVICE) : non proposée en exemple
            }
        }
        return out;
    }

    @Override
    public JComponent component() {
        return root;
    }

    /** Retire une enveloppe RIBCL/LOGIN saisie : les identifiants sont ceux du profil. */
    static String stripEnvelope(String text) {
        return ENVELOPE.matcher(text).replaceAll("").trim();
    }

    /** Vrai si le bloc modifie l'état du serveur ou de l'iLO. */
    static boolean isMutating(String block) {
        return WRITE_MODE.matcher(block).find() || MUTATING.matcher(block).find();
    }

    private void send() {
        String block = stripEnvelope(input.getText());
        if (block.isEmpty()) {
            output.setText("Saisir un bloc RIBCL, par exemple <SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
            return;
        }
        if (isMutating(block) && !ConfirmDialog.confirmTwice(ctx.dialogParent(), ctx.serverName(),
                I18n.f("Commande RIBCL qui modifie l'état :\n{0}", abbreviate(block)))) {
            return;
        }
        output.setText(I18n.f("Envoi…"));
        ctx.io(s -> s.ribcl(block), r -> output.setText(render(r)), e -> {
            output.setText(I18n.f("Erreur : {0}", Errors.describe(e)));
            ctx.fail(e);
        });
    }

    private static String abbreviate(String s) {
        return s.length() <= 400 ? s : s.substring(0, 400) + "…";
    }

    /** Statuts puis données de la réponse. */
    static String render(RibclResult r) {
        StringBuilder b = new StringBuilder();
        boolean zeroShown = false;
        for (RibclResult.Status st : r.statuses()) {
            if (st.isZero()) {
                if (!zeroShown) { // l'iLO 2 répète un statut nul par bloc
                    b.append(I18n.f("Statut {0} : {1}", st.code, st.message)).append('\n');
                    zeroShown = true;
                }
            } else {
                b.append("ERREUR ").append(st.code).append(" : ").append(st.message);
                if ("0x0001".equalsIgnoreCase(st.code) || "0x003C".equalsIgnoreCase(st.code)) {
                    b.append("  (non pris en charge par cette iLO)");
                }
                b.append('\n');
            }
        }
        String dump = dump(r.data());
        if (!dump.isEmpty()) {
            b.append('\n').append(dump);
        }
        return b.toString();
    }

    static String dump(Element data) {
        StringBuilder out = new StringBuilder();
        try {
            Transformer t = TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            t.setOutputProperty(OutputKeys.INDENT, "yes");
            t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            for (Node n = data.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                StringWriter w = new StringWriter();
                t.transform(new DOMSource(n), new StreamResult(w));
                out.append(w.toString().trim()).append('\n');
            }
        } catch (javax.xml.transform.TransformerException e) {
            return I18n.f("(réponse non affichable : {0})", e.getMessage());
        }
        return out.toString();
    }
}
