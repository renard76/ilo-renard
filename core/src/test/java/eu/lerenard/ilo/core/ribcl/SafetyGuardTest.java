package eu.lerenard.ilo.core.ribcl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.live.SafetyGuard;
import eu.lerenard.ilo.core.live.SafetyGuard.ForbiddenLiveCommandException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SafetyGuardTest {
    private static final class Recording implements RibclTransport {
        final List<String> sent = new ArrayList<>();

        @Override
        public String exchange(String ribclBody) {
            sent.add(ribclBody);
            return "<RIBCL/>";
        }
    }

    private static String wrap(String block) {
        return new RibclClient(new Recording(), "u", "p").envelope(block);
    }

    private static void assertBlocked(SafetyGuard g, Recording rec, String doc) throws IOException {
        int before = rec.sent.size();
        try {
            g.exchange(doc);
            fail("aurait dû être refusé : " + doc);
        } catch (ForbiddenLiveCommandException expected) {
            assertEquals("rien ne doit être envoyé", before, rec.sent.size());
        }
    }

    @Test
    public void powerOnIsBlockedBeforeAnythingIsSent() throws IOException {
        Recording rec = new Recording();
        assertBlocked(new SafetyGuard(rec), rec,
                wrap("<SERVER_INFO MODE=\"write\"><SET_HOST_POWER HOST_POWER=\"Yes\"/></SERVER_INFO>"));
    }

    @Test
    public void everyForbiddenTokenIsBlockedEvenInReadMode() throws IOException {
        String[] tokens = {"SET_HOST_POWER", "PRESS_PWR_BTN", "HOLD_PWR_BTN", "COLD_BOOT_SERVER", "WARM_BOOT",
            "RESET_SERVER", "RESET_RIB", "FACTORY_DEFAULTS", "FIRMWARE_UPGRADE", "ADD_USER", "DELETE_USER",
            "MOD_NETWORK_SETTINGS", "INSERT_VIRTUAL_MEDIA", "EJECT_VIRTUAL_MEDIA", "CLEAR_EVENTLOG"};
        for (String t : tokens) {
            Recording rec = new Recording();
            assertBlocked(new SafetyGuard(rec), rec, wrap("<SERVER_INFO MODE=\"read\"><" + t + "/></SERVER_INFO>"));
            rec = new Recording();
            assertBlocked(new SafetyGuard(rec), rec, wrap("<SERVER_INFO MODE=\"read\"><" + t.toLowerCase() + "/></SERVER_INFO>"));
        }
    }

    @Test
    public void writeModeIsBlockedWhateverTheQuotingOrCase() throws IOException {
        for (String mode : new String[] {"MODE=\"write\"", "mode=\"WRITE\"", "MODE = 'Write'", "MODE=\" write\""}) {
            Recording rec = new Recording();
            assertBlocked(new SafetyGuard(rec), rec, wrap("<SERVER_INFO " + mode + "><GET_UID_STATUS/></SERVER_INFO>"));
        }
    }

    @Test
    public void readOnlyCommandsPassThrough() throws IOException {
        Recording rec = new Recording();
        SafetyGuard g = new SafetyGuard(rec);
        String[] reads = {"<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>",
            "<RIB_INFO MODE=\"read\"><GET_FW_VERSION/></RIB_INFO>",
            "<SERVER_INFO MODE=\"read\"><GET_EVENT_LOG/></SERVER_INFO>",
            "<USER_INFO MODE=\"read\"><GET_ALL_USER_INFO/></USER_INFO>",
            "<SERVER_INFO MODE=\"read\"><GET_UID_STATUS/></SERVER_INFO>"};
        for (String r : reads) {
            g.exchange(wrap(r));
        }
        assertEquals(reads.length, rec.sent.size());
    }

    @Test
    public void uidWriteIsRefusedByDefault() throws IOException {
        Recording rec = new Recording();
        assertBlocked(new SafetyGuard(rec), rec,
                wrap("<SERVER_INFO MODE=\"write\"><SET_UID_STATUS UID=\"Yes\"/></SERVER_INFO>"));
    }

    @Test
    public void uidWhitelistAllowsOnlySetUidStatus() throws IOException {
        Recording rec = new Recording();
        SafetyGuard g = SafetyGuard.allowingUidWrite(rec);
        g.exchange(wrap("<SERVER_INFO MODE=\"write\"><SET_UID_STATUS UID=\"No\"/></SERVER_INFO>"));
        assertEquals(1, rec.sent.size());
        // une autre écriture reste refusée
        assertBlocked(g, rec, wrap("<SERVER_INFO MODE=\"write\"><GET_UID_STATUS/></SERVER_INFO>"));
        // et SET_UID_STATUS ne débloque aucun jeton interdit associé
        assertBlocked(g, rec, wrap("<SERVER_INFO MODE=\"write\"><SET_UID_STATUS UID=\"No\"/><PRESS_PWR_BTN/></SERVER_INFO>"));
        assertBlocked(g, rec, wrap("<SERVER_INFO MODE=\"write\"><SET_UID_STATUS UID=\"No\"/></SERVER_INFO><RIB_INFO MODE=\"write\"><RESET_RIB/></RIB_INFO>"));
        // deux blocs en écriture : refusé même sans jeton interdit
        assertBlocked(g, rec, wrap("<SERVER_INFO MODE=\"write\"><SET_UID_STATUS UID=\"No\"/></SERVER_INFO><RIB_INFO MODE=\"write\"><GET_FW_VERSION/></RIB_INFO>"));
    }
}
