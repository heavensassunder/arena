package app.keyloom;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONException;

import java.io.FileOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;

/** Keeps a user-requested Gemini generation visible and alive while the Activity is backgrounded. */
public final class GeminiGenerationService extends Service {
    static final String ACTION_START = "app.keyloom.action.GENERATE";
    static final String ACTION_CANCEL = "app.keyloom.action.CANCEL_GENERATION";
    static final String ACTION_EVENT = "app.keyloom.action.GENERATION_EVENT";
    static final String EXTRA_STATUS = "status";
    static final String STATUS_RUNNING = "running";
    static final String STATUS_COMPLETE = "complete";
    static final String STATUS_FAILED = "failed";
    static final String STATUS_CANCELLED = "cancelled";

    static final String PREFS = "generation";
    static final String KEY_RUNNING = "running";
    static final String KEY_PENDING_RESULT = "pendingResult";
    static final String KEY_PENDING_ERROR = "pendingError";
    static final String KEY_PENDING_CANCELLED = "pendingCancelled";
    static final String RESULT_FILE = "gemini-pending-draft.txt";

    private static final String CHANNEL_ID = "gemini_generation";
    private static final int NOTIFICATION_ID = 4107;
    private static volatile boolean activeInProcess;

    private volatile GeminiClient client;
    private volatile boolean cancelRequested;
    private volatile Thread worker;

    static boolean isRunningInProcess() { return activeInProcess; }

    @Override public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            requestCancel();
            return START_NOT_STICKY;
        }
        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (worker != null && worker.isAlive()) return START_NOT_STICKY;

        startForeground(NOTIFICATION_ID, notification(getString(R.string.generating_background), true));
        String prompt = intent.getStringExtra("prompt");
        String sizeInstruction = intent.getStringExtra("sizeInstruction");
        String model = intent.getStringExtra("model");
        int slot = intent.getIntExtra("slot", -1);
        if (prompt == null || prompt.trim().isEmpty() || sizeInstruction == null
                || !GeminiClient.validModel(model) || slot < 0 || slot >= KeyVault.SLOT_COUNT) {
            finishFailure(getString(R.string.invalid_response));
            return START_NOT_STICKY;
        }

        cancelRequested = false;
        activeInProcess = true;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_RUNNING, true).putBoolean(KEY_PENDING_RESULT, false)
                .putString(KEY_PENDING_ERROR, "").putBoolean(KEY_PENDING_CANCELLED, false).apply();
        worker = new Thread(() -> runGeneration(slot, model, prompt + sizeInstruction),
                "Gemini background generation");
        worker.start();
        broadcast(STATUS_RUNNING);
        return START_NOT_STICKY;
    }

    private void runGeneration(int slot, String model, String prompt) {
        String result = null;
        String error = null;
        try {
            String key = new KeyVault(this).unlock(slot);
            if (cancelRequested) {
                finishCancelled();
                return;
            }
            GeminiClient request = new GeminiClient();
            client = request;
            if (cancelRequested) request.cancel();
            result = request.generate(key, model, prompt);
        } catch (GeneralSecurityException | RuntimeException unavailable) {
            error = getString(R.string.key_unavailable);
        } catch (GeminiClient.Problem problem) {
            error = problem.getMessage();
        } catch (IOException network) {
            if (cancelRequested) {
                finishCancelled();
                return;
            }
            error = getString(R.string.network_failure);
        } catch (JSONException malformed) {
            error = getString(R.string.invalid_response);
        } finally {
            client = null;
        }

        if (cancelRequested) finishCancelled();
        else if (error != null) finishFailure(error);
        else if (result != null) finishSuccess(result);
        else finishFailure(getString(R.string.invalid_response));
    }

    private void requestCancel() {
        cancelRequested = true;
        GeminiClient request = client;
        if (request != null) request.cancel();
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID,
                notification(getString(R.string.generation_cancelling), true));
        if (worker == null || !worker.isAlive()) finishCancelled();
    }

    private void finishSuccess(String code) {
        try (FileOutputStream output = openFileOutput(RESULT_FILE, MODE_PRIVATE)) {
            output.write(code.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException failure) {
            finishFailure(getString(R.string.generation_result_save_failed));
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false)
                .putBoolean(KEY_PENDING_RESULT, true).putString(KEY_PENDING_ERROR, "")
                .putBoolean(KEY_PENDING_CANCELLED, false).commit();
        finishService(STATUS_COMPLETE, getString(R.string.generation_finished_notification));
    }

    private void finishFailure(String error) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false)
                .putBoolean(KEY_PENDING_RESULT, false).putString(KEY_PENDING_ERROR, error)
                .putBoolean(KEY_PENDING_CANCELLED, false).commit();
        finishService(STATUS_FAILED, getString(R.string.generation_failed_notification));
    }

    private void finishCancelled() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false)
                .putBoolean(KEY_PENDING_RESULT, false).putString(KEY_PENDING_ERROR, "")
                .putBoolean(KEY_PENDING_CANCELLED, true).commit();
        finishService(STATUS_CANCELLED, getString(R.string.generation_cancelled_notification));
    }

    private void finishService(String status, String notificationText) {
        activeInProcess = false;
        worker = null;
        broadcast(status);
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            stopForeground(false);
            manager.notify(NOTIFICATION_ID, notification(notificationText, false));
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private void broadcast(String status) {
        Intent event = new Intent(ACTION_EVENT).setPackage(getPackageName())
                .putExtra(EXTRA_STATUS, status);
        sendBroadcast(event);
    }

    private Notification notification(String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing);
        if (ongoing) {
            Intent cancel = new Intent(this, GeminiGenerationService.class).setAction(ACTION_CANCEL);
            PendingIntent cancelPending = PendingIntent.getService(this, 2, cancel,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel,
                    getString(R.string.cancel), cancelPending);
        }
        return builder.build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.generation_notification_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.generation_notification_description));
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        Thread running = worker;
        if (running != null && running.isAlive()) {
            cancelRequested = true;
            GeminiClient request = client;
            if (request != null) request.cancel();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false)
                    .putBoolean(KEY_PENDING_RESULT, false)
                    .putString(KEY_PENDING_ERROR, getString(R.string.generation_interrupted))
                    .commit();
        }
        activeInProcess = false;
        super.onDestroy();
    }
}
