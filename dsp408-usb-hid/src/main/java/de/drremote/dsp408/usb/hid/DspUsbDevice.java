package de.drremote.dsp408.usb.hid;

import java.nio.file.Path;

/** A local HID interface. Its selector can change on reconnect. */
public record DspUsbDevice(Path path, int vendorId, int productId, String name,
                           boolean readable, boolean writable, String selector) {
    /** Linux device path and access flags. Windows discovery only supplies the selector. */
    public DspUsbDevice(Path path, int vendorId, int productId, String name, boolean readable, boolean writable) {
        this(path, vendorId, productId, name, readable, writable, path.toString());
    }
}
