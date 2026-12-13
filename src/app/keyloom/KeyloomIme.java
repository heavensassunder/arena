package app.keyloom;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A normal Android input method: commits one reviewed character at a time into the focused field. */
public final class KeyloomIme extends InputMethodService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button start;
    private Button pause;
    private Button stop;
    private TypingSession session;
    private volatile InputConnection activeConnection;
    private EditorInfo activeEditor;
    private String stagedText = "";
    private int stagedSpeed = 6;

    @Override public View onCreateInputView() {
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad, pad / 2, pad, pad / 2);
        panel.setBackgroundColor(getColor(R.color.surface));

        status = new TextView(this);
        status.setTextColor(getColor(R.color.ink));
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(0, 0, 0, pad / 2);
        panel.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        start = button(R.string.start_typing);
        pause = button(R.string.pause);
        stop = button(R.string.stop);
        Button picker = button(R.string.keyboard_picker);
        actions.addView(start, weight());
        actions.addView(pause, weight());
        actions.addView(stop, weight());
        actions.addView(picker, weight());
        panel.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        start.setOnClickListener(v -> begin());
        pause.setOnClickListener(v -> togglePause());
        stop.setOnClickListener(v -> stopSession());
        picker.setOnClickListener(v -> {
            if (session != null) stopSession();
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showInputMethodPicker();
        });
        refreshDraft();
        return panel;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(3, 0, 3, 0);
        return params;
    }

    private Button button(int text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinHeight(Math.round(44 * getResources().getDisplayMetrics().density));
        return button;
    }

    private void refreshDraft() {
        String next = getSharedPreferences("keyboard", MODE_PRIVATE).getString("draft", "");
        int rate = getSharedPreferences("keyboard", MODE_PRIVATE).getInt("speed", 6);
        if (session == null) {
            stagedText = next == null ? "" : next;
            stagedSpeed = Math.max(1, Math.min(TypingSession.MAX_SPEED, rate));
            if (status != null) {
                status.setText(stagedText.isEmpty()
                        ? getString(R.string.ime_no_draft)
                        : getString(R.string.ime_ready, stagedText.length(), stagedSpeed));
                start.setEnabled(!stagedText.isEmpty());
                pause.setEnabled(false);
                stop.setEnabled(false);
            }
        }
    }

    private void begin() {
        if (session != null) return;
        refreshDraft();
        if (stagedText.isEmpty()) {
            setStatus(R.string.ime_no_draft);
            return;
        }
        EditorInfo editor = getCurrentInputEditorInfo();
        if (editor == null || (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL) {
            setStatus(R.string.ime_no_text_field);
            return;
        }
        int variation = editor.inputType & InputType.TYPE_MASK_VARIATION;
        if (((editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
                && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
                || ((editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
                && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            setStatus(R.string.ime_password_blocked);
            return;
        }
        InputConnection connection = getCurrentInputConnection();
        if (connection == null) {
            setStatus(R.string.ime_no_text_field);
            return;
        }

        final TypingSession[] holder = new TypingSession[1];
        try {
            activeConnection = connection;
            activeEditor = editor;
            holder[0] = new TypingSession(stagedText, stagedSpeed,
                    character -> {
                        InputConnection current = activeConnection;
                        return current != null && sendCharacter(current, character);
                    },
                    job -> main.post(() -> showProgress(job)));
        } catch (IllegalArgumentException rejected) {
            setStatus(R.string.ime_invalid_draft);
            return;
        }
        session = holder[0];
        start.setEnabled(false);
        pause.setEnabled(true);
        pause.setText(R.string.pause);
        stop.setEnabled(true);
        setStatus(getString(R.string.ime_countdown, session.seconds()));
        new Thread(session, "Keyloom input").start();
    }

    private boolean sendCharacter(InputConnection connection, char character) {
        // Commit LF as text, matching the behavior of Gboard in multiline text fields.
        return connection.commitText(String.valueOf(character), 1);
    }

    private void togglePause() {
        TypingSession current = session;
        if (current == null) return;
        current.togglePause();
        pause.setText(current.phase() == TypingSession.Phase.PAUSED ? R.string.resume : R.string.pause);
        setStatus(current.phase() == TypingSession.Phase.PAUSED
                ? R.string.ime_paused : R.string.ime_typing);
    }

    private void discardStagedDraft() {
        getSharedPreferences("keyboard", MODE_PRIVATE).edit().remove("draft").apply();
        stagedText = "";
        activeConnection = null;
        activeEditor = null;
    }

    private void stopSession() {
        TypingSession current = session;
        if (current == null) return;
        current.stop();
        session = null;
        discardStagedDraft();
        start.setEnabled(false);
        pause.setEnabled(false);
        stop.setEnabled(false);
        setStatus(getString(R.string.ime_stopped, current.sent()));
    }

    private void showProgress(TypingSession job) {
        if (session != job || status == null) return;
        TypingSession.Phase phase = job.phase();
        if (phase == TypingSession.Phase.COMPLETE) {
            getSharedPreferences("keyboard", MODE_PRIVATE).edit().remove("draft").apply();
            session = null;
            stagedText = "";
            activeConnection = null;
            activeEditor = null;
            status.setText(getString(R.string.ime_complete, job.sent()));
            start.setEnabled(false);
            pause.setEnabled(false);
            stop.setEnabled(false);
            return;
        }
        if (phase == TypingSession.Phase.FAILED) {
            session = null;
            discardStagedDraft();
            status.setText(getString(R.string.ime_failed, job.sent()));
            start.setEnabled(false);
            pause.setEnabled(false);
            stop.setEnabled(false);
            return;
        }
        if (phase == TypingSession.Phase.STOPPED) {
            session = null;
            discardStagedDraft();
            status.setText(getString(R.string.ime_stopped, job.sent()));
            start.setEnabled(false);
            pause.setEnabled(false);
            stop.setEnabled(false);
            return;
        }
        if (phase == TypingSession.Phase.COUNTDOWN) {
            status.setText(getString(R.string.ime_countdown, job.seconds()));
        } else if (phase == TypingSession.Phase.PAUSED) {
            status.setText(getString(R.string.ime_paused));
        } else {
            status.setText(getString(R.string.ime_progress, job.sent(), job.text().length(), job.speed));
        }
        pause.setText(phase == TypingSession.Phase.PAUSED ? R.string.resume : R.string.pause);
        start.setEnabled(false);
        pause.setEnabled(phase != TypingSession.Phase.COUNTDOWN);
        stop.setEnabled(true);
    }

    private void setStatus(int text) {
        if (status != null) status.setText(text);
    }

    private void setStatus(String text) {
        if (status != null) status.setText(text);
    }

    @Override public void onStartInput(EditorInfo attribute, boolean restarting) {
        boolean sameFieldRestart = session != null && restarting && activeEditor != null
                && attribute != null && activeEditor.fieldId == attribute.fieldId
                && activeEditor.packageName != null
                && activeEditor.packageName.equals(attribute.packageName);
        super.onStartInput(attribute, restarting);
        activeEditor = attribute;
        activeConnection = getCurrentInputConnection();
        if (session != null && !sameFieldRestart) stopSession();
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        refreshDraft();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        if (session != null) stopSession();
        super.onFinishInputView(finishingInput);
    }

    @Override public void onDestroy() {
        if (session != null) session.stop();
        super.onDestroy();
    }
}
