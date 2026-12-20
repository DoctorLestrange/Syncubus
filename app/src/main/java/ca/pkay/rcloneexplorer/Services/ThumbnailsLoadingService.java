package ca.pkay.rcloneexplorer.Services;

import android.app.IntentService;
import android.content.Intent;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;
import ca.pkay.rcloneexplorer.Items.RemoteItem;
import ca.pkay.rcloneexplorer.R;
import ca.pkay.rcloneexplorer.Rclone;
import ca.pkay.rcloneexplorer.util.FLog;

public class ThumbnailsLoadingService extends IntentService {

    private static final String TAG = "ThumbnailsLoadingSvc";
    public static final String REMOTE_ARG = "ca.pkay.rcexplorer.ThumbnailsLoadingService.REMOTE_ARG";
    public static final String HIDDEN_PATH = "ca.pkay.rcexplorer.ThumbnailsLoadingService.HIDDEN_PATH";
    public static final String SERVER_PORT = "ca.pkay.rcexplorer.ThumbnailsLoadingService.PORT";

    private Rclone rclone;
    private volatile Process process;

    public ThumbnailsLoadingService() {
        super("ca.pkay.rcexplorer.ThumbnailLoadingService");
    }

    @Override
    public void onCreate() {
        super.onCreate();
        rclone = new Rclone(this);
    }

    @Override
    protected void onHandleIntent(@Nullable Intent intent) {
        if (intent == null || ca.pkay.rcloneexplorer.security.VaultManager.isLocked(this)) {
            return;
        }

        RemoteItem remote = intent.getParcelableExtra(REMOTE_ARG);
        String rawHiddenPath = intent.getStringExtra(HIDDEN_PATH);
        if (remote == null || rawHiddenPath == null || rawHiddenPath.isEmpty()) {
            FLog.e(TAG, "onHandleIntent: missing remote or hidden path argument");
            return;
        }
        String hiddenPath = "/" + rawHiddenPath + '/' + remote.getName();
        int serverPort = intent.getIntExtra(SERVER_PORT, 29179);
        FLog.d(TAG, "onHandleIntent: hiddenPath=%s", hiddenPath);
        Process started = rclone.serve(Rclone.SERVE_PROTOCOL_HTTP, serverPort, false, null, null, remote, "", hiddenPath);
        process = started;
        if (started != null) {
            Thread stdoutDrainer = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    while (started.getInputStream().read(buf) != -1) {
                    }
                } catch (java.io.IOException ignored) {
                }
            });
            stdoutDrainer.setDaemon(true);
            stdoutDrainer.start();
            try {
                if (PreferenceManager.getDefaultSharedPreferences(this).
                        getBoolean(getString(R.string.pref_key_logs), false)) {
                    Thread errLogger = new Thread(() -> rclone.logErrorOutput(started));
                    errLogger.setDaemon(true);
                    errLogger.start();
                } else {
                    Thread errDrainer = new Thread(() -> {
                        byte[] buf = new byte[4096];
                        try {
                            while (started.getErrorStream().read(buf) != -1) {
                            }
                        } catch (java.io.IOException ignored) {
                        }
                    });
                    errDrainer.setDaemon(true);
                    errDrainer.start();
                }
                started.waitFor();
            } catch (InterruptedException e) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e);
                started.destroy();
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Process proc = process;
        if (proc != null) {
            proc.destroy();
        }
    }
}
