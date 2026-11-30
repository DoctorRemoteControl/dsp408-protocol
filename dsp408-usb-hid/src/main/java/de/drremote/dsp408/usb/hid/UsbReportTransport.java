package de.drremote.dsp408.usb.hid;

import de.drremote.dsp408.protocol.DecodedFrame;
import de.drremote.dsp408.protocol.DspFrameCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

final class UsbReportTransport implements DspUsbTransport {
    private static final int REPORT_SIZE = 64;
    private static final int HEADER_SIZE = 5;
    private static final int MIN_FRAME_SIZE = 9;
    private static final int READ_SLICE_MS = 25;

    private static final byte[] VERIFIED_ID = OUT8_GAIN_FIRMWARE.getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FIR_V0115P_ID = "FIR408 V0115P".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CLASSIC_ID = "DSP408 V0104".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PADDED_CLASSIC_ID = "DSP408 V0104 ".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MINI_ID = "4x4MINI V010".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MINI_PRO_ID = "4x4MINIPRO V010".getBytes(StandardCharsets.US_ASCII);
    private static final List<byte[]> CLASSIC_PRESET_IDS = List.of("DSP204 V0104 ", "DSP204 V0104P",
            "DSP206 V0104 ", "DSP206 V0104P", "DSP408 V0104 ", "DSP408 V0104P").stream()
            .map(version -> version.getBytes(StandardCharsets.US_ASCII)).toList();
    private static final int MAX_GAIN_RAW = 400;

    private final ReentrantLock io = new ReentrantLock(true);
    private enum WriteScope { SESSION, OUT8_GAIN, MINI_LINK, PROCESSING, PRESET }

    private final boolean gainWritesSupported;
    private final String linkEndpoint;
    private HidHandle handle;
    private boolean identityRequested;
    private boolean gainFirmwareConfirmed;
    private boolean classicFirmwareConfirmed;
    private boolean miniFirmwareConfirmed;
    private int writablePresetSlots;

    UsbReportTransport(HidHandle handle) {
        this(handle, true);
    }

    UsbReportTransport(HidHandle handle, boolean gainWritesSupported) {
        this(handle, gainWritesSupported, null);
    }

    UsbReportTransport(HidHandle handle, boolean gainWritesSupported, String linkEndpoint) {
        this.handle = handle;
        this.gainWritesSupported = gainWritesSupported;
        this.linkEndpoint = linkEndpoint;
    }

    /** Writes one HID report and returns the unpadded DSP frame for logging. */
    @Override
    public byte[] writePayload(byte[] payload) throws IOException {
        payload = payload.clone();
        validateSessionOrReadPayload(payload);
        return writeReport(payload, WriteScope.SESSION);
    }

    @Override
    public byte[] writeOut8Gain(byte[] payload) throws IOException {
        if (!gainWritesSupported) {
            throw new IllegalArgumentException("Out8 gain writes require Linux USB");
        }
        byte[] command = payload.clone();
        if (command.length != 7 || command[0] != 0 || command[1] != 1 || command[2] != 4
                || command[3] != 0x34 || command[4] != OUT8_GAIN_CHANNEL
                || (Byte.toUnsignedInt(command[5]) | Byte.toUnsignedInt(command[6]) << 8) > MAX_GAIN_RAW) {
            throw new IllegalArgumentException("Expected the verified Out8 gain command");
        }
        return writeReport(command, WriteScope.OUT8_GAIN);
    }

    @Override
    public boolean supportsProcessingWrites() {
        io.lock();
        try {
            return linkEndpoint != null && (gainFirmwareConfirmed || classicFirmwareConfirmed);
        } finally {
            io.unlock();
        }
    }

    @Override
    public byte[] writeProcessing(byte[] payload) throws IOException {
        return writeReport(payload.clone(), WriteScope.PROCESSING);
    }

    @Override
    public boolean supportsPresetWrites() {
        io.lock();
        try {
            return linkEndpoint != null && writablePresetSlots > 0;
        } finally {
            io.unlock();
        }
    }

