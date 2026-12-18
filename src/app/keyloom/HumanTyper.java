package app.keyloom;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Randomized synthetic demo plan; never used by the normal typing path. */
final class HumanTyper {
    static final int CHAR = 0;
    static final int BACKSPACE = 1;
    static final int PAUSE = 2;
    static final int CURSOR_UP = 3;
    static final int CURSOR_DOWN = 4;
    static final int CURSOR_RIGHT = 5;
    static final int CURSOR_HOME = 6;
    static final int CURSOR_END = 7;
    static final int PAUSES_BALANCED = 0;
    static final int PAUSES_SHORT = 1;
    static final int PAUSES_NONE = 2;
    static final double MAX_CPS = 3.5;
    static final int PLAN_VERSION = 3;
    // Active typing stays above zero; explicit PAUSE steps model zero-CPS intervals.
    static final double MIN_BASE_CPS = 0.45;
    static final int DEFAULT_ERROR_PERCENT = 3;
    static final int DEFAULT_PAUSE_CHANCE_PERCENT = 50;
    static final int MAX_ERROR_PERCENT = 10;
    static final int MAX_PAUSE_SECONDS = 120;
    private static final double END_FATIGUE_SLOWDOWN = 0.08;
    private static final int MAX_VERTICAL_CORRECTION_COLUMN = 120;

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

    private static final class Correction {
        final int sourceIndex;
        final int triggerIndex;
        final int sourceColumn;
        final char replacement;

        Correction(int sourceIndex, int triggerIndex, int sourceColumn, char replacement) {
            this.sourceIndex = sourceIndex;
            this.triggerIndex = triggerIndex;
            this.sourceColumn = sourceColumn;
            this.replacement = replacement;
        }
    }

    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final String PAIRS = " th he in er an re on at en nd ti es or te of ed is it al ar st to nt ng se ha as ou io le ve co me de hi ri ro ic ne ea ra ce li ch ll be ma si om ur ";

    final long seed;
    final double baseCps;
    final double errorRate;
    final boolean typosEnabled;
    final boolean codePausesEnabled;
    final int pauseChancePercent;
    final int maxPauseSeconds;
    private Random rnd;
    private double drift = 1.0;
    private double paceCps;
    private int paceCharsRemaining;
    private int burstLeft;
    private int plannedTypoEvents;
    private int plannedCorrectedTypos;
    private int plannedUncorrectedTypos;
    private int plannedAutomaticPauses;

    HumanTyper(long seed, double baseCps, double errorRate) {
        this(seed, baseCps, errorRate, true, DEFAULT_PAUSE_CHANCE_PERCENT,
                MAX_PAUSE_SECONDS, true);
    }

    private HumanTyper(long seed, double baseCps, double errorRate, boolean typosEnabled,
                       int pauseChancePercent, int maxPauseSeconds, boolean codePausesEnabled) {
        this.seed = seed;
        this.baseCps = Math.max(MIN_BASE_CPS, Math.min(MAX_CPS, baseCps));
        this.typosEnabled = typosEnabled;
        this.codePausesEnabled = codePausesEnabled;
        this.errorRate = typosEnabled ? Math.max(0, Math.min(1, errorRate)) : 0;
        this.pauseChancePercent = Math.max(0, Math.min(100, pauseChancePercent));
        this.maxPauseSeconds = Math.max(0, Math.min(MAX_PAUSE_SECONDS, maxPauseSeconds));
        rnd = new Random(seed);
    }

    static HumanTyper randomProfile(long seed) {
        return randomProfile(seed, true, DEFAULT_ERROR_PERCENT,
                DEFAULT_PAUSE_CHANCE_PERCENT, MAX_PAUSE_SECONDS);
    }

    static HumanTyper randomProfile(long seed, boolean typosEnabled, int pauseStyle) {
        if (pauseStyle == PAUSES_NONE) {
            return randomProfile(seed, typosEnabled, DEFAULT_ERROR_PERCENT, 0, 0, false);
        }
        int maxPause = pauseStyle == PAUSES_SHORT ? 15 : MAX_PAUSE_SECONDS;
        return randomProfile(seed, typosEnabled, DEFAULT_ERROR_PERCENT,
                DEFAULT_PAUSE_CHANCE_PERCENT, maxPause);
    }

    static HumanTyper randomProfile(long seed, boolean typosEnabled, int errorPercent,
                                    int pauseChancePercent, int maxPauseSeconds) {
        return randomProfile(seed, typosEnabled, errorPercent, pauseChancePercent,
                maxPauseSeconds, true);
    }

