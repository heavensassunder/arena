package app.keyloom;

import android.app.Activity;
import android.text.Layout;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.BiConsumer;

/** Visible controls own the only active session. Returning here never resumes old input. */
final class TypingPanel {
    private final Activity screen;
    private final BiConsumer<String, Boolean> feedback;
    private final View workspace;
    private final View panel;
    private final Button connect;
    private final Button pause;
    private final TextView title;
    private final TextView detail;
    private final TextView hint;
    private final ProgressBar progress;
    private final TextView code;
    private final ScrollView scroll;
    private final ForegroundColorSpan typed;
    private TypingSession session;
    private TypingSession.Phase displayed;

    TypingPanel(Activity screen, BiConsumer<String, Boolean> feedback) {
        this.screen = screen;
        this.feedback = feedback;
        workspace = screen.findViewById(R.id.workspace);
        panel = screen.findViewById(R.id.typing_screen);
        connect = screen.findViewById(R.id.connect);
        pause = screen.findViewById(R.id.pause);
        title = screen.findViewById(R.id.typing_title);
        detail = screen.findViewById(R.id.typing_progress_text);
        hint = screen.findViewById(R.id.typing_hint);
        progress = screen.findViewById(R.id.typing_progress);
        code = screen.findViewById(R.id.typing_code);
        scroll = screen.findViewById(R.id.typing_scroll);
        typed = new ForegroundColorSpan(screen.getColor(R.color.mint));
        screen.findViewById(R.id.stop).setOnClickListener(v -> cancel(R.string.stopped));
        pause.setOnClickListener(v -> {
            if (session == null) return;
            session.togglePause();
            update(session);
        });
    }

    static String duration(int characters, int rate) {
        int seconds = (characters + rate - 1) / rate;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    boolean active() { return session != null; }

    void start(String text, int speed, HidKeyboard.Target target) {
        if (active()) return;
        session = new TypingSession(text, speed, target, job -> screen.runOnUiThread(() -> update(job)));
        workspace.setVisibility(View.GONE);
        panel.setVisibility(View.VISIBLE);
        connect.setEnabled(false);
        code.setText(text, TextView.BufferType.SPANNABLE);
        scroll.scrollTo(0, 0);
        progress.setMax(text.length());
        update(session);
        new Thread(session, "Bluetooth typing").start();
    }

    void checkTarget(HidKeyboard.Target current) {
        if (!active()) return;
        if (current != session.output) cancel(R.string.target_changed);
        else if (current.capsLock()) cancel(R.string.caps_lock);
    }

    void cancel(int reason) {
        if (!active()) return;
        session.stop();
        finish(screen.getString(reason), reason != R.string.stopped);
    }

    private void update(TypingSession job) {
        if (session != job) return; // late callbacks from a stopped worker
        TypingSession.Phase phase = job.phase();
        int sent = job.sent();
        if (phase == TypingSession.Phase.COMPLETE) {
            finish(screen.getString(R.string.sent, sent), false);
            return;
        }
        if (phase == TypingSession.Phase.FAILED || phase == TypingSession.Phase.STOPPED) {
            boolean failed = phase == TypingSession.Phase.FAILED;
            finish(screen.getString(failed ? R.string.failed : R.string.stopped), failed);
            return;
        }
        // Avoid announcing the same status to accessibility services on every keystroke.
        if (phase == TypingSession.Phase.COUNTDOWN) {
            title.setText(screen.getString(R.string.countdown, job.seconds()));
        }
        if (displayed != phase) {
            displayed = phase;
            boolean paused = phase == TypingSession.Phase.PAUSED;
            boolean counting = phase == TypingSession.Phase.COUNTDOWN;
            if (!counting) title.setText(paused ? R.string.paused : R.string.typing);
            panel.setKeepScreenOn(!paused);
            pause.setEnabled(!counting);
            pause.setText(paused ? R.string.resume : R.string.pause);
            hint.setText(paused ? R.string.paused_hint : R.string.typing_hint);
        }
        progress.setProgress(sent);
        detail.setText(screen.getString(R.string.progress_text, sent, job.text.length(),
                duration(job.text.length() - sent, job.speed)));
        if (sent > 0) {
            ((Spannable) code.getText()).setSpan(typed, 0, sent, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            Layout lines = code.getLayout();
            if (lines != null) {
                int y = lines.getLineTop(lines.getLineForOffset(sent));
                scroll.scrollTo(0, Math.max(0, y - scroll.getHeight() / 2));
            }
        }
    }

    private void finish(String message, boolean warning) {
        session = null;
        displayed = null;
        panel.setKeepScreenOn(false);
        panel.setVisibility(View.GONE);
        workspace.setVisibility(View.VISIBLE);
        connect.setEnabled(true);
        code.setText("");
        feedback.accept(message, warning);
    }
}
