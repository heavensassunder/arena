package app.keyloom;

/** One boot-compatible HID keyboard over classic Bluetooth. */
final class UsKeyboard {
    static final byte REPORT_ID = 1;
    static final byte[] DESCRIPTOR = {
            0x05, 0x01, 0x09, 0x06, (byte) 0xa1, 0x01, // Generic desktop, keyboard
            (byte) 0x85, REPORT_ID, // Android adds the ID separately from the eight-byte report
            0x05, 0x07, 0x19, (byte) 0xe0, 0x29, (byte) 0xe7,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, (byte) 0x95, 0x08, (byte) 0x81, 0x02, // modifiers
            (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01, // reserved byte
            (byte) 0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05,
            (byte) 0x91, 0x02, (byte) 0x95, 0x01, 0x75, 0x03, (byte) 0x91, 0x01, // LED output
            (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
            0x19, 0x00, 0x29, 0x65, (byte) 0x81, 0x00, (byte) 0xc0 // six key slots
    };

    // HID usage in the low byte, modifier in the high byte. No shortcut keys.
    private static final int SHIFT = 0x0200;
    private static final int[] MAP = new int[128];
    static {
        row(0x04, "abcdefghijklmnopqrstuvwxyz", "ABCDEFGHIJKLMNOPQRSTUVWXYZ");
        row(0x1e, "1234567890", "!@#$%^&*()");
        MAP['\n'] = 0x28;
        MAP[' '] = 0x2c;
        row(0x2d, "-=[]\\", "_+{}|");
        row(0x33, ";'`,./", ":\"~<>?");
    }

    private UsKeyboard() {}

    private static void row(int first, String plain, String shifted) {
        for (int i = 0; i < plain.length(); i++) {
            MAP[plain.charAt(i)] = first + i;
            MAP[shifted.charAt(i)] = SHIFT | (first + i);
        }
    }

    static int unsupportedIndex(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= MAP.length || MAP[c] == 0) return i;
        }
        return -1;
    }

    static byte[] press(char c) {
        if (c >= MAP.length || MAP[c] == 0) throw new IllegalArgumentException("Unsupported key");
        int key = MAP[c];
        return new byte[] {(byte) (key >> 8), 0, (byte) key, 0, 0, 0, 0, 0};
    }

    static byte[] release() {
        return new byte[8];
    }
}
