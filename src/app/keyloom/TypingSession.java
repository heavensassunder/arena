package app.keyloom;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

/** Runs either the accurate fixed-rate send or an explicit synthetic test plan. */
final class TypingSession implements Runnable {
    interface Output { boolean send(char character); }
    interface LabOutput { boolean send(HumanTyper.Step step); }
    interface Delay { void sleep(int millis) throws InterruptedException; }
    enum Phase { COUNTDOWN, TYPING, PAUSED, STOPPED, COMPLETE, FAILED }

    static final int MAX_SPEED = 16;
    private final String text;
    final int speed;
    private final Output output;
    private final LabOutput labOutput;
    private final List<HumanTyper.Step> labPlan;
    private final List<HumanTyper.Step> executed = new ArrayList<>();
    private final List<Long> eventTimes = new ArrayList<>();
    private final List<Long> actualWaits = new ArrayList<>();
    private final List<Boolean> accepted = new ArrayList<>();
    private final List<Boolean> skippedPauses = new ArrayList<>();
    private final HumanTyper humanTyper;
    private final Consumer<TypingSession> observer;
    private final Delay delay;
    private volatile Phase phase = Phase.COUNTDOWN;
    private volatile int seconds = 3;
    private volatile int sent;
    private volatile int position;
    private volatile long waitRemainingMs;
    private volatile HumanTyper.Step currentStep;
    private volatile boolean skipRequested;
    private volatile boolean waitWasSkipped;
    private long startNanos;

    TypingSession(String text, int speed, Output output, Consumer<TypingSession> observer) {
        this(text, speed, output, observer, Thread::sleep);
    }

    TypingSession(String text, int speed, Output output, Consumer<TypingSession> observer, Delay delay) {
        validate(text);
        if (speed < 1 || speed > MAX_SPEED) throw new IllegalArgumentException("Invalid speed");
        this.text = text;
        this.speed = speed;
        this.output = output;
        this.labOutput = null;
        this.labPlan = null;
        this.humanTyper = null;
        this.observer = observer;
        this.delay = delay;
    }

    TypingSession(String text, HumanTyper humanTyper, LabOutput output,
                  Consumer<TypingSession> observer) {
        this(text, humanTyper, output, observer, Thread::sleep);
    }

    TypingSession(String text, HumanTyper humanTyper, LabOutput output,
                  Consumer<TypingSession> observer, Delay delay) {
        validate(text);
        if (humanTyper == null) throw new IllegalArgumentException("Missing test profile");
        this.text = text;
        this.speed = (int) Math.round(humanTyper.baseCps);
        this.output = null;
        this.labOutput = output;
        this.labPlan = humanTyper.plan(text);
        this.humanTyper = humanTyper;
        this.observer = observer;
        this.delay = delay;
    }

    private static void validate(String text) {
        if (text == null || text.length() > CodeDraft.LIMIT || text.trim().isEmpty()
                || CodeDraft.unsupportedIndex(text) >= 0 || !text.equals(CodeDraft.forTyping(text))) {
            throw new IllegalArgumentException("Review the draft first");
        }
    }

    Phase phase() { return phase; }
    int seconds() { return seconds; }
    int sent() { return sent; }
    int position() { return position; }
    int total() { return isLab() ? labPlan.size() : text.length(); }
    long waitRemainingMs() { return waitRemainingMs; }
    long plannedDurationMs() {
        if (!isLab()) return (long) text.length() * 1000 / speed;
        long total = 0;
        for (HumanTyper.Step step : labPlan) total += step.delayMs;
        return total;
    }
    long plannedRemainingMs() {
        if (!isLab()) return Math.max(0, plannedDurationMs() - (long) sent * 1000 / speed);
        long total = 0;
        int from = position;
        if (currentStep != null) {
            total += waitRemainingMs;
            from++;
        }
        for (int i = from; i < labPlan.size(); i++) total += labPlan.get(i).delayMs;
        return total;
    }
    int plannedTypoEvents() { return isLab() ? humanTyper.plannedTypoEvents() : 0; }
    int plannedCorrectedTypos() { return isLab() ? humanTyper.plannedCorrectedTypos() : 0; }
    int plannedUncorrectedTypos() { return isLab() ? humanTyper.plannedUncorrectedTypos() : 0; }
    boolean isAutomaticPauseActive() {
        HumanTyper.Step step = currentStep;
        return isLab() && step != null && step.type == HumanTyper.PAUSE && !step.injected
                && waitRemainingMs > 0 && phase == Phase.TYPING;
    }
    boolean skipAutomaticPause() {
        if (!isAutomaticPauseActive()) return false;
        skipRequested = true;
        return true;
    }
    String text() { return text; }
    boolean isLab() { return humanTyper != null; }

    synchronized void togglePause() {
        if (phase == Phase.TYPING) phase = Phase.PAUSED;
        else if (phase == Phase.PAUSED) {
            phase = Phase.TYPING;
            notifyAll();
        }
    }

    synchronized void stop() {
        if (phase != Phase.COMPLETE && phase != Phase.FAILED) phase = Phase.STOPPED;
        notifyAll();
    }

    private synchronized boolean awaitTyping() throws InterruptedException {
        while (phase == Phase.PAUSED) wait();
        return phase == Phase.TYPING;
    }

    private synchronized void finish(Phase result) {
        if (phase != Phase.STOPPED) phase = result;
    }

