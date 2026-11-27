package de.drremote.dsp408.usb.hid;

import org.hid4java.jna.HidApi;
import org.hid4java.jna.HidDeviceStructure;
import org.hid4java.jna.HidrawHidApiLibrary;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

final class HidApiHandle implements HidHandle {
    private static final Set<String> OPEN = new HashSet<>();
    private static boolean initialized;

    private final String selector;
    private final HidDeviceStructure handle;

    private HidApiHandle(String selector, HidDeviceStructure handle) {
        this.selector = selector;
        this.handle = handle;
    }

    static synchronized HidApiHandle open(DspUsbDevice device) throws IOException {
        if (!device.readable() || !device.writable()) {
            throw new AccessDeniedException(device.selector(), null, "DSP USB requires read and write access");
        }
        return openNative(device.selector(), device.path().toString(), false);
    }

    static synchronized List<WindowsDspUsb.Interface> enumerateWindows() throws IOException {
        try {
            initialize();
            var interfaces = new TreeMap<String, WindowsDspUsb.Interface>();
            var listing = HidApi.enumerateDevices(WindowsDspUsb.VENDOR_ID, WindowsDspUsb.PRODUCT_ID);
            if (listing == null) return List.of();
            try {
                for (var entry = listing; entry != null; entry = entry.next()) {
                    if (!WindowsDspUsb.isDspInterface(entry.path, Short.toUnsignedInt(entry.vendor_id),
                            Short.toUnsignedInt(entry.product_id), Short.toUnsignedInt(entry.usage_page),
                            Short.toUnsignedInt(entry.usage))) continue;
                    String name = entry.product_string == null ? "" : entry.product_string.toString();
                    var device = new WindowsDspUsb.Interface(entry.path, name);
                    interfaces.putIfAbsent(device.selector(), device);
                }
            } finally {
                HidApi.freeEnumeration(listing);
            }
            return List.copyOf(interfaces.values());
        } catch (LinkageError error) {
            throw new IOException("Cannot load the native HID backend on this host", error);
        }
    }

    static synchronized HidApiHandle openWindows(WindowsDspUsb.Interface device) throws IOException {
        return openNative(device.selector(), device.nativePath(), true);
    }

    private static HidApiHandle openNative(String selector, String path, boolean checkWindowsDescriptor) throws IOException {
        if (OPEN.contains(selector)) throw new IOException("DSP USB device already in use: " + selector);
        try {
            initialize();
            var handle = HidApi.open(path);
            if (handle == null) throw new IOException("Cannot open DSP USB device: " + selector);
            boolean retained = false;
            try {
                if (checkWindowsDescriptor) {
                    byte[] buffer = new byte[4096];
                    int length = HidApi.getReportDescriptor(handle, buffer, buffer.length);
                    if (length <= 0 || length > buffer.length
                            || !WindowsDspUsb.matchesReportLayout(Arrays.copyOf(buffer, length))) {
                        throw new IOException("DSP USB interface must use unnumbered 64-byte reports: " + selector);
                    }
                }
                OPEN.add(selector);
                retained = true;
                return new HidApiHandle(selector, handle);
            } finally {
                if (!retained) HidApi.close(handle);
            }
        } catch (LinkageError error) {
            throw new IOException("Cannot load the native HID backend on this host", error);
        }
    }

    private static void initialize() throws IOException {
        if (!initialized) {
            HidApi.init();
            if (DspUsbTransport.isWindowsHost()) {
                String version = HidApi.getVersion();
                if (!"0.16.0".equals(version)) {
                    throw new IOException("Expected packaged Windows HIDAPI 0.16.0, found " + version);
                }
            }
            initialized = true;
        }
    }

    @Override
    public int read(byte[] report, int timeoutMillis) throws IOException {
        int count = HidApi.read(handle, report, timeoutMillis);
        if (count < 0) {
            // HIDAPI 0.16 keeps Windows read errors separately from hid_error.
            String detail = DspUsbTransport.isWindowsHost() ? selector : lastError();
            throw new IOException("DSP USB read failed: " + detail);
        }
        return count;
    }

    @Override
    public void write(byte[] report) throws IOException {
        // HidApi adds the zero report number before the 64 report bytes.
        int count = HidApi.write(handle, report, report.length, (byte) 0);
        if (count != report.length + 1) {
            throw new IOException("DSP USB write failed (" + count + " bytes): " + lastError());
        }
    }

    private String lastError() {
        var message = HidrawHidApiLibrary.INSTANCE.hid_error(handle.ptr());
        return message == null ? selector : message.getWideString(0);
    }

    @Override
    public void close() {
        synchronized (HidApiHandle.class) {
            try {
                HidApi.close(handle);
            } finally {
                OPEN.remove(selector);
            }
        }
    }
}
