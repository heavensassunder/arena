package app.keyloom;

import android.content.Context;
import android.os.Build;

/** Loads the API-28 implementation only on Android versions that provide Bluetooth HID Device. */
final class DirectBluetoothHidFactory {
    private DirectBluetoothHidFactory() {}

    static DirectBluetoothHid create(Context context, DirectBluetoothHid.Listener listener) {
        if (Build.VERSION.SDK_INT < 28) return null;
        return Api28.create(context, listener);
    }

    private static final class Api28 {
        static DirectBluetoothHid create(Context context, DirectBluetoothHid.Listener listener) {
            return new BluetoothHidController(context, listener);
        }
    }
}
