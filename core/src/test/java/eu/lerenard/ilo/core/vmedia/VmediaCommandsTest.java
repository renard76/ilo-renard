package eu.lerenard.ilo.core.vmedia;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

public class VmediaCommandsTest {
    @Test
    public void buildsDocumentedBlocks() {
        assertEquals(
                "<RIB_INFO MODE=\"write\"><INSERT_VIRTUAL_MEDIA DEVICE=\"CDROM\" "
                        + "IMAGE_URL=\"http://srv/a.iso?x=1&amp;y=2\"/></RIB_INFO>",
                VmediaCommands.insert("CDROM", "http://srv/a.iso?x=1&y=2"));
        assertEquals(
                "<RIB_INFO MODE=\"write\"><EJECT_VIRTUAL_MEDIA DEVICE=\"FLOPPY\"/></RIB_INFO>",
                VmediaCommands.eject("FLOPPY"));
        assertEquals(
                "<RIB_INFO MODE=\"write\"><SET_VM_STATUS DEVICE=\"CDROM\"><VM_BOOT_OPTION VALUE=\"BOOT_ONCE\"/>"
                        + "<VM_WRITE_PROTECT VALUE=\"Y\"/></SET_VM_STATUS></RIB_INFO>",
                VmediaCommands.setStatus("CDROM", VmediaCommands.BootOption.BOOT_ONCE, true));
        assertEquals(
                "<RIB_INFO MODE=\"read\"><GET_VM_STATUS DEVICE=\"CDROM\"/></RIB_INFO>", VmediaCommands.status("CDROM"));
    }

    @Test
    public void rejectsInvalidInput() {
        for (Runnable r : new Runnable[] {
            () -> VmediaCommands.insert("cdrom", "http://a/b"),
            () -> VmediaCommands.insert("CDROM", ""),
            () -> VmediaCommands.insert("CDROM", "ftp://a/b"),
            () -> VmediaCommands.eject("USB")
        }) {
            try {
                r.run();
                fail("IllegalArgumentException attendue");
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }
}
