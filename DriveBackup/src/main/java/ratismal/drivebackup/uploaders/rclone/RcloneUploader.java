package ratismal.drivebackup.uploaders.rclone;

import org.jetbrains.annotations.NotNull;
import org.json.JSONArray;
import org.json.JSONObject;
import ratismal.drivebackup.UploadThread.UploadLogger;
import ratismal.drivebackup.config.ConfigParser;
import ratismal.drivebackup.config.configSections.BackupMethods.RcloneBackupMethod;
import ratismal.drivebackup.uploaders.Uploader;
import ratismal.drivebackup.util.MessageUtil;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static ratismal.drivebackup.config.Localization.intl;

/**
 * Uploads backups through an independently configured rclone remote.
 * Authentication remains entirely in rclone's configuration file.
 */
public class RcloneUploader extends Uploader {
    public static final String UPLOADER_NAME = "Rclone";

    private final RcloneBackupMethod config;
    private final String remoteName;

    public RcloneUploader(UploadLogger logger, RcloneBackupMethod config) {
        super(UPLOADER_NAME, "rclone");
        this.logger = logger;
        this.config = config;
        this.remoteName = normalizeRemoteName(config.remote);
        setAuthenticated(isRemoteAvailable());
    }

    @Override
    public void test(File testFile) {
        String testPath = concatPath(normalizePath(config.remoteDirectory),
            ".drivebackup-test/" + testFile.getName());
        try {
            requireConfiguredRemote();
            runCommand("copyto", testFile.getAbsolutePath(), remoteSpec(testPath));
            runCommand("deletefile", remoteSpec(testPath));
        } catch (Exception exception) {
            logger.log(intl("rclone-command-failed"), "error", safeMessage(exception));
            MessageUtil.sendConsoleException(exception);
            setErrorOccurred(true);
        }
    }

    @Override
    public void uploadFile(File file, String location) {
        String destinationDirectory = concatPath(
            normalizePath(config.remoteDirectory), normalizePath(location));
        String destinationPath = concatPath(destinationDirectory, file.getName());
        try {
            requireConfiguredRemote();
            runCommand("copyto", file.getAbsolutePath(), remoteSpec(destinationPath));
            pruneBackups(destinationDirectory);
        } catch (Exception exception) {
            logger.log(intl("rclone-command-failed"), "error", safeMessage(exception));
            MessageUtil.sendConsoleException(exception);
            setErrorOccurred(true);
        }
    }

    @Override
    public void close() {
        // rclone is executed as a short-lived child process, so no connection remains open.
    }

    private boolean isRemoteAvailable() {
        if (config.executable.isEmpty() || remoteName.isEmpty()) {
            return false;
        }
        try {
            String remotes = runCommand("listremotes");
            for (String line : remotes.split("\\R")) {
                if ((remoteName + ":").equals(line.trim())) {
                    return true;
                }
            }
        } catch (Exception exception) {
            return false;
        }
        return false;
    }

    private void requireConfiguredRemote() throws IOException {
        if (!isAuthenticated()) {
            throw new IOException("rclone executable or remote '" + remoteName
                + "' was not found; run 'rclone config' on the Minecraft server first");
        }
    }

    private void pruneBackups(String destinationDirectory) throws IOException, InterruptedException {
        int keepCount = ConfigParser.getConfig().backupStorage.keepCount;
        if (keepCount == -1) {
            return;
        }
        String output = runCommand("lsjson", remoteSpec(destinationDirectory), "--files-only");
        JSONArray items = new JSONArray(output.isEmpty() ? "[]" : output);
        if (items.length() <= keepCount) {
            return;
        }
        List<JSONObject> files = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            if (!item.optBoolean("IsDir", false)) {
                files.add(item);
            }
        }
        files.sort(Comparator.comparing(item -> item.optString("ModTime", "")));
        int deleteCount = files.size() - keepCount;
        if (deleteCount <= 0) {
            return;
        }
        logger.info(
            intl("backup-method-limit-reached"),
            "file-count", String.valueOf(files.size()),
            "upload-method", getName(),
            "file-limit", String.valueOf(keepCount));
        for (int i = 0; i < deleteCount; i++) {
            String path = files.get(i).optString("Path", files.get(i).optString("Name"));
            runCommand("deletefile", remoteSpec(concatPath(destinationDirectory, normalizePath(path))));
        }
    }

    @NotNull
    private String runCommand(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(config.executable);
        for (String argument : arguments) {
            command.add(argument);
        }
        if (!config.configFile.isEmpty()) {
            command.add("--config");
            command.add(config.configFile);
        }
        command.add("--log-level");
        command.add("ERROR");

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder output = new StringBuilder();
        Thread outputReader = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (output.length() > 0) {
                        output.append('\n');
                    }
                    output.append(line);
                }
            } catch (IOException ignored) {
                // The process exit status below remains the source of truth.
            }
        }, "DriveBackupV3-rclone-output");
        outputReader.setDaemon(true);
        outputReader.start();

        if (!process.waitFor(config.timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            outputReader.join(1000L);
            throw new IOException("rclone timed out after " + config.timeoutSeconds + " seconds");
        }
        outputReader.join(1000L);
        if (process.exitValue() != 0) {
            throw new IOException("rclone exited with code " + process.exitValue() + ": "
                + truncate(output.toString(), 2000));
        }
        return output.toString().trim();
    }

    @NotNull
    private String remoteSpec(String path) {
        return remoteName + ":" + normalizePath(path);
    }

    @NotNull
    private static String normalizeRemoteName(String remote) {
        String normalized = remote == null ? "" : remote.trim();
        while (normalized.endsWith(":")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    @NotNull
    private static String normalizePath(String path) {
        StringBuilder normalized = new StringBuilder();
        if (path != null) {
            for (String part : path.split("[/\\\\]")) {
                if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                    continue;
                }
                if (normalized.length() > 0) {
                    normalized.append('/');
                }
                normalized.append(part);
            }
        }
        return normalized.toString();
    }

    @NotNull
    private static String concatPath(String left, String right) {
        String normalizedLeft = normalizePath(left);
        String normalizedRight = normalizePath(right);
        if (normalizedLeft.isEmpty()) {
            return normalizedRight;
        }
        if (normalizedRight.isEmpty()) {
            return normalizedLeft;
        }
        return normalizedLeft + "/" + normalizedRight;
    }

    @NotNull
    private static String safeMessage(Exception exception) {
        return truncate(exception.getMessage() == null ? exception.getClass().getSimpleName()
            : exception.getMessage(), 500);
    }

    @NotNull
    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
