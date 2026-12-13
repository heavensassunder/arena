package app.keyloom;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Randomized synthetic demo plan; never used by the normal typing path. */
final class HumanTyper {
    static final int CHAR = 0;
    static final int BACKSPACE = 1;
    static final int PAUSE = 2;
    static final int PAUSES_BALANCED = 0;
    static final int PAUSES_SHORT = 1;
    static final int PAUSES_NONE = 2;

    static final class Step {
        final int type;
        final char ch;
        final long delayMs;
        final boolean injected;

        Step(int type, char ch, long delayMs, boolean injected) {
            this.type = type;
            this.ch = ch;
            this.delayMs = delayMs;
            this.injected = injected;
        }
    }

    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final String PAIRS = " th he in er an re on at en nd ti es or te of ed is it al ar st to nt ng se ha as ou io le ve co me de hi ri ro ic ne ea ra ce li ch ll be ma si om ur ";

    final long seed;
    final double baseCps;
    final double errorRate;
    final boolean typosEnabled;
    final int pauseStyle;
    private Random rnd;
    private double drift = 1.0;
    private int burstLeft;
    private int plannedTypoEvents;
    private int plannedCorrectedTypos;
    private int plannedUncorrectedTypos;
    private int plannedAutomaticPauses;

    HumanTyper(long seed, double baseCps, double errorRate) {
        this(seed, baseCps, errorRate, true, PAUSES_BALANCED);
    }

    private HumanTyper(long seed, double baseCps, double errorRate, boolean typosEnabled, int pauseStyle) {
        this.seed = seed;
        this.baseCps = baseCps;
        this.typosEnabled = typosEnabled;
        this.errorRate = typosEnabled ? errorRate : 0;
        this.pauseStyle = validPauseStyle(pauseStyle) ? pauseStyle : PAUSES_BALANCED;
        rnd = new Random(seed);
    }

    static HumanTyper randomProfile(long seed) {
        return randomProfile(seed, true, PAUSES_BALANCED);
    }

    static HumanTyper randomProfile(long seed, boolean typosEnabled, int pauseStyle) {
        Random profile = new Random(seed ^ 0x5deece66dL);
        double errorRate = 0.01 + profile.nextDouble() * 0.03;
        return new HumanTyper(seed, 2.0 + profile.nextDouble() * 2.5,
                errorRate, typosEnabled, pauseStyle);
    }

    private static boolean validPauseStyle(int style) {
        return style == PAUSES_BALANCED || style == PAUSES_SHORT || style == PAUSES_NONE;
    }

    int plannedTypoEvents() { return plannedTypoEvents; }
    int plannedCorrectedTypos() { return plannedCorrectedTypos; }
    int plannedUncorrectedTypos() { return plannedUncorrectedTypos; }
    int plannedAutomaticPauses() { return plannedAutomaticPauses; }

    long estimateMs(String text) {
        long total = 0;
        for (Step step : plan(text)) total += step.delayMs;
        return total;
    }

