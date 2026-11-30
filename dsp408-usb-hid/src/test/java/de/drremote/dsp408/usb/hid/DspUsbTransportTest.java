package de.drremote.dsp408.usb.hid;

import de.drremote.dsp408.protocol.DspFrameCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DspUsbTransportTest {
    private static final HexFormat HEX = HexFormat.of();

    @Test
    void sendsOneUnnumberedReportForEachHandshakeCommand() throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle)) {
            for (String example : new String[]{"100200010110100311", "100200010113100312"}) {
                byte[] frame = HEX.parseHex(example);
                assertArrayEquals(frame, transport.writePayload(Arrays.copyOfRange(frame, 2, 6)));
                assertArrayEquals(Arrays.copyOf(frame, 64), handle.written);
            }
            assertThrows(IllegalArgumentException.class, () -> transport.writePayload(new byte[60]));
            assertEquals(2, handle.writes);
        }
        assertTrue(handle.closed);
    }

    @Test
    void ignoresInvalidReportsAndUsesInnerLengthIgnoringPadding() throws Exception {
        var handle = new FakeHandle();
        byte[] payload = HEX.parseHex("0100021041");
        byte[] frame = DspFrameCodec.encode(payload);
        byte[] badChecksum = Arrays.copyOf(frame, 64);
        badChecksum[frame.length - 1] ^= 1;
        byte[] badTrailer = Arrays.copyOf(frame, 64);
        badTrailer[frame.length - 2] ^= 1;
        byte[] badLength = Arrays.copyOf(frame, 64);
        badLength[4] = (byte) 255;
        byte[] good = Arrays.copyOf(frame, 64);
        Arrays.fill(good, frame.length, good.length, (byte) 0xff);
        byte[] echoedRequest = Arrays.copyOf(DspFrameCodec.encode(HEX.parseHex("00010110")), 64);
        handle.input.addAll(Arrays.asList(badChecksum, badTrailer, badLength, echoedRequest, good));
        try (var transport = new UsbReportTransport(handle)) {
            assertArrayEquals(payload, transport.readFrame(Duration.ofSeconds(1)).orElseThrow().payload());
            assertTrue(transport.readFrame(Duration.ofMillis(1)).isEmpty());
        }
    }

    @Test
    void decodesFir408WireFramesObservedOnUsb() throws Exception {
        var handle = new FakeHandle();
        // The inner frames were captured on V0113P. Replace the report tails,
        // which contained residual device data, with synthetic padding.
        var frames = List.of(
                "10020100021033100321",
                "100201000e1346495234303820563031313350100359",
                "100201000101100300");
        for (String captured : frames) {
            byte[] frame = HEX.parseHex(captured);
            byte[] report = Arrays.copyOf(frame, 64);
            Arrays.fill(report, frame.length, report.length, (byte) 0xA5);
            handle.input.add(report);
        }
        try (var transport = new UsbReportTransport(handle)) {
            for (String captured : frames) {
                var decoded = transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
                assertTrue(decoded.checksumValid());
                assertArrayEquals(HEX.parseHex(captured), decoded.raw());
            }
        }
    }

    @Test
    void rejectsParameterWritesBeforeNativeIo() throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle)) {
            assertThrows(IllegalArgumentException.class,
                    () -> transport.writePayload(HEX.parseHex("000103350001")));
            assertEquals(0, handle.writes);
        }
    }

    @Test
    void permitsOnlyTheExplicitOut8GainPathAfterAValidatedFir408Identity() throws Exception {
        var handle = new FakeHandle();
        byte[] gain = HEX.parseHex("000104340b1301");
        try (var transport = new UsbReportTransport(handle)) {
            assertThrows(IllegalArgumentException.class, () -> transport.writeOut8Gain(gain));
            assertEquals(0, handle.writes);
            transport.writePayload(HEX.parseHex("00010113"));
            byte[] identity = HEX.parseHex("100201000e1346495234303820563031313350100359");
            handle.input.add(Arrays.copyOf(identity, 64));
            assertTrue(transport.readFrame(Duration.ofSeconds(1)).orElseThrow().checksumValid());
            assertThrows(IllegalArgumentException.class, () -> transport.writePayload(gain));
            assertThrows(IllegalArgumentException.class,
                    () -> transport.writeOut8Gain(HEX.parseHex("000104340a1301")));
            assertThrows(IllegalArgumentException.class,
                    () -> transport.writeOut8Gain(HEX.parseHex("000104340b9101")));
            assertEquals(1, handle.writes);
            assertArrayEquals(DspFrameCodec.encode(gain), transport.writeOut8Gain(gain));
            assertArrayEquals(Arrays.copyOf(DspFrameCodec.encode(gain), 64), handle.written);

            transport.writePayload(HEX.parseHex("00010113"));
            byte[] other = DspFrameCodec.encode(HEX.parseHex("0100051354455354"));
            handle.input.add(Arrays.copyOf(other, 64));
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertThrows(IllegalArgumentException.class, () -> transport.writeOut8Gain(gain));
            assertEquals(3, handle.writes);
        }
    }

    @Test
    void readOnlyHostCanReadFirIdentityAndCannotWriteGain() throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle, false)) {
            transport.writePayload(HEX.parseHex("00010113"));
            byte[] identity = HEX.parseHex("100201000e1346495234303820563031313350100359");
            handle.input.add(Arrays.copyOf(identity, 64));
            assertArrayEquals(identity, transport.readFrame(Duration.ofSeconds(1)).orElseThrow().raw());
            assertThrows(IllegalArgumentException.class,
                    () -> transport.writeOut8Gain(HEX.parseHex("000104340b1301")));
            assertEquals(1, handle.writes);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4x4MINI V010", "4x4MINIPRO V010"})
    void miniLinkWritesRequireTheExactRequestedIdentityAndTypedOperation(String firmware) throws Exception {
        var handle = new FakeHandle();
        byte[] gain = HEX.parseHex("000104340b1301");
        byte[] row = HEX.parseHex("0001033b0409");
        try (var transport = new UsbReportTransport(handle, false, "usb:fixture")) {
            assertThrows(IllegalArgumentException.class, () -> transport.writePayload(row));
            assertThrows(IllegalArgumentException.class, () -> transport.writeMiniLinkRow(4, 9));
            assertThrows(IllegalArgumentException.class, transport::finishMiniLinkEdit);
            assertEquals(0, handle.writes);

            queueIdentity(handle, firmware);
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.miniLinkEndpoint().isEmpty());
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware + " ");
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.miniLinkEndpoint().isEmpty());
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware);
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertEquals("usb:fixture", transport.miniLinkEndpoint().orElseThrow());
            assertThrows(IllegalArgumentException.class, () -> transport.writePayload(row));
            assertThrows(IllegalArgumentException.class, () -> transport.writeOut8Gain(gain));
            for (int[] bad : new int[][]{{-1, 1}, {8, 1}, {4, 16}, {4, -1}, {4, 8}, {7, 9}}) {
                assertThrows(IllegalArgumentException.class, () -> transport.writeMiniLinkRow(bad[0], bad[1]));
            }
            assertEquals(2, handle.writes);
            assertArrayEquals(DspFrameCodec.encode(row), transport.writeMiniLinkRow(4, 9));
            assertArrayEquals(DspFrameCodec.encode(HEX.parseHex("0001033b0700")), transport.writeMiniLinkRow(7, 0));
            assertArrayEquals(DspFrameCodec.encode(HEX.parseHex("00010112")), transport.finishMiniLinkEdit());
            assertEquals(5, handle.writes);
            transport.writePayload(HEX.parseHex("00010110"));
            assertTrue(transport.miniLinkEndpoint().isEmpty());
            assertThrows(IllegalArgumentException.class, transport::finishMiniLinkEdit);
        }
    }

    @Test
    void miniLinkWritesStayUnavailableWithoutAStableEndpoint() throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle)) {
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, "4x4MINI V010");
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.miniLinkEndpoint().isEmpty());
            assertThrows(IllegalArgumentException.class, () -> transport.writeMiniLinkRow(0, 9));
            assertEquals(1, handle.writes);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4x4MINI V010", "4x4MINIPRO V010"})
    void checkedMiniPresetsEnforceIdentityAddressAndSlotBounds(String firmware) throws Exception {
        var handle = new FakeHandle();
        byte[] recall = HEX.parseHex("000102201e");
        byte[] store = HEX.parseHex("000102211e");
        byte[] name = HEX.parseHex("00010f264e616d6520202020202020202020");
        try (var transport = new UsbReportTransport(handle, false, "usb:fixture")) {
            assertFalse(transport.supportsPresetWrites());
            assertThrows(IllegalArgumentException.class, () -> transport.writePreset(recall));
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware);
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.supportsPresetWrites());
            for (byte[] valid : List.of(recall, store, name, HEX.parseHex("0001022000"))) {
                assertThrows(IllegalArgumentException.class, () -> transport.writePayload(valid));
                assertArrayEquals(DspFrameCodec.encode(valid), transport.writePreset(valid));
            }
            for (String invalid : List.of("000102201f", "0001022100", "000202211e", "00010226ff", "00010112")) {
                assertThrows(IllegalArgumentException.class, () -> transport.writePreset(HEX.parseHex(invalid)));
            }
            assertEquals(5, handle.writes);
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware + " ");
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertFalse(transport.supportsPresetWrites());
            assertThrows(IllegalArgumentException.class, () -> transport.writePreset(store));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DSP204 V0104 ", "DSP204 V0104P", "DSP206 V0104 ", "DSP206 V0104P",
            "DSP408 V0104 ", "DSP408 V0104P"})
    void checkedClassicUsbPresetsEndAtUserSlotTwenty(String firmware) throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle, false, "usb:fixture")) {
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware);
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.supportsPresetWrites());
            byte[] selection = HEX.parseHex("0001022114");
            assertArrayEquals(DspFrameCodec.encode(selection), transport.writePreset(selection));
            assertThrows(IllegalArgumentException.class, () -> transport.writePreset(HEX.parseHex("0001022115")));
            assertThrows(IllegalArgumentException.class, () -> transport.writePreset(HEX.parseHex("000102211e")));
            assertEquals(2, handle.writes);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"FIR408 V0113P", "FIR408 V0115P"})
    void checkedFirUsbPresetsEndAtUserSlotNineteen(String firmware) throws Exception {
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle, false, "usb:fixture")) {
            transport.writePayload(HEX.parseHex("00010113"));
            queueIdentity(handle, firmware);
            transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
            assertTrue(transport.supportsPresetWrites());
            byte[] selection = HEX.parseHex("0001022113");
            assertArrayEquals(DspFrameCodec.encode(selection), transport.writePreset(selection));
            assertThrows(IllegalArgumentException.class, () -> transport.writePreset(HEX.parseHex("0001022114")));
        }
    }

    @Test
    void checkedProcessingMatchesTheRequestedIdentityAndRecordShape() throws Exception {
        byte[] peq = HEX.parseHex("00010a330b087800aa00150001");
        byte[] firLimiter = HEX.parseHex("00010c3f0b0f00090013000000a000");
        byte[] classicLimiter = HEX.parseHex("00010a3f0b090013000000a000");
        var handle = new FakeHandle();
        try (var transport = new UsbReportTransport(handle, true, "usb:fixture")) {
            assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(peq));
            for (String firmware : List.of("FIR408 V0113P", "DSP408 V0104", "DSP408 V0104 ",
                    "FIR408 V0115P", "DSP408 V0104P", "DSP408 V0104  ")) {
                transport.writePayload(HEX.parseHex("00010113"));
                queueIdentity(handle, firmware);
                transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
                boolean fir = firmware.equals("FIR408 V0113P");
                assertThrows(IllegalArgumentException.class, () -> transport.writePayload(peq));
                if (!fir && !firmware.equals("DSP408 V0104") && !firmware.equals("DSP408 V0104 ")) {
                    assertFalse(transport.supportsProcessingWrites());
                    assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(peq));
                    continue;
                }
                assertTrue(transport.supportsProcessingWrites());
                assertArrayEquals(DspFrameCodec.encode(peq), transport.writeProcessing(peq));
                byte[] limiter = fir ? firLimiter : classicLimiter;
                assertArrayEquals(DspFrameCodec.encode(limiter), transport.writeProcessing(limiter));
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(fir ? classicLimiter : firLimiter));
                byte[] crossover = peq.clone();
                crossover[5] = 9;
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(crossover));
            }
        }
    }

    @Test
    void firGainAcceptsAllPhysicalSelectorsOnlyOnTheConfirmedLinuxEndpoint() throws Exception {
        for (boolean enabled : new boolean[]{true, false}) {
            var handle = new FakeHandle();
            try (var transport = new UsbReportTransport(handle, enabled, "usb:fixture")) {
                byte[] gain = HEX.parseHex("00010434009001");
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(gain));
                transport.writePayload(HEX.parseHex("00010113"));
                queueIdentity(handle, "DSP408 V0104");
                transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(gain));
                transport.writePayload(HEX.parseHex("00010113"));
                queueIdentity(handle, "FIR408 V0113P");
                transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
                for (int channel = 0; channel < 12; channel++) {
                    gain[4] = (byte)channel;
                    assertThrows(IllegalArgumentException.class, () -> transport.writePayload(gain));
                    if (enabled) assertArrayEquals(DspFrameCodec.encode(gain), transport.writeProcessing(gain));
                    else assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(gain));
                }
                gain[4] = 12;
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(gain));
                gain[4] = 0;
                gain[5] += 1;
                assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(gain));
            }
        }
    }

    @Test
    void firFiltersValidatePayloadsOnlyOnTheExactFirProfile() throws Exception {
        for (boolean fir : new boolean[]{true, false}) {
            var handle = new FakeHandle();
            try (var transport = new UsbReportTransport(handle, false, "usb:fixture")) {
                transport.writePayload(HEX.parseHex("00010113"));
                queueIdentity(handle, fir ? "FIR408 V0113P" : "DSP408 V0104");
                transport.readFrame(Duration.ofSeconds(1)).orElseThrow();
                for (String hex : new String[]{"0001034c0401", "000106320aaa000a24", "000106310b2c010014"}) {
                    byte[] payload = HEX.parseHex(hex);
                    assertThrows(IllegalArgumentException.class, () -> transport.writePayload(payload));
                    if (fir) assertArrayEquals(DspFrameCodec.encode(payload), transport.writeProcessing(payload));
                    else assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(payload));
                }
                for (String hex : new String[]{"0001034c0402","0001034c0301","000106320aaa001524","000106310baa001425",
                        "00010a4b05030aaa002c011800","00010a4b06030aaa002c011800", "00010a4b05040aaa002c011800","00010a4b05030aaa002c011900"}) {
                    assertThrows(IllegalArgumentException.class, () -> transport.writeProcessing(HEX.parseHex(hex)));
                }
            }
        }
    }

    private static void queueIdentity(FakeHandle handle, String version) {
        byte[] name = version.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[name.length + 4];
        payload[0] = 1;
        payload[2] = (byte) (name.length + 1);
        payload[3] = 0x13;
        System.arraycopy(name, 0, payload, 4, name.length);
        handle.input.add(Arrays.copyOf(DspFrameCodec.encode(payload), 64));
    }

    @Test
    void surfacesUnplugAndClosesNativeHandleExactlyOnce() throws Exception {
        var handle = new FakeHandle();
        handle.disconnected = true;
        var transport = new UsbReportTransport(handle);
        assertThrows(IOException.class, () -> transport.readFrame(Duration.ofMillis(50)));
        assertTrue(handle.closed);
        transport.close();
        assertThrows(IOException.class, () -> transport.writePayload(HEX.parseHex("00010110")));
    }

    private static final class FakeHandle implements HidHandle {
        final ArrayDeque<byte[]> input = new ArrayDeque<>();
        byte[] written;
        int writes;
        boolean closed;
        boolean disconnected;

        @Override
        public int read(byte[] buffer, int timeoutMillis) throws IOException {
            if (disconnected) throw new IOException("Device disconnected");
            byte[] report = input.poll();
            if (report == null) return 0;
            System.arraycopy(report, 0, buffer, 0, report.length);
            return report.length;
        }

        @Override
        public void write(byte[] report) {
            written = report.clone();
            writes++;
        }

        @Override
        public void close() {
            assertFalse(closed);
            closed = true;
        }
    }
}
