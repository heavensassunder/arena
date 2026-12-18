package app.keyloom;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.provider.Settings;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ViewFlipper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int REQUEST_IMPORT_FILE = 4102;
    private static final int REQUEST_ENABLE_BLUETOOTH = 4103;
    private static final int REQUEST_DISCOVERABLE = 4104;
    private static final int REQUEST_BLUETOOTH_PERMISSIONS = 4105;
    private static final int REQUEST_BLUETOOTH_PERMISSION_COUNT = 2;
    private static final int PAGE_CREATE = 0;
    private static final int PAGE_DRAFT = 1;
    private static final int PAGE_LAB = 2;
    private static final int PAGE_TYPE = 3;
    private static final int PAGE_COUNT = 4;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable draftStateSaveTask = () -> saveDraftState(false);
    private KeyVault vault;
    private DirectBluetoothHid hidController;
    private boolean bluetoothReceiverRegistered;
    private boolean pendingHidPairing;
    private boolean pendingDiscoverabilityPrompt;
    private Set<String> pendingConnectAddresses = new LinkedHashSet<>();
    private TypingSession hidSession;
    private boolean generationActive;
    private boolean generationReceiverRegistered;
    private boolean geminiDraft;
    private final BroadcastReceiver generationReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            syncGenerationState();
        }
    };
    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (hidController == null) return;
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                    && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    == BluetoothAdapter.STATE_ON) {
                hidController.reopen();
            }
            updateHidStatus();
        }
    };
    private View root;
    private View typeActions;
    private ViewFlipper pageFlipper;
    private final Button[] pageButtons = new Button[PAGE_COUNT];
    private int currentPage = PAGE_CREATE;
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
    private Button hidManage;
    private Button hidType;
    private Button hidPause;
    private Button hidStop;
    private TextView hidStatus;
    private TextView hidSessionStatus;
    private LinearLayout hidSessionControls;
    private CheckBox labMode;
    private CheckBox labVerbatimOnly;
    private LinearLayout labProbabilityControls;
    private SeekBar labErrorProbability;
    private SeekBar labPauseProbability;
    private SeekBar labMaxPauseSeconds;
    private TextView labErrorProbabilityValue;
    private TextView labPauseProbabilityValue;
    private TextView labMaxPauseValue;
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
        pageFlipper = findViewById(R.id.page_flipper);
        typeActions = findViewById(R.id.type_actions);
        pageButtons[PAGE_CREATE] = findViewById(R.id.nav_generate);
        pageButtons[PAGE_DRAFT] = findViewById(R.id.nav_draft);
        pageButtons[PAGE_LAB] = findViewById(R.id.nav_options);
        pageButtons[PAGE_TYPE] = findViewById(R.id.nav_type);
        for (int i = 0; i < PAGE_COUNT; i++) {
            final int page = i;
            pageButtons[i].setOnClickListener(v -> selectPage(page, true));
        }
        speed = findViewById(R.id.speed);
        type = findViewById(R.id.type);
        hidManage = findViewById(R.id.hid_manage);
        hidType = findViewById(R.id.hid_type);
        hidPause = findViewById(R.id.hid_pause);
        hidStop = findViewById(R.id.hid_stop);
        hidStatus = findViewById(R.id.hid_status);
        hidSessionStatus = findViewById(R.id.hid_session_status);
        hidSessionControls = findViewById(R.id.hid_session_controls);
        labMode = findViewById(R.id.lab_mode);
        labVerbatimOnly = findViewById(R.id.lab_verbatim_only);
        labProbabilityControls = findViewById(R.id.lab_probability_controls);
        labErrorProbability = findViewById(R.id.lab_error_probability);
        labPauseProbability = findViewById(R.id.lab_pause_probability);
        labMaxPauseSeconds = findViewById(R.id.lab_max_pause_seconds);
        labErrorProbabilityValue = findViewById(R.id.lab_error_probability_value);
        labPauseProbabilityValue = findViewById(R.id.lab_pause_probability_value);
        labMaxPauseValue = findViewById(R.id.lab_max_pause_value);
        deleteLabLogs = findViewById(R.id.delete_lab_logs);
        labMode.setChecked(getPreferences(MODE_PRIVATE).getBoolean("labMode", false));
        labVerbatimOnly.setChecked(getPreferences(MODE_PRIVATE).getBoolean("labVerbatimOnly", false));
        bindLabSlider(labErrorProbability, "labErrorPercent", HumanTyper.DEFAULT_ERROR_PERCENT,
                HumanTyper.MAX_ERROR_PERCENT, labErrorProbabilityValue, R.string.lab_error_probability_value);
        bindLabSlider(labPauseProbability, "labPauseChancePercent",
                HumanTyper.DEFAULT_PAUSE_CHANCE_PERCENT, 100,
                labPauseProbabilityValue, R.string.lab_pause_probability_value);
        bindLabSlider(labMaxPauseSeconds, "labMaxPauseSeconds", HumanTyper.MAX_PAUSE_SECONDS,
                HumanTyper.MAX_PAUSE_SECONDS, labMaxPauseValue, R.string.lab_max_pause_value);
        labVerbatimOnly.setOnCheckedChangeListener((button, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("labVerbatimOnly", checked).apply();
            updateLabControlEnabledState();
        });
        labMode.setOnCheckedChangeListener((button, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("labMode", checked).apply();
            updateLabOptionsVisibility();
            updateSpeed();
        });
        deleteLabLogs.setOnClickListener(v -> confirmDeleteLabLogs());
        updateLabOptionsVisibility();
        updateLabLogButton();
        vault = new KeyVault(this);
        SharedPreferences draftState = getPreferences(MODE_PRIVATE);
        geminiDraft = state != null && state.containsKey("geminiDraft")
                ? state.getBoolean("geminiDraft") : draftState.getBoolean("geminiDraft", false);
        boolean hasSavedDraft = draftState.contains("draftText");
        String savedDraft = hasSavedDraft ? draftState.getString("draftText", "")
                : getSharedPreferences("keyboard", MODE_PRIVATE).getString("draft", "");
        draft.setText(savedDraft == null ? "" : savedDraft);
        if (!hasSavedDraft && savedDraft != null && !savedDraft.isEmpty())
            persistDraftState(savedDraft, geminiDraft, true);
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
        findViewById(R.id.import_file).setOnClickListener(v -> openFilePicker());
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
                String editableDraft = text.toString();
                scheduleDraftStateSave();
                invalidatePreparedDraftIfReplaced(editableDraft);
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
        type.setOnClickListener(v -> review(false));
        hidType.setOnClickListener(v -> review(true));
        hidManage.setOnClickListener(v -> showHidComputers());
        hidPause.setOnClickListener(v -> toggleHidSessionPause());
        hidStop.setOnClickListener(v -> stopHidSession());
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            hidController = DirectBluetoothHidFactory.create(this, this::onHidStateChanged);
            if (hidController != null) hidController.open();
        }
        showActiveKey();
        updateHidStatus();
        updateEditor();
        selectPage(state == null ? PAGE_CREATE : state.getInt("page", PAGE_CREATE), false);
    }

    private void selectPage(int page, boolean dismissKeyboard) {
        if (page < 0 || page >= PAGE_COUNT || pageFlipper == null) return;
        if (dismissKeyboard) hideKeyboard();
        currentPage = page;
        pageFlipper.setDisplayedChild(page);
        typeActions.setVisibility(page == PAGE_TYPE ? View.VISIBLE : View.GONE);
        for (int i = 0; i < pageButtons.length; i++) {
            Button button = pageButtons[i];
            boolean selected = i == page;
            button.setTextColor(getColor(selected ? R.color.mint : R.color.secondary));
            button.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            button.setSelected(selected);
        }
    }

    private void hideKeyboard() {
        root.requestFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void openFilePicker() {
        hideKeyboard();
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/*", "application/javascript", "application/x-javascript",
                "application/x-python", "application/json", "application/xml",
                "application/xhtml+xml"});
        try {
            startActivityForResult(Intent.createChooser(picker, getString(R.string.import_file_title)),
                    REQUEST_IMPORT_FILE);
        } catch (RuntimeException unavailable) {
            message(getString(R.string.import_failed), true);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK && hidController != null) hidController.open();
            else message(getString(R.string.hid_enable_failed), true);
            updateHidStatus();
            return;
        }
        if (requestCode == REQUEST_DISCOVERABLE) {
            pendingDiscoverabilityPrompt = false;
            if (resultCode > 0) message(getString(R.string.hid_pair_discoverable), false);
            else message(getString(R.string.hid_pair_failed), true);
            return;
        }
        if (requestCode != REQUEST_IMPORT_FILE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) {
            message(getString(R.string.import_failed), true);
            return;
        }
        if (draft.length() > 0) {
            new AlertDialog.Builder(this).setTitle(R.string.replace_question)
                    .setMessage(R.string.import_replace_notice)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.import_file, (dialog, which) -> importTextFile(uri))
                    .show();
        } else {
            importTextFile(uri);
        }
    }

    private void importTextFile(Uri uri) {
        StringBuilder content = new StringBuilder();
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("No readable content stream");
            InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
            char[] chunk = new char[8192];
            int read;
            while ((read = reader.read(chunk)) != -1) {
                if (content.length() + read > CodeDraft.LIMIT * 4) {
                    message(getString(R.string.import_too_large, CodeDraft.LIMIT), true);
                    return;
                }
                content.append(chunk, 0, read);
            }
        } catch (IOException | RuntimeException failure) {
            message(getString(R.string.import_failed), true);
            return;
        }
        String code = CodeDraft.forTyping(content.toString());
        if (code.isEmpty()) {
            message(getString(R.string.import_empty), true);
            return;
        }
        if (code.length() > CodeDraft.LIMIT) {
            message(getString(R.string.import_too_large, CodeDraft.LIMIT), true);
            return;
        }
        replaceDraft(code, false);
        message(getString(R.string.import_success, code.length()), false);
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
        labProbabilityControls.setVisibility(enabled ? View.VISIBLE : View.GONE);
        findViewById(R.id.speed_controls).setVisibility(enabled ? View.GONE : View.VISIBLE);
        updateLabControlEnabledState();
    }

    private void bindLabSlider(SeekBar bar, String preference, int defaultValue, int maximum,
                               TextView value, int formatString) {
        bar.setMax(maximum);
        int stored = getPreferences(MODE_PRIVATE).getInt(preference, defaultValue);
        bar.setProgress(Math.max(0, Math.min(maximum, stored)));
        value.setText(getString(formatString, bar.getProgress()));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(getString(formatString, progress));
                getPreferences(MODE_PRIVATE).edit().putInt(preference, progress).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void updateLabControlEnabledState() {
        boolean active = labMode.isChecked();
        labErrorProbability.setEnabled(active && !labVerbatimOnly.isChecked());
        labPauseProbability.setEnabled(active);
        labMaxPauseSeconds.setEnabled(active);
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
        findViewById(R.id.import_file).setEnabled(!busy);
        findViewById(R.id.generating).setVisibility(busy ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.provider)).setText(busy ? R.string.generating : R.string.gemini);
        generate.setText(busy ? R.string.cancel : R.string.generate);
        generate.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, busy ? 0 : R.drawable.ic_arrow, 0);
        updateEditor();
    }

    private void replaceDraft(String code, boolean fromGemini) {
        geminiDraft = fromGemini;
        draft.setText(code);
        scheduleDraftStateSave();
        draft.setSelection(0);
        ScrollView viewport = findViewById(R.id.draft_scroll);
        if (!code.isEmpty()) selectPage(PAGE_DRAFT, true);
        viewport.post(() -> viewport.smoothScrollTo(0, 0));
    }

    private void scheduleDraftStateSave() {
        mainHandler.removeCallbacks(draftStateSaveTask);
        mainHandler.postDelayed(draftStateSaveTask, 400);
    }

    private void saveDraftState(boolean synchronous) {
        if (draft == null) return;
        persistDraftState(draft.getText().toString(), geminiDraft, synchronous);
    }

    private boolean persistDraftState(String text, boolean fromGemini, boolean synchronous) {
        SharedPreferences.Editor saved = getPreferences(MODE_PRIVATE).edit()
                .putString("draftText", text).putBoolean("geminiDraft", fromGemini);
        if (synchronous) return saved.commit();
        saved.apply();
        return true;
    }

    private void flushDraftState() {
        mainHandler.removeCallbacks(draftStateSaveTask);
        saveDraftState(true);
    }

    private void invalidatePreparedDraftIfReplaced(String editableDraft) {
        SharedPreferences staged = getSharedPreferences("keyboard", MODE_PRIVATE);
        if (!staged.contains("draft")) return;
        String prepared = staged.getString("draft", null);
        if (editableDraft.isEmpty()
                || DraftRetention.preparedDraftWasReplaced(prepared, editableDraft)) {
            clearPreparedDraft(staged);
        }
    }

    private void clearPreparedDraft(SharedPreferences staged) {
        staged.edit().remove("draft").remove("labMode").remove("labSeed")
                .remove("labEstimateMs").remove("labPlanVersion").remove("labTyposEnabled")
                .remove("labPauseStyle")
                .remove("labErrorPercent").remove("labPauseChancePercent")
                .remove("labMaxPauseSeconds").remove("labTypoEvents").remove("labCorrectedTypos")
                .remove("labUncorrectedTypos").remove("labAutoPauses").commit();
    }

    private void updateEditor() {
        int length = draft.length();
        count.setText(length == 0 ? "" : getString(geminiDraft ? R.string.draft_ai_count
                : R.string.draft_count, length));
        findViewById(R.id.clear_draft).setVisibility(length == 0 ? View.INVISIBLE : View.VISIBLE);
        findViewById(R.id.empty_draft).setVisibility(length == 0 && !draft.hasFocus() ? View.VISIBLE : View.GONE);
        boolean canType = !generationActive && !isHidSessionActive()
                && !draft.getText().toString().trim().isEmpty();
        type.setEnabled(canType);
        hidType.setEnabled(canType);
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

    private void review(boolean direct) {
        hideKeyboard();
        if (direct) {
            if (hidController == null || !hidController.isSupported()) {
                message(getString(R.string.hid_status_unsupported), true);
                return;
            }
            if (labMode.isChecked()) {
                message(getString(R.string.hid_lab_unavailable), true);
                return;
            }
            if (!ensureBluetoothPermissions()) return;
            if (!hidController.isAdapterEnabled()) {
                message(getString(R.string.hid_status_disabled), true);
                requestBluetoothEnable();
                return;
            }
            if (!hidController.isProfileReady() || !hidController.isRegistered()) {
                hidController.open();
                hidController.ensureRegistered();
                message(getString(R.string.hid_status_unregistered), true);
                return;
            }
        }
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
        final List<BluetoothDevice> directTargets = direct ? connectedSelectedTargets() : new ArrayList<>();
        if (direct && directTargets.isEmpty()) {
            message(getString(R.string.hid_no_targets), true);
            showHidComputers();
            return;
        }
        int rate = speed.getProgress();
        final boolean lab = labMode.isChecked();
        final boolean typosEnabled = !labVerbatimOnly.isChecked();
        final int errorPercent = typosEnabled ? labErrorProbability.getProgress() : 0;
        final int pauseChancePercent = labPauseProbability.getProgress();
        final int maxPauseSeconds = labMaxPauseSeconds.getProgress();
        final long seed = lab ? new Random().nextLong() : 0;
        final HumanTyper preview = lab ? HumanTyper.randomProfile(seed, typosEnabled,
                errorPercent, pauseChancePercent, maxPauseSeconds) : null;
        final long labEstimate = lab ? preview.estimateMs(text) : 0;
        final int typoEvents = lab ? preview.plannedTypoEvents() : 0;
        final int correctedTypos = lab ? preview.plannedCorrectedTypos() : 0;
        final int uncorrectedTypos = lab ? preview.plannedUncorrectedTypos() : 0;
        final int automaticPauses = lab ? preview.plannedAutomaticPauses() : 0;
        int previewMessage = !typosEnabled ? R.string.lab_preview_verbatim
                : errorPercent == 0 ? R.string.lab_preview_no_mistakes : R.string.lab_preview_typos;
        String confirmationMessage = lab
                ? getString(R.string.lab_prepare_body, durationLabel(labEstimate), automaticPauses,
                        pauseChancePercent, maxPauseSeconds, errorPercent, typoEvents,
                        correctedTypos, uncorrectedTypos, getString(previewMessage))
                : getString(R.string.prepare_body, text.length(), duration(text.length(), rate));
        AlertDialog.Builder confirmation = new AlertDialog.Builder(this)
                .setTitle(direct ? R.string.hid_review_title
                        : lab ? R.string.lab_prepare_title : R.string.prepare_title)
                .setMessage(direct ? getString(R.string.hid_preflight,
                        hostNames(directTargets), confirmationMessage, getString(R.string.hid_layout_note))
                        : confirmationMessage)
                .setNegativeButton(R.string.cancel, null);
        if (direct) {
            confirmation.setPositiveButton(R.string.hid_start, (dialog, which) ->
                    startDirectSession(text, rate, directTargets));
        } else {
            confirmation.setNeutralButton(R.string.keyboard_setup, (dialog, which) -> {
                stage(text, rate, lab, seed, labEstimate, typosEnabled, errorPercent,
                        pauseChancePercent, maxPauseSeconds, typoEvents, correctedTypos,
                        uncorrectedTypos, automaticPauses);
                openInputSettings();
            });
            confirmation.setPositiveButton(R.string.prepare_draft, (dialog, which) ->
                    stage(text, rate, lab, seed, labEstimate, typosEnabled, errorPercent,
                            pauseChancePercent, maxPauseSeconds, typoEvents, correctedTypos,
                            uncorrectedTypos, automaticPauses));
        }
        confirmation.show();
    }

    private void onHidStateChanged() {
        if (isFinishing() || isDestroyed()) return;
        updateHidStatus();
        if (hidController == null) return;
        if (!pendingConnectAddresses.isEmpty()) {
            if (hidController.isRegistered()) {
                Set<String> requested = new LinkedHashSet<>(pendingConnectAddresses);
                pendingConnectAddresses.clear();
                requestConnections(requested);
            } else if (hidController.isProfileReady() && !hidController.isRegistrationPending()) {
                pendingConnectAddresses.clear();
                message(getString(R.string.hid_pair_failed), true);
            }
        }
        if (pendingHidPairing) {
            if (hidController.isRegistered()) {
                pendingHidPairing = false;
                requestPhoneDiscoverable();
            } else if (hidController.isProfileReady() && !hidController.isRegistrationPending()) {
                pendingHidPairing = false;
                message(getString(R.string.hid_pair_failed), true);
            }
        }
    }

    private void updateHidStatus() {
        if (hidStatus == null) return;
        if (android.os.Build.VERSION.SDK_INT < 28) {
            hidStatus.setText(R.string.hid_status_unsupported);
        } else if (hidController == null || !hidController.isSupported()) {
            hidStatus.setText(R.string.hid_status_no_adapter);
        } else if (!hasBluetoothPermissions()) {
            hidStatus.setText(R.string.hid_permission_required);
        } else if (!hidController.isAdapterEnabled()) {
            hidStatus.setText(R.string.hid_status_disabled);
        } else if (!hidController.isProfileReady()) {
            hidStatus.setText(R.string.hid_status_loading);
        } else if (!hidController.isRegistered()) {
            hidStatus.setText(R.string.hid_status_unregistered);
        } else {
            int connected = hidController.connectedDevices().size();
            int selected = connectedSelectedTargets().size();
            hidStatus.setText(selected == 0
                    ? getString(R.string.hid_status_no_selection, connected)
                    : getString(R.string.hid_status_ready, connected, selected));
        }
        boolean sending = isHidSessionActive();
        hidManage.setEnabled(!sending);
        hidType.setEnabled(!sending && !generationActive && draft != null
                && !draft.getText().toString().trim().isEmpty());
        hidSessionControls.setVisibility(sending ? View.VISIBLE : View.GONE);
    }

    private boolean isHidSessionActive() {
        if (hidSession == null) return false;
        TypingSession.Phase phase = hidSession.phase();
        return phase != TypingSession.Phase.STOPPED && phase != TypingSession.Phase.COMPLETE
                && phase != TypingSession.Phase.FAILED;
    }

    private Set<String> selectedHidAddresses() {
        Set<String> stored = getPreferences(MODE_PRIVATE).getStringSet("hidTargetAddresses", null);
        return stored == null ? new LinkedHashSet<>() : new LinkedHashSet<>(stored);
    }

    private void saveSelectedHidAddresses(Set<String> selected) {
        getPreferences(MODE_PRIVATE).edit()
                .putStringSet("hidTargetAddresses", new HashSet<>(selected)).apply();
        updateHidStatus();
    }

    private List<BluetoothDevice> connectedSelectedTargets() {
        List<BluetoothDevice> targets = new ArrayList<>();
        if (hidController == null || !hidController.isRegistered()) return targets;
        Set<String> selected = selectedHidAddresses();
        for (BluetoothDevice device : hidController.bondedDevices()) {
            if (selected.contains(safeBluetoothAddress(device)) && hidController.isConnected(device)) targets.add(device);
        }
        return targets;
    }

    private String hostNames(List<BluetoothDevice> devices) {
        StringBuilder names = new StringBuilder();
        for (BluetoothDevice device : devices) {
            if (names.length() > 0) names.append(", ");
            String name = DirectBluetoothHid.safeName(device);
            if (names.indexOf(name) >= 0) {
                String address = safeBluetoothAddress(device);
                if (address.length() >= 5) name += " (…" + address.substring(address.length() - 5) + ")";
            }
            names.append(name);
        }
        return names.toString();
    }

    private static String safeBluetoothAddress(BluetoothDevice device) {
        try { return device.getAddress(); }
        catch (RuntimeException denied) { return ""; }
    }

    private void showHidComputers() {
        if (hidController == null || !hidController.isSupported()) {
            message(getString(R.string.hid_status_unsupported), true);
            return;
        }
        if (!ensureBluetoothPermissions()) return;
        if (!hidController.isAdapterEnabled()) {
            message(getString(R.string.hid_status_disabled), true);
            requestBluetoothEnable();
            return;
        }
        if (!hidController.isProfileReady()) {
            hidController.open();
            message(getString(R.string.hid_status_loading), false);
            return;
        }

        List<BluetoothDevice> devices = hidController.bondedDevices();
        Set<String> selected = selectedHidAddresses();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(18 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);
        TextView help = new TextView(this);
        help.setText(getString(R.string.hid_manage_help) + "\n\n" + getString(R.string.hid_pairing_help));
        help.setTextColor(getColor(R.color.secondary));
        help.setTextSize(14);
        content.addView(help, new LinearLayout.LayoutParams(-1, -2));

        Button pair = new Button(this);
        pair.setText(R.string.hid_pair_computer);
        pair.setAllCaps(false);
        content.addView(pair, new LinearLayout.LayoutParams(-1, -2));

        if (devices.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.hid_no_bonded);
            empty.setTextColor(getColor(R.color.secondary));
            empty.setTextSize(14);
            empty.setPadding(0, padding / 2, 0, padding / 2);
            content.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (BluetoothDevice device : devices) {
                String address = safeBluetoothAddress(device);
                boolean connected = hidController.isConnected(device);
                CheckBox target = new CheckBox(this);
                String suffix = address.length() >= 5 ? " · …" + address.substring(address.length() - 5) : "";
                target.setText(DirectBluetoothHid.safeName(device) + suffix + " · "
                        + getString(connected ? R.string.hid_connected : R.string.hid_not_connected));
                target.setChecked(selected.contains(address));
                target.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
                target.setOnCheckedChangeListener((button, checked) -> {
                    Set<String> next = selectedHidAddresses();
                    if (checked) next.add(address); else next.remove(address);
                    saveSelectedHidAddresses(next);
                });
                content.addView(target, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.hid_manage_title)
                .setView(scroll).setPositiveButton(R.string.hid_connect_selected, null)
                .setNeutralButton(R.string.hid_disconnect_selected, null)
                .setNegativeButton(R.string.hid_done, null).create();
        final AlertDialog[] holder = new AlertDialog[]{dialog};
        pair.setOnClickListener(v -> {
            holder[0].dismiss();
            beginHidPairing();
        });
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                connectSelectedComputers();
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                disconnectSelectedComputers();
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private void beginHidPairing() {
        if (hidController == null || !hidController.isSupported()) {
            message(getString(R.string.hid_status_unsupported), true);
            return;
        }
        if (!ensureBluetoothPermissions()) return;
        if (!hidController.isAdapterEnabled()) {
            message(getString(R.string.hid_status_disabled), true);
            requestBluetoothEnable();
            return;
        }
        if (!hidController.isProfileReady()) {
            hidController.open();
            message(getString(R.string.hid_pair_not_ready), true);
            return;
        }
        if (hidController.isRegistered()) {
            requestPhoneDiscoverable();
            return;
        }
        pendingHidPairing = true;
        hidController.ensureRegistered();
        if (!hidController.isRegistrationPending() && !hidController.isRegistered()) {
            pendingHidPairing = false;
            message(getString(R.string.hid_pair_failed), true);
        }
    }

    private void requestPhoneDiscoverable() {
        if (hidController == null || !ensureBluetoothPermissions()) return;
        if (!hidController.isAdapterEnabled()) return;
        Intent discoverable = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120);
        try {
            pendingDiscoverabilityPrompt = true;
            startActivityForResult(discoverable, REQUEST_DISCOVERABLE);
            message(getString(R.string.hid_pair_discoverable), false);
        } catch (RuntimeException failure) {
            pendingDiscoverabilityPrompt = false;
            message(getString(R.string.hid_pair_failed), true);
        }
    }

    private void requestBluetoothEnable() {
        if (hidController == null) return;
        try {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),
                    REQUEST_ENABLE_BLUETOOTH);
        } catch (RuntimeException failure) {
            message(getString(R.string.hid_enable_failed), true);
        }
    }

    private boolean usesNearbyBluetoothPermissions() {
        return android.os.Build.VERSION.SDK_INT >= 31
                && getApplicationInfo().targetSdkVersion >= 31;
    }

    private boolean hasBluetoothPermissions() {
        if (usesNearbyBluetoothPermissions()) {
            return checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE") == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission("android.permission.BLUETOOTH") == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission("android.permission.BLUETOOTH_ADMIN") == PackageManager.PERMISSION_GRANTED;
    }

    private boolean ensureBluetoothPermissions() {
        if (hasBluetoothPermissions()) return true;
        if (usesNearbyBluetoothPermissions()) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT",
                    "android.permission.BLUETOOTH_ADVERTISE"}, REQUEST_BLUETOOTH_PERMISSIONS);
        }
        message(getString(R.string.hid_permission_required), false);
        return false;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_BLUETOOTH_PERMISSIONS) return;
        boolean granted = grantResults.length >= REQUEST_BLUETOOTH_PERMISSION_COUNT;
        for (int result : grantResults) granted &= result == PackageManager.PERMISSION_GRANTED;
        if (granted && hidController != null) {
            hidController.reopen();
            message(getString(R.string.hid_status_loading), false);
        } else {
            pendingConnectAddresses.clear();
            pendingHidPairing = false;
            message(getString(R.string.hid_permission_required), true);
        }
    }

    private void connectSelectedComputers() {
        if (hidController == null || !ensureBluetoothPermissions()) return;
        Set<String> selected = selectedHidAddresses();
        if (selected.isEmpty()) {
            message(getString(R.string.hid_no_selection), true);
            return;
        }
        if (!hidController.isRegistered()) {
            pendingConnectAddresses = new LinkedHashSet<>(selected);
            hidController.ensureRegistered();
            if (!hidController.isRegistrationPending() && !hidController.isRegistered()) {
                pendingConnectAddresses.clear();
                message(getString(R.string.hid_pair_failed), true);
            } else {
                message(getString(R.string.hid_status_unregistered), false);
            }
            return;
        }
        requestConnections(selected);
    }

    private void requestConnections(Set<String> selected) {
        if (hidController == null || selected == null) return;
        if (!hasBluetoothPermissions()) {
            pendingConnectAddresses = new LinkedHashSet<>(selected);
            ensureBluetoothPermissions();
            return;
        }
        List<BluetoothDevice> bonded = hidController.bondedDevices();
        List<BluetoothDevice> targets = new ArrayList<>();
        for (BluetoothDevice device : bonded) {
            if (selected.contains(safeBluetoothAddress(device))) targets.add(device);
        }
        int requested = 0;
        for (BluetoothDevice device : targets) {
            if (!hidController.isConnected(device) && hidController.connect(device)) requested++;
        }
        message(getString(R.string.hid_connect_requested, requested), false);
    }

    private void disconnectSelectedComputers() {
        if (hidController == null || !ensureBluetoothPermissions()) return;
        Set<String> selected = selectedHidAddresses();
        if (selected.isEmpty()) {
            message(getString(R.string.hid_no_selection), true);
            return;
        }
        for (BluetoothDevice device : hidController.bondedDevices()) {
            if (selected.contains(safeBluetoothAddress(device)) && hidController.isConnected(device)) {
                hidController.disconnect(device);
            }
        }
        message(getString(R.string.hid_disconnect_requested), false);
    }

    private void showMousePad() {
        if (isHidSessionActive()) return;
        if (hidController == null || !hidController.isSupported() || !ensureBluetoothPermissions()) return;
        List<BluetoothDevice> targets = connectedSelectedTargets();
        if (targets.isEmpty()) {
            message(getString(R.string.hid_no_targets), true);
            showHidComputers();
            return;
        }
        if (targets.size() > 1) {
            new AlertDialog.Builder(this).setTitle(R.string.hid_mouse_title)
                    .setMessage(getString(R.string.hid_mouse_target, hostNames(targets)))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.hid_mouse_send, (dialog, which) -> openMousePad(targets))
                    .show();
        } else {
            openMousePad(targets);
        }
    }

    private void openMousePad(List<BluetoothDevice> targets) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(18 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, padding / 2);
        TextView note = new TextView(this);
        note.setText(getString(R.string.hid_mouse_target, hostNames(targets)) + "\n"
                + getString(R.string.hid_mouse_help));
        note.setTextColor(getColor(R.color.secondary));
        note.setTextSize(14);
        content.addView(note, new LinearLayout.LayoutParams(-1, -2));
        DirectTouchpadView pad = new DirectTouchpadView(targets);
        LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(-1,
                Math.round(220 * getResources().getDisplayMetrics().density));
        padParams.topMargin = padding / 2;
        content.addView(pad, padParams);
        LinearLayout clicks = new LinearLayout(this);
        clicks.setOrientation(LinearLayout.HORIZONTAL);
        Button left = new Button(this);
        left.setText(R.string.hid_left_click);
        left.setAllCaps(false);
        Button right = new Button(this);
        right.setText(R.string.hid_right_click);
        right.setAllCaps(false);
        clicks.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        clicks.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(clicks, new LinearLayout.LayoutParams(-1, -2));
        left.setOnClickListener(v -> sendMouseClick(targets, 1));
        right.setOnClickListener(v -> sendMouseClick(targets, 2));
        new AlertDialog.Builder(this).setTitle(R.string.hid_mouse_title).setView(content)
                .setNegativeButton(R.string.hid_done, null).show();
    }

    private void sendMouseClick(List<BluetoothDevice> targets, int buttons) {
        if (hidController == null) {
            message(getString(R.string.hid_session_failed), true);
            return;
        }
        boolean accepted = hidController.sendMouse(targets, buttons, 0, 0, 0);
        // Always attempt a release: a press may have reached only a subset of the targets.
        mainHandler.postDelayed(() -> {
            if (hidController != null) hidController.sendMouse(targets, 0, 0, 0, 0);
        }, 35);
        if (!accepted) message(getString(R.string.hid_session_failed), true);
    }

    private void startDirectSession(String text, int rate, List<BluetoothDevice> targets) {
        if (hidController == null) {
            message(getString(R.string.hid_status_unsupported), true);
            return;
        }
        if (!ensureBluetoothPermissions()) return;
        if (!hidController.isRegistered() || isHidSessionActive()) {
            message(getString(R.string.hid_status_unregistered), true);
            updateHidStatus();
            return;
        }
        for (BluetoothDevice target : targets) {
            if (!hidController.isConnected(target)) {
                message(getString(R.string.hid_no_targets), true);
                updateHidStatus();
                return;
            }
        }
        final List<BluetoothDevice> sendTargets = new ArrayList<>(targets);
        TypingSession session = new TypingSession(text, rate,
                character -> hidController.sendCharacter(sendTargets, character),
                observed -> mainHandler.post(() -> updateDirectSession(observed)));
        hidSession = session;
        hidPause.setText(R.string.pause);
        hidPause.setEnabled(false);
        hidStop.setEnabled(true);
        hidSessionControls.setVisibility(View.VISIBLE);
        updateHidStatus();
        new Thread(session, "KeyloomDirectHid").start();
    }

    private void updateDirectSession(TypingSession session) {
        if (isFinishing() || isDestroyed() || hidSession != session || hidSessionStatus == null) return;
        TypingSession.Phase phase = session.phase();
        if (phase == TypingSession.Phase.COUNTDOWN) {
            hidSessionStatus.setText(getString(R.string.hid_session_countdown,
                    session.seconds(), hostNames(connectedSelectedTargets())));
            hidPause.setText(R.string.pause);
            hidPause.setEnabled(false);
        } else if (phase == TypingSession.Phase.TYPING) {
            hidSessionStatus.setText(getString(R.string.hid_session_typing,
                    session.sent(), session.total()));
            hidPause.setText(R.string.pause);
            hidPause.setEnabled(true);
        } else if (phase == TypingSession.Phase.PAUSED) {
            hidSessionStatus.setText(R.string.hid_session_paused);
            hidPause.setText(R.string.resume);
            hidPause.setEnabled(true);
        } else if (phase == TypingSession.Phase.STOPPED || phase == TypingSession.Phase.COMPLETE
                || phase == TypingSession.Phase.FAILED) {
            int result = phase == TypingSession.Phase.COMPLETE ? R.string.hid_session_complete
                    : phase == TypingSession.Phase.STOPPED ? R.string.hid_session_stopped
                    : R.string.hid_session_failed;
            hidSession = null;
            hidSessionControls.setVisibility(View.GONE);
            message(getString(result), phase != TypingSession.Phase.COMPLETE);
            updateHidStatus();
        }
    }

    private void toggleHidSessionPause() {
        if (hidSession == null) return;
        hidSession.togglePause();
        updateDirectSession(hidSession);
    }

    private void stopHidSession() {
        if (hidSession == null) return;
        hidSession.stop();
        hidSessionStatus.setText(R.string.hid_session_stopping);
        hidPause.setEnabled(false);
        hidStop.setEnabled(false);
    }

    private final class DirectTouchpadView extends View {
        private final List<BluetoothDevice> targets;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private float downX;
        private float downY;
        private float lastX;
        private float lastY;
        private float wheelRemainder;
        private boolean moved;
        private boolean twoFingerScroll;

        DirectTouchpadView(List<BluetoothDevice> targets) {
            super(MainActivity.this);
            this.targets = new ArrayList<>(targets);
            setFocusable(true);
            setContentDescription(getString(R.string.hid_mouse_help));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            canvas.drawColor(getColor(R.color.surface));
            bounds.set(density * 2, density * 2, getWidth() - density * 2, getHeight() - density * 2);
            paint.setColor(getColor(R.color.inset));
            canvas.drawRoundRect(bounds, density * 14, density * 14, paint);
            paint.setColor(getColor(R.color.secondary));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(density * 16);
            canvas.drawText(getString(R.string.hid_mouse), getWidth() / 2f, getHeight() / 2f, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX(0);
            float y = event.getY(0);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = x;
                    downY = lastY = y;
                    wheelRemainder = 0;
                    moved = false;
                    twoFingerScroll = false;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    twoFingerScroll = true;
                    lastY = y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() >= 2) {
                        twoFingerScroll = true;
                        float delta = lastY - y;
                        wheelRemainder += delta;
                        float step = 18 * getResources().getDisplayMetrics().density;
                        while (wheelRemainder >= step) {
                            sendMouseMove(0, 0, 1);
                            wheelRemainder -= step;
                        }
                        while (wheelRemainder <= -step) {
                            sendMouseMove(0, 0, -1);
                            wheelRemainder += step;
                        }
                    } else if (!twoFingerScroll) {
                        float dx = x - lastX;
                        float dy = y - lastY;
                        int mouseX = Math.round(dx * 1.8f);
                        int mouseY = Math.round(dy * 1.8f);
                        if (mouseX != 0 || mouseY != 0) {
                            sendMouseMove(mouseX, mouseY, 0);
                            if (Math.abs(x - downX) + Math.abs(y - downY)
                                    > 8 * getResources().getDisplayMetrics().density) moved = true;
                        }
                    }
                    lastX = x;
                    lastY = y;
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved && !twoFingerScroll) sendMouseClick(targets, 1);
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return true;
            }
        }

        private void sendMouseMove(int dx, int dy, int wheel) {
            if (hidController != null) hidController.sendMouse(targets, 0, dx, dy, wheel);
        }

        @Override public boolean performClick() {
            super.performClick();
            return true;
        }
    }

    private void message(String text, boolean warning) {
        feedback.setText(text);
        feedback.setTextColor(getColor(warning ? R.color.warning : R.color.mint));
        feedback.setVisibility(View.VISIBLE);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("geminiDraft", geminiDraft);
        out.putInt("page", currentPage);
        flushDraftState();
        super.onSaveInstanceState(out);
    }

    private void stage(String text, int rate, boolean lab, long seed, long estimate,
                       boolean typosEnabled, int errorPercent, int pauseChancePercent,
                       int maxPauseSeconds, int typoEvents, int corrected, int uncorrected, int autoPauses) {
        if (!persistDraftState(text, geminiDraft, true)) {
            message(getString(R.string.draft_stage_failed), true);
            return;
        }
        android.content.SharedPreferences.Editor staged = getSharedPreferences("keyboard", MODE_PRIVATE).edit()
                .putString("draft", text).putInt("speed", rate).putBoolean("labMode", lab);
        if (lab) {
            staged.putLong("labSeed", seed).putLong("labEstimateMs", estimate)
                    .putInt("labPlanVersion", HumanTyper.PLAN_VERSION)
                    .putBoolean("labTyposEnabled", typosEnabled).putInt("labErrorPercent", errorPercent)
                    .putInt("labPauseChancePercent", pauseChancePercent)
                    .putInt("labMaxPauseSeconds", maxPauseSeconds)
                    .putInt("labTypoEvents", typoEvents).putInt("labCorrectedTypos", corrected)
                    .putInt("labUncorrectedTypos", uncorrected).putInt("labAutoPauses", autoPauses);
        } else {
            staged.remove("labSeed").remove("labEstimateMs").remove("labPlanVersion")
                    .remove("labTyposEnabled").remove("labErrorPercent").remove("labPauseChancePercent")
                    .remove("labMaxPauseSeconds").remove("labTypoEvents").remove("labCorrectedTypos")
                    .remove("labUncorrectedTypos").remove("labAutoPauses");
        }
        if (!staged.commit()) {
            message(getString(R.string.draft_stage_failed), true);
            return;
        }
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
        IntentFilter bluetoothFilter = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        bluetoothFilter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        registerReceiver(bluetoothReceiver, bluetoothFilter);
        bluetoothReceiverRegistered = true;
        syncGenerationState();
        updateHidStatus();
    }

    @Override protected void onResume() {
        super.onResume();
        showActiveKey();
        updateLabLogButton();
        syncGenerationState();
        if (hidController != null) {
            if (!hidController.isProfileReady()) hidController.open();
            if (hidController.wantsRegistration()) hidController.ensureRegistered();
        }
        updateHidStatus();
    }

    @Override protected void onPause() {
        flushDraftState();
        super.onPause();
    }

    @Override protected void onStop() {
        if (isHidSessionActive()) stopHidSession();
        if (hidController != null && !pendingDiscoverabilityPrompt) {
            pendingHidPairing = false;
            pendingConnectAddresses.clear();
            hidController.activityStopped();
        }
        if (generationReceiverRegistered) {
            unregisterReceiver(generationReceiver);
            generationReceiverRegistered = false;
        }
        if (bluetoothReceiverRegistered) {
            unregisterReceiver(bluetoothReceiver);
            bluetoothReceiverRegistered = false;
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (hidSession != null) hidSession.stop();
        if (hidController != null) hidController.close();
        super.onDestroy();
    }
}
