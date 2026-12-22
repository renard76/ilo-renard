package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.w3c.dom.Element;

/** Un événement du journal IML ou du journal iLO ({@code GET_EVENT_LOG}). */
public final class LogEntry {

    /** Gravité d'un événement. */
    public enum Severity {
        INFORMATIONAL,
        REPAIRED,
        CAUTION,
        DEGRADED,
        FAILED,
        UNKNOWN;

        public static Severity of(String raw) {
            if (raw == null) {
                return UNKNOWN;
            }
            switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "informational":
                case "info":
                    return INFORMATIONAL;
                case "repaired":
                    return REPAIRED;
                case "caution":
                    return CAUTION;
                case "degraded":
                    return DEGRADED;
                case "failed":
                    return FAILED;
                default:
                    return UNKNOWN;
            }
        }
    }

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm", Locale.ROOT);

    private final String severityText;
    private final String eventClass;
    private final String lastUpdate;
    private final String initialUpdate;
    private final int count;
    private final String description;

    LogEntry(String severityText, String eventClass, String lastUpdate, String initialUpdate, int count,
            String description) {
        this.severityText = severityText;
        this.eventClass = eventClass;
        this.lastUpdate = lastUpdate;
        this.initialUpdate = initialUpdate;
        this.count = count;
        this.description = description;
    }

    public String severityText() {
        return severityText;
    }

    public Severity severity() {
        return Severity.of(severityText);
    }

    /** Sous-système émetteur ({@code POST Message}, {@code iLO 3}, {@code Environment}, …). */
    public String eventClass() {
        return eventClass;
    }

    /** Date de dernière mise à jour telle que reçue ({@code MM/dd/yyyy HH:mm} ou {@code [NOT SET]}). */
    public String lastUpdateText() {
        return lastUpdate;
    }

    public String initialUpdateText() {
        return initialUpdate;
    }

    /** Dernière mise à jour, ou {@code null} si l'horloge de l'iLO n'était pas réglée. */
    public LocalDateTime lastUpdate() {
        return parseTime(lastUpdate);
    }

    public LocalDateTime initialUpdate() {
        return parseTime(initialUpdate);
    }

    /** Nombre d'occurrences de cet événement. */
    public int count() {
        return count;
    }

    public String description() {
        return description;
    }

    /** Décode une date du journal, ou {@code null} pour {@code [NOT SET]} et toute forme inconnue. */
    public static LocalDateTime parseTime(String s) {
        if (s == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(s.trim(), FORMAT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Un journal complet : titre et événements dans l'ordre de l'iLO. */
    public static final class Log {
        private final String title;
        private final List<LogEntry> entries;

        Log(String title, List<LogEntry> entries) {
            this.title = title;
            this.entries = Collections.unmodifiableList(entries);
        }

        /** Titre ({@code Integrated Management Log}, {@code iLO 3 Event Log}, …). */
        public String title() {
            return title;
        }

        /** Événements dans l'ordre reçu (ancien d'abord). */
        public List<LogEntry> entries() {
            return entries;
        }

        /** Copie triée du plus récent au plus ancien ; les dates inconnues passent en fin de liste. */
        public List<LogEntry> newestFirst() {
            List<LogEntry> copy = new ArrayList<>(entries);
            Collections.sort(copy, (a, b) -> {
                LocalDateTime x = a.lastUpdate();
                LocalDateTime y = b.lastUpdate();
                if (x == null && y == null) {
                    return 0;
                }
                if (x == null) {
                    return 1;
                }
                if (y == null) {
                    return -1;
                }
                return y.compareTo(x);
            });
            return copy;
        }

        /** Événements d'une gravité donnée. */
        public List<LogEntry> bySeverity(Severity s) {
            List<LogEntry> out = new ArrayList<>();
            for (LogEntry e : entries) {
                if (e.severity() == s) {
                    out.add(e);
                }
            }
            return out;
        }

        /** Événements dont la description ou la classe contient {@code text} (sans casse). */
        public List<LogEntry> search(String text) {
            String q = text.toLowerCase(Locale.ROOT);
            List<LogEntry> out = new ArrayList<>();
            for (LogEntry e : entries) {
                if (e.description().toLowerCase(Locale.ROOT).contains(q)
                        || e.eventClass().toLowerCase(Locale.ROOT).contains(q)) {
                    out.add(e);
                }
            }
            return out;
        }
    }

    public static Log parse(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "EVENT_LOG");
        List<LogEntry> out = new ArrayList<>();
        for (Element e : Xml.children(root, "EVENT")) {
            Integer c = Xml.integer(Xml.attr(e, "COUNT"));
            out.add(new LogEntry(
                    Xml.attr(e, "SEVERITY"),
                    Xml.attr(e, "CLASS"),
                    Xml.attr(e, "LAST_UPDATE"),
                    Xml.attr(e, "INITIAL_UPDATE"),
                    c == null ? 1 : c,
                    Xml.attr(e, "DESCRIPTION")));
        }
        return new Log(Xml.attr(root, "DESCRIPTION"), out);
    }
}
