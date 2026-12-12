package app.keyloom;

import java.util.function.Consumer;

/** Types reviewed text into the currently focused Android text field, one character at a time. */
final class TypingSession implements Runnable {
    interface Output { boolean send(char character); }
    interface Delay { void sleep(int millis) throws InterruptedException; }
    enum Phase { COUNTDOWN, TYPING, PAUSED, STOPPED, COMPLETE, FAILED }

    static final int MAX_SPEED = 16;
    private final String text;
    final int speed;
    private final Output output;
    private final Consumer<TypingSession> observer;
    private final Delay delay;
    private volatile Phase phase = Phase.COUNTDOWN;
    private volatile int seconds = 3;
    private volatile int sent;

    TypingSession(String text, int speed, Output output, Consumer<TypingSession> observer) {
        this(text, speed, output, observer, Thread::sleep);
    }

    TypingSession(String text, int speed, Output output, Consumer<TypingSession> observer, Delay delay) {
        if (speed < 1 || speed > MAX_SPEED || text.length() > CodeDraft.LIMIT
                || text.trim().isEmpty() || CodeDraft.unsupportedIndex(text) >= 0
                || !text.equals(CodeDraft.forTyping(text))) {
            throw new IllegalArgumentException("Review the draft and typing speed first");
        }
        this.text = text;
        this.speed = speed;
        this.output = output;
        this.observer = observer;
        this.delay = delay;
    }

    Phase phase() { return phase; }
    int seconds() { return seconds; }
    int sent() { return sent; }
    String text() { return text; }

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

    private synchronized boolean canType() throws InterruptedException {
        while (phase == Phase.PAUSED) wait();
        return phase == Phase.TYPING;
    }

    private synchronized void finish(Phase result) {
        if (phase != Phase.STOPPED) phase = result;
    }

    @Override public void run() {
        try {
            for (; seconds > 0; seconds--) {
                if (phase == Phase.STOPPED) return;
                observer.accept(this);
                delay.sleep(1000);
            }
            synchronized (this) {
                if (phase != Phase.COUNTDOWN) return;
                phase = Phase.TYPING;
            }
            observer.accept(this);
            while (canType()) {
                if (!output.send(text.charAt(sent))) {
                    finish(Phase.FAILED);
                    return;
                }
                sent++;
                if (sent == text.length()) {
                    finish(Phase.COMPLETE);
                    return;
                }
                observer.accept(this);
                delay.sleep(Math.max(1, 1000 / speed));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            stop();
        } catch (RuntimeException inputError) {
            finish(Phase.FAILED);
        } finally {
            observer.accept(this);
        }
    }
}
