package de.drremote.dsp408.usb.hid;

/** Single-band PEQ and full dynamics records accepted by DSP408 V0104 and FIR408 V0113P. */
final class UsbProcessingCommand {
    private UsbProcessingCommand() {}

    static boolean valid(byte[] command, boolean fir) {
        if (command.length < 5 || command[0] != 0 || command[1] != 1 || command[2] != command.length - 3) {
            return false;
        }
        int channel = Byte.toUnsignedInt(command[4]);
        if (channel > 11) return false;
        boolean input = channel < 4;
        return switch (command[3]) {
            case 0x31, 0x32 -> fir && !input && command.length == 9 && word(command, 5) <= 300
                    && Byte.toUnsignedInt(command[7]) <= 20 && Byte.toUnsignedInt(command[8]) <= 36;
            case 0x4c -> fir && !input && command.length == 6 && Byte.toUnsignedInt(command[5]) <= 1;
            case 0x34 -> fir && command.length == 7 && word(command, 5) <= 400;
            case 0x33 -> command.length == 13 && Byte.toUnsignedInt(command[5]) < (input ? 8 : 9)
                    && word(command, 6) <= 240 && word(command, 8) <= 300
                    && Byte.toUnsignedInt(command[10]) <= 100 && Byte.toUnsignedInt(command[11]) <= 8
                    && Byte.toUnsignedInt(command[12]) <= 1;
            case 0x3E -> input && command.length == 13 && timings(command, 5)
                    && word(command, 9) >= 9 && word(command, 9) <= 998 && word(command, 11) <= 180;
            case 0x30 -> (fir ? input && command.length == 19 && word(command, 15) <= 300
                    && Byte.toUnsignedInt(command[18]) <= 9 : !input && command.length == 15)
                    && word(command, 5) <= 15 && dynamics(command, 7);
            case 0x3F -> !input && (fir ? command.length == 15 && word(command, 5) <= 15 && dynamics(command, 7)
                    : command.length == 13 && dynamics(command, 5));
            default -> false;
        };
    }

    private static boolean timings(byte[] command, int pos) {
        return word(command, pos) <= 998 && word(command, pos + 2) >= 9 && word(command, pos + 2) <= 2999;
    }

    private static boolean dynamics(byte[] command, int pos) {
        return timings(command, pos) && word(command, pos + 4) <= 12 && word(command, pos + 6) <= 220;
    }

    private static int word(byte[] command, int pos) {
        return Byte.toUnsignedInt(command[pos]) | Byte.toUnsignedInt(command[pos + 1]) << 8;
    }
}
