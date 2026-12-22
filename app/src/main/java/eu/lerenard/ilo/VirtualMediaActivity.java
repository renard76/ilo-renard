package eu.lerenard.ilo;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.vmedia.ChannelImageSource;
import eu.lerenard.ilo.core.vmedia.TransferRate;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.w3c.dom.Element;

/**
 * Média virtuel : état des lecteurs ({@code GET_VM_STATUS}), montage par URL
 * ({@code INSERT_VIRTUAL_MEDIA} + {@code SET_VM_STATUS}) et éjection ({@code EJECT_VIRTUAL_MEDIA}).
 * Monter une image peut faire démarrer le serveur dessus : toute écriture passe par la confirmation à deux
 * temps.
 */
public class VirtualMediaActivity extends SecBaseActivity {

    private static final String[] DEVICES = {"CDROM", "FLOPPY"};
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(?i)^([a-z]+://[^/:@]+):[^@/]*@");

    private static final class Drive {
        String device = "";
        String applet = "";
        String boot = "";
        String writeProtect = "";
        String inserted = "";
        String url = "";
    }

    @Override
    protected int titleRes() {
        return R.string.sec_media;
    }

    @Override
    protected void load() {
        if (isLo100()) {
            if (localMedia == null) {
                addLocalMedia();
            }
        } else {
            run(this::fetch, this::render);
        }
    }

    private boolean isLo100() {
        return server != null && server.generation == Generation.LO100;
    }

    @Override
    protected boolean refreshable() {
        return !isLo100();
    }

    private List<Drive> fetch(IloSession s) throws Exception {
        List<Drive> out = new ArrayList<>();
        for (String dev : DEVICES) {
            RibclResult r = optional(s, "<RIB_INFO MODE=\"read\"><GET_VM_STATUS DEVICE=\"" + dev + "\"/></RIB_INFO>");
            Element e = find(r, "GET_VM_STATUS");
            if (e == null) {
                continue;
            }
            Drive d = new Drive();
            d.device = SecDom.attr(e, "DEVICE").isEmpty() ? dev : SecDom.attr(e, "DEVICE");
            d.applet = SecDom.attr(e, "VM_APPLET");
            d.boot = SecDom.attr(e, "BOOT_OPTION");
            d.writeProtect = SecDom.attr(e, "WRITE_PROTECT");
            d.inserted = SecDom.attr(e, "IMAGE_INSERTED");
            d.url = SecDom.attr(e, "IMAGE_URL");
            out.add(d);
        }
        return out;
    }

    /** Masque le mot de passe d'une URL {@code http://utilisateur:mot-de-passe@hôte/…}. */
    static String hidePassword(String url) {
        return URL_CREDENTIALS.matcher(url).replaceFirst("$1:•••@");
    }

    private String deviceLabel(String device) {
        return getString("FLOPPY".equalsIgnoreCase(device) ? R.string.sec_vm_floppy : R.string.sec_vm_cdrom);
    }

    private void render(List<Drive> drives) {
        content.removeAllViews();
        for (Drive d : drives) {
            LinearLayout c = addCard(deviceLabel(d.device));
            boolean inserted = SecDom.yes(d.inserted);
            c.addView(SecViews.row(this, getString(R.string.sec_vm_image), getString(
                    inserted ? R.string.sec_vm_inserted : R.string.sec_vm_empty), inserted ? SecViews.OK : 0));
            if (!d.url.isEmpty()) {
                c.addView(SecViews.row(this, getString(R.string.sec_vm_url), hidePassword(d.url)));
            }
            c.addView(SecViews.row(this, getString(R.string.sec_vm_applet), d.applet.isEmpty() ? "—" : d.applet));
            c.addView(SecViews.row(this, getString(R.string.sec_vm_boot), d.boot.isEmpty() ? "—" : d.boot));
            if ("FLOPPY".equalsIgnoreCase(d.device)) {
                c.addView(SecViews.row(this, getString(R.string.sec_vm_write_protect),
                        d.writeProtect.isEmpty() ? "—" : d.writeProtect));
            }
            if (inserted) {
                c.addView(SecViews.button(this, getString(R.string.sec_vm_eject),
                        v -> confirmedWrite(getString(R.string.sec_vm_eject_action, deviceLabel(d.device)),
                                write("RIB_INFO", "<EJECT_VIRTUAL_MEDIA DEVICE=\"" + d.device.toUpperCase() + "\"/>"),
                                this::load)));
            }
        }
        if (drives.isEmpty()) {
            showStatus(getString(R.string.sec_err_unsupported), SecViews.NEUTRAL);
        }
        renderUrlMount();
        addLocalMedia();
    }

    private void renderUrlMount() {
        LinearLayout c = addCard(getString(R.string.sec_vm_mount_url));
        c.addView(SecViews.note(this, getString(R.string.sec_vm_mount_url_help)));
        SecForm form = new SecForm(this, c);
        SecForm.Field device = form.choice("DEVICE", getString(R.string.sec_vm_device), "CDROM", DEVICES,
                new String[] {getString(R.string.sec_vm_cdrom), getString(R.string.sec_vm_floppy)});
        SecForm.Field url = form.text("IMAGE_URL", getString(R.string.sec_vm_url), "");
        ((android.widget.EditText) url.input).setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        SecForm.Field boot = form.choice("VM_BOOT_OPTION", getString(R.string.sec_vm_boot), "BOOT_ONCE",
                new String[] {"BOOT_ONCE", "BOOT_ALWAYS", "NO_BOOT"},
                new String[] {getString(R.string.sec_vm_boot_once), getString(R.string.sec_vm_boot_always),
                    getString(R.string.sec_vm_boot_none)});
        SecForm.Field protect = form.bool("VM_WRITE_PROTECT", getString(R.string.sec_vm_write_protect_floppy),
                "Yes");
        c.addView(SecViews.button(this, getString(R.string.sec_vm_mount_button), v -> {
            String dev = form.get(device);
            String u = form.get(url);
            if (!u.toLowerCase().startsWith("http://") && !u.toLowerCase().startsWith("https://")) {
                Toast.makeText(this, R.string.sec_vm_url_invalid, Toast.LENGTH_LONG).show();
                return;
            }
            StringBuilder b = new StringBuilder();
            b.append("<INSERT_VIRTUAL_MEDIA DEVICE=\"").append(dev).append("\" IMAGE_URL=\"")
                    .append(RibclClient.escape(u)).append("\"/>");
            b.append("<SET_VM_STATUS DEVICE=\"").append(dev).append("\"><VM_BOOT_OPTION value=\"")
                    .append(form.get(boot)).append("\"/>");
            if ("FLOPPY".equals(dev)) {
                b.append("<VM_WRITE_PROTECT value=\"").append(SecDom.yes(form.get(protect)) ? "Y" : "N")
                        .append("\"/>");
            }
            b.append("</SET_VM_STATUS>");
            confirmedWrite(getString(R.string.sec_vm_mount_action, deviceLabel(dev), hidePassword(u)),
                    write("RIB_INFO", b.toString()), this::load);
        }));
    }

    // ---------------------------------------------------------------------------------------------
    // Média local du téléphone (iLO 3 et LO100 : CD virtuel servi en lecture seule)

    private static final int REQUEST_PICK_IMAGE = 4201;
    private static final long PROGRESS_INTERVAL_MS = 500;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Uri pickedUri;
    private String pickedName = "";
    private long pickedSize = -1;
    private LocalMount localMount;
    private String localStatus = "";
    private LinearLayout localMedia;
    private TextView localStatusView;

    private void addLocalMedia() {
        localMedia = addCard(getString(R.string.sec_vm_local));
        renderLocalMedia();
    }

    private void renderLocalMedia() {
        if (localMedia == null) {
            return;
        }
        LinearLayout c = localMedia;
        c.removeAllViews();
        if (isIlo2()) {
            c.addView(SecViews.note(this, getString(R.string.sec_vm_local_ilo2)));
            return;
        }
        c.addView(SecViews.note(this, getString(isLo100()
                ? R.string.lo100_media_local_help : R.string.sec_vm_local_help)));
        c.addView(SecViews.row(this, getString(R.string.sec_vm_image), pickedUri == null
                ? getString(R.string.sec_vm_local_none)
                : getString(R.string.sec_vm_local_selected, pickedName, size(pickedSize))));
        localStatusView = SecViews.text(this, localStatus, 13, SecViews.TEXT2, false);
        c.addView(localStatusView);
        if (localMount == null) {
            c.addView(SecViews.button(this, getString(R.string.sec_vm_local_pick), v -> pickImage()));
            if (pickedUri != null) {
                c.addView(SecViews.button(this, getString(R.string.sec_vm_local_mount),
                        v -> ConfirmDialog.show(this, server.name,
                                getString(R.string.sec_vm_local_mount_action, pickedName), this::mountLocal)));
            }
        } else if (localMount.mounted) {
            c.addView(SecViews.button(this, getString(R.string.sec_vm_local_unmount), v -> closeLocalMount()));
        }
    }

    private static String size(long bytes) {
        if (bytes < 0) {
            return "?";
        }
        if (bytes >= 1L << 30) {
            return String.format(Locale.ROOT, "%.2f Go", bytes / (double) (1L << 30));
        }
        return String.format(Locale.ROOT, "%.1f Mo", bytes / (double) (1L << 20));
    }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        startActivityForResult(i, REQUEST_PICK_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_IMAGE || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        pickedUri = data.getData();
        pickedName = pickedUri.getLastPathSegment() == null ? "image" : pickedUri.getLastPathSegment();
        pickedSize = -1;
        try (Cursor q = getContentResolver().query(pickedUri, null, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int n = q.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int s = q.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && !q.isNull(n)) {
                    pickedName = q.getString(n);
                }
                if (s >= 0 && !q.isNull(s)) {
                    pickedSize = q.getLong(s);
                }
            }
        }
        localStatus = "";
        clearStatus();
        renderLocalMedia();
    }