    private static HumanTyper randomProfile(long seed, boolean typosEnabled, int errorPercent,
                                            int pauseChancePercent, int maxPauseSeconds,
                                            boolean codePausesEnabled) {
        Random profile = new Random(seed ^ 0x5deece66dL);
        double baseCps = MIN_BASE_CPS + profile.nextDouble() * (MAX_CPS - MIN_BASE_CPS);
        double errorRate = Math.max(0, Math.min(MAX_ERROR_PERCENT, errorPercent)) / 100.0;
        return new HumanTyper(seed, baseCps, errorRate, typosEnabled,
                pauseChancePercent, maxPauseSeconds, codePausesEnabled);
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
        List<Correction> pendingCorrections = new ArrayList<>();
        rnd = new Random(seed);
        drift = 1.0;
        paceCps = baseCps;
        paceCharsRemaining = 0;
        burstLeft = 0;
        plannedTypoEvents = 0;
        plannedCorrectedTypos = 0;
        plannedUncorrectedTypos = 0;
        plannedAutomaticPauses = 0;
        char previous = '\n';
        int lastTypo = -100;
        int sincePause = 0;
        int nextPauseAt = 250 + rnd.nextInt(351);
        int lastCodePauseAt = -1000;
        int i = 0;
        while (i < text.length()) {
            appendDueCorrections(text, i, pendingCorrections, steps);
            char c = text.charAt(i);
            double progress = progressAt(i, text.length());
            if (typosEnabled && isLetter(c) && i - lastTypo > 12
                    && rnd.nextDouble() < errorRate) {
                lastTypo = i;
                int consumed = typo(text, i, previous, progress, steps, pendingCorrections);
                previous = text.charAt(Math.min(text.length() - 1, i + consumed - 1));
                i += consumed;
                sincePause += consumed;
            } else {
                steps.add(new Step(CHAR, c, delayFor(previous, c, progress), false));
                previous = c;
                i++;
                sincePause++;
            }

            boolean codePauseAdded = codePausesEnabled
                    && appendCodePause(text, i, lastCodePauseAt, steps);
            if (codePauseAdded) lastCodePauseAt = i;
            boolean pauseOpportunity = sincePause >= nextPauseAt;
            boolean forcedOpportunity = sincePause >= nextPauseAt + 300;
            if (pauseOpportunity && (isStructuralBoundary(text, i) || forcedOpportunity)) {
                // Prefer a code boundary, but never let a long line defer the next opportunity indefinitely.
                double pauseChance = maxPauseSeconds == 0 ? 0 : pauseChancePercent / 100.0;
                if (pauseChance > 0 && !codePauseAdded && rnd.nextDouble() < pauseChance) {
                    steps.add(new Step(PAUSE, '\0', pauseDurationMs(), false));
                    plannedAutomaticPauses++;
                    burstLeft = 0;
                    paceCharsRemaining = 0;
                    drift = 1.0;
                }
                sincePause = 0;
                nextPauseAt = 250 + rnd.nextInt(351);
            }
        }
        appendDueCorrections(text, text.length(), pendingCorrections, steps);
        return steps;
    }

    private boolean appendCodePause(String text, int nextIndex, int lastCodePauseAt,
                                    List<Step> out) {
        if (nextIndex <= 0 || nextIndex >= text.length() || nextIndex - lastCodePauseAt < 8) return false;
        int kind = codePauseKind(text, nextIndex);
        if (kind == 0) return false;
        int chance = kind == 3 ? 35 : kind == 2 ? 22 : 10;
        if (rnd.nextInt(100) >= chance) return false;
        long duration = kind == 3 ? 500 + rnd.nextInt(2001)
                : kind == 2 ? 250 + rnd.nextInt(1001) : 120 + rnd.nextInt(481);
        out.add(new Step(PAUSE, '\0', duration, true));
        burstLeft = 0;
        paceCharsRemaining = 0;
        drift = 1.0;
        return true;
    }

    private static int codePauseKind(String text, int nextIndex) {
        char previous = text.charAt(nextIndex - 1);
        if (previous == '}') return 3;
        if (previous == '{' || previous == ';' || previous == ':') return 2;
        if (previous == ',' || previous == ')' || previous == ']') return 1;
        if (previous == '\n') {
            if (isStructuralBoundary(text, nextIndex)) return 2;
            if (text.charAt(nextIndex) == ' ') return 1;
        }
        return isCodeOperator(previous) && text.charAt(nextIndex) == ' ' ? 1 : 0;
    }

