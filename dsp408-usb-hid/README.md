# DSP408 USB HID transport

`de.drremote:dsp408-usb-hid:0.1.0-SNAPSHOT` provides a Java 21 API and a
Karaf bundle for Linux and Windows. The Linux backend uses hidraw and the
Windows backend uses the bundled Windows HIDAPI DLL. Both exchange complete
DSP frames with the shared `dsp408-protocol` codec.

For a standalone protocol checkout, run the [Maven install commands](../README.md#building).
The module bundles hid4java 0.8.0 and uses JNA 5.17.0. Linux bench tests confirmed
configuration reads on DSP408 V0104 and FIR408 V0113P. Windows CI checks that the
native library loads and enumeration completes. A physical DSP exchange under
native Windows remains unverified.

## Bundled Windows library

The Windows DLLs use [HIDAPI 0.16.0](https://github.com/libusb/hidapi/releases/tag/hidapi-0.16.0).
This release handles synchronous completion of output reports and drains
pending reads before closing a Windows handle. Linux uses the HIDAPI build
bundled by hid4java 0.8.0.

The x86 and x64 DLLs come from the published `hidapi-win.zip`. Its SHA-256 is
`ba51f9953914bb5071e8ca7b264271564f186d12f6e6c530f08c61f62e7fab3e`.
The ARM64 DLL was built from HIDAPI commit `750c87abb03282a237297052b84522e6bb3c0616`
using `llvm-mingw-20261117-ucrt-ubuntu-22.04-x86_64.tar.xz` (SHA-256
`e7a15a49a2ea95e9f3d8a9d0cfabe5052a4b10fb4777cc54de5a8c27b64bb701`).
[HIDAPI source](https://github.com/libusb/hidapi/tree/750c87abb03282a237297052b84522e6bb3c0616) ·
[LLVM-MinGW release](https://github.com/mstorsjo/llvm-mingw/releases/tag/20261117)

Run this command from the HIDAPI source root with the toolchain on `PATH`.
The output basename and fixed PE timestamp reproduce the shipped DLL.

```sh
aarch64-w64-mingw32-clang -O2 -shared -static -s -Ihidapi -Iwindows \
  windows/hid.c -Wl,--Xlink=/timestamp:1795817410 -o hidapi-arm64.dll
```

The result has SHA-256 `38d216e5c20de54d316855ae2f75d9b631c72e24126f08e0c40f4944f94475f0`.
The JAR stores it at `win32-aarch64/hidapi.dll`.

The Windows resources include the upstream BSD license in
`META-INF/LICENSE-HIDAPI-BSD.txt`. The bundled hid4java classes retain their
[MIT license](https://github.com/gary-rowe/hid4java/blob/hid4java-0.8.0/LICENSE)
in `META-INF/LICENSE-HID4JAVA-MIT.txt`.

The ARM64 link includes MinGW-w64 CRT code. The JAR includes the full upstream
runtime notice as `META-INF/LICENSE-HIDAPI-ARM64-MINGW-W64.txt`.
[MinGW-w64 runtime notice at the toolchain revision](https://github.com/mingw-w64/mingw-w64/blob/41eb042358a52011b35350392130dcdc94a8ead8/COPYING.MinGW-w64-runtime/COPYING.MinGW-w64-runtime.txt)

The ARM64 link also includes LLVM compiler-rt's `__chkstk` builtin. The JAR
includes its license as `META-INF/LICENSE-HIDAPI-ARM64-LLVM-COMPILER-RT.txt`.
[LLVM compiler-rt license at the toolchain revision](https://github.com/llvm/llvm-project/blob/5b10d2d74929eae78912771222c9855af97496f4/compiler-rt/LICENSE.TXT)

## Java use

```java
import java.time.Duration;
import java.util.Optional;
import de.drremote.dsp408.usb.hid.DspUsbTransport;

var devices = DspUsbTransport.listDevices();
try (var dsp = DspUsbTransport.open(Optional.empty())) {
    dsp.writePayload(new byte[]{0x00, 0x01, 0x01, 0x10});
    System.out.println(dsp.readFrame(Duration.ofSeconds(1)));
}
```

An empty selector opens the only supported device. Pass an absolute HID node
path or udev symlink on Linux. On Windows, pass the `hid:` selector from
`DspUsbDevice.selector()` when several devices are attached. Windows
discovery lists candidate interfaces and verifies the report layout on open.
On Linux, the calling account needs read and write access to the HID node.
For a bench test on a known node, a local administrator can grant access
for that connection. Replace the path with the one reported by device discovery.

```sh
sudo setfacl -m "u:$(id -un):rw" /dev/hidraw6
```

Use one active application session per device. The transport supplies a
validated frame, and the caller matches its command and any block selector
to its pending exchange. Encoded frames fit in one 64-byte report.

## Raider and Karaf

After building Raider, run these commands from its checkout. [Raider quick start](https://github.com/DoctorRemoteControl/DSP408-Raider#quick-start-without-a-dsp)

```sh
java -jar target/dsp-raider.jar usb-devices
java -jar target/dsp-raider.jar identify --transport usb
java -jar target/dsp-raider.jar dump --transport usb --out snapshot.json
```

`identify` and `dump` use the HID interface for active session and read
requests. For a raw USB recording, use a USB capture tool and decode the
saved file. [Raider capture guide](https://github.com/DoctorRemoteControl/DSP408-Raider/blob/main/docs/USB-CAPTURE.md)

Set `dsp.transport=usb` in static Karaf configuration. Enter the optional
`dsp.usb.device` as a local hidraw path on Linux or a `hid:` selector on
Windows. In managed mode the equivalent registration body is
`{"id":"fir-usb","transport":"usb","library":"fir408"}`. Use the optional
`usbDevice` field for the same Linux path or Windows selector. Existing
configurations default to TCP. The USB application paths cover
identification, configuration reads and
controller metering. On Linux, the Karaf controller supports checked FIR408 V0113P
gain edits on independent inputs and outputs. Raider retains its explicit Out8
gain call. Both paths require an ACK and device readback. The regular transport methods accept session and read commands. The typed
Mini link methods require a reply to the identity request matching exactly
`4x4MINI V010` or `4x4MINIPRO V010` and a verified HID endpoint. Use
`miniLinkEndpoint()` to bind a reviewed plan to that endpoint. Call
`writeMiniLinkRow(selector, mask)` for each approved row and
`finishMiniLinkEdit()` for completion. The caller verifies all ACKs, both
link banks, the active preset and the full addressed configuration.

`supportsPresetWrites()` checks the selected HID endpoint and its exact firmware
identity. `writePreset()` validates the addressed recall, name and store payloads
and the model's preset slot bounds. The caller verifies the acknowledgements,
active slot, directory and configuration readback.

On a selected HID endpoint, `supportsProcessingWrites()` follows the exact DSP408 V0104 or FIR408 V0113P identity reply. `writeProcessing` validates the target, opcode, record format and raw value ranges before sending one PEQ band, input gate, model-specific compressor or output limiter. FIR408 V0113P also supports individual output HP/LP records with the stored Q byte and FIR/IIR output mode changes. Callers own the reviewed settings revision, link checks, acknowledgement and fresh device readback. These edits have been exercised on simulated HID reports.
