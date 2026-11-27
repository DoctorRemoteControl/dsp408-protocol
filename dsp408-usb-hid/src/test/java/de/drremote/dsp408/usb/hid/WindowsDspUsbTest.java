package de.drremote.dsp408.usb.hid;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class WindowsDspUsbTest {
    private static final String PATH = "\\\\?\\hid#vid_0168&pid_0821#fixture#{00000000-0000-0000-0000-000000000000}";
    private static final String SELECTOR = "hid:376d5e47998a991986857b61b2f6e8b75ebc9bff865e9ea1adab22fdd001934c";

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void nativeEnumerationLoadsThePackagedWindowsLibrary() throws IOException {
        var devices = DspUsbTransport.listDevices();
        for (var device : devices) {
            assertTrue(device.selector().matches("hid:[0-9a-f]{64}"));
        }
    }

    @Test
    void windowsSelectionUsesTheEnumeratedInterfaceAndRejectsAmbiguity() throws Exception {
        var first = new WindowsDspUsb.Interface(PATH, "Musicrown Dsp Process");
        var second = new WindowsDspUsb.Interface(PATH.replace("fixture", "next"), "Musicrown Dsp Process");
        assertTrue(WindowsDspUsb.isDspInterface(PATH.toUpperCase(Locale.ROOT), 0x0168, 0x0821, 1, 0));
        assertFalse(WindowsDspUsb.isDspInterface(PATH, 0x0168, 0x0821, 1, 6));
        assertFalse(WindowsDspUsb.isDspInterface(PATH.replace("hid#", "bth#"), 0x0168, 0x0821, 1, 0));
        assertEquals(SELECTOR, first.device().selector());
        assertNull(first.device().path());
        assertEquals(PATH, WindowsDspUsb.select(List.of(first), Optional.empty()).nativePath());
        assertEquals(PATH, WindowsDspUsb.select(List.of(second, first),
                Optional.of(SELECTOR.toUpperCase(Locale.ROOT))).nativePath());
        assertThrows(IOException.class, () -> WindowsDspUsb.select(List.of(first, second), Optional.empty()));
        assertThrows(IOException.class, () -> WindowsDspUsb.select(List.of(second), Optional.of(SELECTOR)));
        assertThrows(IllegalArgumentException.class,
                () -> WindowsDspUsb.select(List.of(first), Optional.of("/dev/hidraw6")));
    }

    @Test
    void checksReportLayoutAfterWindowsReconstruction() {
        var hex = HexFormat.of();
        var physical = hex.parseHex("05010900a101150025ff19012908954075088102190129089102c0");
        // Equivalent reports with inputs and outputs split across separate main items.
        var split = hex.parseHex("05010900a101750895208102810295109102910291029102c0");
        var numbered = hex.parseHex("05010900a10185017508954081029102c0");
        var undersized = hex.parseHex("05010900a1017508953f81029102c0");
        assertTrue(WindowsDspUsb.matchesReportLayout(physical));
        assertTrue(WindowsDspUsb.matchesReportLayout(split));
        assertFalse(WindowsDspUsb.matchesReportLayout(numbered));
        assertFalse(WindowsDspUsb.matchesReportLayout(undersized));
        assertFalse(WindowsDspUsb.matchesReportLayout(hex.parseHex("05010900a101750895")));
    }
}
