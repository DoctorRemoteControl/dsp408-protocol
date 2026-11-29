# DSP408 protocol library

[![Verify](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml/badge.svg)](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml)

Java 21 libraries shared by DSP Raider, the TCP proxy and the OSGi controller.
Use `dsp408-protocol` for framing, immutable frame data, hex helpers and payload
metadata. Use `dsp408-usb-hid` to exchange DSP frames over USB HID on Linux and
Windows. Applications supply the device connection workflow and firmware-specific
parameter catalogs. [USB transport](dsp408-usb-hid/README.md)

**Mini and Mini Pro over USB.** Java applications use `DspUsbTransport` to
exchange HID frames with devices that identify as `4x4MINI V010` or
`4x4MINIPRO V010`. The application selects the configuration layout from
the returned identity. For a USB snapshot or capture analysis, start with
[DSP Raider](https://github.com/DoctorRemoteControl/DSP408-Raider#read-or-capture-a-live-device).

## Building

Install both modules with JDK 21 and Maven before building a standalone
consumer. Run the following commands from the `dsp408-protocol` checkout.

```bash
mvn -B -ntp install
mvn -B -ntp -f dsp408-usb-hid/pom.xml install
```

The second module resolves the wire library from the local Maven repository.
For the wire codec alone, use the first command. Maven needs access to its
build dependencies on the first build. In the shared DSP408 workspace, the
reactor builds both modules before their consumers. [Multi-project build](https://github.com/DoctorRemoteControl/DSP408-Raider/blob/main/docs/DEVELOPMENT.md#building)

| Maven coordinate | OSGi export | Runtime dependencies |
| --- | --- | --- |
| `de.drremote:dsp408-protocol:0.1.0-SNAPSHOT` | `de.drremote.dsp408.protocol` at `0.1.0` | none |
| `de.drremote:dsp408-usb-hid:0.1.0-SNAPSHOT` | `de.drremote.dsp408.usb.hid` at `0.1.0` | wire library and JNA 5.17.0, with bundled HID bindings |

## Automated verification

The [GitHub Actions workflow](.github/workflows/verify.yml) prepares a
Java 21 verification build on Linux and Windows for pushes, pull requests and
manual runs. It uses pinned action revisions and a fresh temporary Maven
repository. Frame tests use synthetic or saved data. The Windows job also
loads the packaged HID library and enumerates interfaces without opening a DSP.

Raider, the proxy and Open-DSP408-Controller record the protocol source commit
in their `ci/protocol-revision` files. Their CI builds use the pinned source.
For the same result in a standalone checkout, install both modules from that
commit. Maven artifacts are built from source. The repository currently has
no project license file. [GitHub Actions](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml)

## Choosing the right API

Encode and decode a frame locally to check its payload and checksum.

```java
import de.drremote.dsp408.protocol.DspFrameCodec;
import de.drremote.dsp408.protocol.Hex;

class FrameExample {
    public static void main(String[] args) {
        byte[] payload = {0x00, 0x01, 0x01, 0x13};
        var frame = DspFrameCodec.decode(DspFrameCodec.encode(payload));
        System.out.println(frame.checksumValid()); // true
        System.out.println(Hex.bytes(frame.payload())); // 00 01 01 13
    }
}
```

| API | Purpose / boundary |
| --- | --- |
| `DspFrameCodec.encode` | wrap a payload in a complete frame |
| `DspFrameCodec.decode` | read an already delimited diagnostic frame; check checksum status afterward |
| `DspFrameCodec.readFrame` | read a standard frame with a declared length field from a stream |
| `DspFrameDecoder` | process TCP fragments incrementally; one instance per direction |
| `DspPayloads` | identify commands and read-block indices from bytes |
| `Hex` | display bytes and parse hex input |

`DecodedFrame` copies its arrays. Parameter consumers must not treat an
invalid checksum status as a confirmed device value. Diagnostic loggers can
retain the faulty frame as such. A `10 03` byte sequence inside the payload
is not a premature frame terminator. The incremental decoder buffers at most
263 bytes.

The framing API preserves the wire bytes while consumers choose the
configuration block range and field offsets after reading the device
identity. For example, the final configuration block carries 48 data bytes
on DSP408 V0104 and six on FIR408 V0113P.

See the Karaf feature wiring and dependency direction in the
[Workspace architecture](https://github.com/DoctorRemoteControl/DSP408-Raider/blob/main/docs/ARCHITECTURE.md).
