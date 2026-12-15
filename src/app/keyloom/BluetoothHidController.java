package app.keyloom;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Direct Bluetooth HID keyboard/mouse transport. It is intentionally Activity-foreground-only. */
final class BluetoothHidController extends DirectBluetoothHid {
    private static final byte KEYBOARD_REPORT_ID = 1;
    private static final byte MOUSE_REPORT_ID = 2;
    private static final byte[] REPORT_DESCRIPTOR = new byte[]{
            // Keyboard application collection, Report ID 1.
            0x05, 0x01, 0x09, 0x06, (byte) 0xa1, 0x01, (byte) 0x85, 0x01,
            0x05, 0x07, 0x19, (byte) 0xe0, 0x29, (byte) 0xe7,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, (byte) 0x95, 0x08, (byte) 0x81, 0x02,
            (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01,
            (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, (byte) 0x81, 0x00,
            // Host keyboard LEDs, including Caps Lock state, so each computer is mapped correctly.
            0x05, 0x08, 0x19, 0x01, 0x29, 0x05, (byte) 0x95, 0x05,
            0x75, 0x01, (byte) 0x91, 0x02, (byte) 0x95, 0x01, 0x75, 0x03,
            (byte) 0x91, 0x01, (byte) 0xc0,
            // Relative mouse application collection, Report ID 2.
            0x05, 0x01, 0x09, 0x02, (byte) 0xa1, 0x01, (byte) 0x85, 0x02,
            0x09, 0x01, (byte) 0xa1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
            (byte) 0x95, 0x03, 0x75, 0x01, (byte) 0x81, 0x02,
            (byte) 0x95, 0x01, 0x75, 0x05, (byte) 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
            0x15, (byte) 0x81, 0x25, 0x7f, 0x75, 0x08, (byte) 0x95, 0x03,
            (byte) 0x81, 0x06, (byte) 0xc0, (byte) 0xc0
    };

    private final Context context;
    private final DirectBluetoothHid.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private final Map<String, Boolean> capsLockByAddress = new ConcurrentHashMap<>();
    private final Map<String, Byte> ledStateByAddress = new ConcurrentHashMap<>();
    private final Map<String, Byte> protocolByAddress = new ConcurrentHashMap<>();
    private BluetoothHidDevice hid;
    private boolean proxyRequested;
    private boolean registered;
    private boolean registrationPending;
    private boolean wantsRegistration;
    private boolean closed;

    BluetoothHidController(Context context, DirectBluetoothHid.Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.adapter = BluetoothAdapter.getDefaultAdapter();
    }

    boolean isSupported() {
        return Build.VERSION.SDK_INT >= 28 && adapter != null;
    }

    boolean isAdapterEnabled() {
        if (adapter == null) return false;
        try {
            return adapter.isEnabled();
        } catch (SecurityException denied) {
            return false;
        }
    }

    boolean isProfileReady() { return hid != null; }
    boolean isRegistered() { return registered; }
    boolean isRegistrationPending() { return registrationPending; }
    boolean wantsRegistration() { return wantsRegistration; }

    void open() {
        if (!isSupported() || closed || proxyRequested || !isAdapterEnabled()) return;
        proxyRequested = true;
        try {
            if (!adapter.getProfileProxy(context, profileListener, BluetoothProfile.HID_DEVICE)) {
                proxyRequested = false;
                notifyChanged();
            }
        } catch (RuntimeException failure) {
            proxyRequested = false;
            notifyChanged();
        }
    }

    void reopen() {
        if (adapter == null || closed) return;
        BluetoothHidDevice previous = hid;
        hid = null;
        proxyRequested = false;
        registered = false;
        registrationPending = false;
        if (previous != null) {
            try { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, previous); }
            catch (RuntimeException ignored) { /* Bluetooth service may already be restarting. */ }
        }
        open();
        notifyChanged();
    }

    void activityStopped() {
        // HID reports must not continue after Keyloom leaves the foreground.
        if (wantsRegistration) {
            if (hid != null && (registered || registrationPending)) {
                try { hid.unregisterApp(); }
                catch (RuntimeException ignored) { /* Android may already have unregistered us. */ }
            }
            registered = false;
            registrationPending = false;
            notifyChanged();
        }
    }

    void ensureRegistered() {
        wantsRegistration = true;
        if (hid == null || registered || registrationPending || !isAdapterEnabled() || closed) return;
        registrationPending = true;
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                "Keyloom HID", "Keyloom keyboard and mouse", "Keyloom",
                BluetoothHidDevice.SUBCLASS1_COMBO, REPORT_DESCRIPTOR);
        try {
            boolean submitted = hid.registerApp(sdp, null, null, command -> {
                main.post(command);
            }, callback);
            if (!submitted) {
                registrationPending = false;
                wantsRegistration = false;
            }
        } catch (RuntimeException failure) {
            registrationPending = false;
            wantsRegistration = false;
        }
        notifyChanged();
    }

