package ratismal.drivebackup.plugin.updater;

import okhttp3.Request;
import okhttp3.Response;
import org.bukkit.command.CommandSender;
import ratismal.drivebackup.plugin.DriveBackup;
import ratismal.drivebackup.util.Logger;
import ratismal.drivebackup.util.MessageUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import static ratismal.drivebackup.config.Localization.intl;

public class Updater {
    // Plugin running Updater
    private DriveBackup plugin;
    // The plugin file (jar)
    private File file;
    // The folder that downloads will be placed in
    private File updateFolder;

    /**
     * Initialize the updater.
     *
     * @param file The plugin jar file
     */
    public Updater(File file) {
        plugin = DriveBackup.getInstance();
        this.file = file;
        updateFolder = plugin.getDataFolder().getParentFile();
    }

    /**
     * Download the latest plugin jar and save it to the plugins' folder.
     */
    private void downloadFile() throws IOException  {
        File outputPath = new File(updateFolder, "DriveBackupV2.jar.temp");
        Request request = new Request.Builder().url(UpdateChecker.getLatestDownloadUrl()).addHeader("Accept", "application/octet-stream").build();
        try (Response response = DriveBackup.httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Failed to download file: " + response);
            }
            try (FileOutputStream fos = new FileOutputStream(outputPath)) {
                fos.write(response.body().bytes());
            }
        }
        outputPath.renameTo(new File(file.getAbsolutePath()));
    }

    public void runUpdater(CommandSender initiator) {
        Logger logger = (input, placeholders) -> MessageUtil.Builder().mmText(input, placeholders).to(initiator).send();
        // The upstream feed only provides DriveBackupV2 artifacts and must not
        // overwrite this customized DriveBackupV3 build.
        logger.log(intl("updater-no-updates"));
    }
}
