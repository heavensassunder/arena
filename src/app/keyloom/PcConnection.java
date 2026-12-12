package app.keyloom;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Pairing is initiated from the PC. No scanning, location permission or PC agent. */
final class PcConnection {
    static final int NEARBY_REQUEST = 41;
    private static final String[] NEARBY = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private final Activity activity;
    private final Runnable onChange;
    private final BluetoothAdapter adapter;
    private HidKeyboard keyboard;
    private AlertDialog dialog;
    private TextView description;
    private Button action;
    private View progress;
    private View pairedHeading;
    private LinearLayout paired;
    private boolean asked;

    PcConnection(Activity activity, Runnable onChange) {
        this.activity = activity;
        this.onChange = onChange;
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    HidKeyboard.Target target() { return keyboard == null ? null : keyboard.target(); }

    void show() {
        if (dialog != null) return;
        View content = activity.getLayoutInflater().inflate(R.layout.connection, null);
        description = content.findViewById(R.id.connection_info);
        action = content.findViewById(R.id.connection_action);
        progress = content.findViewById(R.id.connection_progress);
        pairedHeading = content.findViewById(R.id.paired_heading);
        paired = content.findViewById(R.id.paired_hosts);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.bluetooth_keyboard)
                .setView(content)
                .setNeutralButton(R.string.refresh, null)
                .setPositiveButton(R.string.done, null).create();
        dialog.setOnDismissListener(d -> {
            dialog = null;
            if (target() == null) close();
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> refresh());
        refresh();
    }

    private boolean needsPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        for (String permission : NEARBY) {
            if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return true;
        }
        return false;
    }

    private void button(int text, Runnable task) {
        action.setText(text);
        action.setVisibility(View.VISIBLE);
        action.setOnClickListener(v -> task.run());
    }

    private void launch(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            description.setText(R.string.bluetooth_settings_error);
        }
    }

    private void permissions() {
        description.setText(R.string.bluetooth_denied);
        if (asked && !activity.shouldShowRequestPermissionRationale(NEARBY[0])
                && !activity.shouldShowRequestPermissionRationale(NEARBY[1])) {
            button(R.string.open_settings, () -> launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null))));
        } else {
            button(R.string.nearby, () -> {
                asked = true;
                activity.requestPermissions(NEARBY, NEARBY_REQUEST);
            });
        }
    }

    void refresh() {
        if (dialog == null) return;
        paired.removeAllViews();
        pairedHeading.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        action.setVisibility(View.GONE);
        if (adapter == null) {
            description.setText(R.string.no_bluetooth);
            return;
        }
        if (needsPermission()) {
            permissions();
            return;
        }
        try {
            if (!adapter.isEnabled()) {
                description.setText(R.string.bluetooth_off);
                button(R.string.enable_bluetooth, () -> launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)));
                return;
            }
            if (keyboard == null) {
                keyboard = new HidKeyboard(adapter, () -> {
                    onChange.run();
                    refresh();
                });
                keyboard.open(activity);
            }
            switch (keyboard.state()) {
                case FAILED:
                    description.setText(keyboard.notice());
                    button(R.string.try_again, () -> {
                        close();
                        refresh();
                    });
                    break;
                case STARTING:
                case CONNECTING:
                    progress.setVisibility(View.VISIBLE);
                    description.setText(keyboard.state() == HidKeyboard.State.STARTING
                            ? R.string.checking_hid : R.string.connecting);
                    break;
                case READY:
                    showPaired();
                    break;
                case CONNECTED:
                    description.setText(activity.getString(target().capsLock()
                            ? R.string.connected_caps : R.string.connected, target().name));
                    button(R.string.disconnect, () -> {
                        close();
                        dialog.dismiss();
                    });
                    break;
            }
        } catch (SecurityException denied) {
            description.setText(R.string.bluetooth_denied);
        }
    }

    private void showPaired() {
        String phone = adapter.getName();
        if (phone == null) phone = activity.getString(R.string.this_phone);
        String info = activity.getString(R.string.pair_from_pc, phone);
        if (keyboard.notice() != 0) info = activity.getString(keyboard.notice()) + "\n\n" + info;
        description.setText(info);
        button(R.string.visible, () -> launch(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)));
        List<BluetoothDevice> devices = new ArrayList<>(adapter.getBondedDevices());
        devices.sort(Comparator.comparing(HidKeyboard::label, String.CASE_INSENSITIVE_ORDER));
        if (!devices.isEmpty()) pairedHeading.setVisibility(View.VISIBLE);
        for (BluetoothDevice device : devices) {
            TextView row = (TextView) activity.getLayoutInflater().inflate(R.layout.paired_row, paired, false);
            row.setText(HidKeyboard.label(device));
            row.setOnClickListener(v -> keyboard.connect(device));
            paired.addView(row);
        }
    }

    void close() {
        if (keyboard != null) {
            keyboard.close();
            keyboard = null;
            onChange.run();
        }
    }
}
