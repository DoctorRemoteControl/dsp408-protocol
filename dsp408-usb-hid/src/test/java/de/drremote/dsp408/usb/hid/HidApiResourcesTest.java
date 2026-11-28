package de.drremote.dsp408.usb.hid;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HidApiResourcesTest {
    @Test
    void buildPreservesNativeLibrariesAndLicenses() throws Exception {
        var classes = Path.of(DspUsbTransport.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        for (var architecture : List.of("x86", "x86-64", "aarch64")) {
            var library = classes.resolve("win32-" + architecture + "/hidapi.dll");
            try (var input = Files.newInputStream(library)) {
                assertArrayEquals(new byte[]{'M', 'Z'}, input.readNBytes(2), library.toString());
            }
        }
        var library = classes.resolve("linux-x86-64/libhidapi.so");
        try (var input = Files.newInputStream(library)) {
            assertArrayEquals(new byte[]{0x7f, 'E', 'L', 'F'}, input.readNBytes(4), library.toString());
        }
        assertTrue(Files.size(classes.resolve("META-INF/LICENSE-HIDAPI-BSD.txt")) > 0);
        assertTrue(Files.size(classes.resolve("META-INF/LICENSE-HID4JAVA-MIT.txt")) > 0);
        assertTrue(Files.size(classes.resolve("META-INF/LICENSE-HIDAPI-ARM64-MINGW-W64.txt")) > 0);
        assertTrue(Files.size(classes.resolve("META-INF/LICENSE-HIDAPI-ARM64-LLVM-COMPILER-RT.txt")) > 0);
    }
}
