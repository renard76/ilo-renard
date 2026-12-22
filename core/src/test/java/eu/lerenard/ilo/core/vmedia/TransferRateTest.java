package eu.lerenard.ilo.core.vmedia;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TransferRateTest {
    @Test
    public void rateIsMeasuredOverTheSlidingWindowOnly() {
        TransferRate r = new TransferRate(4_000);
        assertEquals(0, r.bytesPerSecond(), 0);
        r.add(0, 0);
        r.add(1_000, 5_000_000); // rafale initiale, sortira de la fenêtre
        r.add(5_000, 5_400_000);
        r.add(9_000, 5_800_000);
        assertEquals(100_000, r.bytesPerSecond(), 1);
    }

    @Test
    public void formatsMegabytesAndKilobytes() {
        assertEquals("1,2 Mo/s", TransferRate.format(1_240_000));
        assertEquals("850 Ko/s", TransferRate.format(850_000));
    }
}
