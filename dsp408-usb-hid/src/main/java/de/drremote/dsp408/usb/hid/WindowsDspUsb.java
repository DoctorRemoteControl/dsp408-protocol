package de.drremote.dsp408.usb.hid;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

final class WindowsDspUsb {
    static final int VENDOR_ID = 0x0168;
    static final int PRODUCT_ID = 0x0821;
    private static final String USB_HID_PREFIX = "\\\\?\\hid#vid_0168&pid_0821";
    private static final int REPORT_BITS = 512;

    private WindowsDspUsb() { }

    record Interface(String nativePath, String name) {
        DspUsbDevice device() {
            return new DspUsbDevice(null, VENDOR_ID, PRODUCT_ID, name, false, false, selector());
        }

        String selector() {
            try {
                byte[] path = nativePath.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
                return "hid:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(path));
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException("The JVM must provide SHA-256", impossible);
            }
        }
    }

    static boolean isDspInterface(String path, int vendor, int product, int usagePage, int usage) {
        if (path == null || vendor != VENDOR_ID || product != PRODUCT_ID || usagePage != 1 || usage != 0
                || path.length() <= USB_HID_PREFIX.length()) {
            return false;
        }
        char separator = path.charAt(USB_HID_PREFIX.length());
        return (separator == '#' || separator == '&')
                && path.regionMatches(true, 0, USB_HID_PREFIX, 0, USB_HID_PREFIX.length());
    }

    static Interface select(List<Interface> devices, Optional<String> selector) throws IOException {
        if (selector.isPresent()) {
            String key = selector.orElseThrow().toLowerCase(Locale.ROOT);
            if (!key.matches("hid:[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Select a Windows device using a hid: identifier from USB discovery");
            }
            return devices.stream().filter(device -> device.selector().equals(key)).findFirst()
                    .orElseThrow(() -> new IOException("Selected Windows DSP USB interface is unavailable: " + key));
        }
        if (devices.isEmpty()) throw new IOException("No supported DSP USB device found");
        if (devices.size() > 1) {
            throw new IOException("Multiple DSP USB devices found. Select a hid: identifier explicitly");
        }
        return devices.getFirst();
    }

    // Windows HIDAPI reconstructs the descriptor from preparsed data. Check the
    // report layout even when item ordering and grouping differ from Linux sysfs.
    static boolean matchesReportLayout(byte[] descriptor) {
        int size = 0;
        int count = 0;
        int inputBits = 0;
        int outputBits = 0;
        for (int offset = 0; offset < descriptor.length;) {
            int prefix = Byte.toUnsignedInt(descriptor[offset++]);
            int length = prefix & 3;
            if (length == 3) length = 4;
            if (prefix == 0xFE || length > descriptor.length - offset) return false;
            long value = 0;
            for (int i = 0; i < length; i++) {
                value |= (long) Byte.toUnsignedInt(descriptor[offset++]) << (8 * i);
            }
            switch (prefix & ~3) {
                case 0x74 -> {
                    if (value > REPORT_BITS) return false;
                    size = (int) value;
                }
                case 0x94 -> {
                    if (value > REPORT_BITS) return false;
                    count = (int) value;
                }
                case 0x80 -> inputBits += size * count;
                case 0x90 -> outputBits += size * count;
                case 0x84, 0xA4, 0xB4, 0xB0 -> { return false; }
                default -> { }
            }
            if (inputBits > REPORT_BITS || outputBits > REPORT_BITS) return false;
        }
        return inputBits == REPORT_BITS && outputBits == REPORT_BITS;
    }
}
