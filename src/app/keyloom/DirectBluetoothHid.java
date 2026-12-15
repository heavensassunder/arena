package app.keyloom;

import android.bluetooth.BluetoothDevice;

import java.util.List;

/** API-27-safe surface for optional API-28 Bluetooth HID support. */
abstract class DirectBluetoothHid {
    interface Listener { void onHidStateChanged(); }

    abstract boolean isSupported();
    abstract boolean isAdapterEnabled();
    abstract boolean isProfileReady();
    abstract boolean isRegistered();
    abstract boolean isRegistrationPending();
    abstract boolean wantsRegistration();
    abstract void open();
    abstract void reopen();
    abstract void activityStopped();
    abstract void ensureRegistered();
    abstract List<BluetoothDevice> bondedDevices();
    abstract List<BluetoothDevice> connectedDevices();
    abstract boolean isConnected(BluetoothDevice device);
    abstract boolean connect(BluetoothDevice device);
    abstract boolean disconnect(BluetoothDevice device);
    abstract boolean sendCharacter(List<BluetoothDevice> targets, char character);
    abstract boolean sendBackspace(List<BluetoothDevice> targets);
    abstract boolean sendMouse(List<BluetoothDevice> targets, int buttons, int dx, int dy, int wheel);
    abstract void close();

    static String safeName(BluetoothDevice device) {
        try {
            String name = device == null ? null : device.getName();
            return name == null || name.trim().isEmpty() ? "Bluetooth device" : name;
        } catch (RuntimeException denied) {
            return "Bluetooth device";
        }
    }
}
