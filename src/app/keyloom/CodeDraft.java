package app.keyloom;

/** Keep the reviewed text and the text sent into the focused keyboard-app field identical. */
final class CodeDraft {
    static final int LIMIT = 100000;

    private CodeDraft() {}

    static String fromGemini(String response) {
        String text = response.replace("\r\n", "\n").replace('\r', '\n');
        String block = text.trim();
        int first = block.indexOf('\n');
        int last = block.lastIndexOf('\n');
        if (first > 0 && last > first && block.startsWith("```")
                && block.substring(last + 1).equals("```")) {
            text = block.substring(first + 1, last);
        }
        return forTyping(text);
    }

    static String forTyping(String text) {
        text = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        return text.substring(0, end);
    }

    static int unsupportedIndex(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\n' && (c < 0x20 || c > 0x7e)) return i;
        }
        return -1;
    }

    static int lines(String text) {
        if (text.isEmpty()) return 0;
        int lines = 1;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
        return lines;
    }
}
