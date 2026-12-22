package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import java.io.StringWriter;
import org.junit.Test;

public class HistoryStoreTest {
    @Test public void boundsSamplesAndExportsCsv() throws Exception {
        HistoryStore store = new HistoryStore(2, 1000);
        store.add("srv", new HistoryStore.Sample(1000, 40d, 100, 800));
        store.add("srv", new HistoryStore.Sample(1500, 41d, 110, 700));
        store.add("srv", new HistoryStore.Sample(2000, 42d, null, null));
        assertEquals(2, store.samples("srv").size());
        assertEquals(1500, store.samples("srv").get(0).timeMillis);
        StringWriter csv = new StringWriter(); store.writeCsv("srv", csv);
        assertTrue(csv.toString().contains("timestamp;temperature_c;watts;min_fan"));
        assertTrue(csv.toString().contains("2000;42.0;;"));
    }
    @Test public void retentionRemovesOldSamples() {
        HistoryStore store = new HistoryStore(10, 100);
        store.add("srv", new HistoryStore.Sample(0, 1d, 1, 1));
        store.add("srv", new HistoryStore.Sample(101, 2d, 2, 2));
        assertEquals(1, store.samples("srv").size());
    }
}
