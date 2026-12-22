package eu.lerenard.ilo.core.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloServer;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.metricshub.ipmi.client.IpmiAuthenticationException;
import org.metricshub.ipmi.client.IpmiClient;
import org.metricshub.ipmi.client.IpmiClientException;
import org.metricshub.ipmi.client.IpmiCompletionCodeException;
import org.metricshub.ipmi.client.IpmiConnectionException;
import org.metricshub.ipmi.client.IpmiTimeoutException;
import org.metricshub.ipmi.client.Sensor;
import org.metricshub.ipmi.client.SensorStatus;
import org.metricshub.ipmi.core.coding.commands.PrivilegeLevel;
import org.metricshub.ipmi.core.coding.commands.chassis.PowerCommand;
import org.metricshub.ipmi.core.coding.commands.sdr.record.SensorType;
import org.metricshub.ipmi.core.coding.commands.sdr.record.SensorUnit;
import org.metricshub.ipmi.core.coding.commands.sel.EventDirection;
import org.metricshub.ipmi.core.coding.commands.sel.GetSelEntry;
import org.metricshub.ipmi.core.coding.commands.sel.GetSelEntryResponseData;
import org.metricshub.ipmi.core.coding.commands.sel.GetSelInfo;
import org.metricshub.ipmi.core.coding.commands.sel.SelRecord;
import org.metricshub.ipmi.core.coding.commands.sel.SelRecordType;
import org.metricshub.ipmi.core.coding.commands.sdr.record.ReadingType;
import org.metricshub.ipmi.core.coding.payload.CompletionCode;
import org.metricshub.ipmi.client.ReadingTypeDescription;

/**
 * Lectures d'un HP LO100 (ML150 G6 et voisins) par IPMI 2.0 (RMCP+, UDP 623) : état d'alimentation, capteurs
 * (SDR) et journal d'événements (SEL).
 *
 * <p>Les lectures utilisent le privilège {@code User}. Seules les commandes d'alimentation expressément
 * autorisées utilisent {@code Operator}. Dans les deux cas, la suite chiffrée 3 est imposée, sans repli.
 *
 * <p>Chaque appel ouvre sa propre session et la ferme avant de rendre la main ; à appeler hors du thread UI.
 */
public final class Lo100Status {
    /** Suite chiffrée imposée : 3 = RAKP-HMAC-SHA1 / HMAC-SHA1-96 / AES-CBC-128. */
    static final int CIPHER_SUITE = 3;

    private static final Duration MESSAGE_TIMEOUT = Duration.ofSeconds(3);
    private static final int RETRIES = 2;
    private static final Duration POWER_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration SENSORS_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration SEL_TIMEOUT = Duration.ofSeconds(60);

    private static final int SEL_FIRST = 0x0000;
    private static final int SEL_LAST = 0xFFFF;
    /** Horodatages SEL inférieurs ou égaux : secondes depuis l'initialisation du BMC, pas une date (IPMI 2.0 §32.1). */
    private static final long SEL_PRE_INIT_MAX = 0x20000000L;
    private static final long SEL_UNSPECIFIED = 0xFFFFFFFFL;

    private Lo100Status() {
    }

    private interface Operation<T> {
        T run(IpmiClient client) throws IOException;
    }

    /** Vrai si l'hôte est sous tension (Get Chassis Status). */
    public static boolean powerOn(IloServer server) throws IOException {
        return withClient(server, POWER_TIMEOUT, c -> c.chassisStatus().powerOn());
    }

    /** Autorisation locale, non conservée dans un profil. */
    public enum PowerAccess {
        READ_ONLY, POWER_ON_ONLY, POWER_CONTROL;

        public boolean allows(PowerAction action) {
            return action != null && (this == POWER_CONTROL || (this == POWER_ON_ONLY && action == PowerAction.POWER_UP));
        }
    }

    /** Liste fermée des écritures IPMI proposées : ni cycle, ni reset, ni commande arbitraire. */
    public enum PowerAction {
        POWER_UP(PowerCommand.PowerUp),
        SOFT_SHUTDOWN(PowerCommand.SoftShutdown),
        POWER_DOWN(PowerCommand.PowerDown);

        final PowerCommand command;

        PowerAction(PowerCommand command) {
            this.command = command;
        }
    }

    /**
     * Envoie une seule commande au châssis. Un accusé de réception ne confirme pas que l'hôte est
     * arrivé à l'état demandé, en particulier après un arrêt ACPI.
     */
    public static void controlPower(IloServer server, PowerAccess access, PowerAction action) throws IOException {
        if (access == null || !access.allows(action)) {
            throw new IloException(Messages.t("lo100.not_allowed"));
        }
        if (server == null || server.generation != Generation.LO100) {
            throw new IloException("Un profil LO100 est requis pour cette commande.");
        }
        withClient(server, POWER_TIMEOUT, PrivilegeLevel.Operator, c -> {
            c.chassisControl(action.command);
            return null;
        });
    }