    List<Step> plan(String text) {
        List<Step> steps = new ArrayList<>();
        rnd = new Random(seed);
        drift = 1.0;
        burstLeft = 0;
        plannedTypoEvents = 0;
        plannedCorrectedTypos = 0;
        plannedUncorrectedTypos = 0;
        plannedAutomaticPauses = 0;
        char previous = '\n';
        int lastTypo = -100;
        int sincePause = 0;
        int nextPauseAt = 250 + rnd.nextInt(351);
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (typosEnabled && isLetter(c) && i - lastTypo > 12 && rnd.nextDouble() < errorRate) {
                lastTypo = i;
                int consumed = typo(text, i, previous, steps);
                previous = text.charAt(Math.min(text.length() - 1, i + consumed - 1));
                i += consumed;
                sincePause += consumed;
            } else {
                steps.add(new Step(CHAR, c, delayFor(previous, c), false));
                previous = c;
                i++;
                sincePause++;
            }

            boolean pauseOpportunity = sincePause >= nextPauseAt;
            boolean forcedOpportunity = sincePause >= nextPauseAt + 300;
            if (pauseOpportunity && (isStructuralBoundary(text, i) || forcedOpportunity)) {
                // Prefer a code boundary, but never let a long line defer the next opportunity indefinitely.
                if (pauseStyle != PAUSES_NONE && rnd.nextDouble() < 0.50) {
                    steps.add(new Step(PAUSE, '\0', pauseDurationMs(), false));
                    plannedAutomaticPauses++;
                    burstLeft = 0;
                }
                sincePause = 0;
                nextPauseAt = 250 + rnd.nextInt(351);
            }
        }
        return steps;
    }

    private static boolean isStructuralBoundary(String text, int nextIndex) {
        if (nextIndex <= 0) return false;
        char previous = text.charAt(nextIndex - 1);
        if (previous == '}' || previous == '{' || previous == ';') return true;
        if (previous != '\n') return false;
        if (nextIndex < text.length() && text.charAt(nextIndex) == '\n') return true;
        int lineStart = text.lastIndexOf('\n', nextIndex - 2) + 1;
        String completedLine = text.substring(lineStart, nextIndex - 1).trim();
        return completedLine.endsWith(":") || completedLine.endsWith("{")
                || completedLine.endsWith("}") || completedLine.startsWith("def ")
                || completedLine.startsWith("class ") || completedLine.startsWith("function ");
    }

    private int typo(String text, int index, char previous, List<Step> out) {
        plannedTypoEvents++;
        char first = text.charAt(index);
        String correct = String.valueOf(first);
        String wrong;
        int consumed = 1;
        int roll = rnd.nextInt(100);
        if (roll < 55) {
            wrong = String.valueOf(neighbor(first));
        } else if (roll < 72) {
            wrong = "" + first + first;
        } else if (index + 1 < text.length() && isLetter(text.charAt(index + 1))
                && text.charAt(index + 1) != first) {
            char second = text.charAt(index + 1);
            correct = "" + first + second;
            wrong = "" + second + first;
            consumed = 2;
        } else {
            wrong = String.valueOf(neighbor(first));
        }

        boolean correctIt = rnd.nextDouble() < 0.65;
        if (correctIt) plannedCorrectedTypos++;
        else plannedUncorrectedTypos++;
        int lookCount = correctIt ? Math.min(2 + rnd.nextInt(4),
                lineRemaining(text, index + consumed)) : 0;
        String look = text.substring(index + consumed, index + consumed + lookCount);
        char previousTyped = previous;
        String mistaken = wrong + look;
        for (int j = 0; j < mistaken.length(); j++) {
            char ch = mistaken.charAt(j);
            out.add(new Step(CHAR, ch, delayFor(previousTyped, ch), true));
            previousTyped = ch;
        }

        if (correctIt) {
            out.add(new Step(PAUSE, '\0', 350 + rnd.nextInt(1800), true));
            burstLeft = 0;
            for (int j = 0; j < mistaken.length(); j++) {
                out.add(new Step(BACKSPACE, '\0', j == 0 ? 80 + rnd.nextInt(450)
                        : 45 + rnd.nextInt(105), true));
            }
            String fixed = correct + look;
            for (int j = 0; j < fixed.length(); j++) {
                char ch = fixed.charAt(j);
                out.add(new Step(CHAR, ch, delayFor(previousTyped, ch), true));
                previousTyped = ch;
            }
        }
        return consumed + lookCount;
    }

    private long pauseDurationMs() {
        int roll = rnd.nextInt(100);
        if (pauseStyle == PAUSES_SHORT) {
            if (roll < 70) return rnd.nextInt(3001);           // Common 0–3 s.
            if (roll < 95) return 3000 + rnd.nextInt(5001);   // Sometimes 3–8 s.
            return 8000 + rnd.nextInt(7001);                  // Rare 8–15 s.
        }
        if (roll < 65) return rnd.nextInt(8001);               // Common brief pause: 0–8 s.
        if (roll < 90) return 8000 + rnd.nextInt(17001);      // Sometimes 8–25 s.
        if (roll < 98) return 25000 + rnd.nextInt(35001);     // Occasionally 25–60 s.
        return 60000 + rnd.nextInt(60001);                    // Rare long pause: 60–120 s.
    }

    private long delayFor(char previous, char current) {
        double mean = 1000.0 / baseCps;
        double sigma = 0.35;
        double sample = Math.exp(Math.log(mean) - sigma * sigma / 2 + sigma * rnd.nextGaussian());
        drift = Math.max(0.8, Math.min(1.35,
                drift + rnd.nextGaussian() * 0.012 + (1.0 - drift) * 0.01));
        sample *= drift;
        if (burstLeft > 0) {
            sample *= 0.90;
            burstLeft--;
        } else if (rnd.nextDouble() < 0.04) {
            burstLeft = 4 + rnd.nextInt(7);
        }

        String pair = " " + Character.toLowerCase(previous) + Character.toLowerCase(current) + " ";
        if (PAIRS.contains(pair)) sample *= 0.8;
        if (Character.isUpperCase(current) || "{}()[]<>_\"':;|&+*=#".indexOf(current) >= 0) sample *= 1.35;
        if (previous == '\n') {
            sample += 200 + rnd.nextInt(300);
            if (rnd.nextDouble() < 0.25) sample += 400 + rnd.nextInt(1400);
        } else if ((previous == '{' || previous == ';' || previous == ':') && rnd.nextDouble() < 0.15) {
            sample += 400 + rnd.nextInt(800);
        }
        if (rnd.nextDouble() < 0.008) sample += 2000 + rnd.nextInt(3000);
        // Keep even a rare fast burst within 10% of this run's chosen baseline pace.
        double fastestAllowedMs = 1000.0 / (baseCps * 1.10);
        return Math.max(Math.round(fastestAllowedMs), Math.round(sample));
    }

    private char neighbor(char c) {
        boolean upper = Character.isUpperCase(c);
        char lower = Character.toLowerCase(c);
        for (int row = 0; row < ROWS.length; row++) {
            int column = ROWS[row].indexOf(lower);
            if (column < 0) continue;
            StringBuilder choices = new StringBuilder();
            if (column > 0) choices.append(ROWS[row].charAt(column - 1));
            if (column + 1 < ROWS[row].length()) choices.append(ROWS[row].charAt(column + 1));
            if (row > 0 && column < ROWS[row - 1].length()) choices.append(ROWS[row - 1].charAt(column));
            if (row + 1 < ROWS.length && column < ROWS[row + 1].length()) choices.append(ROWS[row + 1].charAt(column));
            char result = choices.charAt(rnd.nextInt(choices.length()));
            return upper ? Character.toUpperCase(result) : result;
        }
        return c;
    }

    private static int lineRemaining(String text, int from) {
        int end = from;
        while (end < text.length() && text.charAt(end) != '\n') end++;
        return end - from;
    }

    private static boolean isLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }
}
