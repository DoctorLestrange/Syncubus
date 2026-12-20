package ca.pkay.rcloneexplorer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Looper;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import ca.pkay.rcloneexplorer.Database.json.Exporter;
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup;
import ca.pkay.rcloneexplorer.Items.FileItem;
import ca.pkay.rcloneexplorer.Items.RemoteItem;
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject;
import ca.pkay.rcloneexplorer.rclone.Provider;
import ca.pkay.rcloneexplorer.util.FLog;
import es.dmoral.toasty.Toasty;
import io.github.x0b.safdav.SafAccessProvider;
import io.github.x0b.safdav.SafDAVServer;
import io.github.x0b.safdav.file.SafConstants;

public class Rclone {

    private static final String TAG = "Rclone";
    public static final int SYNC_DIRECTION_LOCAL_TO_REMOTE = 1;
    public static final int SYNC_DIRECTION_REMOTE_TO_LOCAL = 2;
    public static final int SERVE_PROTOCOL_HTTP = 1;
    public static final int SERVE_PROTOCOL_WEBDAV = 2;
    public static final int SERVE_PROTOCOL_FTP = 3;
    public static final int SERVE_PROTOCOL_DLNA = 4;

    public static final String RCLONE_CONFIG_NAME_KEY = "rclone_remote_name";
    private static volatile Boolean isCompatible;
    private static SafDAVServer safDAVServer;
    private Context context;
    private String rclone;
    private String rcloneConf;
    private Log2File log2File;

    public Rclone(Context context) {
        this.context = context;
        this.rclone = context.getApplicationInfo().nativeLibraryDir + "/librclone.so";
        this.rcloneConf = context.getFilesDir().getPath() + "/rclone.conf";
        log2File = new Log2File(context);
    }

