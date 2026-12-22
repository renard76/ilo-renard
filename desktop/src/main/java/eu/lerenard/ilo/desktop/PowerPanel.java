package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAccess;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAction;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.EnumMap;
import java.util.List;
import javax.swing.JButton;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;

/** Alimentation : état, consommation (watts) avec historique, actions confirmées en deux temps. */
final class PowerPanel implements DashboardPanel {
    private final ServerContext ctx;
    private final JPanel root = new JPanel(new BorderLayout(8, 8));
    private final JLabel state = new JLabel(I18n.f("État : —"));
    private final JLabel stats = new JLabel(" ");
    private final WattChart chart = new WattChart();

    PowerPanel(ServerContext ctx) {
        this.ctx = ctx;
        JPanel top = new JPanel(new BorderLayout());
        state.setFont(state.getFont().deriveFont(java.awt.Font.BOLD, 16f));
        top.add(Ui.padded(state, 6), BorderLayout.NORTH);
        top.add(Ui.padded(stats, 6), BorderLayout.SOUTH);
        root.add(top, BorderLayout.NORTH);
        root.add(chart, BorderLayout.CENTER);
        root.add(actions(), BorderLayout.SOUTH);
    }

    private JComponent actions() {
        if (!ctx.generation().isIlo()) {
            return new Lo100Actions().component;
        }
        JPanel box = new JPanel(new BorderLayout());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        for (PowerActions.Action a : PowerActions.forGeneration(ctx.generation())) {
            JButton b = new JButton(a.label);
            b.setToolTipText(a.description);
            b.addActionListener(e -> run(a));
            buttons.add(b);
        }
        box.add(Ui.padded(new JLabel("<html><b>Actions d'alimentation</b> — chaque action demande deux "
                + "confirmations.</html>"), 6), BorderLayout.NORTH);
        box.add(buttons, BorderLayout.CENTER);
        return box;
    }

    private void run(PowerActions.Action a) {
        if (!ConfirmDialog.confirmTwice(ctx.dialogParent(), ctx.serverName(), a.label + " — " + a.description)) {
            return;
        }
        String block = a.block();
        ctx.status(I18n.f("Envoi de « {0} »…", a.label));
        ctx.io(s -> s.ribcl(block), (RibclResult r) -> {
            RibclResult.Status err = r.error();
            if (err != null) {
                JOptionPane.showMessageDialog(ctx.dialogParent(), I18n.f("L'iLO a refusé la commande : {0} {1}", err.code, err.message), ctx.serverName(), JOptionPane.ERROR_MESSAGE);
                ctx.status(I18n.f("Commande refusée : {0}", err.message));
            } else {
                ctx.status(I18n.f("« {0} » envoyé.", a.label));
                ctx.refresh();
            }
        }, ctx::fail);
    }

    private final class Lo100Actions {
        private final JPanel component = new JPanel(new BorderLayout());
        private final JComboBox<PowerAccess> modes = new JComboBox<>(new PowerAccess[]{
                PowerAccess.READ_ONLY, PowerAccess.POWER_ON_ONLY, PowerAccess.POWER_CONTROL
        });
        private final EnumMap<PowerAction, JButton> buttons = new EnumMap<>(PowerAction.class);
        private final JLabel result = new JLabel(I18n.f("L'accès aux commandes est limité à cette fenêtre."));
        private boolean busy;

        Lo100Actions() {
            modes.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value,
                        int index, boolean selected, boolean focus) {
                    String label = value instanceof PowerAccess access ? switch (access) {
                        case READ_ONLY -> I18n.f("Lecture seule");
                        case POWER_ON_ONLY -> I18n.f("Allumage seul");
                        case POWER_CONTROL -> I18n.f("Commandes d'alimentation (temporaires)");
                    } : "";
                    return super.getListCellRendererComponent(list, label, index, selected, focus);
                }
            });
            modes.getAccessibleContext().setAccessibleName(I18n.f("Accès à l'alimentation LO100"));
            JPanel modeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
            JLabel modeLabel = new JLabel(I18n.f("Accès LO100 :"));
            modeLabel.setLabelFor(modes);
            modeRow.add(modeLabel);
            modeRow.add(modes);
            component.add(modeRow, BorderLayout.NORTH);

            JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
            add(actions, PowerAction.POWER_UP, I18n.f("Démarrer"), I18n.f("Mettre le serveur sous tension."));
            add(actions, PowerAction.SOFT_SHUTDOWN, I18n.f("Arrêt ACPI"),
                    I18n.f("Demander un arrêt propre. L'arrêt dépend de la prise en charge par le système d'exploitation."));
            add(actions, PowerAction.POWER_DOWN, I18n.f("Coupure forcée"),
                    I18n.f("Couper immédiatement l'alimentation, sans arrêt propre. Risque de perte de données."));
            component.add(actions, BorderLayout.CENTER);
            component.add(Ui.padded(result, 6), BorderLayout.SOUTH);
            modes.addActionListener(e -> updateEnabled());
            updateEnabled();
        }

        private void add(JPanel row, PowerAction action, String label, String description) {
            JButton button = new JButton(label);
            button.setToolTipText(description);
            button.addActionListener(e -> run(action, label, description));
            buttons.put(action, button);
            row.add(button);
        }

        private PowerAccess access() {
            return (PowerAccess) modes.getSelectedItem();
        }

        private void updateEnabled() {
            modes.setEnabled(!busy);
            PowerAccess selected = access();
            buttons.forEach((action, button) -> button.setEnabled(!busy && selected.allows(action)));
        }

        private void setBusy(boolean value) {
            busy = value;
            updateEnabled();
        }

        private void run(PowerAction action, String label, String description) {
            PowerAccess selected = access();
            if (busy || !selected.allows(action)) {
                return;
            }
            setBusy(true);
            if (!ConfirmDialog.confirmTwice(ctx.dialogParent(), ctx.serverName(), label + " — " + description)) {
                setBusy(false);
                return;
            }
            result.setText(I18n.f("Envoi de l'ordre « {0} »…", label));
            ctx.direct(server -> {
                Lo100Status.controlPower(server, selected, action);
                return null;
            }, ignored -> {
                result.setText(I18n.f("Ordre « {0} » envoyé. Seule l'actualisation indique l'état du serveur.", label));
                setBusy(false);
                ctx.refresh();
            }, error -> {
                result.setText(I18n.f("L'envoi de l'ordre « {0} » n'a pas été confirmé.", label));
                setBusy(false);
                ctx.fail(error);
            });
        }
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void onSnapshot(Snapshot s) {
        String p = OverviewPanel.powerText(s);
        state.setText(I18n.f("État : {0}   ·   Consommation : {1}", p == null ? "—" : p, OverviewPanel.wattsText(s) == null ? "—" : OverviewPanel.wattsText(s)));
        List<PowerHistory.Sample> h = ctx.history();
        chart.setSamples(h);
        if (h.isEmpty()) {
            stats.setText(" ");
            return;
        }
        int min = Integer.MAX_VALUE;
        int max = 0;
        long sum = 0;
        for (PowerHistory.Sample x : h) {
            min = Math.min(min, x.watts);
            max = Math.max(max, x.watts);
            sum += x.watts;
        }
        stats.setText(I18n.f("Historique de cette session ({0} mesures) : min {1} W · moyenne {2} W · max {3} W", h.size(), min, sum / h.size(), max)
                + (s.readings != null && s.readings.averageWatts() != null
                        ? I18n.f("   |   iLO : moyenne {0} W, max {1} W", s.readings.averageWatts(), s.readings.maximumWatts())
                        : ""));
    }
}
