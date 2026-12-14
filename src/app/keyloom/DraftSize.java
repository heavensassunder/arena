package app.keyloom;

/** Approximate code-size presets; these are not promises about eventual typing duration. */
final class DraftSize {
    static final int STANDARD = 0;
    static final int MINUTES_30 = 1;
    static final int HOUR_1 = 2;
    static final int HOURS_2 = 3;
    static final int HOURS_3 = 4;
    static final int HOURS_4 = 5;
    static final int HOURS_5 = 6;

    private DraftSize() {}

    static String instruction(int preset) {
        switch (preset) {
            case MINUTES_30:
                return sizeInstruction("about 4,500 source characters", "roughly 30-minute-size");
            case HOUR_1:
                return sizeInstruction("about 9,000 source characters", "roughly 1-hour-size");
            case HOURS_2:
                return sizeInstruction("as close as practical to 15,000 source characters",
                        "roughly 2-hour-size");
            case HOURS_3:
                return sizeInstruction("about 22,500 source characters", "roughly 3-hour-size");
            case HOURS_4:
                return sizeInstruction("about 30,000 source characters", "roughly 4-hour-size");
            case HOURS_5:
                return sizeInstruction("about 37,500 source characters", "roughly 5-hour-size");
            default:
                return "";
        }
    }

    private static String sizeInstruction(String target, String label) {
        return "\n\nDraft size preference: create a complete, coherent, useful source draft of " + target
                + " (" + label + "). Expand the actual implementation with necessary components, "
                + "clear comments and useful examples; do not pad with repetition or filler. This is "
                + "only a rough code-size request, not a promise about typing time. Stay within the "
                + CodeDraft.LIMIT + "-character limit and return a complete draft rather than stopping mid-file.";
    }
}
