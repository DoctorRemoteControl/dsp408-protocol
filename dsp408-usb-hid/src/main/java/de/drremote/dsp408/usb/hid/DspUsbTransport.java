package de.drremote.dsp408.usb.hid;

import de.drremote.dsp408.protocol.DecodedFrame;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Local HID connection for complete DSP frames. The caller owns the session protocol. */
public interface DspUsbTransport extends AutoCloseable {
    String OUT8_GAIN_FIRMWARE = "FIR408 V0113P";
    int OUT8_GAIN_CHANNEL = 11;

    @FunctionalInterface
    interface Opener {
        DspUsbTransport open(Optional<String> selector) throws IOException;
    }

    static List<DspUsbDevice> listDevices() throws IOException {
        if (isWindowsHost()) {
            return HidApiHandle.enumerateWindows().stream().map(WindowsDspUsb.Interface::device).toList();
        }
        if (supportsOut8GainOnHost()) {
            return LinuxDspUsb.discover(Path.of("/sys/class/hidraw"), Path.of("/dev"));
        }
        throw new IOException("Direct DSP USB is available on Linux and Windows");
    }

    static DspUsbTransport open(Optional<String> selector) throws IOException {
        if (isWindowsHost()) {
            var device = WindowsDspUsb.select(HidApiHandle.enumerateWindows(), selector);
            return new UsbReportTransport(HidApiHandle.openWindows(device), false, "usb:" + device.selector());
        }
        var device = LinuxDspUsb.select(listDevices(), selector);
        var sysfs = Path.of("/sys/class/hidraw");
        var endpoint = LinuxDspUsb.linkEndpoint(sysfs, device);
        var handle = HidApiHandle.open(device);
        var confirmed = LinuxDspUsb.linkEndpoint(sysfs, device);
        return new UsbReportTransport(handle, true, endpoint.equals(confirmed) ? endpoint.orElse(null) : null);
    }

    static boolean isWindowsHost() {
        return System.getProperty("os.name", "").startsWith("Windows");
    }

    /** The Out8 gain write has hardware verification on Linux. */
    static boolean supportsOut8GainOnHost() {
        return System.getProperty("os.name", "").equals("Linux");
    }

    /** Checks a USB session or read payload before opening a device. */
    static void validateSessionOrReadPayload(byte[] payload) {
        UsbReportTransport.validateSessionOrReadPayload(payload);
    }

    /** Number of native user slots for an exact, addressed USB identity reply. */
    static int presetSlotCount(byte[] identity) {
        return UsbReportTransport.presetSlotCount(identity);
    }

    /** Writes a supported session or read request and returns the unpadded DSP frame. */
    byte[] writePayload(byte[] payload) throws IOException;

    /** Sends the bench-confirmed gain command. The caller owns ACK and fresh readback. */
    default byte[] writeOut8Gain(byte[] payload) throws IOException {
        throw new IllegalArgumentException("Out8 gain writes are unavailable on this USB transport");
    }

    /** True after a supported DSP408 or FIR408 identity reply on a selected HID endpoint. */
    default boolean supportsProcessingWrites() { return false; }

    /** Sends one validated FIR gain (Linux), output crossover, FIR/IIR mode, PEQ or dynamics record. The caller checks ACK and device readback. */
    default byte[] writeProcessing(byte[] payload) throws IOException {
        throw new IllegalArgumentException("Checked processing writes are unavailable on this USB transport");
    }

    /** True after a supported preset firmware identity reply on a selected HID endpoint. */
    default boolean supportsPresetWrites() { return false; }

    /** Sends a checked native preset recall, name or store request. The caller verifies the reply and the live settings. */
    default byte[] writePreset(byte[] payload) throws IOException {
        throw new IllegalArgumentException("Checked preset writes are unavailable on this USB transport");
    }

    /** Endpoint for a checked Mini link plan after an exact firmware identity reply. */
    default Optional<String> miniLinkEndpoint() {
        return Optional.empty();
    }

    /** Sends one checked Mini link row. The caller verifies the ACK and both channel banks. */
    default byte[] writeMiniLinkRow(int selector, int mask) throws IOException {
        throw new IllegalArgumentException("Mini link writes are unavailable on this USB transport");
    }

    /** Sends the checked Mini link completion command. The caller verifies the ACK and fresh configuration. */
    default byte[] finishMiniLinkEdit() throws IOException {
        throw new IllegalArgumentException("Mini link writes are unavailable on this USB transport");
    }

    /** Reads one checksum-valid DSP reply or returns empty when the deadline expires. */
    Optional<DecodedFrame> readFrame(Duration timeout) throws IOException;

    @Override
    void close();
}
