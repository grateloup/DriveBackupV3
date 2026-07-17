package ratismal.drivebackup.util;

import org.bukkit.Bukkit;
import org.bukkit.World;
import ratismal.drivebackup.config.ConfigParser;
import ratismal.drivebackup.plugin.DriveBackup;

public class ServerUtil {
    /**
     * Turns the server auto save on/off
     * @param autoSave whether to save automatically
     */
    public static void setAutoSave(boolean autoSave) {
        boolean disableSavingDuringBackups = ConfigParser.getConfig().backupStorage.disableSavingDuringBackups;
        if (autoSave && !disableSavingDuringBackups) {
            return;
        }

        try {
            Bukkit.getScheduler().callSyncMethod(DriveBackup.getInstance(), () -> {
                for (World world : Bukkit.getWorlds()) {
                    if (!autoSave) {
                        world.save();
                    }
                    if (disableSavingDuringBackups) {
                        world.setAutoSave(autoSave);
                    }
                }
                return Boolean.TRUE;
            }).get();
        } catch (Exception ignored) {
        
        }
    }
}