    List<BluetoothDevice> bondedDevices() {
        if (adapter == null || !isAdapterEnabled()) return Collections.emptyList();
        try {
            List<BluetoothDevice> result = new ArrayList<>(adapter.getBondedDevices());
            Collections.sort(result, Comparator.comparing(DirectBluetoothHid::safeName,
                    String.CASE_INSENSITIVE_ORDER));
            return result;
        } catch (RuntimeException denied) {
            return Collections.emptyList();
        }
    }

    List<BluetoothDevice> connectedDevices() {
        if (hid == null) return Collections.emptyList();
        try {
            return new ArrayList<>(hid.getConnectedDevices());
        } catch (RuntimeException denied) {
            return Collections.emptyList();
        }
    }

    boolean isConnected(BluetoothDevice device) {
        if (device == null || hid == null) return false;
        try {
            return hid.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    boolean connect(BluetoothDevice device) {
        if (hid == null || !registered || device == null) return false;
        try {
            return hid.connect(device);
        } catch (RuntimeException failure) {
            return false;
        }
    }

    boolean disconnect(BluetoothDevice device) {
        if (hid == null || device == null) return false;
        try {
            return hid.disconnect(device);
        } catch (RuntimeException failure) {
            return false;
        }
    }

    boolean sendCharacter(List<BluetoothDevice> targets, char character) {
        if (!canSend(targets)) return false;
        List<KeyPacket> packets = new ArrayList<>();
        for (BluetoothDevice target : targets) {
            String address = safeAddress(target);
            boolean caps = Boolean.TRUE.equals(capsLockByAddress.get(address));
            HidKeyboardEncoder.Stroke stroke = HidKeyboardEncoder.forCharacter(character, caps);
            if (stroke == null) return false;
            byte protocol = protocolFor(address);
            byte reportId = protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE ? 0 : KEYBOARD_REPORT_ID;
            packets.add(new KeyPacket(target, reportId,
                    HidKeyboardEncoder.keyboardReport(stroke.modifier, stroke.usage)));
        }
        return sendKeyPackets(packets);
    }

    boolean sendBackspace(List<BluetoothDevice> targets) {
        if (!canSend(targets)) return false;
        List<KeyPacket> packets = new ArrayList<>();
        for (BluetoothDevice target : targets) {
            byte reportId = protocolFor(safeAddress(target)) == BluetoothHidDevice.PROTOCOL_BOOT_MODE
                    ? 0 : KEYBOARD_REPORT_ID;
            packets.add(new KeyPacket(target, reportId,
                    HidKeyboardEncoder.keyboardReport(0, HidKeyboardEncoder.KEY_BACKSPACE)));
        }
        return sendKeyPackets(packets);
    }

    private boolean sendKeyPackets(List<KeyPacket> packets) {
        BluetoothHidDevice service = hid;
        if (service == null) return false;
        List<KeyPacket> pressed = new ArrayList<>();
        boolean allAccepted = true;
        for (KeyPacket packet : packets) {
            try {
                if (service.sendReport(packet.device, packet.reportId, packet.data)) pressed.add(packet);
                else allAccepted = false;
            } catch (RuntimeException failure) {
                allAccepted = false;
            }
        }
        if (pressed.isEmpty()) return false;
        boolean interrupted = false;
        try {
            Thread.sleep(8);
        } catch (InterruptedException stop) {
            interrupted = true;
        }
        for (KeyPacket packet : pressed) {
            try {
                if (!service.sendReport(packet.device, packet.reportId,
                        HidKeyboardEncoder.emptyKeyboardReport())) allAccepted = false;
            } catch (RuntimeException failure) {
                allAccepted = false;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        return allAccepted && !interrupted;
    }

    boolean sendMouse(List<BluetoothDevice> targets, int buttons, int dx, int dy, int wheel) {
        if (!canSend(targets)) return false;
        BluetoothHidDevice service = hid;
        if (service == null) return false;
        boolean allAccepted = true;
        for (BluetoothDevice target : targets) {
            boolean boot = protocolFor(safeAddress(target)) == BluetoothHidDevice.PROTOCOL_BOOT_MODE;
            byte reportId = boot ? 0 : MOUSE_REPORT_ID;
            byte[] report = boot
                    ? new byte[]{(byte) buttons, clampSigned(dx), clampSigned(dy)}
                    : new byte[]{(byte) buttons, clampSigned(dx), clampSigned(dy), clampSigned(wheel)};
            try {
                if (!service.sendReport(target, reportId, report)) allAccepted = false;
            } catch (RuntimeException failure) {
                allAccepted = false;
            }
        }
        return allAccepted;
    }

    private boolean canSend(List<BluetoothDevice> targets) {
        return hid != null && registered && targets != null && !targets.isEmpty();
    }

    private byte protocolFor(String address) {
        Byte protocol = protocolByAddress.get(address);
        return protocol == null ? BluetoothHidDevice.PROTOCOL_REPORT_MODE : protocol;
    }

    private static byte clampSigned(int value) {
        return (byte) Math.max(-127, Math.min(127, value));
    }

    private static String safeAddress(BluetoothDevice device) {
        try { return device == null ? "" : device.getAddress(); }
        catch (RuntimeException denied) { return ""; }
    }

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile != BluetoothProfile.HID_DEVICE || closed) return;
            if (!(proxy instanceof BluetoothHidDevice)) {
                hid = null;
                proxyRequested = false;
                notifyChanged();
                return;
            }
            hid = (BluetoothHidDevice) proxy;
            notifyChanged();
            if (wantsRegistration) ensureRegistered();
        }

        @Override public void onServiceDisconnected(int profile) {
            if (profile != BluetoothProfile.HID_DEVICE || closed) return;
            hid = null;
            proxyRequested = false;
            registered = false;
            registrationPending = false;
            notifyChanged();
        }
    };

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
            if (closed) return;
            registered = isRegistered;
            registrationPending = false;
            notifyChanged();
        }

