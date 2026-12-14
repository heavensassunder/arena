package app.keyloom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.provider.Settings;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Random;

public final class MainActivity extends Activity {
    private KeyVault vault;
    private boolean generationActive;
    private boolean generationReceiverRegistered;
    private boolean geminiDraft;
    private final BroadcastReceiver generationReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            syncGenerationState();
        }
    };
    private View root;
    private Button connect;
    private Button keys;
    private Button generate;
    private EditText prompt;
    private Spinner draftSize;
    private EditText draft;
    private TextView count;
    private TextView feedback;
    private SeekBar speed;
    private Button type;
    private CheckBox labMode;
    private CheckBox labVerbatimOnly;
    private Spinner labPauseStyle;
    private Button deleteLabLogs;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        root = findViewById(R.id.root);
        connect = findViewById(R.id.connect);
        keys = findViewById(R.id.keys);
        generate = findViewById(R.id.generate);
        prompt = findViewById(R.id.prompt);
        draftSize = findViewById(R.id.draft_size);
        ArrayAdapter<CharSequence> sizeAdapter = ArrayAdapter.createFromResource(this,
                R.array.draft_size_options, android.R.layout.simple_spinner_item);
        sizeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        draftSize.setAdapter(sizeAdapter);
        draftSize.setSelection(getPreferences(MODE_PRIVATE).getInt("draftSize", DraftSize.STANDARD));
        draftSize.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                 int position, long id) {
                getPreferences(MODE_PRIVATE).edit().putInt("draftSize", position).apply();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        draft = findViewById(R.id.draft);
        draft.setTypeface(Typeface.MONOSPACE);
        count = findViewById(R.id.draft_count);
        feedback = findViewById(R.id.feedback);
        speed = findViewById(R.id.speed);
        type = findViewById(R.id.type);
        labMode = findViewById(R.id.lab_mode);
        labVerbatimOnly = findViewById(R.id.lab_verbatim_only);
        labPauseStyle = findViewById(R.id.lab_pause_style);
        deleteLabLogs = findViewById(R.id.delete_lab_logs);
        labMode.setChecked(getPreferences(MODE_PRIVATE).getBoolean("labMode", false));
        labVerbatimOnly.setChecked(getPreferences(MODE_PRIVATE).getBoolean("labVerbatimOnly", false));
        ArrayAdapter<CharSequence> pauseAdapter = ArrayAdapter.createFromResource(this,
                R.array.lab_pause_options, android.R.layout.simple_spinner_item);
        pauseAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        labPauseStyle.setAdapter(pauseAdapter);
        labPauseStyle.setSelection(getPreferences(MODE_PRIVATE).getInt("labPauseStyle",
                HumanTyper.PAUSES_BALANCED));
        labPauseStyle.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                 int position, long id) {
                getPreferences(MODE_PRIVATE).edit().putInt("labPauseStyle", position).apply();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        labVerbatimOnly.setOnCheckedChangeListener((button, checked) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean("labVerbatimOnly", checked).apply());
        labMode.setOnCheckedChangeListener((button, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("labMode", checked).apply();
            updateLabOptionsVisibility();
            updateSpeed();
        });
        deleteLabLogs.setOnClickListener(v -> confirmDeleteLabLogs());
        updateLabOptionsVisibility();
        updateLabLogButton();
        vault = new KeyVault(this);
        geminiDraft = state != null && state.getBoolean("geminiDraft");
        connect.setText(R.string.keyboard_setup);
        connect.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_key, 0, 0, 0);
        connect.setOnClickListener(v -> openInputSettings());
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
                android.content.SharedPreferences staged = getSharedPreferences("keyboard", MODE_PRIVATE);
                if (staged.contains("draft")) staged.edit().remove("draft").apply();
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

    private void openInputSettings() {
        hideKeyboard();
        try {
            startActivity(new android.content.Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (RuntimeException unavailable) {
            message(getString(R.string.ime_settings_unavailable), true);
        }
    }

    private void openKeys() {
        hideKeyboard();
        new KeySettings(this, vault, this::showActiveKey).show();
    }

    private void showActiveKey() {
        int slot = vault.active();
        keys.setText(vault.has(slot) ? getString(R.string.active_key, slot + 1) : getString(R.string.add_key));
    }

    private void updateLabOptionsVisibility() {
        boolean enabled = labMode.isChecked();
        findViewById(R.id.lab_explanation).setVisibility(enabled ? View.VISIBLE : View.GONE);
        labVerbatimOnly.setVisibility(enabled ? View.VISIBLE : View.GONE);
        findViewById(R.id.lab_pause_controls).setVisibility(enabled ? View.VISIBLE : View.GONE);
        findViewById(R.id.speed_controls).setVisibility(enabled ? View.GONE : View.VISIBLE);
    }

    private File[] labLogFiles() {
        File[] files = getFilesDir().listFiles((directory, name) ->
                name.startsWith("keyloom-lab-ground-truth-") && name.endsWith(".csv"));
        return files == null ? new File[0] : files;
    }

    private void updateLabLogButton() {
        if (deleteLabLogs != null) deleteLabLogs.setVisibility(
                labLogFiles().length == 0 ? View.GONE : View.VISIBLE);
    }

    private void confirmDeleteLabLogs() {
        File[] files = labLogFiles();
        if (files.length == 0) {
            updateLabLogButton();
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.delete_lab_logs)
                .setMessage(getString(R.string.delete_lab_logs_confirm, files.length))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete_lab_logs, (dialog, which) -> {
                    int deleted = 0;
                    for (File file : files) if (file.delete()) deleted++;
                    updateLabLogButton();
                    if (deleted == files.length) message(getString(R.string.lab_logs_deleted, deleted), false);
                    else message(getString(R.string.lab_logs_delete_failed), true);
                }).show();
    }

    private void generateOrCancel() {
        hideKeyboard();
        if (generationActive) {
            Intent cancel = new Intent(this, GeminiGenerationService.class)
                    .setAction(GeminiGenerationService.ACTION_CANCEL);
            startService(cancel);
            message(getString(R.string.generation_cancelling), false);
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
        int slot = vault.active();
        String model = vault.model();
        String sizeInstruction = DraftSize.instruction(draftSize.getSelectedItemPosition());
        Intent request = new Intent(this, GeminiGenerationService.class)
                .setAction(GeminiGenerationService.ACTION_START)
                .putExtra("prompt", task).putExtra("sizeInstruction", sizeInstruction)
                .putExtra("model", model).putExtra("slot", slot);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(request);
            else startService(request);
            generationActive = true;
            setBusy(true);
        } catch (RuntimeException unavailable) {
            generationActive = false;
            setBusy(false);
            message(getString(R.string.generation_start_failed), true);
        }
    }

    private void syncGenerationState() {
        SharedPreferences state = getSharedPreferences(GeminiGenerationService.PREFS, MODE_PRIVATE);
        boolean active = GeminiGenerationService.isRunningInProcess();
        if (state.getBoolean(GeminiGenerationService.KEY_RUNNING, false) && !active) {
            state.edit().putBoolean(GeminiGenerationService.KEY_RUNNING, false)
                    .putString(GeminiGenerationService.KEY_PENDING_ERROR,
                            getString(R.string.generation_interrupted)).commit();
        }
        generationActive = active;
        setBusy(active);
        if (!active) consumeGenerationResult(state);
    }

    private void consumeGenerationResult(SharedPreferences state) {
        String error = state.getString(GeminiGenerationService.KEY_PENDING_ERROR, "");
        if (!error.isEmpty()) {
            state.edit().putString(GeminiGenerationService.KEY_PENDING_ERROR, "").commit();
            message(error, true);
            return;
        }
        if (state.getBoolean(GeminiGenerationService.KEY_PENDING_CANCELLED, false)) {
            state.edit().putBoolean(GeminiGenerationService.KEY_PENDING_CANCELLED, false).commit();
            message(getString(R.string.generation_cancelled_notification), false);
            return;
        }
        if (!state.getBoolean(GeminiGenerationService.KEY_PENDING_RESULT, false)) return;
        state.edit().putBoolean(GeminiGenerationService.KEY_PENDING_RESULT, false).commit();
        String code = readPendingGeneratedDraft();
        deleteFile(GeminiGenerationService.RESULT_FILE);
        if (code == null || code.isEmpty() || code.length() > CodeDraft.LIMIT) {
            message(getString(R.string.background_result_missing), true);
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.background_result_title)
                .setMessage(R.string.background_result_body)
                .setNegativeButton(R.string.keep_current_draft, null)
                .setPositiveButton(R.string.load_generated_draft, (dialog, which) -> {
                    replaceDraft(code, true);
                    message(getString(R.string.generated), false);
                }).show();
    }

    private String readPendingGeneratedDraft() {
        try (FileInputStream input = openFileInput(GeminiGenerationService.RESULT_FILE);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) != -1) {
                if (output.size() + read > CodeDraft.LIMIT * 4) return null;
                output.write(chunk, 0, read);
            }
            return output.toString("UTF-8");
        } catch (IOException failure) {
            return null;
        }
    }

    private void setBusy(boolean busy) {
        feedback.setVisibility(View.GONE);
        prompt.setEnabled(!busy);
        draftSize.setEnabled(!busy);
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
        type.setEnabled(!generationActive && !draft.getText().toString().trim().isEmpty());
        updateSpeed();
    }

    private void updateSpeed() {
        int rate = speed.getProgress();
        ((TextView) findViewById(R.id.rate)).setText(getString(R.string.rate, rate));
        type.setText(labMode != null && labMode.isChecked()
                ? (draft.length() == 0 ? getString(R.string.type_pc) : getString(R.string.lab_prepare_button))
                : (draft.length() == 0 ? getString(R.string.type_pc)
                : getString(R.string.type_time, duration(draft.length(), rate))));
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
        int unsupported = CodeDraft.unsupportedIndex(text);
        if (unsupported >= 0) {
            String key = String.format(Locale.ROOT, "U+%04X", text.codePointAt(unsupported));
            int line = CodeDraft.lines(text.substring(0, unsupported + 1));
            message(getString(R.string.unsupported, line, key), true);
            return;
        }
        int rate = speed.getProgress();
        final boolean lab = labMode.isChecked();
        final boolean simulateTypos = !labVerbatimOnly.isChecked();
        final int pauseStyle = labPauseStyle.getSelectedItemPosition();
        final long seed = lab ? new Random().nextLong() : 0;
        final HumanTyper preview = lab ? HumanTyper.randomProfile(seed, simulateTypos, pauseStyle) : null;
        final long labEstimate = lab ? preview.estimateMs(text) : 0;
        final int typoEvents = lab ? preview.plannedTypoEvents() : 0;
        final int correctedTypos = lab ? preview.plannedCorrectedTypos() : 0;
        final int uncorrectedTypos = lab ? preview.plannedUncorrectedTypos() : 0;
        final int automaticPauses = lab ? preview.plannedAutomaticPauses() : 0;
        String confirmationMessage = lab
                ? getString(R.string.lab_prepare_body, durationLabel(labEstimate), automaticPauses,
                        typoEvents, correctedTypos, uncorrectedTypos,
                        getString(simulateTypos ? R.string.lab_preview_typos : R.string.lab_preview_verbatim))
                : getString(R.string.prepare_body, text.length(), duration(text.length(), rate));
        AlertDialog.Builder confirmation = new AlertDialog.Builder(this)
                .setTitle(lab ? R.string.lab_prepare_title : R.string.prepare_title)
                .setMessage(confirmationMessage)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.keyboard_setup, (dialog, which) -> {
                    stage(text, rate, lab, seed, labEstimate, pauseStyle, simulateTypos,
                            typoEvents, correctedTypos, uncorrectedTypos, automaticPauses);
                    openInputSettings();
                })
                .setPositiveButton(R.string.prepare_draft, (dialog, which) ->
                        stage(text, rate, lab, seed, labEstimate, pauseStyle, simulateTypos,
                                typoEvents, correctedTypos, uncorrectedTypos, automaticPauses));
        confirmation.show();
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

    private void stage(String text, int rate, boolean lab, long seed, long estimate, int pauseStyle,
                       boolean typosEnabled, int typoEvents, int corrected, int uncorrected, int autoPauses) {
        android.content.SharedPreferences.Editor staged = getSharedPreferences("keyboard", MODE_PRIVATE).edit()
                .putString("draft", text).putInt("speed", rate).putBoolean("labMode", lab);
        if (lab) {
            staged.putLong("labSeed", seed).putLong("labEstimateMs", estimate)
                    .putBoolean("labTyposEnabled", typosEnabled).putInt("labPauseStyle", pauseStyle)
                    .putInt("labTypoEvents", typoEvents).putInt("labCorrectedTypos", corrected)
                    .putInt("labUncorrectedTypos", uncorrected).putInt("labAutoPauses", autoPauses);
        } else {
            staged.remove("labSeed").remove("labEstimateMs").remove("labTyposEnabled")
                    .remove("labPauseStyle").remove("labTypoEvents").remove("labCorrectedTypos")
                    .remove("labUncorrectedTypos").remove("labAutoPauses");
        }
        staged.apply();
        message(getString(R.string.draft_staged), false);
    }

    private String durationLabel(long millis) {
        long minutes = Math.max(0, (millis + 59999) / 60000);
        if (minutes < 60) return getString(R.string.lab_minutes, minutes);
        return getString(R.string.lab_hours, minutes / 60, minutes % 60);
    }

    private static String duration(int characters, int rate) {
        int seconds = (characters + rate - 1) / rate;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(GeminiGenerationService.ACTION_EVENT);
        registerReceiver(generationReceiver, filter);
        generationReceiverRegistered = true;
        syncGenerationState();
    }

    @Override protected void onResume() {
        super.onResume();
        showActiveKey();
        updateLabLogButton();
        syncGenerationState();
    }

    @Override protected void onStop() {
        if (generationReceiverRegistered) {
            unregisterReceiver(generationReceiver);
            generationReceiverRegistered = false;
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
    }
}