    private boolean waitFor(long millis, boolean pausable) throws InterruptedException {
        long remaining = Math.max(0, millis);
        waitRemainingMs = remaining;
        waitWasSkipped = false;
        while (remaining > 0) {
            if (phase == Phase.STOPPED) return false;
            if (pausable && skipRequested) {
                skipRequested = false;
                waitWasSkipped = true;
                waitRemainingMs = 0;
                return phase != Phase.STOPPED;
            }
            if (pausable && !awaitTyping()) return false;
            int slice = (int) Math.min(1000, remaining);
            delay.sleep(slice);
            if (pausable && skipRequested) {
                skipRequested = false;
                waitWasSkipped = true;
                waitRemainingMs = 0;
                return phase != Phase.STOPPED;
            }
            if (phase == Phase.TYPING || !pausable) remaining -= slice;
            waitRemainingMs = remaining;
            observer.accept(this);
        }
        waitRemainingMs = 0;
        return phase != Phase.STOPPED;
    }

    @Override public void run() {
        try {
            for (; seconds > 0; seconds--) {
                if (phase == Phase.STOPPED) return;
                observer.accept(this);
                if (!waitFor(1000, false)) return;
            }
            synchronized (this) {
                if (phase != Phase.COUNTDOWN) return;
                phase = Phase.TYPING;
            }
            startNanos = System.nanoTime();
            observer.accept(this);
            if (isLab()) runLab(); else runFixed();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            stop();
        } catch (RuntimeException inputError) {
            finish(Phase.FAILED);
        } finally {
            observer.accept(this);
        }
    }

    private void runFixed() throws InterruptedException {
        while (position < text.length() && awaitTyping()) {
            if (position > 0 && !waitFor(1000 / speed, true)) return;
            if (!awaitTyping()) return;
            if (!output.send(text.charAt(position))) {
                finish(Phase.FAILED);
                return;
            }
            position++;
            sent++;
            observer.accept(this);
        }
        if (position == text.length()) finish(Phase.COMPLETE);
    }

    private void runLab() throws InterruptedException {
        for (int i = 0; i < labPlan.size(); i++) {
            position = i;
            HumanTyper.Step step = labPlan.get(i);
            currentStep = step;
            long waitStarted = System.nanoTime();
            if (!waitFor(step.delayMs, true) || !awaitTyping()) {
                currentStep = null;
                return;
            }
            long actualWait = Math.max(0, (System.nanoTime() - waitStarted) / 1_000_000L);
            boolean wasSkipped = waitWasSkipped && step.type == HumanTyper.PAUSE && !step.injected;
            boolean actionAccepted = step.type == HumanTyper.PAUSE || labOutput.send(step);
            if (actionAccepted && step.type != HumanTyper.PAUSE) sent++;
            synchronized (this) {
                executed.add(step);
                eventTimes.add((System.nanoTime() - startNanos) / 1_000_000L);
                actualWaits.add(actualWait);
                accepted.add(actionAccepted);
                skippedPauses.add(wasSkipped);
            }
            currentStep = null;
            position = i + 1;
            observer.accept(this);
            if (!actionAccepted) {
                finish(Phase.FAILED);
                return;
            }
        }
        finish(Phase.COMPLETE);
    }

    synchronized String labCsv() {
        if (!isLab()) return "";
        StringBuilder csv = new StringBuilder("# synthetic_keyloom_demo,seed=")
                .append(humanTyper.seed).append(",plan_version=").append(HumanTyper.PLAN_VERSION)
                .append(",result=").append(phase.name())
                .append(",base_cps=")
                .append(String.format(Locale.ROOT, "%.3f", humanTyper.baseCps))
                .append(",error_rate=")
                .append(String.format(Locale.ROOT, "%.4f", humanTyper.errorRate))
                .append(",fatigue_slowdown_end=")
                .append(String.format(Locale.ROOT, "%.3f", HumanTyper.fatigueFactorAt(1.0) - 1.0))
                .append(",typos_enabled=").append(humanTyper.typosEnabled)
                .append(",pause_chance_percent=").append(humanTyper.pauseChancePercent)
                .append(",max_pause_seconds=").append(humanTyper.maxPauseSeconds)
                .append(",planned_typos=").append(humanTyper.plannedTypoEvents())
                .append(",planned_corrected=").append(humanTyper.plannedCorrectedTypos())
                .append(",planned_left=").append(humanTyper.plannedUncorrectedTypos())
                .append(",planned_automatic_pauses=").append(humanTyper.plannedAutomaticPauses())
                .append("\n# reviewed_text_base64=")
                .append(Base64.getEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8)))
                .append("\nt_ms,type,char_code,injected,planned_delay_ms,actual_wait_ms,accepted,pause_skipped\n");
        for (int i = 0; i < executed.size(); i++) {
            HumanTyper.Step step = executed.get(i);
            csv.append(eventTimes.get(i)).append(',');
            if (step.type == HumanTyper.PAUSE) csv.append("PAUSE,0,");
            else if (step.type == HumanTyper.BACKSPACE) csv.append("BS,8,");
            else if (step.type == HumanTyper.CURSOR_UP) csv.append("UP,0,");
            else if (step.type == HumanTyper.CURSOR_DOWN) csv.append("DOWN,0,");
            else if (step.type == HumanTyper.CURSOR_RIGHT) csv.append("RIGHT,0,");
            else if (step.type == HumanTyper.CURSOR_HOME) csv.append("HOME,0,");
            else if (step.type == HumanTyper.CURSOR_END) csv.append("END,0,");
            else csv.append("CH,").append((int) step.ch).append(',');
            csv.append(step.injected ? 1 : 0).append(',').append(step.delayMs).append(',')
                    .append(actualWaits.get(i)).append(',').append(accepted.get(i) ? 1 : 0).append(',')
                    .append(skippedPauses.get(i) ? 1 : 0).append('\n');
        }
        return csv.toString();
    }
}
