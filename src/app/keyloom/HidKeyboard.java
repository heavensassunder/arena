package app.keyloom;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.List;

/** One foreground HID registration. All state transitions run on the main looper. */
final class HidKeyboard extends BluetoothHidDevice.Callback implements BluetoothProfile.ServiceListener {
    enum State { STARTING, READY, CONNECTING, CONNECTED, FAILED }

    /** A session keeps this exact object. A reconnect, even to the same PC, invalidates it. */
    final class Target implements TypingSession.Output {
        final String name;
        private final BluetoothDevice device;
        private final BluetoothHidDevice service;
        private volatile byte[] lastReport = UsKeyboard.release();
        private volatile byte leds;

        Target(BluetoothDevice device) {
            this.device = device;
            service = profile;
            name = label(device);
        }

        boolean capsLock() { return (leds & 2) != 0; }

        // Invoked on the typing worker. Never look up a new destination mid-draft.
        @Override public boolean send(byte[] report) {
            if (target != this || (capsLock() && report[2] != 0)) return false;
            boolean accepted = service.sendReport(device, UsKeyboard.REPORT_ID, report);
            if (accepted) lastReport = report;
            return accepted;
        }
    }

    private final BluetoothAdapter adapter;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::timedOut;
    private Runnable onChange;
    private BluetoothHidDevice profile;
    private boolean requestedRegistration;
    private boolean closed;
    private BluetoothDevice pending;
    private volatile Target target;
    private State state = State.STARTING;
    private int notice;

    HidKeyboard(BluetoothAdapter adapter, Runnable onChange) {
        this.adapter = adapter;
        this.onChange = onChange;
    }

    State state() { return state; }
    Target target() { return target; }
    int notice() { return notice; }

    static String label(BluetoothDevice device) {
        String name = device.getName();
        if (name != null) name = name.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        return name == null || name.isEmpty() ? device.getAddress() : name;
    }

    void open(Context context) {
        try {
            main.postDelayed(timeout, 10000);
            if (!adapter.getProfileProxy(context.getApplicationContext(), this, BluetoothProfile.HID_DEVICE)) {
                fail(R.string.hid_unavailable);
            }
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    @Override public void onServiceConnected(int type, BluetoothProfile proxy) {
        if (closed) {
            adapter.closeProfileProxy(type, proxy);
            return;
        }
        profile = (BluetoothHidDevice) proxy;
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                "Keyloom", "Bluetooth keyboard", "Keyloom", BluetoothHidDevice.SUBCLASS1_KEYBOARD,
                UsKeyboard.DESCRIPTOR);
        try {
            requestedRegistration = profile.registerApp(sdp, null, null, main::post, this);
            if (!requestedRegistration) fail(R.string.registration_failed);
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    @Override public void onServiceDisconnected(int type) {
        if (!closed) fail(R.string.service_lost);
    }

    @Override public void onAppStatusChanged(BluetoothDevice plugged, boolean registered) {
        if (closed) return;
        if (!registered) {
            requestedRegistration = false;
            fail(R.string.registration_failed);
            return;
        }
        // The virtual cable from a previous session does not imply a live connection.
        try {
            List<BluetoothDevice> live = profile.getConnectedDevices();
            if (live.isEmpty()) transition(State.READY, 0);
            else connected(live.get(0));
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    void connect(BluetoothDevice device) {
        if (state != State.READY || closed) return;
        try {
            if (profile.connect(device)) {
                pending = device;
                transition(State.CONNECTING, 0);
            } else {
                transition(State.READY, R.string.connect_failed);
            }
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    @Override public void onConnectionStateChanged(BluetoothDevice device, int connectionState) {
        if (closed || device == null || state == State.STARTING) return;
        if (target != null && !device.equals(target.device)) return;
        if (pending != null && !device.equals(pending)) return;
        switch (connectionState) {
            case BluetoothProfile.STATE_CONNECTED:
                try {
                    connected(device);
                } catch (SecurityException denied) {
                    fail(R.string.bluetooth_denied);
                }
                break;
            case BluetoothProfile.STATE_CONNECTING:
                if (target == null) {
                    pending = device;
                    transition(State.CONNECTING, 0);
                }
                break;
            case BluetoothProfile.STATE_DISCONNECTING:
            case BluetoothProfile.STATE_DISCONNECTED:
                if (target != null || pending != null) {
                    boolean failed = pending != null;
                    target = null;
                    pending = null;
                    transition(State.READY, failed ? R.string.connect_failed : R.string.disconnected);
                }
                break;
            default: break;
        }
    }

    private void connected(BluetoothDevice device) {
        if (target == null) target = new Target(device);
        pending = null;
        transition(State.CONNECTED, 0);
    }

    @Override public void onVirtualCableUnplug(BluetoothDevice device) {
        onConnectionStateChanged(device, BluetoothProfile.STATE_DISCONNECTED);
    }

    @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
        if (closed) return;
        try {
            Target current = target;
            if (current != null && !current.device.equals(device)) {
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_NOT_READY);
            } else if (id != UsKeyboard.REPORT_ID) {
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
            } else if (type == BluetoothHidDevice.REPORT_TYPE_INPUT) {
                profile.replyReport(device, type, id, current == null ? UsKeyboard.release() : current.lastReport);
            } else if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT) {
                profile.replyReport(device, type, id, new byte[] {current == null ? 0 : current.leds});
            } else {
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ);
            }
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    @Override public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
        if (closed) return;
        // SET_REPORT travels on the control channel and needs a handshake, unlike interrupt data.
        try {
            if (id != UsKeyboard.REPORT_ID) {
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
            } else if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && data != null && data.length == 1) {
                onInterruptData(device, id, data);
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS);
            } else {
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_PARAM);
            }
        } catch (SecurityException denied) {
            fail(R.string.bluetooth_denied);
        }
    }

    @Override public void onInterruptData(BluetoothDevice device, byte id, byte[] data) {
        Target current = target;
        if (current == null || !current.device.equals(device) || id != UsKeyboard.REPORT_ID
                || data == null || data.length == 0) return;
        boolean old = current.capsLock();
        current.leds = data[0];
        if (current.capsLock() != old) onChange.run();
    }

    private void timedOut() {
        if (state == State.STARTING) fail(R.string.hid_unavailable);
        else if (state == State.CONNECTING) {
            pending = null;
            transition(State.READY, R.string.connect_failed);
        }
    }

    private void transition(State next, int message) {
        main.removeCallbacks(timeout);
        if (next == State.CONNECTING) main.postDelayed(timeout, 20000);
        state = next;
        notice = message;
        onChange.run();
    }

    private void fail(int reason) {
        if (closed) return;
        Runnable notify = onChange;
        close();
        state = State.FAILED;
        notice = reason;
        notify.run();
    }

    void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(timeout);
        onChange = null;
        Target old = target;
        target = null;
        if (profile == null) return;
        try {
            if (old != null) {
                profile.sendReport(old.device, UsKeyboard.REPORT_ID, UsKeyboard.release());
                profile.disconnect(old.device);
            }
            if (requestedRegistration) profile.unregisterApp();
        } catch (SecurityException ignored) {
            // Permission may have been revoked while the app was visible.
        } finally {
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, profile);
            profile = null;
        }
    }
}