        @Override public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (closed) return;
            String address = safeAddress(device);
            if (state == BluetoothProfile.STATE_DISCONNECTED) {
                capsLockByAddress.remove(address);
                ledStateByAddress.remove(address);
                protocolByAddress.remove(address);
            } else if (state == BluetoothProfile.STATE_CONNECTED) {
                protocolByAddress.put(address, BluetoothHidDevice.PROTOCOL_REPORT_MODE);
            }
            notifyChanged();
        }

        @Override public void onSetProtocol(BluetoothDevice device, byte protocol) {
            if (closed) return;
            protocolByAddress.put(safeAddress(device), protocol);
            notifyChanged();
        }

        @Override public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
            if (closed) return;
            if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && (id == KEYBOARD_REPORT_ID || id == 0)
                    && data != null && data.length > 0) {
                updateCapsLock(device, data);
            } else if (hid != null) {
                try { hid.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ); }
                catch (RuntimeException ignored) { /* Connection may have ended. */ }
            }
        }

        @Override public void onInterruptData(BluetoothDevice device, byte reportId, byte[] data) {
            if (closed) return;
            if ((reportId == KEYBOARD_REPORT_ID || reportId == 0) && data != null && data.length > 0) {
                updateCapsLock(device, data);
            }
        }

        @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            if (closed || hid == null) return;
            String address = safeAddress(device);
            boolean boot = protocolFor(address) == BluetoothHidDevice.PROTOCOL_BOOT_MODE;
            byte[] response;
            if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT
                    && (id == KEYBOARD_REPORT_ID || (boot && id == 0))) {
                response = new byte[]{ledStateByAddress.getOrDefault(address, (byte) 0)};
            } else if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && id == MOUSE_REPORT_ID && !boot) {
                response = new byte[4];
            } else if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && id == 0 && boot && bufferSize == 3) {
                response = new byte[3];
            } else if (type == BluetoothHidDevice.REPORT_TYPE_INPUT
                    && (id == KEYBOARD_REPORT_ID || (id == 0 && boot))) {
                response = HidKeyboardEncoder.emptyKeyboardReport();
            } else {
                try { hid.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ); }
                catch (RuntimeException ignored) { /* Connection may have ended. */ }
                return;
            }
            try { hid.replyReport(device, type, id, response); }
            catch (RuntimeException ignored) { /* Connection may have ended. */ }
        }

        @Override public void onVirtualCableUnplug(BluetoothDevice device) {
            if (closed) return;
            String address = safeAddress(device);
            capsLockByAddress.remove(address);
            ledStateByAddress.remove(address);
            protocolByAddress.remove(address);
            notifyChanged();
        }
    };

    private void updateCapsLock(BluetoothDevice device, byte[] data) {
        String address = safeAddress(device);
        ledStateByAddress.put(address, data[0]);
        capsLockByAddress.put(address, (data[0] & 0x02) != 0);
    }

    private void notifyChanged() {
        if (listener != null) main.post(listener::onHidStateChanged);
    }

    void close() {
        closed = true;
        wantsRegistration = false;
        BluetoothHidDevice current = hid;
        hid = null;
        if (current != null) {
            if (registered || registrationPending) {
                try { current.unregisterApp(); }
                catch (RuntimeException ignored) { /* Bluetooth service may already be stopping. */ }
            }
            if (adapter != null) {
                try { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, current); }
                catch (RuntimeException ignored) { /* Bluetooth service may already be stopping. */ }
            }
        }
        registered = false;
        registrationPending = false;
    }

    private static final class KeyPacket {
        final BluetoothDevice device;
        final byte reportId;
        final byte[] data;

        KeyPacket(BluetoothDevice device, byte reportId, byte[] data) {
            this.device = device;
            this.reportId = reportId;
            this.data = data;
        }
    }
}