    /** Lit tous les capteurs du SDR (valeurs converties, état, états discrets). */
    public static List<SensorReading> readSensors(IloServer server) throws IOException {
        return withClient(server, SENSORS_TIMEOUT, c -> {
            List<SensorReading> out = new ArrayList<>();
            for (Sensor s : c.sensors().timeout(SENSORS_TIMEOUT).execute()) {
                out.add(from(s));
            }
            return out;
        });
    }

    /**
     * Lit le journal d'événements système, du plus ancien au plus récent, avec les seules commandes standard
     * Get SEL Info et Get SEL Entry (ni Get SEL Time, ni décalage UTC : les horodatages restent ceux de
     * l'horloge du BMC, sans fuseau).
     */
    public static List<Event> readEvents(IloServer server) throws IOException {
        return withClient(server, SEL_TIMEOUT, c -> walk(new SelSource() {
            @Override
            public int entryCount() {
                return c.send(new GetSelInfo()).getEntriesCount();
            }

            @Override
            public GetSelEntryResponseData entry(int recordId) {
                return c.send(new GetSelEntry(0, recordId));
            }
        }));
    }

    // ---- session -------------------------------------------------------------------------------------

    private static <T> T withClient(IloServer s, Duration timeout, Operation<T> op) throws IOException {
        return withClient(s, timeout, PrivilegeLevel.User, op);
    }

