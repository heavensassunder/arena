package app.keyloom;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** Settings never populate a text field with a saved key. */
final class KeySettings {
    private final Activity activity;
    private final KeyVault vault;
    private final Runnable onChange;
    private final AlertDialog dialog;
    private final Spinner slot;
    private final EditText model;
    private final EditText secret;
    private final Button forget;

    KeySettings(Activity activity, KeyVault vault, Runnable onChange) {
        this.activity = activity;
        this.vault = vault;
        this.onChange = onChange;
        View content = activity.getLayoutInflater().inflate(R.layout.keys, null);
        slot = content.findViewById(R.id.slot);
        model = content.findViewById(R.id.model);
        secret = content.findViewById(R.id.secret);
        forget = content.findViewById(R.id.forget);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.gemini_settings)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, null).create();
    }

    void show() {
        model.setText(vault.model());
        populate(vault.active());
        slot.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View item, int index, long id) {
                secret.setText("");
                secret.setError(null);
                secret.setHint(vault.has(index) ? R.string.keep_saved : R.string.key_hint);
                forget.setVisibility(vault.has(index) ? View.VISIBLE : View.GONE);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        forget.setOnClickListener(v -> confirmForget(slot.getSelectedItemPosition()));
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> secret.setText(""));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> save());
    }

    private void populate(int selected) {
        String[] labels = new String[KeyVault.SLOT_COUNT];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = activity.getString(vault.has(i) ? R.string.slot_saved : R.string.slot_empty, i + 1);
        }
        ArrayAdapter<String> entries = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, labels);
        entries.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        slot.setAdapter(entries);
        slot.setSelection(selected);
    }

    private void confirmForget(int index) {
        new AlertDialog.Builder(activity)
                .setMessage(activity.getString(R.string.key_forget_confirm, index + 1))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.key_forget, (d, which) -> {
                    vault.forget(index);
                    populate(index);
                    onChange.run();
                }).show();
    }

    private void save() {
        int index = slot.getSelectedItemPosition();
        String key = secret.getText().toString().trim();
        String modelId = model.getText().toString().trim();
        if (key.isEmpty() ? !vault.has(index) : !GeminiClient.validKey(key)) {
            secret.setError(activity.getString(R.string.key_invalid));
            secret.requestFocus();
            return;
        }
        if (!GeminiClient.validModel(modelId)) {
            model.setError(activity.getString(R.string.model_invalid));
            model.requestFocus();
            return;
        }
        enable(false);
        new Thread(() -> {
            try {
                vault.save(index, key, modelId);
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed()) return;
                    dialog.dismiss();
                    onChange.run();
                });
            } catch (GeneralSecurityException | IOException | RuntimeException unavailable) {
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed()) return;
                    enable(true);
                    secret.setError(activity.getString(R.string.key_failed));
                });
            }
        }, "Key encryption").start();
    }

    private void enable(boolean value) {
        dialog.setCancelable(value);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(value);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(value);
        slot.setEnabled(value);
        secret.setEnabled(value);
        model.setEnabled(value);
        forget.setEnabled(value);
    }
}
