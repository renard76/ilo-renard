package eu.lerenard.ilo.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import org.junit.Test;

public class DetectTest {
    private static String xml(String pn) {
        return "<?xml version=\"1.0\"?><RIMP><HSI><SBSN>  </SBSN><SPN>ProLiant ML350 G6</SPN></HSI>"
                + "<MP><ST>1</ST><PN>" + pn + "</PN><FWRI>2.33</FWRI><BBLK>3</BBLK></MP></RIMP>";
    }

    @Test
    public void ilo2() throws IOException {
        Detect.Result r = Detect.parse(xml("Integrated Lights-Out 2 (iLO 2)"));
        assertEquals(Generation.ILO2, r.generation);
        assertEquals("ProLiant ML350 G6", r.model);
        assertEquals("2.33", r.firmware);
    }

    @Test
    public void ilo3WithPrettyPrintedXml() throws IOException {
        Detect.Result r = Detect.parse("<RIMP>\n<HSI>\n<SPN>ProLiant ML110 G7</SPN>\n</HSI>\n<MP>\n<ST>1</ST>\n"
                + "<PN>Integrated Lights-Out 3 (iLO 3)</PN>\n<FWRI>1.94</FWRI>\n</MP>\n</RIMP>\n\n\n");
        assertEquals(Generation.ILO3, r.generation);
        assertEquals("ProLiant ML110 G7", r.model);
        assertEquals("1.94", r.firmware);
    }

    @Test
    public void lo100IsRecognisedAndIsNotTakenForAnIlo() throws IOException {
        Detect.Result r = Detect.parse("<RIMP><HSI><SPN>ProLiant ML150 G6        </SPN></HSI><MP><ST>30</ST>"
                + "<PN>Lights-Out 100 Remote Management</PN><FWRI>4.26</FWRI></MP></RIMP>");
        assertEquals(Generation.LO100, r.generation);
        assertEquals("ProLiant ML150 G6", r.model);
        assertEquals("4.26", r.firmware);
    }

    @Test
    public void ilo4AndLaterAreRefusedWithAClearMessage() {
        for (String pn : new String[] {"Integrated Lights-Out 4 (iLO 4)", "Integrated Lights-Out 5 (iLO 5)", "iLO 6"}) {
            try {
                Detect.parse(xml(pn));
                fail(pn);
            } catch (IloException e) {
                assertEquals("iLO 4 et suivantes non prises en charge", e.getMessage());
            } catch (IOException e) {
                fail(e.toString());
            }
        }
    }

    @Test
    public void nonIloDocumentsAreRejected() {
        for (String doc : new String[] {"<html><body/></html>", "<RIMP><MP><PN>Something else</PN></MP></RIMP>", "<RIMP"}) {
            try {
                Detect.parse(doc);
                fail(doc);
            } catch (IloException expected) {
                assertTrue(expected.getMessage().length() > 0);
            } catch (IOException e) {
                fail(e.toString());
            }
        }
    }
}
