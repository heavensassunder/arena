package app.keyloom;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONException;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Locale;

public final class MainActivity extends Activity {
    private KeyVault vault;
    private PcConnection pc;
    private TypingPanel typing;
    private GeminiClient generation;
    private boolean geminiDraft;
    private View root;
    private Button connect;
    private Button keys;
    private Button generate;
    private EditText prompt;
    private EditText draft;
    private TextView count;
    private TextView feedback;
    private SeekBar speed;
    private Button type;

    @SuppressWarnings("deprecation") // Use the same explicit inset handling on API 30-34 as on 35+.
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(R.layout.activity_main);
        root = findViewById(R.id.root);
        connect = findViewById(R.id.connect);
        keys = findViewById(R.id.keys);
        generate = findViewById(R.id.generate);
        prompt = findViewById(R.id.prompt);
        draft = findViewById(R.id.draft);
        draft.setTypeface(Typeface.MONOSPACE);
        count = findViewById(R.id.draft_count);
        feedback = findViewById(R.id.feedback);
        speed = findViewById(R.id.speed);
        type = findViewById(R.id.type);
        vault = new KeyVault(this);
        pc = new PcConnection(this, this::connectionChanged);
        typing = new TypingPanel(this, this::message);
        geminiDraft = state != null && state.getBoolean("geminiDraft");
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            findViewById(R.id.controls).setVisibility(insets.isVisible(WindowInsets.Type.ime())
                    ? View.GONE : View.VISIBLE);
            return WindowInsets.CONSUMED;
        });
        connect.setOnClickListener(v -> {
            hideKeyboard();
            pc.show();
        });
        keys.setOnClickListener(v -> openKeys());
        generate.setOnClickListener(v -> generateOrCancel());
        findViewById(R.id.sample).setOnClickListener(v -> {
            hideKeyboard();
            replaceDraft(getString(R.string.sample_code), false);
            message(getString(R.string.sample_loaded), false);
        });
        findViewById(R.id.clear_draft).setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.clear_question)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear_draft, (d, which) -> {
                    hideKeyboard();
                    replaceDraft("", false);
                }).show());
        draft.setOnFocusChangeListener((v, focused) -> updateEditor());
        draft.addTextChangedListener(new TextWatcher() {
            @Override public void onTextChanged(CharSequence text, int start, int before, int added) {
                if (text.length() == 0) geminiDraft = false;
                feedback.setVisibility(View.GONE);
                updateEditor();
            }
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable text) {}
        });
        speed.setMax(TypingSession.MAX_SPEED);
        speed.setProgress(getPreferences(MODE_PRIVATE).getInt("speed", 6));
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) { updateSpeed(); }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {
                getPreferences(MODE_PRIVATE).edit().putInt("speed", bar.getProgress()).apply();
            }
        });
        type.setOnClickListener(v -> review());
        showActiveKey();
        updateEditor();
    }

    private void hideKeyboard() {
        root.requestFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void connectionChanged() {
        HidKeyboard.Target target = pc.target();
        typing.checkTarget(target);
        connect.setText(target == null ? getString(R.string.connect_pc) : target.name);
        connect.setCompoundDrawablesRelativeWithIntrinsicBounds(
                target == null ? R.drawable.ic_bluetooth : R.drawable.ic_pc, 0, 0, 0);
    }

    private void openKeys() {
        hideKeyboard();
        new KeySettings(this, vault, this::showActiveKey).show();
    }

    private void showActiveKey() {
        int slot = vault.active();
        keys.setText(vault.has(slot) ? getString(R.string.active_key, slot + 1) : getString(R.string.add_key));
    }

    private void generateOrCancel() {
        hideKeyboard();
        if (generation != null) {
            generation.cancel();
            generation = null;
            setBusy(false);
            return;
        }
        String task = prompt.getText().toString().trim();
        if (task.isEmpty()) {
            prompt.setError(getString(R.string.prompt_required));
            prompt.requestFocus();
            return;
        }
        if (!vault.has(vault.active())) {
            openKeys();
            return;
        }
        if (draft.length() == 0) {
            generate(task);
        } else {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.replace_question).setMessage(R.string.replace_notice)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.generate, (d, which) -> generate(task)).show();
        }
    }

    private void generate(String task) {
        GeminiClient client = new GeminiClient();
        generation = client;
        setBusy(true);
        int slot = vault.active();
        String model = vault.model();
        new Thread(() -> {
            String key;
            try {
                key = vault.unlock(slot);
            } catch (GeneralSecurityException | IOException | RuntimeException unrecoverable) {
                complete(client, null, getString(R.string.key_unavailable));
                return;
            }
            try {
                complete(client, client.generate(key, model, task), null);
            } catch (GeminiClient.Problem problem) {
                complete(client, null, problem.getMessage());
            } catch (IOException networkError) {
                complete(client, null, getString(R.string.network_failure));
            } catch (JSONException | RuntimeException malformed) {
                complete(client, null, getString(R.string.invalid_response));
            }
        }, "Gemini request").start();
    }

    private void complete(GeminiClient client, String result, String error) {
        runOnUiThread(() -> {
            if (client != generation || isDestroyed()) return;
            generation = null;
            setBusy(false);
            if (error != null) {
                message(error, true);
            } else {
                replaceDraft(result, true);
                message(getString(R.string.generated), false);
            }
        });
    }

    private void setBusy(boolean busy) {
        feedback.setVisibility(View.GONE);
        prompt.setEnabled(!busy);
        keys.setEnabled(!busy);
        draft.setEnabled(!busy);
        findViewById(R.id.clear_draft).setEnabled(!busy);
        findViewById(R.id.sample).setEnabled(!busy);
        findViewById(R.id.generating).setVisibility(busy ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.provider)).setText(busy ? R.string.generating : R.string.gemini);
        generate.setText(busy ? R.string.cancel : R.string.generate);
        generate.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, busy ? 0 : R.drawable.ic_arrow, 0);
        updateEditor();
    }

    private void replaceDraft(String code, boolean fromGemini) {
        geminiDraft = fromGemini;
        draft.setText(code);
        draft.setSelection(0);
        ScrollView viewport = findViewById(R.id.workspace_scroll);
        View heading = (View) findViewById(R.id.draft_heading).getParent();
        viewport.post(() -> viewport.smoothScrollTo(0, code.isEmpty() ? 0 : heading.getTop()));
    }

    private void updateEditor() {
        int length = draft.length();
        count.setText(length == 0 ? "" : getString(geminiDraft ? R.string.draft_ai_count
                : R.string.draft_count, length));
        findViewById(R.id.clear_draft).setVisibility(length == 0 ? View.INVISIBLE : View.VISIBLE);
        findViewById(R.id.empty_draft).setVisibility(length == 0 && !draft.hasFocus() ? View.VISIBLE : View.GONE);
        type.setEnabled(generation == null && !draft.getText().toString().trim().isEmpty());
        updateSpeed();
    }

    private void updateSpeed() {
        int rate = speed.getProgress();
        ((TextView) findViewById(R.id.rate)).setText(getString(R.string.rate, rate));
        type.setText(draft.length() == 0 ? getString(R.string.type_pc)
                : getString(R.string.type_time, TypingPanel.duration(draft.length(), rate)));
    }

    private void review() {
        hideKeyboard();
        String original = draft.getText().toString();
        String text = CodeDraft.forTyping(original);
        if (text.length() > CodeDraft.LIMIT) {
            message(getString(R.string.too_long, CodeDraft.LIMIT), true);
            return;
        }
        if (!text.equals(original)) {
            replaceDraft(text, geminiDraft);
            message(getString(R.string.review_changes), false);
            return;
        }
        int unsupported = UsKeyboard.unsupportedIndex(text);
        if (unsupported >= 0) {
            String key = String.format(Locale.ROOT, "U+%04X", text.codePointAt(unsupported));
            int line = CodeDraft.lines(text.substring(0, unsupported + 1));
            message(getString(R.string.unsupported, line, key), true);
            return;
        }
        HidKeyboard.Target target = pc.target();
        if (target == null) {
            pc.show();
            return;
        }
        if (target.capsLock()) {
            message(getString(R.string.caps_lock), true);
            return;
        }
        int rate = speed.getProgress();
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.confirm_title, target.name))
                .setMessage(getString(R.string.confirm_body, text.length(), TypingPanel.duration(text.length(), rate)))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.start_typing, (dialog, which) -> {
                    if (target != pc.target()) message(getString(R.string.target_changed), true);
                    else if (target.capsLock()) message(getString(R.string.caps_lock), true);
                    else typing.start(text, rate, target);
                }).show();
    }

    private void message(String text, boolean warning) {
        feedback.setText(text);
        feedback.setTextColor(getColor(warning ? R.color.warning : R.color.mint));
        feedback.setVisibility(View.VISIBLE);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("geminiDraft", geminiDraft);
        super.onSaveInstanceState(out);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == PcConnection.NEARBY_REQUEST) pc.refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        showActiveKey();
        pc.refresh();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && typing != null) typing.cancel(R.string.lost_focus);
    }

    @SuppressWarnings("deprecation") // Framework back handling without AndroidX on Android 11+.
    @Override public void onBackPressed() {
        if (typing.active()) typing.cancel(R.string.stopped);
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        typing.cancel(R.string.lost_focus);
        super.onPause();
    }

    @Override protected void onStop() {
        pc.close();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (generation != null) generation.cancel();
        super.onDestroy();
    }
}
