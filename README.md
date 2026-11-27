# DSP408 protocol library

[![Verify](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml/badge.svg)](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml)

Dependency-free Java 21 library for DSP Raider, the TCP proxy and the OSGi
controller. It contains framing, immutable frame data, hex helpers and payload
metadata. Connections, CLI, JSON and device-specific parameter catalogs live
in the respective consumers.

## Building

From the library directory:

```bash
mvn -B -ntp install
mvn -B -ntp -f dsp408-usb-hid/pom.xml verify
```

The first command verifies and installs the wire library in the local Maven
repository. The second checks and packages the [USB HID module](dsp408-usb-hid/README.md).
Use `install` for the HID module to make it available to a standalone consumer.
The workspace reactor builds both modules before their consumers.
See the [multi-project build instructions](https://github.com/DoctorRemoteControl/dsp-raider/blob/main/docs/DEVELOPMENT.md#building).

Maven coordinate: `de.drremote:dsp408-protocol:0.1.0-SNAPSHOT`. The JAR is also
an OSGi bundle and exports `de.drremote.dsp408.protocol` with package version
`0.1.0`.

## Automated verification

The [GitHub Actions workflow](.github/workflows/verify.yml) prepares a
Java 21 verification build on Linux and Windows for pushes, pull requests and
manual runs. It uses pinned action revisions and a fresh temporary Maven
repository. Frame tests use synthetic or saved data. The Windows job also
loads the packaged HID library and enumerates interfaces without opening a DSP.

Source repository: [DoctorRemoteControl/dsp408-protocol](https://github.com/DoctorRemoteControl/dsp408-protocol).
[GitHub Actions](https://github.com/DoctorRemoteControl/dsp408-protocol/actions/workflows/verify.yml)
records the result for each published revision. Raider, the proxy and
open-DSP-408 record this library's source revision in their respective
`ci/protocol-revision` files. Each consumer's CI builds against its pinned
revision. This repository
does not currently publish a Maven package. No license file has been selected.

## Choosing the right API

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

The same framing API carries DSP408 V0104 and FIR408 V0113P replies.
Consumers choose the firmware-specific block range and field offsets after
reading the device identity. In particular, the final block contains 48
configuration bytes on V0104 and six on V0113P.

See the Karaf feature wiring and dependency direction in the
[Workspace architecture](https://github.com/DoctorRemoteControl/dsp-raider/blob/main/docs/ARCHITECTURE.md).