    private static boolean isCodeOperator(char character) {
        return "=+-*/%<>!&|^?".indexOf(character) >= 0;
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

    private int typo(String text, int index, char previous, double progress,
                     List<Step> out, List<Correction> pendingCorrections) {
        plannedTypoEvents++;
        char first = text.charAt(index);
        String correct = String.valueOf(first);
        String wrong;
        int consumed = 1;
        boolean correctIt = rnd.nextDouble() < 0.65;
        Correction target = correctIt ? correctionTarget(text, index, first) : null;
        if (target != null && hasPendingCorrectionForLine(pendingCorrections,
                target.sourceIndex - target.sourceColumn)) target = null;
        boolean correctLater = target != null && rnd.nextDouble() < 0.40;

        if (correctLater) {
            // Keep the edit one character wide so the cursor can return to the same place.
            wrong = String.valueOf(neighbor(first));
        } else {
            int roll = rnd.nextInt(100);
            if (roll < 55) {
                wrong = String.valueOf(neighbor(first));
            } else if (roll < 72) {
                wrong = String.valueOf(Character.isUpperCase(first)
                        ? Character.toLowerCase(first) : Character.toUpperCase(first));
            } else if (index + 1 < text.length() && isLetter(text.charAt(index + 1))
                    && text.charAt(index + 1) != first) {
                char second = text.charAt(index + 1);
                correct = "" + first + second;
                wrong = "" + second + first;
                consumed = 2;
            } else {
                wrong = String.valueOf(neighbor(first));
            }
        }

        if (correctIt) plannedCorrectedTypos++;
        else plannedUncorrectedTypos++;
        int lookCount = correctIt && !correctLater ? Math.min(2 + rnd.nextInt(4),
                lineRemaining(text, index + consumed)) : 0;
        String look = text.substring(index + consumed, index + consumed + lookCount);
        char previousTyped = previous;
        String mistaken = wrong + look;
        for (int j = 0; j < mistaken.length(); j++) {
            char ch = mistaken.charAt(j);
            out.add(new Step(CHAR, ch, delayFor(previousTyped, ch, progress), true));
            previousTyped = ch;
        }

        if (correctLater) {
            pendingCorrections.add(target);
        } else if (correctIt) {
            out.add(new Step(PAUSE, '\0', 350 + rnd.nextInt(1800), true));
            burstLeft = 0;
            paceCharsRemaining = 0;
            drift = 1.0;
            for (int j = 0; j < mistaken.length(); j++) {
                out.add(new Step(BACKSPACE, '\0', j == 0 ? 80 + rnd.nextInt(450)
                        : 45 + rnd.nextInt(105), true));
            }
            String fixed = correct + look;
            for (int j = 0; j < fixed.length(); j++) {
                char ch = fixed.charAt(j);
                out.add(new Step(CHAR, ch, delayFor(previousTyped, ch, progress), true));
                previousTyped = ch;
            }
        }
        return consumed + lookCount;
    }

    /** Schedule a one-character fix after the next line, enabling a safe up-and-back cursor path. */
    private static Correction correctionTarget(String text, int index, char replacement) {
        int sourceLineStart = text.lastIndexOf('\n', index - 1) + 1;
        int sourceLineEnd = text.indexOf('\n', index);
        int sourceColumn = index - sourceLineStart;
        if (sourceColumn > MAX_VERTICAL_CORRECTION_COLUMN || sourceLineEnd < 0) return null;
        int laterLineStart = sourceLineEnd + 1;
        if (laterLineStart >= text.length()) return null;
        int triggerIndex = text.indexOf('\n', laterLineStart);
        if (triggerIndex < 0) triggerIndex = text.length();
        return new Correction(index, triggerIndex, sourceColumn, replacement);
    }

    private static boolean hasPendingCorrectionForLine(List<Correction> pendingCorrections,
                                                       int lineStart) {
        for (Correction correction : pendingCorrections) {
            if (correction.sourceIndex - correction.sourceColumn == lineStart) return true;
        }
        return false;
    }

    private void appendDueCorrections(String text, int currentIndex,
                                     List<Correction> pendingCorrections, List<Step> out) {
        for (int i = 0; i < pendingCorrections.size();) {
            Correction correction = pendingCorrections.get(i);
            if (correction.triggerIndex != currentIndex) {
                i++;
                continue;
            }
            appendVerticalCorrection(text, correction, out);
            pendingCorrections.remove(i);
        }
    }

    private void appendVerticalCorrection(String text, Correction correction, List<Step> out) {
        // The insertion point is at the next line's end; anchor both vertical moves at line starts.
        out.add(new Step(PAUSE, '\0', 350 + rnd.nextInt(1800), true));
        paceCharsRemaining = 0;
        drift = 1.0;
        addCursorStep(out, CURSOR_HOME);
        addCursorStep(out, CURSOR_UP);
        for (int i = 0; i <= correction.sourceColumn; i++) addCursorStep(out, CURSOR_RIGHT);
        out.add(new Step(BACKSPACE, '\0', 80 + rnd.nextInt(450), true));
        char previous = correction.sourceIndex == 0 ? '\n' : text.charAt(correction.sourceIndex - 1);
        out.add(new Step(CHAR, correction.replacement,
                delayFor(previous, correction.replacement,
                        progressAt(correction.sourceIndex, text.length())), true));
        addCursorStep(out, CURSOR_HOME);
        addCursorStep(out, CURSOR_DOWN);
        addCursorStep(out, CURSOR_END);
        burstLeft = 0;
    }

    private void addCursorStep(List<Step> out, int type) {
        out.add(new Step(type, '\0', 70 + rnd.nextInt(150), true));
    }

    private long pauseDurationMs() {
        long max = maxPauseSeconds * 1000L;
        if (max <= 0) return 0;
        int roll = rnd.nextInt(100);
        long commonEnd = max * 8 / 120;
        long mediumEnd = max * 25 / 120;
        long occasionalEnd = max * 60 / 120;
        long duration;
        if (roll < 65) duration = rnd.nextInt((int) commonEnd + 1);
        else if (roll < 90) duration = commonEnd
                + rnd.nextInt((int) (mediumEnd - commonEnd) + 1);
        else if (roll < 98) duration = mediumEnd
                + rnd.nextInt((int) (occasionalEnd - mediumEnd) + 1);
        else duration = occasionalEnd + rnd.nextInt((int) (max - occasionalEnd) + 1);
        return Math.max(1, duration);
    }

    private static double progressAt(int index, int length) {
        if (length <= 1) return 0;
        return Math.max(0, Math.min(1, (double) index / (length - 1)));
    }

    static double fatigueFactorAt(double progress) {
        double bounded = Math.max(0, Math.min(1, progress));
        return 1.0 + END_FATIGUE_SLOWDOWN * bounded;
    }

    private void choosePaceBand() {
        double sampledCps = MIN_BASE_CPS + rnd.nextDouble() * (MAX_CPS - MIN_BASE_CPS);
        paceCps = Math.max(MIN_BASE_CPS,
                Math.min(MAX_CPS, paceCps * 0.35 + sampledCps * 0.65));
        double activeSeconds = 0.8 + rnd.nextDouble() * 1.2;
        paceCharsRemaining = Math.max(1, Math.min(8, (int) Math.ceil(paceCps * activeSeconds)));
    }

    private long delayFor(char previous, char current, double progress) {
        if (paceCharsRemaining <= 0) choosePaceBand();
        paceCharsRemaining--;
        double fatigue = fatigueFactorAt(progress);
        double mean = 1000.0 / paceCps * fatigue;
        double sigma = 0.28;
        double sample = Math.exp(Math.log(mean) - sigma * sigma / 2 + sigma * rnd.nextGaussian());
        drift = Math.max(0.82, Math.min(1.22,
                drift + rnd.nextGaussian() * 0.012 + (1.0 - drift) * 0.035));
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
        long shiftDragMs = Character.isUpperCase(current) && !Character.isUpperCase(previous)
                ? 150 + rnd.nextInt(251) : 0; // Brief delay when Shift is engaged for a capital.
        if (previous == '\n') {
            sample += 200 + rnd.nextInt(300);
            if (current == ' ') sample += 100 + rnd.nextInt(401); // Hesitate on an indented line.
            if (rnd.nextDouble() < 0.25) sample += 400 + rnd.nextInt(1400);
        } else if (previous == '}' && rnd.nextDouble() < 0.35) {
            sample += 500 + rnd.nextInt(2001); // Longer think after closing a block.
        } else if ((previous == '{' || previous == ';' || previous == ':')
                && rnd.nextDouble() < 0.20) {
            sample += 250 + rnd.nextInt(1001);
        } else if ((previous == ',' || previous == ')' || previous == ']')
                && rnd.nextDouble() < 0.10) {
            sample += 120 + rnd.nextInt(481);
        } else if (isCodeOperator(previous) && current == ' ' && rnd.nextDouble() < 0.14) {
            sample += 150 + rnd.nextInt(551);
        }
        if (rnd.nextDouble() < 0.008 * (1.0 + 0.10 * progress))
            sample += 2000 + rnd.nextInt(3000);
        // Hard ceiling applies throughout fatigue changes and bursts: no character interval is faster than 3.5 CPS.
        double fastestAllowedMs = 1000.0 / MAX_CPS;
        return Math.max((long) Math.ceil(fastestAllowedMs), Math.round(sample)) + shiftDragMs;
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
