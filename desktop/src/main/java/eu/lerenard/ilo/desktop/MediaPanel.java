package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.model.CommandFailedException;
import eu.lerenard.ilo.core.model.VmStatus;
import eu.lerenard.ilo.core.vmedia.TransferRate;
import eu.lerenard.ilo.core.vmedia.VmediaCommands;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

/** Montage temporaire d'une ISO locale, et état RIBCL des lecteurs sur iLO 2 et iLO 3. */
final class MediaPanel implements DashboardPanel {
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(?i)^(https?://[^/:@]+):[^@/]*@");
    private final ServerContext ctx;
    private final ServerBackend backend;
    private final KeyValuePanel kv = new KeyValuePanel();
    private final JPanel root = new JPanel(new BorderLayout());
    private final JButton mount = new JButton(I18n.t("pa.media.mount"));
    private final JButton eject = new JButton(I18n.t("pa.media.eject"));
    private final JButton refresh = new JButton(I18n.t("pa.media.refresh"));
    private final JLabel localStatus = new JLabel(I18n.t("pa.media.none"));
    private final JLabel readerStatus = new JLabel(" ");
    private final Timer progress = new Timer(250, e -> showProgress());
    private final boolean lo100;
    private Attempt attempt;
    private boolean ejecting;
    private boolean disposed;

    private final class Attempt implements VirtualCd.Listener {
        final String filename;
        VirtualCd cd;
        boolean ended;
        String endReason;
        volatile long bytes;
        final long total;
        final TransferRate rate = new TransferRate();
        String displayedText;

        Attempt(String filename, long total) {
            this.filename = filename;
            this.total = total;
        }

        @Override public void onConnected() { }
        @Override public void onProgress(long bytesRead) { bytes = bytesRead; }
        @Override public void onClosed(String reason) {
            Ui.edt(() -> {
                if (disposed || attempt != this || ejecting) return;
                ended = true;
                endReason = reason;
                if (cd != null) showDisconnected(this);
            });
        }
    }

    MediaPanel(ServerContext ctx, ServerBackend backend) {
        this.ctx = ctx;
        this.backend = backend;
        lo100 = ctx.generation() == Generation.LO100;
        JPanel header = new JPanel(new BorderLayout());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        mount.addActionListener(e -> chooseIso());
        eject.addActionListener(e -> requestEject());
        eject.setEnabled(false);
        bar.add(mount);
        bar.add(eject);
        bar.add(new JLabel(I18n.t("pa.media.local_readonly")));
        header.add(bar, BorderLayout.NORTH);
        header.add(Ui.padded(localStatus, 6), BorderLayout.CENTER);
        if (lo100) {
            header.add(Ui.padded(new JLabel(I18n.t("pa.media.lo100_note")), 6), BorderLayout.SOUTH);
        } else {
            JPanel readers = new JPanel(new FlowLayout(FlowLayout.LEFT));
            refresh.addActionListener(e -> load());
            readers.add(refresh);
            readers.add(new JLabel(I18n.t("pa.media.url_note")));
            JPanel summary = new JPanel(new BorderLayout());
            summary.add(readers, BorderLayout.NORTH);
            summary.add(Ui.padded(readerStatus, 6), BorderLayout.SOUTH);
            header.add(summary, BorderLayout.SOUTH);
            root.add(new JScrollPane(kv), BorderLayout.CENTER);
        }
        root.add(header, BorderLayout.NORTH);
    }

    private void chooseIso() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.t("pa.media.choose"));
        chooser.setFileFilter(new FileNameExtensionFilter(I18n.f("Images ISO (*.iso)"), "iso"));
        if (chooser.showOpenDialog(ctx.dialogParent()) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        Attempt next = new Attempt(file.getFileName().toString(), file.toFile().length());
        String action = I18n.t("pa.media.mount_action", next.filename)
                + (lo100 ? "\n" + I18n.t("pa.media.bmc_note") : "");
        if (!ConfirmDialog.confirmOnce(ctx.dialogParent(), ctx.serverName(), action) || disposed) return;
        attempt = next;
        mount.setEnabled(false);
        localStatus.setText(I18n.t("pa.media.mounting", next.filename));
        backend.mountIso(file, next, cd -> Ui.edt(() -> {
            if (disposed) return;
            next.cd = cd;
            if (next.ended) showDisconnected(next);
            else {
                eject.setEnabled(true);
                showProgress();
                progress.start();
            }
        }), failure -> Ui.edt(() -> showFailure("Montage impossible", failure)));
    }

    private void requestEject() {
        Attempt current = attempt;
        if (!ConfirmDialog.confirmOnce(ctx.dialogParent(), ctx.serverName(),
                I18n.t("pa.media.eject_action", current.filename)) || disposed || attempt != current) return;
        ejecting = true;
        eject.setEnabled(false);
        progress.stop();
        localStatus.setText(I18n.t("pa.media.ejecting", current.filename));
        backend.ejectIso(() -> Ui.edt(() -> {
            if (!disposed) resetLocal(I18n.t("pa.media.ejected"));
        }), failure -> Ui.edt(() -> {
            if (disposed) return;
            if (current.cd.isOpen()) {
                ejecting = false;
                eject.setEnabled(true);
                progress.start();
                localStatus.setText(I18n.t("pa.media.eject_failed", Errors.describe(failure)));
                ctx.fail(failure);
            } else showFailure("Éjection impossible", failure);
        }));
    }