    @Override
    public byte[] writePreset(byte[] payload) throws IOException {
        return writeReport(payload.clone(), WriteScope.PRESET);
    }

    private boolean validPresetWrite(byte[] payload) {
        if (!supportsPresetWrites() || payload.length < 4 || payload[0] != 0 || payload[1] != 1
                || Byte.toUnsignedInt(payload[2]) != payload.length - 3) return false;
        return switch (payload[3]) {
            case 0x20 -> payload.length == 5 && Byte.toUnsignedInt(payload[4]) <= writablePresetSlots;
            case 0x21 -> payload.length == 5 && Byte.toUnsignedInt(payload[4]) <= writablePresetSlots && payload[4] != 0;
            case 0x26 -> payload.length == 18;
            default -> false;
        };
    }

    @Override
    public Optional<String> miniLinkEndpoint() {
        io.lock();
        try {
            return miniFirmwareConfirmed ? Optional.ofNullable(linkEndpoint) : Optional.empty();
        } finally {
            io.unlock();
        }
    }

    @Override
    public byte[] writeMiniLinkRow(int selector, int mask) throws IOException {
        int self = 1 << (selector & 3);
        if (selector < 0 || selector >= 8 || mask < 0 || mask >= 16
                || (mask != 0 && ((mask & self) == 0 || (mask & (self - 1)) != 0))) {
            throw new IllegalArgumentException("Invalid Mini link selector or role mask");
        }
        return writeReport(new byte[]{0, 1, 3, 0x3B, (byte) selector, (byte) mask}, WriteScope.MINI_LINK);
    }

    @Override
    public byte[] finishMiniLinkEdit() throws IOException {
        return writeReport(new byte[]{0, 1, 1, 0x12}, WriteScope.MINI_LINK);
    }

    private byte[] writeReport(byte[] payload, WriteScope scope) throws IOException {
        byte[] frame = DspFrameCodec.encode(payload);
        io.lock();
        try {
            if (scope == WriteScope.PROCESSING && (!supportsProcessingWrites()
                    || !UsbProcessingCommand.valid(payload, gainFirmwareConfirmed)
                    || payload[3] == 0x34 && !gainWritesSupported)) {
                throw new IllegalArgumentException("Invalid processing edit for the connected DSP USB profile");
            }
            if (scope == WriteScope.OUT8_GAIN && !gainFirmwareConfirmed) {
                throw new IllegalArgumentException("USB Out8 gain requires a confirmed FIR408 V0113P identity");
            }
            if (scope == WriteScope.MINI_LINK && (!miniFirmwareConfirmed || linkEndpoint == null)) {
                throw new IllegalArgumentException("USB link writes require a confirmed Mini identity and endpoint");
            }
            if (scope == WriteScope.PRESET && !validPresetWrite(payload)) {
                throw new IllegalArgumentException("Invalid preset command for the connected DSP USB profile");
            }
            requireOpen().write(Arrays.copyOf(frame, REPORT_SIZE));
            if (payload[3] == 0x10 || payload[3] == 0x13) {
                identityRequested = payload[3] == 0x13;
                gainFirmwareConfirmed = false;
                classicFirmwareConfirmed = false;
                miniFirmwareConfirmed = false;
                writablePresetSlots = 0;
            }
            return frame;
        } catch (IOException error) {
            close();
            throw error;
        } finally {
            io.unlock();
        }
    }

    /** Reads one valid DSP frame or returns empty when the deadline expires. */
    @Override
    public Optional<DecodedFrame> readFrame(Duration timeout) throws IOException {
        if (timeout.isNegative()) throw new IllegalArgumentException("USB read timeout must be nonnegative");
        long deadline = System.nanoTime() + timeout.toNanos();
        byte[] report = new byte[REPORT_SIZE];
        do {
            io.lock();
            try {
                long remaining = deadline - System.nanoTime();
                int wait = (int) Math.clamp(TimeUnit.NANOSECONDS.toMillis(remaining), 0, READ_SLICE_MS);
                int count = requireOpen().read(report, wait == 0 && remaining > 0 ? 1 : wait);
                var frame = decodeReport(report, count);
                if (frame.isPresent()) {
                    if (identityRequested) recordIdentity(frame.orElseThrow().payload());
                    return frame;
                }
            } catch (IOException error) {
                close();
                throw error;
            } finally {
                io.unlock();
            }
        } while (deadline - System.nanoTime() > 0);
        return Optional.empty();
    }

