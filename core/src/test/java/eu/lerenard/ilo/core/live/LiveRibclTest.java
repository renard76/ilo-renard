package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class LiveRibclTest extends LiveBase {
    private static final String FW = "<RIB_INFO MODE=\"read\"><GET_FW_VERSION/></RIB_INFO>";

    private static RibclResult call(Generation g, String block) throws IOException {
        return LiveSupport.guardedClient(g).call(block);
    }

    private static void checkFirmware(RibclResult r, String version, String processor) {
        assertTrue(String.valueOf(r.error()), r.ok());
        Element e = r.first("GET_FW_VERSION");
        assertNotNull(e);
        assertEquals(version, e.getAttribute("FIRMWARE_VERSION"));
        assertEquals(processor, e.getAttribute("MANAGEMENT_PROCESSOR"));
    }

    private static List<String> users(RibclResult r) {
        NodeList l = r.data().getElementsByTagName("USER_LOGIN");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < l.getLength(); i++) {
            String v = ((Element) l.item(i)).getAttribute("VALUE");
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    @Test
    public void ilo2Firmware() throws IOException {
        checkFirmware(call(Generation.ILO2, FW), "2.33", "iLO2");
    }

    @Test
    public void ilo3Firmware() throws IOException {
        checkFirmware(call(Generation.ILO3, FW), "1.94", "iLO3");
    }

    @Test
    public void hostPowerIsOnOrOffOnBoth() throws IOException {
        for (Generation g : Generation.ilos()) {
            RibclResult r = call(g, "<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
            assertTrue(r.ok());
            String power = r.first("GET_HOST_POWER").getAttribute("HOST_POWER");
            System.out.println(g + " : HOST_POWER=" + power);
            assertTrue(g + " : HOST_POWER inattendu : " + power, power.equals("ON") || power.equals("OFF"));
        }
    }

    @Test
    public void usersListed() throws IOException {
        String block = "<USER_INFO MODE=\"read\"><GET_ALL_USERS/></USER_INFO>";
        List<String> u2 = users(call(Generation.ILO2, block));
        assertEquals(List.of("Administrator", "thib", "renard"), u2);
        List<String> u3 = users(call(Generation.ILO3, block));
        assertEquals(List.of("Administrator", "thib"), u3);
    }

    @Test
    public void embeddedHealthHasFans() throws IOException {
        for (Generation g : Generation.ilos()) {
            RibclResult r = call(g, "<SERVER_INFO MODE=\"read\"><GET_EMBEDDED_HEALTH/></SERVER_INFO>");
            assertTrue(String.valueOf(r.error()), r.ok());
            int fans = r.data().getElementsByTagName("FAN").getLength();
            System.out.println(g + " : " + fans + " ventilateurs");
            assertTrue(g + " : ventilateurs > 0", fans > 0);
        }
    }

    @Test
    public void logsAreNotEmpty() throws IOException {
        for (Generation g : Generation.ilos()) {
            RibclResult iml = call(g, "<SERVER_INFO MODE=\"read\"><GET_EVENT_LOG/></SERVER_INFO>");
            assertTrue(String.valueOf(iml.error()), iml.ok());
            int imlEvents = iml.data().getElementsByTagName("EVENT").getLength();
            RibclResult ilo = call(g, "<RIB_INFO MODE=\"read\"><GET_EVENT_LOG/></RIB_INFO>");
            assertTrue(String.valueOf(ilo.error()), ilo.ok());
            int iloEvents = ilo.data().getElementsByTagName("EVENT").getLength();
            System.out.println(g + " : IML " + imlEvents + " événements, journal iLO " + iloEvents);
            assertTrue(g + " : IML non vide", imlEvents > 0);
            assertTrue(g + " : journal iLO non vide", iloEvents > 0);
        }
    }

    @Test
    public void unsupportedCommandIsAStatusNotAnException() throws IOException {
        for (Generation g : Generation.ilos()) {
            RibclResult r = call(g, "<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_READINGS/></SERVER_INFO>");
            assertFalse(g + " : GET_HOST_POWER_READINGS est refusée par les deux iLO (0x0001 ou 0x003C)", r.ok());
            String code = r.error().code;
            assertTrue(code, code.equals("0x0001") || code.equals("0x003C"));
        }
    }

    @Test
    public void sessionApiUsesTheRightTransportOnBothGenerations() throws IOException {
        LiveSupport.guard(FW);
        for (Generation g : Generation.ilos()) {
            IloSession s = IloSessions.open(LiveSupport.server(g), null);
            try {
                checkFirmware(s.ribcl(FW), g == Generation.ILO2 ? "2.33" : "1.94", g == Generation.ILO2 ? "iLO2" : "iLO3");
            } finally {
                s.close();
            }
        }
    }

    @Test
    public void strictPinOnASessionSurfacesTheMismatchUnwrapped() throws IOException {
        LiveSupport.guard(FW);
        IloSession s = IloSessions.open(LiveSupport.server(Generation.ILO3),
                eu.lerenard.ilo.core.tls.CertificatePin.strict("11".repeat(32)));
        try {
            s.ribcl(FW);
            org.junit.Assert.fail("empreinte erronée acceptée");
        } catch (eu.lerenard.ilo.core.tls.CertificatePin.CertificateMismatchException expected) {
            assertTrue(expected.observed.matches("[0-9a-f]{64}"));
        } finally {
            s.close();
        }
    }
}