    private void showProgress() {
        Attempt current = attempt;
        long bytes = current.bytes;
        current.rate.add(System.nanoTime() / 1_000_000, bytes);
        String text = I18n.t("pa.media.progress", current.filename, size(bytes));
        if (current.total > 0) {
            text += " " + I18n.t("pa.media.progress_total", size(current.total),
                    String.valueOf(Math.min(100, bytes * 100 / current.total)));
        }
        text += " — " + I18n.t("pa.media.rate", TransferRate.format(current.rate.bytesPerSecond()));
        if (!text.equals(current.displayedText)) {
            current.displayedText = text;
            localStatus.setText(text);
        }
    }

    private static String size(long bytes) {
        return I18n.t(bytes >= 1L << 30 ? "pa.media.gb" : "pa.media.mb",
                bytes >= 1L << 30 ? bytes / (double) (1L << 30) : bytes / (double) (1L << 20));
    }

    private void showDisconnected(Attempt current) {
        resetLocal(current.endReason == null ? I18n.t("pa.media.disconnected")
                : I18n.t("pa.media.disconnected_reason", current.endReason));
        if (current.endReason != null && current.cd != null) showDiagnostics(current);
    }

    /** Coupure inattendue : détails copiables (raison et dernières commandes SCSI) pour un signalement. */
    private void showDiagnostics(Attempt current) {
        javax.swing.JTextArea area = new javax.swing.JTextArea(
                I18n.t("pa.media.diagnostics_reason", current.endReason) + "\n"
                        + I18n.t("pa.media.diagnostics_image", current.filename, size(current.total)) + "\n"
                        + current.cd.diagnostics(), 16, 64);
        area.setEditable(false);
        area.setCaretPosition(0);
        javax.swing.JOptionPane.showMessageDialog(ctx.dialogParent(), new JScrollPane(area),
                I18n.t("pa.media.diagnostics_title"), javax.swing.JOptionPane.WARNING_MESSAGE);
    }

    private void showFailure(String label, Throwable failure) {
        if (!disposed) {
            resetLocal(I18n.t(label.equals("Montage impossible") ? "pa.media.mount_failed" : "pa.media.eject_impossible")
                    + " : " + Errors.describe(failure));
            ctx.fail(failure);
        }
    }

    private void resetLocal(String message) {
        progress.stop();
        attempt = null;
        ejecting = false;
        mount.setEnabled(true);
        eject.setEnabled(false);
        localStatus.setText(message);
    }

    void dispose() {
        disposed = true;
        progress.stop();
    }

    @Override public JComponent component() { return root; }

    @Override
    public void load() {
        if (lo100 || !refresh.isEnabled()) return;
        refresh.setEnabled(false);
        readerStatus.setText(I18n.t("pa.media.loading"));
        ctx.io(s -> {
            List<VmStatus> out = new ArrayList<>();
            for (String dev : new String[] {"CDROM", "FLOPPY"}) {
                try { out.add(VmStatus.parse(s.ribcl(VmediaCommands.status(dev)))); }
                catch (CommandFailedException e) { if (!e.isUnsupported()) throw e; }
            }
            return out;
        }, statuses -> {
            if (!disposed) {
                show(statuses);
                refresh.setEnabled(true);
                readerStatus.setText(" ");
            }
        }, failure -> {
            if (!disposed) {
                refresh.setEnabled(true);
                readerStatus.setText(I18n.t("pa.media.read_failed", Errors.describe(failure)));
                ctx.fail(failure);
            }
        });
    }

    private void show(List<VmStatus> list) {
        kv.clear();
        if (list.isEmpty()) {
            kv.title(I18n.t("pa.media.virtual_media"));
            kv.add(I18n.t("pa.media.status"), I18n.t("pa.media.unsupported"));
        }
        for (VmStatus v : list) {
            kv.title(I18n.t("FLOPPY".equalsIgnoreCase(v.device()) ? "pa.media.floppy" : "pa.media.cdrom"));
            kv.add(I18n.t("pa.media.image"), v.imageInserted() ? I18n.t("pa.media.inserted") : I18n.t("pa.media.empty"),
                    v.imageInserted() ? Ui.OK : null);
            if (!v.imageUrl().isEmpty()) kv.add(I18n.t("pa.media.url"), hidePassword(v.imageUrl()));
            kv.add(I18n.t("pa.media.console_client"), v.appletConnected()
                    ? I18n.t("pa.media.yes") : I18n.t("pa.media.no"));
            kv.add(I18n.t("pa.media.boot_option"), v.bootOption());
            if ("FLOPPY".equalsIgnoreCase(v.device())) {
                kv.add(I18n.t("pa.media.write_protected"), v.writeProtected()
                        ? I18n.t("pa.media.yes") : I18n.t("pa.media.no"));
            }
        }
        kv.done();
    }

    /** Masque le mot de passe d'une URL {@code http://utilisateur:mot-de-passe@hôte/…}. */
    static String hidePassword(String url) {
        return URL_CREDENTIALS.matcher(url).replaceFirst("$1:•••@");
    }
}
