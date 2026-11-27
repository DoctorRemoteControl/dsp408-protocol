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
            return new UsbReportTransport(HidApiHandle.openWindows(device), false);
        }
        var device = LinuxDspUsb.select(listDevices(), selector);
        return new UsbReportTransport(HidApiHandle.open(device));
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

    /** Writes a supported session or read request and returns the unpadded DSP frame. */
    byte[] writePayload(byte[] payload) throws IOException;

    /** Sends the bench-confirmed gain command. The caller owns ACK and fresh readback. */
    default byte[] writeOut8Gain(byte[] payload) throws IOException {
        throw new IllegalArgumentException("Out8 gain writes are unavailable on this USB transport");
    }

    /** Reads one checksum-valid DSP reply or returns empty when the deadline expires. */
    Optional<DecodedFrame> readFrame(Duration timeout) throws IOException;

    @Override
    void close();
}