    private String[] createCommand(ArrayList<String> args) {
        String[] command = new String[args.size()];
        for (int i = 0; i < args.size(); i++) {
            command[i]= args.get(i);
        }
        return command;
    }
    private String[] createCommand(String ...args) {
        boolean loggingEnabled = PreferenceManager
                .getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.pref_key_logs), false);
        ArrayList<String> command = new ArrayList<>();

        command.add(rclone);
        command.add("--config");
        command.add(rcloneConf);

        if(loggingEnabled) {
            command.add("-vvv");
        }

        command.addAll(Arrays.asList(args));
        return createCommand(command);
    }

    private String[] createCommandWithOptions(String ...args) {
        ArrayList<String> arguments = new ArrayList<String>(Arrays.asList(args));
        return createCommandWithOptions(arguments);
    }

    private String[] createCommandWithOptions(ArrayList<String> args) {
        boolean loggingEnabled = PreferenceManager
                .getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.pref_key_logs), false);
        ArrayList<String> command = new ArrayList<>();

        String cachePath = context.getCacheDir().getAbsolutePath();

        command.add(rclone);
        command.add("--cache-chunk-path");
        command.add(cachePath);
        command.add("--cache-db-path");
        command.add(cachePath);

        /*

        This fixed some bug. I dont know which one, but it breaks transfer of big files where
        the checksum needs to be calculated.
        This was probably due to some timeout for connecting misconfigured remotes.

        command.add("--low-level-retries");
        command.add("2");

        command.add("--timeout");
        command.add("5s");
        command.add("--contimeout");
        command.add("5s");
        */

        command.add("--config");
        command.add(rcloneConf);

        if(loggingEnabled) {
            command.add("-vvv");
        }

        command.addAll(args);
        return createCommand(command);
    }

    public String[] getRcloneEnv(String... overwriteOptions) {
        ArrayList<String> environmentValues = new ArrayList<>();
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);

        boolean proxyEnabled = pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false);
        if(proxyEnabled) {
            String noProxy = pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost");
            String protocol = pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http");
            String host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost");
            String user = pref.getString(context.getString(R.string.pref_key_proxy_username), "");
            String pass = pref.getString(context.getString(R.string.pref_key_proxy_password), "");
            int port = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080);
            String auth = "";
            if(!(user + pass).isEmpty()) {
                try {
                    String encUser = java.net.URLEncoder.encode(user, "UTF-8").replace("+", "%20");
                    String encPass = java.net.URLEncoder.encode(pass, "UTF-8").replace("+", "%20");
                    auth = encUser + ":" + encPass + "@";
                } catch (java.io.UnsupportedEncodingException e) {
                    auth = user + ":" + pass + "@";
                }
            }
            String url = protocol + "://" + auth + host + ":" + port;
            // per https://golang.org/pkg/net/http/#ProxyFromEnvironment
            environmentValues.add("http_proxy=" + url);
            environmentValues.add("https_proxy=" + url);
            environmentValues.add("no_proxy=" + noProxy);
        }

        // if TMPDIR is not set, golang uses /data/local/tmp which is only
        // accessible for the shell user
        String tmpDir = context.getCacheDir().getAbsolutePath();
        String filesDir = context.getFilesDir().getAbsolutePath();
        environmentValues.add("TMPDIR=" + tmpDir);
        environmentValues.add("HOME=" + filesDir);
        environmentValues.add("XDG_CONFIG_HOME=" + filesDir);
        environmentValues.add("XDG_CACHE_HOME=" + tmpDir);

        // ignore chtimes errors
        // ref: https://github.com/rclone/rclone/issues/2446
        environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true");

        // Allow the caller to overwrite any option for special cases (API 23-safe, no ConcurrentModificationException)
        if (overwriteOptions != null && overwriteOptions.length > 0) {
            for (String overwrite : overwriteOptions) {
                if (overwrite == null) {
                    continue;
                }
                int eq = overwrite.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String keyPrefix = overwrite.substring(0, eq + 1);
                Iterator<String> iter = environmentValues.iterator();
                while (iter.hasNext()) {
                    String existing = iter.next();
                    if (existing != null && existing.startsWith(keyPrefix)) {
                        iter.remove();
                    }
                }
                environmentValues.add(overwrite);
            }
        }
        return environmentValues.toArray(new String[0]);
    }

    public static String[] redactEnv(String[] env) {
        if (env == null) {
            return new String[0];
        }
        String[] safe = new String[env.length];
        for (int i = 0; i < env.length; i++) {
            String entry = env[i];
            if (entry != null && (entry.startsWith("RCLONE_CONFIG_PASS=") || entry.contains("_proxy="))) {
                int eq = entry.indexOf('=');
                safe[i] = entry.substring(0, eq + 1) + "***REDACTED***";
            } else {
                safe[i] = entry;
            }
        }
        return safe;
    }

    public void logErrorOutput(Process process) {
        if (process == null) {
            return;
        }

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        boolean isLoggingEnable = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false);
        if (!isLoggingEnable) {
            return;
        }

        StringBuilder stringBuilder = new StringBuilder(100);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                stringBuilder.append(line).append("\n");
            }
        } catch (InterruptedIOException iioe) {
            FLog.i(TAG, "logErrorOutput: process died while reading. Log may be incomplete.");
        } catch (IOException e) {
            if("Stream closed".equals(e.getMessage())) {
                FLog.d(TAG, "logErrorOutput: could not read stderr, process stream is already closed");
            } else {
                FLog.e(TAG, "logErrorOutput: ", e);
            }
            return;
        }
        log2File.log(stringBuilder.toString());
    }

    @Nullable
    public List<FileItem> getDirectoryContent(RemoteItem remote, String path, boolean startAtRoot) {
        if (remote == null || remote.getName() == null || path == null) {
            return null;
        }
        String remoteAndPath = remote.getName() + ":";
        if (startAtRoot) {
            remoteAndPath += "/";
        }
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isCrypt() && !remote.isAlias() && !remote.isCache())) {
            remoteAndPath += getLocalRemotePathPrefix(remote, context) + "/";
        }
        if (path.compareTo("//" + remote.getName()) != 0) {
            remoteAndPath += path;
        }
        // if SAFW, start emulation server
        if(remote.isRemoteType(RemoteItem.SAFW) && path.equals("//" + remote.getName()) && safDAVServer == null){
            try {
                safDAVServer = SafAccessProvider.getServer(context);
            } catch (IOException e) {
                // TODO: Provide port checking / alt port functionality
                FLog.e(TAG, "Cannot connect to SAF DAV emulation server");
                return null;
            }
        }

        String[] command;
        if (remote.isRemoteType(RemoteItem.LOCAL) || remote.isPathAlias()) {
            // ignore .android_secure errors
            // ref: https://github.com/rclone/rclone/issues/3179
            command = createCommandWithOptions("--ignore-errors", "lsjson", remoteAndPath);
        } else {
            command = createCommandWithOptions("lsjson", remoteAndPath);
        }
        String[] env = getRcloneEnv();
        JSONArray results;
        Process process;
        StringBuffer errOutput = new StringBuffer();
        try {
            FLog.d(TAG, "getDirectoryContent[ENV]: %s", Arrays.toString(redactEnv(env)));
            process = getRuntimeProcess(command, env);
            Thread errDrainer = startStderrDrainer(process, errOutput);

            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line);
                }
            }

            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            // For local/alias remotes, exit(6) is not a fatal error.
            if (process.exitValue() != 0 && (process.exitValue() != 6 || !remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.ALIAS))) {
                String errText = errOutput.toString().trim();
                FLog.e(TAG, "getDirectoryContent: exit %d: %s", process.exitValue(), errText);
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                if (!errText.isEmpty() && prefs.getBoolean(context.getString(R.string.pref_key_logs), false)) {
                    log2File.log(errText);
                }
                return null;
            }

            String outputStr = output.toString().trim();
            if (outputStr.isEmpty()) {
                return new ArrayList<>();
            }
            results = new JSONArray(outputStr);

        } catch (InterruptedException e) {
            FLog.d(TAG, "getDirectoryContent: Aborted refreshing folder");
            return null;
        } catch (IOException | JSONException e) {
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e);
            return null;
        }

        List<FileItem> fileItemList = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject jsonObject = results.optJSONObject(i);
            if (jsonObject == null) {
                continue;
            }
            String relPath = jsonObject.optString("Path", "");
            String fileName = jsonObject.optString("Name", "");
            if (relPath.isEmpty() && fileName.isEmpty()) {
                continue;
            }
            String filePath = (path.compareTo("//" + remote.getName()) == 0) ? "" : path + "/";
            filePath += relPath;
            long fileSize = jsonObject.optLong("Size", -1L);
            String fileModTime = jsonObject.optString("ModTime", "");
            boolean fileIsDir = jsonObject.optBoolean("IsDir", false);
            String mimeType = jsonObject.optString("MimeType", "application/octet-stream");

            if (remote.isCrypt()) {
                int dot = fileName.lastIndexOf('.');
                if (dot >= 0 && dot < fileName.length() - 1) {
                    String extension = fileName.substring(dot + 1);
                    String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                    if (type != null) {
                        mimeType = type;
                    }
                }
            }

            FileItem fileItem = new FileItem(remote, filePath, fileName, fileSize, fileModTime, mimeType, fileIsDir, startAtRoot);
            fileItemList.add(fileItem);
        }
        return fileItemList;
    }

    public List<RemoteItem> getRemotes() {
        String[] command = createCommand("config", "dump");
        StringBuilder output = new StringBuilder();
        StringBuffer errOutput = new StringBuffer();
        Process process;
        JSONObject remotesJSON;
        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        Set<String> pinnedRemotes = sharedPreferences.getStringSet(context.getString(R.string.shared_preferences_pinned_remotes), new HashSet<>());
        Set<String> favoriteRemotes = sharedPreferences.getStringSet(context.getString(R.string.shared_preferences_drawer_pinned_remotes), new HashSet<>());

        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line);
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "getRemotes: exit %d: %s", process.exitValue(), errOutput.toString().trim());
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show();
                }
                return new ArrayList<>();
            }

            remotesJSON = new JSONObject(output.toString());
        } catch (IOException | InterruptedException | JSONException e) {
            FLog.e(TAG, "getRemotes: error retrieving remotes: %s", e, errOutput.toString().trim());
            return new ArrayList<>();
        }

        List<RemoteItem> remoteItemList = new ArrayList<>();
        Iterator<String> iterator = remotesJSON.keys();
        while (iterator.hasNext()) {
            String key = iterator.next();
            try {
                JSONObject remoteJSON = new JSONObject(remotesJSON.get(key).toString());
                String type = remoteJSON.optString("type");
                if (type.trim().isEmpty()) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        Toasty.error(context, context.getResources().getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show();
                    }
                    continue;
                }
                if(type.equals("webdav")){
                    String url = remoteJSON.optString("url");
                    if(url.startsWith(SafConstants.SAF_REMOTE_URL)){
                        type = SafConstants.SAF_REMOTE_NAME;
                    }
                }

                RemoteItem newRemote = new RemoteItem(key, type);
                if (type.equals("crypt") || type.equals("alias") || type.equals("cache")) {
                    newRemote = getRemoteType(remotesJSON, newRemote, key, 8);
                    if (newRemote == null) {
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            Toasty.error(context, context.getResources().getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show();
                        }
                        continue;
                    }
                }

                if (pinnedRemotes.contains(newRemote.getName())) {
                    newRemote.pin(true);
                }

                if (favoriteRemotes.contains(newRemote.getName())) {
                    newRemote.setDrawerPinned(true);
                }

                remoteItemList.add(newRemote);
            } catch (JSONException e) {
                FLog.e(TAG, "getRemotes: skipping malformed remote '%s'", e, key);
                continue;
            }
        }

        return remoteItemList;
    }

    public RemoteItem getRemoteItemFromName(String remoteName) {
        List<RemoteItem> remoteItemList = getRemotes();
        for (RemoteItem remoteItem : remoteItemList) {
            if (remoteItem.getName().equals(remoteName)) {
                return remoteItem;
            }
        }
        return null;
    }


    @Nullable
    public Process startRecursiveListingProcess(@NonNull RemoteItem remote, @NonNull String path, boolean startAtRoot) throws IOException {
        String remoteAndPath = remote.getName() + ":";
        if (startAtRoot) {
            remoteAndPath += "/";
        }
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isCrypt() && !remote.isAlias() && !remote.isCache())) {
            remoteAndPath += getLocalRemotePathPrefix(remote, context) + "/";
        }
        if (path != null && !path.isEmpty() && path.compareTo("//" + remote.getName()) != 0) {
            remoteAndPath += path;
        }
        if (remote.isRemoteType(RemoteItem.SAFW) && safDAVServer == null) {
            try {
                safDAVServer = SafAccessProvider.getServer(context);
            } catch (IOException e) {
                FLog.e(TAG, "Cannot connect to SAF DAV emulation server", e);
                return null;
            }
        }
        String[] command = createCommandWithOptions("--ignore-errors", "lsjson", "--recursive", remoteAndPath);
        String[] env = getRcloneEnv();
        FLog.d(TAG, "startRecursiveListingProcess[ENV]: %s", Arrays.toString(redactEnv(env)));
        return getRuntimeProcess(command, env);
    }

    private Thread startStderrDrainer(Process process, StringBuffer buffer) {
        Thread thread = new Thread(() -> {
            try (BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = err.readLine()) != null) {
                    if (buffer.length() < 4096) {
                        buffer.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private Process getRuntimeProcess(String[] command) throws IOException {
        return getRuntimeProcess(command, getRcloneEnv());
    }

    private Process getRuntimeProcess(String[] command, String[] env) throws IOException {
        File rcloneBinary = new File(rclone);
        if (!rcloneBinary.exists() || !rcloneBinary.canExecute()) {
            FLog.e(TAG, "Error executing rclone: binary missing or not executable at %s", rclone);
            throw new IOException("Error executing rclone: binary missing or not executable");
        }
        return Runtime.getRuntime().exec(command, env);
    }

    @Nullable
    private RemoteItem getRemoteType(JSONObject remotesJSON, RemoteItem remoteItem, String remoteName, int maxDepth) {
        Iterator<String> iterator = remotesJSON.keys();

        while (iterator.hasNext()) {
            String key = iterator.next();

            if (!key.equals(remoteName)) {
                continue;
            }

            try {
                JSONObject remoteJSON = new JSONObject(remotesJSON.get(key).toString());
                String type = remoteJSON.optString("type");
                if (type.trim().isEmpty()) {
                    return null;
                }

                boolean recurse = true;
                switch (type) {
                    case "crypt":
                        remoteItem.setIsCrypt(true);
                        break;
                    case "alias":
                        remoteItem.setIsAlias(true);
                        break;
                    case "cache":
                        remoteItem.setIsCache(true);
                        break;
                    default:
                        recurse = false;
                }

                if (recurse && maxDepth > 0) {
                    String remote = remoteJSON.optString("remote");
                    if (remote.trim().isEmpty() || (!remote.contains(":") && !remote.startsWith("/"))) {
                        return null;
                    }

                    if (remote.startsWith("/")) { // local remote
                        remoteItem.setType("local");
                        remoteItem.setIsPathAlias(true);
                        return remoteItem;
                    } else {
                        int index = remote.indexOf(":");
                        remote = remote.substring(0, index);
                        return getRemoteType(remotesJSON, remoteItem, remote, --maxDepth);
                    }
                }
                remoteItem.setType(type);
                return remoteItem;
            } catch (JSONException e) {
                FLog.e(TAG, "getRemoteType: error decoding remote type", e);
            }
        }

        return null;
    }

    @Nullable
    public Process configCreate(List<String> options) {
        // https://rclone.org/commands/rclone_config_create/
        // Copy list so caller is not mutated, and pass --obscure for new credentials.
        ArrayList<String> args = new ArrayList<>(options);
        if (!args.contains("--obscure")) {
            args.add("--obscure");
        }
        return config("create", args);
    }

    @Nullable
    public Process configUpdate(List<String> options) {
        // Use `rclone config update` directly without --obscure so already-obscured
        // values returned by `rclone config dump` are NOT double-obscured.
        ArrayList<String> args = new ArrayList<>(options);
        return config("update", args);
    }
    
    public Process config(String task, List<String> options) {
        String[] command = createCommand("config", task);
        String[] opt = options.toArray(new String[0]);
        String[] commandWithOptions = new String[command.length + options.size()];

        System.arraycopy(command, 0, commandWithOptions, 0, command.length);

        System.arraycopy(opt, 0, commandWithOptions, command.length, opt.length);

        try {
            return getRuntimeProcess(commandWithOptions);
        } catch (IOException e) {
            FLog.e(TAG, "configCreate: error starting rclone", e);
            return null;
        }
    }

    @Nullable
    public HashMap<String, String> getConfig(String name) {
        String[] command = createCommand("config", "dump");
        StringBuilder output = new StringBuilder();
        Process process;
        JSONObject configs = new JSONObject();

        HashMap<String, String> options = new HashMap<>();

        StringBuffer errOutput = new StringBuffer();
        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line);
                }
            }

            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "getConfig: exit %d: %s", process.exitValue(), errOutput.toString().trim());
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_config), Toast.LENGTH_SHORT, true).show();
                }
            }

            configs = new JSONObject(output.toString());
        } catch (IOException | InterruptedException | JSONException e) {
            FLog.e(TAG, "getConfig: error retrieving config", e);
        }

        JSONObject selectedConfig = configs.optJSONObject(name);
        if (selectedConfig == null) {
            return null;
        }
        Iterator<String> keys = selectedConfig.keys();

        while(keys.hasNext()) {
            String key = keys.next();
            options.put(key,  selectedConfig.optString(key));
        }

        options.put(RCLONE_CONFIG_NAME_KEY,  name);
        return options;
        
    }

    public Process configInteractive() throws IOException {
        String[] command = createCommand("config");
        String[] environment = getRcloneEnv();
        return getRuntimeProcess(command, environment);
    }

    public void deleteRemote(String remoteName) {
        String[] command = createCommandWithOptions("config", "delete", remoteName);
        StringBuffer errOutput = new StringBuffer();
        Process process = null;

        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) {
                    // Drain stdout
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            ca.pkay.rcloneexplorer.security.VaultManager.syncRcloneConfToVault(context);
        } catch (IOException | InterruptedException e) {
            if (process != null) {
                process.destroy();
            }
            FLog.e(TAG, "deleteRemote: error starting rclone", e);
        }
    }

    public String obscure(String pass) {
        String[] command = createCommand("obscure", pass);
        StringBuffer errOutput = new StringBuffer();
        Process process = null;
        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            String result;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                result = reader.readLine();
                while (reader.readLine() != null) {
                    // Drain remaining stdout
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                return null;
            }
            return result;
        } catch (IOException | InterruptedException e) {
            if (process != null) {
                process.destroy();
            }
            FLog.e(TAG, "obscure: error starting rclone", e);
            return null;
        }
    }

    public Process serve(int protocol, int port, boolean allowRemoteAccess, @Nullable String user,
                         @Nullable String password, @NonNull RemoteItem remote, @Nullable String servePath,
                         @Nullable String baseUrl) {
        String remoteName = remote.getName();
        String safeServePath = servePath != null ? servePath : "";
        boolean isRawLocal = remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache());
        String localRemotePath = isRawLocal ? getLocalRemotePathPrefix(remote, context) + "/" : "";
        String path = (safeServePath.isEmpty() || safeServePath.compareTo("//" + remoteName) == 0)
                ? remoteName + ":" + localRemotePath
                : remoteName + ":" + localRemotePath + safeServePath;
        String address;
        String commandProtocol;

        switch (protocol) {
            case SERVE_PROTOCOL_HTTP:
                commandProtocol = "http";
                break;
            case SERVE_PROTOCOL_FTP:
                commandProtocol = "ftp";
                break;
            case SERVE_PROTOCOL_DLNA:
                commandProtocol = "dlna";
                break;
            default:
                commandProtocol = "webdav";
        }

        if (allowRemoteAccess) {
            address = ":" + String.valueOf(port);
        } else {
            address = "127.0.0.1:" + String.valueOf(port);
        }

        ArrayList<String> params = new ArrayList<>(Arrays.asList(
                createCommandWithOptions("serve", commandProtocol, "--addr", address, path)));

        // rclone serve dlna rejects --user, --pass, and --baseurl; ftp rejects --baseurl
        boolean supportsAuth = protocol != SERVE_PROTOCOL_DLNA;
        boolean supportsBaseUrl = protocol == SERVE_PROTOCOL_HTTP || protocol == SERVE_PROTOCOL_WEBDAV;

        if (supportsAuth && null != user && user.length() > 0) {
            params.add("--user");
            params.add(user);
        }

        if (supportsAuth && null != password && password.length() > 0) {
            params.add("--pass");
            params.add(password);
        }

        if (supportsBaseUrl && null != baseUrl && baseUrl.length() > 0) {
            params.add("--baseurl");
            params.add(baseUrl);
        }

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        boolean isLoggingEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false);
        if (isLoggingEnabled) {
            File logsDir = context.getExternalFilesDir("logs");
            if (logsDir == null) {
                logsDir = new File(context.getFilesDir(), "logs");
                logsDir.mkdirs();
            }
            File serveLog = new File(logsDir, "serve.log");
            params.add("--log-file");
            params.add(serveLog.getAbsolutePath());
        }

        String[] env = getRcloneEnv();
        String[] command = params.toArray(new String[0]);
        try {
            return getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "serve: error starting rclone", e);
            // todo: guard callers against null result
            return null;
        }
    }

    public Process serve(int protocol, int port, boolean allowRemoteAccess, String user, String password, RemoteItem remote, String servePath) {
        return serve(protocol, port, allowRemoteAccess, user, password, remote, servePath, null);
    }

    /**
     * This is only kept for legacy purposes. It was used before md5-checksum was introduced.
     * @param remoteItem
     * @param localPath
     * @param remotePath
     * @param syncDirection
     * @return
     */
    @Deprecated
    public Process sync(RemoteItem remoteItem, String localPath, String remotePath, int syncDirection) {
        return sync(remoteItem, localPath, remotePath, syncDirection, false);
    }

    public Process sync(RemoteItem remoteItem, String localPath, String remotePath, int syncDirection, boolean useMD5Sum) {
        String[] command;
        String remoteName = remoteItem.getName();
        boolean isRawLocal = remoteItem.isRemoteType(RemoteItem.LOCAL) && (!remoteItem.isAlias() && !remoteItem.isCrypt() && !remoteItem.isCache());
        String localRemotePath = isRawLocal ? getLocalRemotePathPrefix(remoteItem, context) + "/" : "";
        String remoteSection = (remotePath.compareTo("//" + remoteName) == 0) ? remoteName + ":" + localRemotePath : remoteName + ":" + localRemotePath + remotePath;

        ArrayList<String> defaultParameter = new ArrayList<>(Arrays.asList("--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log"));
        ArrayList<String> directionParameter = new ArrayList<>();

        if(useMD5Sum){
            defaultParameter.add("--checksum");
        }

        if (syncDirection == SyncDirectionObject.SYNC_LOCAL_TO_REMOTE) {
            Collections.addAll(directionParameter, "sync", localPath, remoteSection);
            directionParameter.addAll(defaultParameter);
            command = createCommandWithOptions(directionParameter);
        } else if (syncDirection == SyncDirectionObject.SYNC_REMOTE_TO_LOCAL) {
            Collections.addAll(directionParameter, "sync", remoteSection, localPath);
            directionParameter.addAll(defaultParameter);
            command = createCommandWithOptions(directionParameter);
        } else if (syncDirection == SyncDirectionObject.COPY_LOCAL_TO_REMOTE) {
            Collections.addAll(directionParameter, "copy", localPath, remoteSection);
            directionParameter.addAll(defaultParameter);
            command = createCommandWithOptions(directionParameter);
        }else if (syncDirection == SyncDirectionObject.COPY_REMOTE_TO_LOCAL) {
            Collections.addAll(directionParameter, "copy", remoteSection, localPath);
            directionParameter.addAll(defaultParameter);
            command = createCommandWithOptions(directionParameter);
        }else {
            return null;
        }

        String[] env = getRcloneEnv();
        try {
            return getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "sync: error starting rclone", e);
            return null;
        }
    }

    public Process downloadFile(RemoteItem remote, FileItem downloadItem, String downloadPath) {
        String[] command;
        String remoteFilePath;
        String localFilePath;

        remoteFilePath = remote.getName() + ":";
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            remoteFilePath += getLocalRemotePathPrefix(remote, context)  + "/";
        }
        remoteFilePath += downloadItem.getPath();

        if (downloadItem.isDir()) {
            localFilePath = downloadPath + "/" + downloadItem.getName();
        } else {
            localFilePath = downloadPath;
        }

        localFilePath = encodePath(localFilePath);

        command = createCommandWithOptions("copy", remoteFilePath, localFilePath, "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log");

        String[] env = getRcloneEnv();
        try {
            return getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "downloadFile: error starting rclone", e);
            return null;
        }
    }

    public Process uploadFile(RemoteItem remote, String uploadPath, String uploadFile) {
        String remoteName = remote.getName();
        String path;
        String[] command;
        String localRemotePath;

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        File file = new File(uploadFile);
        if (file.isDirectory()) {
            int index = uploadFile.lastIndexOf('/');
            String dirName = uploadFile.substring(index + 1);
            path = (uploadPath.compareTo("//" + remoteName) == 0) ? remoteName + ":" + localRemotePath + dirName : remoteName + ":" + localRemotePath + uploadPath + "/" + dirName;
        } else {
            path = (uploadPath.compareTo("//" + remoteName) == 0) ? remoteName + ":" + localRemotePath : remoteName + ":" + localRemotePath + uploadPath;
        }

        command = createCommandWithOptions("copy", uploadFile, path, "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log");

        String[] env = getRcloneEnv();
        try {
            return getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "uploadFile: error starting rclone", e);
            return null;
        }

    }

    // Can't pass \u0000 as cmd arg - encode like rclone with U+2400
    // Ref: Appcenter #22305285
    // TODO Appcenter #170195533 - rclone serve
    @NonNull
    private String encodePath(String localFilePath) {
        if (localFilePath.indexOf('\u0000') < 0) {
            return localFilePath;
        }
        StringBuilder localPathBuilder = new StringBuilder(localFilePath.length());
        for (char c : localFilePath.toCharArray()) {
            if (c == '\u0000') {
                localPathBuilder.append('\u2400');
            } else {
                localPathBuilder.append(c);
            }

        }
        return localPathBuilder.toString();
    }

    public Process deleteItems(RemoteItem remote, FileItem deleteItem) {
        String[] command;
        String filePath;
        Process process = null;
        String localRemotePath;

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        filePath = remote.getName() + ":" + localRemotePath + deleteItem.getPath();
        if (deleteItem.isDir()) {
            command = createCommandWithOptions("purge", filePath);
        } else {
            command = createCommandWithOptions("deletefile", filePath);
        }

        String[] env = getRcloneEnv();
        try {
            process = getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "deleteItems: error starting rclone", e);
        }
        return process;
    }

    public Boolean makeDirectory(RemoteItem remote, String path) {
        String localRemotePath;

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        String newDir = remote.getName() + ":" + localRemotePath + path;
        String[] command = createCommandWithOptions("mkdir", newDir);
        String[] env = getRcloneEnv();
        try {
            Process process = getRuntimeProcess(command, env);
            process.waitFor();
            if (process.exitValue() != 0) {
                logErrorOutput(process);
                return false;
            }
        } catch (IOException | InterruptedException e) {
            FLog.e(TAG, "makeDirectory: error running rclone", e);
            return false;
        }
        return true;
    }

    public Process moveTo(RemoteItem remote, FileItem moveItem, String newLocation) {
        String remoteName = remote.getName();
        String[] command;
        String oldFilePath;
        String newFilePath;
        Process process = null;
        String localRemotePath;

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        oldFilePath = remoteName + ":" + localRemotePath + moveItem.getPath();
        newFilePath = (newLocation.compareTo("//" + remoteName) == 0) ? remoteName + ":" + localRemotePath + moveItem.getName() : remoteName + ":" + localRemotePath + newLocation + "/" + moveItem.getName();
        command = createCommandWithOptions("moveto", oldFilePath, newFilePath);
        String[] env = getRcloneEnv();
        try {
            process = getRuntimeProcess(command, env);
        } catch (IOException e) {
            FLog.e(TAG, "moveTo: error starting rclone", e);
        }

        return process;
    }

    public Boolean moveTo(RemoteItem remote, String oldFile, String newFile) {
        String remoteName = remote.getName();
        String localRemotePath;

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        String oldFilePath = remoteName + ":" + localRemotePath + oldFile;
        String newFilePath = remoteName + ":" + localRemotePath + newFile;
        String[] command = createCommandWithOptions("moveto", oldFilePath, newFilePath);
        String[] env = getRcloneEnv();
        try {
            Process process = getRuntimeProcess(command, env);
            process.waitFor();
            if (process.exitValue() != 0) {
                logErrorOutput(process);
                return false;
            }
        } catch (IOException | InterruptedException e) {
            FLog.e(TAG, "moveTo: error running rclone", e);
            return false;
        }
        return true;
    }

    public InputStream downloadToPipe(String rclonePath) throws IOException {
        String[] command = createCommandWithOptions("cat", rclonePath);
        String[] env = getRcloneEnv();
        final Process process = getRuntimeProcess(command, env);
        new Thread() {
            @Override
            public void run() {
                try {
                    process.waitFor();
                    logErrorOutput(process);
                } catch (InterruptedException e) {
                    FLog.e(TAG, "downloadToPipe: error waiting for process", e);
                }
            }
        }.start();
        return process.getInputStream();
    }

    public OutputStream uploadFromPipe(String rclonePath) throws IOException {
        String[] command = createCommandWithOptions("rcat", rclonePath, "--streaming-upload-cutoff", "500K");
        String[] env = getRcloneEnv();
        final Process process = getRuntimeProcess(command, env);
        new Thread() {
            @Override
            public void run() {
                try {
                    process.waitFor();
                    logErrorOutput(process);
                } catch (InterruptedException e) {
                    FLog.e(TAG, "uploadFromPipe: error waiting for process", e);
                }
            }
        }.start();
        return process.getOutputStream();
    }

    public boolean emptyTrashCan(String remote) {
        String[] command = createCommandWithOptions("cleanup", remote + ":");
        StringBuffer errOutput = new StringBuffer();
        Process process = null;
        String[] env = getRcloneEnv();
        try {
            process = getRuntimeProcess(command, env);
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) {
                    // Drain stdout
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            return process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (process != null) {
                process.destroy();
            }
            FLog.e(TAG, "emptyTrashCan: error running rclone", e);
            return false;
        }
    }

    public String link(RemoteItem remote, String filePath) {
        String linkPath = remote.getName() + ":";
        boolean isRawLocal = remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache());
        linkPath += isRawLocal ? getLocalRemotePathPrefix(remote, context) + "/" : "";
        if (!filePath.equals("//" + remote.getName())) {
            linkPath += filePath;
        }
        String[] command = createCommandWithOptions("link", linkPath);
        StringBuffer errOutput = new StringBuffer();
        Process process = null;
        String[] env = getRcloneEnv();

        try {
            process = getRuntimeProcess(command, env);
            Thread errDrainer = startStderrDrainer(process, errOutput);
            String firstLine;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                firstLine = reader.readLine();
                while (reader.readLine() != null) {
                    // Drain remaining stdout
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "link: exit %d: %s", process.exitValue(), errOutput.toString().trim());
                return null;
            }
            return firstLine;
        } catch (IOException | InterruptedException e) {
            if (process != null) {
                process.destroy();
            }
            FLog.e(TAG, "link: error running rclone", e);
        }
        return null;
    }

    private String calculateHash(RemoteItem remote, FileItem fileItem, String hashCommand) {
        String localRemotePath;
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias() && !remote.isCrypt() && !remote.isCache())) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/";
        } else {
            localRemotePath = "";
        }

        String remoteAndPath = remote.getName() + ":" + localRemotePath + fileItem.getPath();
        String[] command = createCommandWithOptions(hashCommand, remoteAndPath);
        String[] env = getRcloneEnv();
        StringBuffer errOutput = new StringBuffer();
        Process process = null;
        try {
            process = getRuntimeProcess(command, env);
            Thread errDrainer = startStderrDrainer(process, errOutput);
            String line;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                line = reader.readLine();
                while (reader.readLine() != null) {
                    // Drain remaining stdout
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "%s: exit %d: %s", hashCommand, process.exitValue(), errOutput.toString().trim());
                return context.getString(R.string.hash_error);
            }
            if (line == null || line.trim().isEmpty()) {
                return context.getString(R.string.hash_unsupported);
            }
            String[] split = line.trim().split("\\s+");
            if (split.length == 0 || split[0].trim().isEmpty()) {
                return context.getString(R.string.hash_unsupported);
            }
            return split[0];
        } catch (IOException | InterruptedException e) {
            if (process != null) {
                process.destroy();
            }
            FLog.e(TAG, "%s: error running rclone", e, hashCommand);
            return context.getString(R.string.hash_error);
        }
    }

    public String calculateMD5(RemoteItem remote, FileItem fileItem) {
        return calculateHash(remote, fileItem, "md5sum");
    }

    public String calculateSHA1(RemoteItem remote, FileItem fileItem) {
        return calculateHash(remote, fileItem, "sha1sum");
    }

    public String getRcloneVersion() {
        String[] command = createCommand("--version");
        ArrayList<String> result = new ArrayList<>();
        StringBuffer errOutput = new StringBuffer();
        try {
            Process process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    result.add(line);
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                FLog.e(TAG, "getRcloneVersion: exit %d: %s", process.exitValue(), errOutput.toString().trim());
                return "-1";
            }
        } catch (IOException | InterruptedException e) {
            FLog.e(TAG, "getRcloneVersion: error running rclone", e);
            return "-1";
        }

        if (result.isEmpty()) {
            return "-1";
        }
        String[] version = result.get(0).split("\\s+");
        return version.length > 1 ? version[1] : "-1";
    }

    public Process reconnectRemote(RemoteItem remoteItem) {
        String remoteName = remoteItem.getName() + ':';
        String[] command = createCommand("config", "reconnect", remoteName);

        try {
            return getRuntimeProcess(command, getRcloneEnv());
        } catch (IOException e) {
            return null;
        }
    }

    public AboutResult aboutRemote(RemoteItem remoteItem) {
        String remoteName = remoteItem.getName() + ':';
        String[] command = createCommand("about", "--json", remoteName);
        StringBuilder output = new StringBuilder();
        AboutResult stats;
        Process process;
        JSONObject aboutJSON;

        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            try(BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))){
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line);
                }
            }
            process.waitFor();
            if (0 != process.exitValue()) {
                FLog.e(TAG, "aboutRemote: rclone error, exit(%d)", process.exitValue());
                FLog.e(TAG, "aboutRemote: ", output);
                logErrorOutput(process);
                return new AboutResult();
            }

            aboutJSON = new JSONObject(output.toString());
        } catch (IOException | InterruptedException | JSONException e) {
            FLog.e(TAG, "aboutRemote: unexpected error", e);
            return new AboutResult();
        }

        try {
            stats = new AboutResult(
                    !aboutJSON.isNull("used") ? aboutJSON.getLong("used") : -1,
                    !aboutJSON.isNull("total") ? aboutJSON.getLong("total") : -1,
                    !aboutJSON.isNull("free") ? aboutJSON.getLong("free") : -1,
                    !aboutJSON.isNull("trashed") ? aboutJSON.getLong("trashed") : -1
            );
        } catch (JSONException e) {
            FLog.e(TAG, "aboutRemote: JSON format error ", e);
            return new AboutResult();
        }

        return stats;
    }

    public class AboutResult {
        private final long used;
        private final long total;
        private final long free;
        private final long trashed;
        private boolean failed;

        public AboutResult(long used, long total, long free, long trashed) {
            this.used = used;
            this.total = total;
            this.free = free;
            this.trashed = trashed;
            this.failed = false;
        }

        public AboutResult () {
            this(-1, -1, -1,  -1);
            this.failed = true;
        }

        public long getUsed() {
            return used;
        }

        public long getTotal() {
            return total;
        }

        public long getFree() {
            return free;
        }

        public long getTrashed() {
            return trashed;
        }

        public boolean hasFailed(){
            return failed;
        }
    }

    public Boolean isConfigEncrypted() {
        if (!isConfigFileCreated()) {
            return false;
        }
        String[] command = createCommand("--ask-password=false", "listremotes");
        StringBuffer errOutput = new StringBuffer();
        Process process;
        try {
            process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                while (reader.readLine() != null) {
                    // Drain stdout to avoid pipe deadlock
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
        } catch (IOException | InterruptedException e) {
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command));
            return false;
        }
        if (process.exitValue() == 0) {
            return false;
        }
        String err = errOutput.toString().toLowerCase(java.util.Locale.ROOT);
        if (err.contains("password") || err.contains("decrypt") || err.contains("encrypted")) {
            return true;
        }
        FLog.w(TAG, "isConfigEncrypted: non-zero exit (%d) without encryption marker: %s", process.exitValue(), errOutput.toString().trim());
        return false;
    }

    public Boolean decryptConfig(String password) {
        String[] command = createCommand("--ask-password=false", "config", "show");
        String[] environmentalVars = getRcloneEnv("RCLONE_CONFIG_PASS=" + password);
        Process process;
        StringBuffer errOutput = new StringBuffer();

        try {
            process = getRuntimeProcess(command, environmentalVars);
        } catch (IOException e) {
            FLog.e(TAG, "decryptConfig: error running rclone", e);
            return false;
        }

        Thread errDrainer = startStderrDrainer(process, errOutput);
        ArrayList<String> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                result.add(line);
            }
        } catch (IOException e) {
            FLog.e(TAG, "decryptConfig: error copying rclone stdout", e);
            return false;
        }

        try {
            process.waitFor();
            errDrainer.join(500);
        } catch (InterruptedException e) {
            FLog.e(TAG, "decryptConfig: error waiting for rclone", e);
            return false;
        }

        if (process.exitValue() != 0) {
            FLog.w(TAG, "decryptConfig: exit %d: %s", process.exitValue(), errOutput.toString().trim());
            return false;
        }

        String appsFileDir = context.getFilesDir().getPath();
        File file = new File(appsFileDir, "rclone.conf");
        File tempFile = new File(appsFileDir, "rclone.conf-tmp");

        try (FileOutputStream fos = new FileOutputStream(tempFile);
             OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
            for (String line2 : result) {
                writer.write(line2);
                writer.write('\n');
            }
            writer.flush();
            fos.getFD().sync();
        } catch (IOException e) {
            FLog.e(TAG, "decryptConfig: error writing decrypted config", e);
            tempFile.delete();
            return false;
        }
        try {
            replaceFileAtomically(tempFile, file);
        } catch (IOException e) {
            FLog.e(TAG, "decryptConfig: error replacing config file", e);
            return false;
        }
        ca.pkay.rcloneexplorer.security.VaultManager.syncRcloneConfToVault(context);
        return true;
    }

    public boolean isConfigFileCreated() {
        String appsFileDir = context.getFilesDir().getPath();
        String configFile = appsFileDir + "/rclone.conf";
        File file = new File(configFile);
        return file.exists();
    }

    // on all devices, look under ./Android/data/ca.pkay.rcloneexplorer/files/rclone.conf
    public Uri searchExternalConfig(){
        File[] extDir = context.getExternalFilesDirs(null);
        for(File dir : extDir){
            if (dir == null) {
                continue;
            }
            File file = new File(dir, "rclone.conf");
            if(file.exists() && isValidConfig(file.getAbsolutePath())){
                return Uri.fromFile(file);
            }
        }
        return null;
    }

    public File getFileFromZip(Uri uri, String target, File targetfile) throws IOException {
        InputStream inputStream;
        try {
            inputStream = context.getContentResolver().openInputStream(uri);
        } catch (NullPointerException e) {
            throw new IOException(e);
        }
        if (inputStream == null) {
            throw new IOException("Could not open zip stream");
        }
        try (ZipInputStream zipInputStream = new ZipInputStream(new BufferedInputStream(inputStream))) {
            ZipEntry zipEntry;
            byte[] buffer = new byte[4096];
            while ((zipEntry = zipInputStream.getNextEntry()) != null) {
                if (zipEntry.getName().equals(target)) {
                    try (FileOutputStream fileOutputStream = new FileOutputStream(targetfile)) {
                        int count;
                        while ((count = zipInputStream.read(buffer)) != -1) {
                            fileOutputStream.write(buffer, 0, count);
                        }
                        fileOutputStream.flush();
                        fileOutputStream.getFD().sync();
                    }
                    zipInputStream.closeEntry();
                    return targetfile;
                }
                zipInputStream.closeEntry();
            }
        }
        return null;
    }

    public String readDatabaseJson(Uri uri) throws Exception {
        return readTextfileFromZip(uri, "rcx.json-tmp", "rcx.json");
    }

    public String readSharedPrefs(Uri uri) throws Exception {
        return readTextfileFromZip(uri, "rcx.prefs-tmp", "rcx.prefs");
    }

    public String readTextfileFromZip(Uri uri, String tempfile, String targetfile) throws Exception {
        File temp = new File(context.getFilesDir().getPath(), tempfile);
        try {
            File extracted = getFileFromZip(uri, targetfile, temp);
            if (extracted == null) {
                throw new java.io.FileNotFoundException("Missing zip entry: " + targetfile);
            }
            char[] buffer = new char[4096];
            StringBuilder json = new StringBuilder();
            try (InputStream inputStream = new FileInputStream(extracted);
                 Reader in = new InputStreamReader(inputStream, StandardCharsets.UTF_8)) {
                for (int numRead; (numRead = in.read(buffer, 0, buffer.length)) > 0; ) {
                    json.append(buffer, 0, numRead);
                }
            }
            return json.toString();
        } finally {
            // Never leave extracted plaintext task/pref files on disk
            ca.pkay.rcloneexplorer.security.VaultCrypto.secureDelete(temp);
        }
    }

    private void replaceFileAtomically(File tempFile, File targetFile) throws IOException {
        if (tempFile.renameTo(targetFile)) {
            return;
        }
        File backupFile = new File(targetFile.getParentFile(), targetFile.getName() + ".bak");
        boolean backedUp = false;
        try {
            if (targetFile.exists()) {
                backupFile.delete();
                backedUp = targetFile.renameTo(backupFile);
            }
            if (!tempFile.renameTo(targetFile)) {
                try (InputStream in = new FileInputStream(tempFile);
                     FileOutputStream out = new FileOutputStream(targetFile)) {
                    byte[] buf = new byte[4096];
                    int len;
                    while ((len = in.read(buf)) > 0) {
                        out.write(buf, 0, len);
                    }
                    out.flush();
                    out.getFD().sync();
                }
                tempFile.delete();
            }
            if (backedUp) {
                backupFile.delete();
            }
        } catch (IOException e) {
            if (backedUp && backupFile.exists() && !targetFile.exists()) {
                backupFile.renameTo(targetFile);
            }
            throw e;
        }
    }

    public boolean copyConfigFileFromZip(Uri uri) throws Exception {
        String appsFileDir = context.getFilesDir().getPath();

        File tempFile = new File(appsFileDir, "rclone.conf-tmp");
        File configFile = new File(appsFileDir, "rclone.conf");
        File extracted = getFileFromZip(uri, "rclone.conf", tempFile);
        if (extracted == null) {
            return false;
        }

        if (isValidConfig(extracted.getAbsolutePath())) {
            replaceFileAtomically(extracted, configFile);
            ca.pkay.rcloneexplorer.security.VaultManager.syncRcloneConfToVault(context);
            return true;
        }
        extracted.delete();
        return false;
    }


    /***
     * This function replaces the config by replacing rclone.conf.
     * First a rclone.conf-tmp is created, which is then verified to be working.
     * Then the rclone.conf is beeing replaced by the temp file.
     * @param uri Uri to the new rclone file.
     * @return True if rclone.conf has been replaced, false if not.
     * @throws IOException
     */
    public boolean copyConfigFile(Uri uri) throws IOException {
        String appsFileDir = context.getFilesDir().getPath();
        File tempFile = new File(appsFileDir, "rclone.conf-tmp");
        File configFile = new File(appsFileDir, "rclone.conf");

        try (InputStream inputStream = context.getContentResolver().openInputStream(uri)) {
            if (inputStream == null) {
                throw new IOException("Could not open selected config file");
            }
            try (FileOutputStream fileOutputStream = new FileOutputStream(tempFile)) {
                byte[] buffer = new byte[4096];
                int offset;
                while ((offset = inputStream.read(buffer)) > 0) {
                    fileOutputStream.write(buffer, 0, offset);
                }
                fileOutputStream.flush();
                fileOutputStream.getFD().sync();
            }
        } catch (NullPointerException e) {
            tempFile.delete();
            throw new IOException(e);
        }

        if (isValidConfig(tempFile.getAbsolutePath())) {
            replaceFileAtomically(tempFile, configFile);
            ca.pkay.rcloneexplorer.security.VaultManager.syncRcloneConfToVault(context);
            return true;
        }
        tempFile.delete();
        return false;
    }

    public boolean isValidConfig(String path) {
        String[] command = {rclone, "-vvv", "--ask-password=false", "--config", path, "listremotes"};
        StringBuffer errOutput = new StringBuffer();
        StringBuilder stdOutput = new StringBuilder();
        try {
            Process process = getRuntimeProcess(command, getRcloneEnv());
            Thread errDrainer = startStderrDrainer(process, errOutput);
            try (BufferedReader stdOut = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = stdOut.readLine()) != null) {
                    if (stdOutput.length() < 4096) {
                        stdOutput.append(line).append('\n');
                    }
                }
            }
            process.waitFor();
            try {
                errDrainer.join(500);
            } catch (InterruptedException ignored) {
            }
            if (process.exitValue() != 0) {
                String combined = (stdOutput.toString() + "\n" + errOutput.toString()).toLowerCase(java.util.Locale.ROOT);
                // Encrypted configs exit non-zero under --ask-password=false; allow those so the user can decrypt them.
                if (combined.contains("password") || combined.contains("decrypt") || combined.contains("encrypted")) {
                    return true;
                }
                FLog.w(TAG, "isValidConfig: rejected config (exit %d): %s", process.exitValue(), errOutput.toString().trim());
                return false;
            }
        } catch (IOException | InterruptedException e) {
            return false;
        }
        return true;
    }

    public void exportConfigFile(Uri uri) throws IOException {
        File configFile = new File(rcloneConf);
        Uri config = Uri.fromFile(configFile);
        InputStream inputStream = context.getContentResolver().openInputStream(config);
        OutputStream outputStream = context.getContentResolver().openOutputStream(uri);

        if (inputStream == null || outputStream == null) {
            if (inputStream != null) {
                inputStream.close();
            }
            if (outputStream != null) {
                outputStream.close();
            }
            throw new IOException("Could not open source or destination stream for backup export");
        }
        char[] buffer = new char[4096];
        StringBuilder out = new StringBuilder();
        try (InputStream is = inputStream;
             Reader in = new InputStreamReader(is, StandardCharsets.UTF_8);
             OutputStream os = outputStream;
             ZipOutputStream zos = new ZipOutputStream(os)) {
            for (int numRead; (numRead = in.read(buffer, 0, buffer.length)) > 0; ) {
                out.append(buffer, 0, numRead);
            }
            ZipEntry zipEntry = new ZipEntry("rcx.json");
            zos.putNextEntry(zipEntry);
            zos.write(Exporter.create(this.context).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zipEntry = new ZipEntry("rcx.prefs");
            zos.putNextEntry(zipEntry);
            zos.write(SharedPreferencesBackup.export(context).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zipEntry = new ZipEntry("rclone.conf");
            zos.putNextEntry(zipEntry);
            zos.write(out.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
        } catch (org.json.JSONException e) {
            throw new IOException("Failed to serialize configuration backup", e);
        }
    }

    public boolean isCompatible() {
        if (Boolean.TRUE.equals(isCompatible)) {
            return true;
        }
        synchronized (Rclone.class) {
            if (!Boolean.TRUE.equals(isCompatible)) {
                boolean compatible = checkCompatibility();
                if (compatible) {
                    isCompatible = true;
                }
                return compatible;
            }
        }
        return true;
    }

    private boolean checkCompatibility() {
        String nativelibraryDir = context.getApplicationInfo().nativeLibraryDir;
        File nativeRcloneBinary = new File(nativelibraryDir, "librclone.so");
        if (!nativeRcloneBinary.exists()) {
            return false;
        }
        if ("-1".equals(getRcloneVersion())) {
            return false;
        }
        return true;
    }

    /**
     * Prefixes local remotes with a base path on the primary external storage.
     * @param item
     * @param context
     * @return
     */
    public static String getLocalRemotePathPrefix(RemoteItem item, Context context) {
        if (item.isPathAlias()) {
            return "";
        }
        // lower version boundary check if legacy external storage = false
        if(Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            File extDir = context.getExternalFilesDir(null);
            if(null != extDir) {
                return extDir.getAbsolutePath();
            } else {
                File internalDir = context.getFilesDir();
                File fallbackLocal = new File(internalDir, "fallback-local");
                if (!fallbackLocal.exists() && !fallbackLocal.mkdir()) {
                    throw new IllegalStateException();
                }
                return fallbackLocal.getAbsolutePath();
            }
        } else {
            return Environment.getExternalStorageDirectory().getAbsolutePath();
        }
    }

    public ArrayList<Provider> getProviders() throws JSONException {
        return getProviders(false);
    }
    public ArrayList<Provider> getProviders(boolean silent) throws JSONException {

        JSONArray remotesJSON;
        int versionCode = BuildConfig.VERSION_CODE;
        File file = new File(context.getCacheDir(), "rclone.provider."+versionCode);

        if(!file.exists()) {
            String[] command = createCommand("config", "providers");
            StringBuilder output = new StringBuilder();
            StringBuffer errOutput = new StringBuffer();
            Process process = null;

            try {
                process = getRuntimeProcess(command, getRcloneEnv());
                Thread errDrainer = startStderrDrainer(process, errOutput);
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        output.append(line);
                    }
                }

                process.waitFor();
                try {
                    errDrainer.join(500);
                } catch (InterruptedException ignored) {
                }
                if (process.exitValue() != 0) {
                    FLog.e(TAG, "getProviders: exit %d: %s", process.exitValue(), errOutput.toString().trim());
                    if (!silent && Looper.myLooper() == Looper.getMainLooper()) {
                        Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show();
                    }
                    return new ArrayList<>();
                }

                remotesJSON = new JSONArray(output.toString());
            } catch (IOException | InterruptedException | JSONException e) {
                if (process != null) {
                    process.destroy();
                }
                FLog.e(TAG, "getProviders: error retrieving providers", e);
                return new ArrayList<>();
            }

            try {
                File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
                byte[] jsonBytes = remotesJSON.toString(4).getBytes(StandardCharsets.UTF_8);
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(jsonBytes);
                    fos.flush();
                    fos.getFD().sync();
                }
                replaceFileAtomically(tmp, file);
            } catch (IOException e) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show();
                }
                FLog.e(TAG, "Could not save providers to cache!", e);
                return new ArrayList<>();
            }
        } else {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            try (FileInputStream inputstream = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int size;
                while ((size = inputstream.read(buffer)) != -1) {
                    baos.write(buffer, 0, size);
                }
            } catch (IOException e) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show();
                }
                FLog.e(TAG, "Could not read cached providers, deleting corrupt cache", e);
                file.delete();
                return new ArrayList<>();
            }

            try {
                remotesJSON = new JSONArray(new String(baos.toByteArray(), StandardCharsets.UTF_8));
            } catch (JSONException e) {
                FLog.e(TAG, "Corrupt cached providers JSON, deleting cache", e);
                file.delete();
                throw e;
            }
        }

        ArrayList<Provider> providerItems = new ArrayList<>();

        for (int i = 0; i < remotesJSON.length(); i++) {
            providerItems.add(Provider.Companion.newInstance(remotesJSON.getJSONObject(i)));
        }

        return providerItems;
    }

    public Provider getProvider(String name) throws JSONException {
        for (Provider provider : getProviders()) {
            if(provider.getName().equals(name)){
                return provider;
            }
        }
        return null;
    }

}
