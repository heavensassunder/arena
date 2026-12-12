package app.keyloom;

/** Keep the review pane and the text that goes over the wire identical. */
final class CodeDraft {
    static final int LIMIT = 16000;

    private CodeDraft() {}

    static String fromGemini(String response) {
        String text = response.replace("\r\n", "\n").replace('\r', '\n');
        String block = text.trim();
        int first = block.indexOf('\n');
        int last = block.lastIndexOf('\n');
        // Strip only an enclosing Markdown fence, never backticks inside the code.
        if (first > 0 && last > first && block.startsWith("```")
                && block.substring(last + 1).equals("```")) {
            text = block.substring(first + 1, last);
        }
        return forTyping(text);
    }

    static String forTyping(String text) {
        text = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
        // No final Enter. A tab, in particular, is not safe to send as a navigation key.
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        return text.substring(0, end);
    }

    static int lines(String text) {
        if (text.isEmpty()) return 0;
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        return lines;
    }
}