    private void recordIdentity(byte[] reply) {
        if (reply[3] == 0x13) {
            identityRequested = false;
            gainFirmwareConfirmed = matchesIdentity(reply, VERIFIED_ID);
            classicFirmwareConfirmed = matchesIdentity(reply, CLASSIC_ID) || matchesIdentity(reply, PADDED_CLASSIC_ID);
            miniFirmwareConfirmed = matchesIdentity(reply, MINI_ID) || matchesIdentity(reply, MINI_PRO_ID);
            writablePresetSlots = presetSlotCount(reply);
        }
    }

    static int presetSlotCount(byte[] reply) {
        if (reply == null || reply.length < 4 || reply[0] != 1 || reply[1] != 0
                || Byte.toUnsignedInt(reply[2]) != reply.length - 3 || reply[3] != 0x13) return 0;
        if (matchesIdentity(reply, MINI_ID) || matchesIdentity(reply, MINI_PRO_ID)) return 30;
        if (CLASSIC_PRESET_IDS.stream().anyMatch(version -> matchesIdentity(reply, version))) return 20;
        if (matchesIdentity(reply, VERIFIED_ID) || matchesIdentity(reply, FIR_V0115P_ID)) return 19;
        return 0;
    }

    private static boolean matchesIdentity(byte[] reply, byte[] version) {
        return Arrays.equals(reply, 4, reply.length, version, 0, version.length);
    }

    private static Optional<DecodedFrame> decodeReport(byte[] report, int count) {
        if (count < HEADER_SIZE || report[0] != DspFrameCodec.DLE || report[1] != DspFrameCodec.STX
                || report[2] != 1 || report[3] != 0) {
            return Optional.empty();
        }
        int length = Byte.toUnsignedInt(report[4]) + 8;
        if (length < MIN_FRAME_SIZE || length > count || length > REPORT_SIZE
                || report[length - 3] != DspFrameCodec.DLE || report[length - 2] != DspFrameCodec.ETX) {
            return Optional.empty();
        }
        DecodedFrame frame = DspFrameCodec.decode(Arrays.copyOf(report, length));
        return frame.checksumValid() ? Optional.of(frame) : Optional.empty();
    }

    static void validateSessionOrReadPayload(byte[] payload) {
        if (payload.length > REPORT_SIZE - 5) {
            throw new IllegalArgumentException("DSP frame does not fit a 64-byte USB report");
        }
        if (!isSessionOrRead(payload)) {
            throw new IllegalArgumentException("This USB transport supports DSP session and read requests");
        }
    }

    private static boolean isSessionOrRead(byte[] payload) {
        if (payload.length < 4 || payload[0] != 0 || payload[1] != 1 || payload[2] != payload.length - 3) {
            return false;
        }
        return switch (Byte.toUnsignedInt(payload[3])) {
            case 0x10, 0x12, 0x13, 0x14, 0x22, 0x2C, 0x40 -> payload.length == 4;
            case 0x27, 0x29 -> payload.length == 5;
            case 0x56 -> payload.length == 7;
            default -> false;
        };
    }

    private HidHandle requireOpen() throws IOException {
        if (handle == null) throw new IOException("DSP USB transport is closed");
        return handle;
    }

    @Override
    public void close() {
        io.lock();
        try {
            if (handle != null) {
                HidHandle current = handle;
                handle = null;
                identityRequested = false;
                gainFirmwareConfirmed = false;
                classicFirmwareConfirmed = false;
                miniFirmwareConfirmed = false;
                writablePresetSlots = 0;
                current.close();
            }
        } finally {
            io.unlock();
        }
    }
}
