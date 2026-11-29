package de.drremote.dsp408.usb.hid;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class LinuxDspUsbTest {
    @Test
    void miniLinkEndpointUsesUsbInterfaceAndSerialAcrossHidrawReassignment(@TempDir Path root) throws IOException {
        Path classes = root.resolve("sys/class/hidraw");
        var first = hidInterface(root, classes, "1-3:1.0", "0001", "hidraw4", "serial-a");
        var reassigned = hidInterface(root, classes, "1-3:1.0", "0002", "hidraw5", "serial-a");
        var otherSerial = hidInterface(root, classes, "1-3:1.0", "0003", "hidraw6", "serial-b");
        var otherPort = hidInterface(root, classes, "1-4:1.0", "0004", "hidraw7", "serial-a");
        var endpoint = LinuxDspUsb.linkEndpoint(classes, first).orElseThrow();
        assertEquals(endpoint, LinuxDspUsb.linkEndpoint(classes, reassigned).orElseThrow());
        assertNotEquals(endpoint, LinuxDspUsb.linkEndpoint(classes, otherSerial).orElseThrow());
        assertNotEquals(endpoint, LinuxDspUsb.linkEndpoint(classes, otherPort).orElseThrow());
        Files.delete(classes.resolve("hidraw4/device"));
        assertTrue(LinuxDspUsb.linkEndpoint(classes, first).isEmpty());
    }

    private static DspUsbDevice hidInterface(Path root, Path classes, String port, String instance, String node, String serial)
            throws IOException {
        Path device = Files.createDirectories(root.resolve("sys/devices/pci/usb1").resolve(port)
                .resolve("0003:0168:0821." + instance));
        Files.writeString(device.resolve("uevent"), "HID_ID=0003:00000168:00000821\nHID_UNIQ=" + serial + "\n");
        Files.write(device.resolve("report_descriptor"), HexFormat.of()
                .parseHex("05010900a101150025ff19012908954075088102190129089102c0"));
        Files.createSymbolicLink(Files.createDirectories(classes.resolve(node)).resolve("device"), device);
        return new DspUsbDevice(root.resolve("dev").resolve(node), 0x0168, 0x0821, "Mini", true, true);
    }
}