    private void mountLocal() {
        LocalMount mount = new LocalMount(pickedUri, pickedName);
        localMount = mount;
        localStatus = getString(R.string.sec_vm_local_connecting);
        renderLocalMedia();
        run(mount::open, unused -> {
            if (localMount == mount) {
                mount.mounted = true;
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                renderLocalMedia();
                if (isIlo3()) {
                    load();
                }
            }
        }, t -> {
            if (localMount == mount) {
                localMount = null;
                localStatus = "";
                renderLocalMedia();
                showError(t);
            }
        });
    }

    private ImageSource openImage(Uri uri, String name) throws IOException {
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                throw new FileNotFoundException(name);
            }
            // Le canal possède désormais le descripteur ; la fermeture du média le libère.
            ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            try {
                return new ChannelImageSource(input.getChannel());
            } catch (IOException e) {
                try {
                    input.close();
                } catch (IOException closeError) {
                    e.addSuppressed(closeError);
                }
                throw e;
            }
        } catch (IOException | SecurityException e) {
            throw new IOException(getString(R.string.sec_vm_local_open_failed, e.getMessage()), e);
        }
    }

    private final class LocalMount implements VirtualCd.Listener {
        final Uri uri;
        final String name;
        VirtualCd cd; // Lu et écrit sur l'exécuteur du serveur.
        boolean mounted; // Thread UI.
        long lastProgressAt;
        final TransferRate rate = new TransferRate();

        LocalMount(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }

        Void open(IloSession session) throws IOException {
            ImageSource image = openImage(uri, name);
            try {
                cd = session.mountVirtualCd(image, this);
            } catch (IOException | RuntimeException e) {
                try {
                    image.close();
                } catch (IOException closeError) {
                    e.addSuppressed(closeError);
                }
                throw e;
            }
            return null;
        }

        void close() {
            if (cd != null) {
                cd.close();
            }
        }

        private void post(Runnable action) {
            uiHandler.post(() -> {
                if (!isGone() && localMount == this) {
                    action.run();
                }
            });
        }

        @Override
        public void onConnected() {
            post(() -> setLocalStatus(getString(R.string.sec_vm_local_connected, name)));
        }

        @Override
        public void onProgress(long bytesRead) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                lastProgressAt = now;
                rate.add(now, bytesRead);
                String speed = TransferRate.format(rate.bytesPerSecond());
                post(() -> setLocalStatus(getString(R.string.sec_vm_local_progress, size(bytesRead),
                        size(pickedSize), speed)));
            }
        }

        @Override
        public void onClosed(String reasonOrNull) {
            post(() -> localClosed(reasonOrNull));
        }
    }

    private void setLocalStatus(String s) {
        localStatus = s;
        localStatusView.setText(s);
    }

    private void closeLocalMount() {
        LocalMount mount = localMount;
        if (mount != null) {
            // Même exécuteur que le montage : ferme aussi un média en cours d'ouverture.
            IloApp.get().executorFor(serverId).execute(mount::close);
        }
    }

    private void localClosed(String reason) {
        localMount = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        localStatus = reason == null ? getString(R.string.sec_vm_local_closed)
                : getString(R.string.sec_vm_local_closed_reason, reason);
        renderLocalMedia();
        if (isIlo3()) {
            load();
        }
    }

    @Override
    protected void onDestroy() {
        closeLocalMount();
        localMount = null;
        super.onDestroy();
    }
}