    private static <T> T withClient(IloServer s, Duration timeout, PrivilegeLevel privilege, Operation<T> op)
            throws IOException {
        if (s == null || s.host == null || s.host.trim().isEmpty()) {
            throw new IloException(Messages.t("lo100.host_required"));
        }
        if (s.user == null || s.user.isEmpty() || s.password == null || s.password.isEmpty()) {
            throw new IloException(Messages.t("lo100.credentials_required"));
        }
        char[] password = s.password.toCharArray();
        try {
            IpmiClient client = IpmiClient.builder(s.host.trim())
                    .credentials(s.user, password)
                    .privilege(privilege)
                    .cipherSuite(CIPHER_SUITE)
                    .timeout(timeout)
                    .messageTimeout(MESSAGE_TIMEOUT)
                    .retries(privilege == PrivilegeLevel.Operator ? 0 : RETRIES)
                    .keepAlive(Duration.ZERO)
                    .build();
            try {
                return op.run(client);
            } finally {
                client.close();
            }
        } catch (IpmiAuthenticationException e) {
            throw new IloException(Messages.t("lo100.auth_refused"), e);
        } catch (IpmiTimeoutException e) {
            if (privilege == PrivilegeLevel.Operator) {
                throw new IloException(Messages.t("lo100.no_confirmation"), e);
            }
            throw new IloException(Messages.t("lo100.no_answer", e.getMessage()), e);
        } catch (IpmiConnectionException e) {
            throw new IloException(Messages.t("lo100.connect_failed", e.getMessage()), e);
        } catch (IpmiCompletionCodeException e) {
            throw new IloException(Messages.t("lo100.command_refused", e.getMessage()), e);
        } catch (IpmiClientException | IllegalArgumentException | IllegalStateException e) {
            throw new IloException(Messages.t("lo100.ipmi_error", e.getMessage()), e);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    // ---- capteurs ------------------------------------------------------------------------------------

    static SensorReading from(Sensor s) {
        Double value = s.reading().isPresent() ? Double.valueOf(s.reading().getAsDouble()) : null;
        return new SensorReading(
                s.name().trim(),
                typeName(s.type(), s.typeCode()),
                value,
                s.percentage() ? "%" : unitSymbol(s.unit()),
                s.percentage(),
                statusOf(s.status()),
                s.states(),
                s.problem().orElse(null));
    }

    static String typeName(SensorType type, int code) {
        if (type.name().startsWith("Oem") || type == SensorType.Reserved) {
            return String.format(Locale.ROOT, "%s %02Xh", type.name(), code);
        }
        return type.name();
    }

    static SensorReading.Status statusOf(SensorStatus s) {
        switch (s) {
            case OK:
                return SensorReading.Status.OK;
            case NON_CRITICAL:
                return SensorReading.Status.NON_CRITICAL;
            case CRITICAL:
                return SensorReading.Status.CRITICAL;
            case NON_RECOVERABLE:
                return SensorReading.Status.NON_RECOVERABLE;
            default:
                return SensorReading.Status.UNAVAILABLE;
        }
    }

    static String unitSymbol(SensorUnit u) {
        if (u == null) {
            return "";
        }
        switch (u) {
            case Unspecified:
                return "";
            case DegreesC:
                return "°C";
            case DegreesF:
                return "°F";
            case DegreesK:
                return "K";
            case Volts:
                return "V";
            case Amps:
                return "A";
            case Watts:
                return "W";
            case Va:
                return "VA";
            case Joules:
                return "J";
            case Rpm:
                return "RPM";
            case Hz:
                return "Hz";
            case Cfm:
                return "CFM";
            default:
                return u.name();
        }
    }

    // ---- journal -------------------------------------------------------------------------------------

    /** Accès aux commandes Get SEL Info et Get SEL Entry (séparé pour être testable hors ligne). */
    interface SelSource {
        int entryCount() throws IOException;

        /** Get SEL Entry de l'enregistrement donné (0 = premier) ; lève {@link IpmiClientException} si refusé. */
        GetSelEntryResponseData entry(int recordId) throws IOException;
    }

    static List<Event> walk(SelSource src) throws IOException {
        List<Event> out = new ArrayList<>();
        if (src.entryCount() == 0) {
            return out;
        }
        Set<Integer> seen = new HashSet<>();
        int next = SEL_FIRST;
        while (next != SEL_LAST) {
            GetSelEntryResponseData reply;
            try {
                reply = src.entry(next);
            } catch (IpmiCompletionCodeException e) {
                // Journal effacé pendant la lecture, ou enregistrement suivant disparu : on rend ce qui est lu.
                if (e.completionCode() == CompletionCode.DataNotPresent && !out.isEmpty()) {
                    break;
                }
                throw e;
            }
            SelRecord rec = reply.getSelRecord();
            if (rec == null) {
                throw new IloException(Messages.t("lo100.sel_empty"));
            }
            int id = rec.getRecordId();
            if (id == SEL_FIRST || id == SEL_LAST || (next != SEL_FIRST && id != next)) {
                throw new IloException(Messages.t("lo100.sel_mismatch", String.format(Locale.ROOT, "%04X", id),
                        String.format(Locale.ROOT, "%04X", next)));
            }
            if (!seen.add(id)) {
                throw new IloException(String.format(Locale.ROOT,
                        "Le journal du LO100 boucle sur l'enregistrement %04Xh", id));
            }
            out.add(toEvent(rec));
            next = reply.getNextRecordId();
        }
        return out;
    }

    static Event toEvent(SelRecord rec) {
        long seconds = rec.getTimestamp() == null ? -1 : rec.getTimestamp().getTime() / 1000;
        boolean timestamped = rec.getRecordType() != SelRecordType.OemNonTimestamped
                && rec.getRecordType() != SelRecordType.Reserved && rec.getTimestamp() != null;
        LocalDateTime when = null;
        String prefix = "";
        if (timestamped) {
            if (seconds == SEL_UNSPECIFIED) {
                // horodatage non précisé : aucune date
            } else if (seconds <= SEL_PRE_INIT_MAX) {
                prefix = Messages.t("lo100.clock_unset", String.valueOf(seconds));
            } else {
                // Horloge du BMC lue telle quelle : le SEL ne dit rien du fuseau, aucun n'est supposé.
                when = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC);
            }
        }
        return new Event(rec.getRecordId(), when, prefix + describe(rec));
    }

    private static String describe(SelRecord rec) {
        switch (rec.getRecordType()) {
            case System:
                return describeSystem(rec);
            case OemTimestamped:
            case OemNonTimestamped:
                return Messages.t("lo100.sel_oem", hex(rec.getOemData()));
            default:
                return Messages.t("lo100.sel_reserved");
        }
    }

    private static String describeSystem(SelRecord rec) {
        ReadingType event = rec.getEvent();
        String text = null;
        if (event != null && event != ReadingType.Unknown && event != ReadingType.UnknownOEMEvent) {
            text = ReadingTypeDescription.getReadingType(event);
            if (text == null) {
                text = event.name().replaceAll("(?<=[a-z])(?=[A-Z])", " ");
            }
        }
        if (text == null) {
            byte[] data = rec.getEventData();
            text = Messages.t("lo100.sel_event", String.format(Locale.ROOT, "%02X", rec.getEventType()),
                    String.format(Locale.ROOT, "%X", data == null || data.length == 0 ? 0 : data[0] & 0x0F));
        }
        String dir = rec.getEventDirection() == EventDirection.Deassertion ? Messages.t("lo100.sel_deasserted") : Messages.t("lo100.sel_asserted");
        return Messages.t("lo100.sel_line", typeName(rec.getSensorType(), rec.getSensorTypeCode()),
                String.valueOf(rec.getSensorNumber()), text, dir);
    }

    private static String hex(byte[] b) {
        if (b == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(String.format(Locale.ROOT, "%02X", x));
        }
        return sb.toString();
    }
}
