package app.keyloom;

/** Maps the reviewed printable ASCII draft to standard USB/Bluetooth HID keyboard usages. */
final class HidKeyboardEncoder {
    static final int MOD_LEFT_SHIFT = 0x02;
    static final int KEY_BACKSPACE = 0x2a;
    static final int KEY_ENTER = 0x28;

    static final class Stroke {
        final byte modifier;
        final byte usage;

        Stroke(int modifier, int usage) {
            this.modifier = (byte) modifier;
            this.usage = (byte) usage;
        }
    }

    private HidKeyboardEncoder() {}

    /** Returns null for characters outside Keyloom's supported direct-HID US layout. */
    static Stroke forCharacter(char character, boolean capsLockOn) {
        if (character == '\n') return new Stroke(0, KEY_ENTER);
        if (character == ' ') return new Stroke(0, 0x2c);

        if (character >= 'a' && character <= 'z') {
            return new Stroke(capsLockOn ? MOD_LEFT_SHIFT : 0, 0x04 + character - 'a');
        }
        if (character >= 'A' && character <= 'Z') {
            return new Stroke(capsLockOn ? 0 : MOD_LEFT_SHIFT, 0x04 + character - 'A');
        }
        if (character >= '1' && character <= '9') return new Stroke(0, 0x1e + character - '1');
        if (character == '0') return new Stroke(0, 0x27);

        switch (character) {
            case '!': return shifted(0x1e);
            case '@': return shifted(0x1f);
            case '#': return shifted(0x20);
            case '$': return shifted(0x21);
            case '%': return shifted(0x22);
            case '^': return shifted(0x23);
            case '&': return shifted(0x24);
            case '*': return shifted(0x25);
            case '(': return shifted(0x26);
            case ')': return shifted(0x27);
            case '-': return plain(0x2d);
            case '_': return shifted(0x2d);
            case '=': return plain(0x2e);
            case '+': return shifted(0x2e);
            case '[': return plain(0x2f);
            case '{': return shifted(0x2f);
            case ']': return plain(0x30);
            case '}': return shifted(0x30);
            case '\\': return plain(0x31);
            case '|': return shifted(0x31);
            case ';': return plain(0x33);
            case ':': return shifted(0x33);
            case '\'': return plain(0x34);
            case '"': return shifted(0x34);
            case '`': return plain(0x35);
            case '~': return shifted(0x35);
            case ',': return plain(0x36);
            case '<': return shifted(0x36);
            case '.': return plain(0x37);
            case '>': return shifted(0x37);
            case '/': return plain(0x38);
            case '?': return shifted(0x38);
            default: return null;
        }
    }

    static byte[] keyboardReport(int modifier, int usage) {
        return new byte[]{(byte) modifier, 0, (byte) usage, 0, 0, 0, 0, 0};
    }

    static byte[] emptyKeyboardReport() {
        return new byte[8];
    }

    private static Stroke plain(int usage) { return new Stroke(0, usage); }
    private static Stroke shifted(int usage) { return new Stroke(MOD_LEFT_SHIFT, usage); }
}
