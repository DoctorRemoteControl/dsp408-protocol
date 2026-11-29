package de.drremote.dsp408.usb.hid;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

final class LinuxDspUsb {
    private static final String DSP_ID = "HID_ID=0003:00000168:00000821";
    private static final byte[] DESCRIPTOR = HexFormat.of()
            .parseHex("05010900a101150025ff19012908954075088102190129089102c0");

    private LinuxDspUsb() { }

    static List<DspUsbDevice> discover(Path classes, Path devices) throws IOException {
        if (!Files.isDirectory(classes)) {
            throw new IOException("Linux USB HID interfaces are unavailable: " + classes);
        }
        var result = new ArrayList<DspUsbDevice>();
        try (var entries = Files.newDirectoryStream(classes, "hidraw*")) {
            for (Path entry : entries) {
                if (!entry.getFileName().toString().matches("hidraw[0-9]+")) continue;
                Path device = entry.resolve("device");
                try {
                    var metadata = Files.readAllLines(device.resolve("uevent"));
                    if (!metadata.contains(DSP_ID)) continue;
                    if (!validDescriptor(device)) continue;
                    Path path = devices.resolve(entry.getFileName());
                    String name = metadata.stream().filter(line -> line.startsWith("HID_NAME="))
                            .map(line -> line.substring("HID_NAME=".length())).findFirst().orElse("");
                    result.add(new DspUsbDevice(path, 0x0168, 0x0821, name,
                            Files.isReadable(path), Files.isWritable(path)));
                } catch (NoSuchFileException ignored) {
                    // Hot unplug can remove a sysfs entry during discovery.
                }
            }
        }
        result.sort(Comparator.comparing(DspUsbDevice::path));
        return List.copyOf(result);
    }

    static Optional<String> linkEndpoint(Path classes, DspUsbDevice selected) {
        try {
            Path hid = classes.resolve(selected.path().getFileName()).resolve("device").toRealPath();
            var metadata = Files.readAllLines(hid.resolve("uevent"));
            if (!metadata.contains(DSP_ID) || !validDescriptor(hid)) return Optional.empty();
            // The hidraw node and HID instance number can be reassigned. Match the USB interface and any serial.
            Path usbInterface = hid.getParent();
            String serial = metadata.stream().filter(line -> line.startsWith("HID_UNIQ="))
                    .map(line -> line.substring("HID_UNIQ=".length())).findFirst().orElse("");
            byte[] endpoint = (usbInterface + "\0" + serial).getBytes(StandardCharsets.UTF_8);
            return Optional.of("usb:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(endpoint)));
        } catch (IOException ignored) {
            return Optional.empty();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("The JVM must provide SHA-256", impossible);
        }
    }

    private static boolean validDescriptor(Path hid) throws IOException {
        try (var input = Files.newInputStream(hid.resolve("report_descriptor"))) {
            return Arrays.equals(DESCRIPTOR, input.readNBytes(DESCRIPTOR.length + 1));
        }
    }

    static DspUsbDevice select(List<DspUsbDevice> devices, Optional<String> selector) throws IOException {
        if (selector.isPresent()) {
            Path path = Path.of(selector.get());
            if (!path.isAbsolute()) throw new IllegalArgumentException("USB device path must be absolute");
            Path resolved = path.toRealPath();
            return devices.stream().filter(device -> device.path().equals(resolved)).findFirst()
                    .orElseThrow(() -> new IOException("Selected interface is not a supported DSP USB device: " + path));
        }
        if (devices.isEmpty()) throw new IOException("No supported DSP USB device found");
        if (devices.size() > 1) {
            throw new IOException("Multiple DSP USB devices found. Select a device path explicitly");
        }
        return devices.getFirst();
    }
}
