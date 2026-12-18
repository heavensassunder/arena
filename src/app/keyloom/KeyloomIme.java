package app.keyloom;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/** Normal accurate typing by default; simulated behavior is isolated behind explicit LAB MODE. */
public final class KeyloomIme extends InputMethodService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button start;
    private Button pause;
    private Button stop;
    private Button skipPause;
    private LinearLayout skipPauseRow;
    private TypingSession session;
    private volatile InputConnection activeConnection;
    private EditorInfo activeEditor;
    private String stagedText = "";
    private int stagedSpeed = 6;
    private boolean stagedLab;
    private long stagedLabSeed;
    private long stagedLabEstimateMs;
    private boolean stagedLabTyposEnabled = true;
    private int stagedLabErrorPercent = HumanTyper.DEFAULT_ERROR_PERCENT;
    private int stagedLabPauseChancePercent = HumanTyper.DEFAULT_PAUSE_CHANCE_PERCENT;
    private int stagedLabMaxPauseSeconds = HumanTyper.MAX_PAUSE_SECONDS;
    private int stagedLabTypoEvents;
    private int stagedLabCorrectedTypos;
    private int stagedLabUncorrectedTypos;
    private int stagedLabAutoPauses;
    private long lastProgressUpdateMs;
    private String logFileName;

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
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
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

        skipPauseRow = new LinearLayout(this);
        skipPauseRow.setOrientation(LinearLayout.HORIZONTAL);
        skipPauseRow.setVisibility(View.GONE);
        skipPause = button(R.string.skip_pause);
        skipPause.setContentDescription(getString(R.string.skip_pause_description));
        skipPauseRow.addView(skipPause, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(skipPauseRow, new LinearLayout.LayoutParams(-1, -2));

        start.setOnClickListener(v -> begin());
        pause.setOnClickListener(v -> togglePause());
        stop.setOnClickListener(v -> stopSession());
        skipPause.setOnClickListener(v -> {
            TypingSession current = session;
            if (current != null && current.skipAutomaticPause()) skipPause.setEnabled(false);
        });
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
            android.content.SharedPreferences staged = getSharedPreferences("keyboard", MODE_PRIVATE);
            stagedLab = staged.getBoolean("labMode", false);
            if (stagedLab) {
                stagedLabSeed = staged.getLong("labSeed", Long.MIN_VALUE);
                stagedLabEstimateMs = staged.getLong("labEstimateMs", -1);
                stagedLabTyposEnabled = staged.getBoolean("labTyposEnabled", true);
                stagedLabErrorPercent = Math.max(0, Math.min(HumanTyper.MAX_ERROR_PERCENT,
                        staged.getInt("labErrorPercent", HumanTyper.DEFAULT_ERROR_PERCENT)));
                stagedLabPauseChancePercent = Math.max(0, Math.min(100,
                        staged.getInt("labPauseChancePercent", HumanTyper.DEFAULT_PAUSE_CHANCE_PERCENT)));
                stagedLabMaxPauseSeconds = Math.max(0, Math.min(HumanTyper.MAX_PAUSE_SECONDS,
                        staged.getInt("labMaxPauseSeconds", HumanTyper.MAX_PAUSE_SECONDS)));
                stagedLabTypoEvents = staged.getInt("labTypoEvents", -1);
                stagedLabCorrectedTypos = staged.getInt("labCorrectedTypos", -1);
                stagedLabUncorrectedTypos = staged.getInt("labUncorrectedTypos", -1);
                stagedLabAutoPauses = staged.getInt("labAutoPauses", -1);
                boolean missingControls = !staged.contains("labErrorPercent")
                        || !staged.contains("labPauseChancePercent")
                        || !staged.contains("labMaxPauseSeconds");
                boolean stalePlan = staged.getInt("labPlanVersion", 0) != HumanTyper.PLAN_VERSION;
                if (stagedLabSeed == Long.MIN_VALUE || stagedLabEstimateMs < 0
                        || stagedLabTypoEvents < 0 || stagedLabAutoPauses < 0
                        || missingControls || stalePlan) {
                    stagedLabSeed = new Random().nextLong();
                    HumanTyper profile = HumanTyper.randomProfile(stagedLabSeed,
                            stagedLabTyposEnabled, stagedLabErrorPercent,
                            stagedLabPauseChancePercent, stagedLabMaxPauseSeconds);
                    stagedLabEstimateMs = profile.estimateMs(stagedText);
                    stagedLabTypoEvents = profile.plannedTypoEvents();
                    stagedLabCorrectedTypos = profile.plannedCorrectedTypos();
                    stagedLabUncorrectedTypos = profile.plannedUncorrectedTypos();
                    stagedLabAutoPauses = profile.plannedAutomaticPauses();
                    staged.edit().putLong("labSeed", stagedLabSeed)
                            .putLong("labEstimateMs", stagedLabEstimateMs)
                            .putInt("labErrorPercent", stagedLabErrorPercent)
                            .putInt("labPauseChancePercent", stagedLabPauseChancePercent)
                            .putInt("labMaxPauseSeconds", stagedLabMaxPauseSeconds)
                            .putInt("labPlanVersion", HumanTyper.PLAN_VERSION)
                            .putInt("labTypoEvents", stagedLabTypoEvents)
                            .putInt("labCorrectedTypos", stagedLabCorrectedTypos)
                            .putInt("labUncorrectedTypos", stagedLabUncorrectedTypos)
                            .putInt("labAutoPauses", stagedLabAutoPauses).apply();
                }
            }
            if (status != null) {
                if (stagedText.isEmpty()) status.setText(R.string.ime_no_draft);
                else if (stagedLab) status.setText(getString(R.string.lab_ready, stagedText.length(),
                        estimateLabel(stagedLabEstimateMs), stagedLabTyposEnabled ? stagedLabErrorPercent : 0,
                        stagedLabPauseChancePercent, stagedLabMaxPauseSeconds, stagedLabTypoEvents,
                        stagedLabCorrectedTypos, stagedLabUncorrectedTypos));
                else status.setText(getString(R.string.ime_ready, stagedText.length(), stagedSpeed));
                start.setText(stagedLab ? R.string.lab_start : R.string.start_typing);
                start.setEnabled(!stagedText.isEmpty());
                pause.setEnabled(false);
                stop.setEnabled(false);
                skipPauseRow.setVisibility(View.GONE);
                skipPause.setEnabled(false);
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
            if (stagedLab) {
                HumanTyper profile = HumanTyper.randomProfile(stagedLabSeed,
                        stagedLabTyposEnabled, stagedLabErrorPercent,
                        stagedLabPauseChancePercent, stagedLabMaxPauseSeconds);
                holder[0] = new TypingSession(stagedText, profile,
                        step -> {
                            InputConnection current = activeConnection;
                            return current != null && sendLabStep(current, step);
                        },
                        job -> main.post(() -> showProgress(job)));
            } else {
                holder[0] = new TypingSession(stagedText, stagedSpeed,
                        character -> {
                            InputConnection current = activeConnection;
                            return current != null && sendCharacter(current, character);
                        }, job -> main.post(() -> showProgress(job)));
            }
        } catch (IllegalArgumentException rejected) {
            setStatus(R.string.ime_invalid_draft);
            return;
        }
        session = holder[0];
        lastProgressUpdateMs = 0;
        skipPauseRow.setVisibility(View.GONE);
        skipPause.setEnabled(false);
        if (stagedLab) logFileName = "keyloom-lab-ground-truth-" + System.currentTimeMillis() + ".csv";
        start.setEnabled(false);
        pause.setEnabled(false);
        pause.setText(R.string.pause);
        stop.setEnabled(true);
        setStatus(stagedLab ? getString(R.string.lab_countdown, session.seconds(),
                estimateLabel(session.plannedDurationMs()))
                : getString(R.string.ime_countdown, session.seconds()));
        new Thread(session, stagedLab ? "Keyloom lab demo" : "Keyloom input").start();
    }

    private boolean sendLabStep(InputConnection connection, HumanTyper.Step step) {
        if (step.type == HumanTyper.CHAR) return sendCharacter(connection, step.ch);
        if (step.type == HumanTyper.BACKSPACE) {
            // Prefer the standard IME deletion operation; some remote-keyboard fields need key events.
            return connection.deleteSurroundingText(1, 0)
                    || sendLabKey(connection, KeyEvent.KEYCODE_DEL);
        }
        if (step.type == HumanTyper.CURSOR_UP) return sendLabKey(connection, KeyEvent.KEYCODE_DPAD_UP);
        if (step.type == HumanTyper.CURSOR_DOWN) return sendLabKey(connection, KeyEvent.KEYCODE_DPAD_DOWN);
        if (step.type == HumanTyper.CURSOR_RIGHT) return sendLabKey(connection, KeyEvent.KEYCODE_DPAD_RIGHT);
        if (step.type == HumanTyper.CURSOR_HOME) return sendLabKey(connection, KeyEvent.KEYCODE_MOVE_HOME);
        if (step.type == HumanTyper.CURSOR_END) return sendLabKey(connection, KeyEvent.KEYCODE_MOVE_END);
        return false;
    }

    private boolean sendLabKey(InputConnection connection, int keyCode) {
        boolean down = connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        boolean up = connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        return down && up;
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
        if (current.isLab()) setStatus(current.phase() == TypingSession.Phase.PAUSED
                ? R.string.lab_paused : R.string.lab_typing);
        else setStatus(current.phase() == TypingSession.Phase.PAUSED
                ? R.string.ime_paused : R.string.ime_typing);
        updateSkipPauseControl(current);
    }

    private void releaseInputReferences() {
        activeConnection = null;
        activeEditor = null;
    }

    private void stopSession() {
        TypingSession current = session;
        if (current == null) return;
        current.stop();
        activeConnection = null;
        start.setEnabled(false);
        pause.setEnabled(false);
        stop.setEnabled(false);
        skipPauseRow.setVisibility(View.GONE);
        skipPause.setEnabled(false);
        setStatus(current.isLab() ? R.string.lab_stopping : R.string.ime_stopping);
    }

    private String saveLabLog(TypingSession job) {
        if (!job.isLab()) return "";
        if (logFileName == null) logFileName = "keyloom-lab-ground-truth-" + System.currentTimeMillis() + ".csv";
        String name = logFileName;
        try (FileOutputStream output = openFileOutput(name, MODE_PRIVATE)) {
            output.write(job.labCsv().getBytes(StandardCharsets.UTF_8));
            logFileName = name;
            return name;
        } catch (IOException failure) {
            return null;
        }
    }

    private void finishAndRelease() {
        session = null;
        releaseInputReferences();
        start.setEnabled(!stagedText.isEmpty());
        pause.setEnabled(false);
        pause.setText(R.string.pause);
        stop.setEnabled(false);
        skipPauseRow.setVisibility(View.GONE);
        skipPause.setEnabled(false);
    }

    private void updateSkipPauseControl(TypingSession job) {
        boolean active = job != null && job.isAutomaticPauseActive();
        skipPauseRow.setVisibility(active ? View.VISIBLE : View.GONE);
        skipPause.setEnabled(active);
    }

    private void showProgress(TypingSession job) {
        if (session != job || status == null) return;
        TypingSession.Phase phase = job.phase();
        if (phase == TypingSession.Phase.COMPLETE) {
            if (job.isLab()) {
                String log = saveLabLog(job);
                finishAndRelease();
                status.setText(log == null ? getString(R.string.lab_log_failed)
                        : getString(R.string.lab_complete, log));
            } else {
                finishAndRelease();
                status.setText(getString(R.string.ime_complete, job.sent()));
            }
            return;
        }
        if (phase == TypingSession.Phase.FAILED) {
            if (job.isLab()) {
                String log = saveLabLog(job);
                finishAndRelease();
                status.setText(log == null ? getString(R.string.lab_log_failed)
                        : getString(R.string.lab_failed, log));
            } else {
                finishAndRelease();
                status.setText(getString(R.string.ime_failed, job.sent()));
            }
            return;
        }
        if (phase == TypingSession.Phase.STOPPED) {
            if (job.isLab()) {
                String log = saveLabLog(job);
                finishAndRelease();
                status.setText(log == null ? getString(R.string.lab_log_failed)
                        : getString(R.string.lab_stopped, log));
            } else {
                finishAndRelease();
                status.setText(getString(R.string.ime_stopped, job.sent()));
            }
            return;
        }
        if (phase == TypingSession.Phase.COUNTDOWN) {
            status.setText(job.isLab() ? getString(R.string.lab_countdown, job.seconds(),
                    estimateLabel(job.plannedDurationMs()))
                    : getString(R.string.ime_countdown, job.seconds()));
        } else if (phase == TypingSession.Phase.PAUSED) {
            status.setText(job.isLab() ? R.string.lab_paused : R.string.ime_paused);
        } else if (job.isLab()) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastProgressUpdateMs >= 2000) {
                lastProgressUpdateMs = now;
                status.setText(getString(R.string.lab_progress, job.position(), job.total(),
                        estimateLabel(job.plannedRemainingMs())));
            }
        } else {
            status.setText(getString(R.string.ime_progress, job.sent(), job.text().length(), job.speed));
        }
        pause.setText(phase == TypingSession.Phase.PAUSED ? R.string.resume : R.string.pause);
        start.setEnabled(false);
        pause.setEnabled(phase != TypingSession.Phase.COUNTDOWN);
        stop.setEnabled(true);
        updateSkipPauseControl(job);
    }

    private String estimateLabel(long millis) {
        long minutes = Math.max(0, (millis + 59999) / 60000);
        if (minutes < 60) return getString(R.string.lab_minutes, minutes);
        return getString(R.string.lab_hours, minutes / 60, minutes % 60);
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
        if (session != null && !sameFieldRestart) stopSession();
        super.onStartInput(attribute, restarting);
        activeEditor = attribute;
        if (session == null) activeConnection = getCurrentInputConnection();
        if (session != null && sameFieldRestart) activeConnection = getCurrentInputConnection();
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
        if (session != null) {
            TypingSession current = session;
            current.stop();
            releaseInputReferences();
            if (current.isLab()) saveLabLog(current);
            session = null;
        } else {
            releaseInputReferences();
        }
        super.onDestroy();
    }
}
