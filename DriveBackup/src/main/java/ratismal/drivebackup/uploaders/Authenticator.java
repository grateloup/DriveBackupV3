package ratismal.drivebackup.uploaders;

import okhttp3.FormBody;
import okhttp3.Request;
import okhttp3.Response;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;
import ratismal.drivebackup.handler.commandHandler.BasicCommands;
import ratismal.drivebackup.config.ConfigParser;
import ratismal.drivebackup.plugin.DriveBackup;
import ratismal.drivebackup.util.Logger;
import ratismal.drivebackup.util.MessageUtil;
import ratismal.drivebackup.util.NetUtil;
import ratismal.drivebackup.util.SchedulerUtil;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import static ratismal.drivebackup.config.Localization.intl;

public class Authenticator {
    /**
     * Endpoints
     */
    private static String AUTH_URL = "https://auth.drivebackupv2.com";
    private static String REQUEST_CODE_ENDPOINT = AUTH_URL + "/pin";
    private static String POLL_VERIFICATION_ENDPOINT = AUTH_URL + "/token";
    private static final String ONEDRIVE_AUTHORITY = "https://login.microsoftonline.com/%s/oauth2/v2.0";
    private static final String ONEDRIVE_SCOPE = "offline_access Files.ReadWrite";
    private static final String ONEDRIVE_VERIFICATION_URI = "https://microsoft.com/devicelogin";

    /**
     * Authenticator client secret
     */
    private static String CLIENT_SECRET = "fyKCRZRyJeHW5PzGJvQkL4dr2zRHRmwTaOutG7BBhQM=";

    private static volatile BukkitTask pollTask;
    private static final Object AUTHENTICATION_LOCK = new Object();
    private static volatile boolean authenticationInProgress;
    private static volatile AuthenticationProvider pendingProvider;

    public enum AuthenticationProvider {
        GOOGLE_DRIVE("Google Drive", "googledrive", "/GoogleDriveCredential.json", "qWd2xXC/ORzdZvUotXoWhHC0POkMNuO/xuwcKWc9s1LLodayZXvkdKimmpOQqWYS6I+qGSrYNb8UCJWMhrgDXhIWEbDvytkQTwq+uNcnfw8=", "pasQz0KvtyC7o6CrlLPSMVV9Y0RMX76cXzsAbBoCBxI="),
        ONEDRIVE("OneDrive", "onedrive", "/OneDriveCredential.json", "", ""),
        DROPBOX("Dropbox", "dropbox", "/DropboxCredential.json", "OSpqXymVUFSRnANAmj2DTA==", "4MrYNbN0I6J/fsAFeF00GQ==");

        private final String name;
        private final String id;
        private final String credStoreLocation;
        private final String clientId;
        private final String clientSecret;

        AuthenticationProvider(String name, String id, String credStoreLocation, String clientId, String clientSecret) {
            this.name = name;
            this.id = id;
            this.credStoreLocation = credStoreLocation;
            this.clientId = clientId;
            this.clientSecret = clientSecret;
        }

        public String getName() {
            return name;
        }

        public String getId() {
            return id;
        }

        public @NotNull String getCredStoreLocation() {
            return DriveBackup.getInstance().getDataFolder().getAbsolutePath() + credStoreLocation;
        }

        public String getClientId() {
            return clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }
    }

    /**
     * Attempt to authenticate a user with the specified authentication provider 
     * using the OAuth 2.0-device authorization grant flow.
     * 
     * @param provider an {@code AuthenticationProvider}
     * @param initiator user who initiated the authentication
     */
    public static void authenticateUser(final AuthenticationProvider provider, final CommandSender initiator) {
        DriveBackup plugin = DriveBackup.getInstance();
        Logger logger = (input, placeholders) -> MessageUtil.Builder().mmText(input, placeholders).to(initiator).toConsole(false).send();
        synchronized (AUTHENTICATION_LOCK) {
            if (authenticationInProgress) {
                logger.log(intl("link-provider-in-progress"), "provider",
                    pendingProvider == null ? provider.getName() : pendingProvider.getName());
                return;
            }
            authenticationInProgress = true;
            pendingProvider = provider;
        }
        plugin.getLogger().info("Starting " + provider.getName() + " device-code authentication");
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> startAuthentication(provider, initiator, logger));
    }

    private static void startAuthentication(final AuthenticationProvider provider, final CommandSender initiator, final Logger logger) {
        DriveBackup plugin = DriveBackup.getInstance();
        try {
            FormBody.Builder requestBody = new FormBody.Builder()
                .add("type", provider.getId());
            String requestEndpoint;
            String oneDriveClientId = null;
            String oneDriveTenant = null;
            if (provider == AuthenticationProvider.ONEDRIVE) {
                oneDriveClientId = getOneDriveClientId();
                oneDriveTenant = getOneDriveTenant();
                requestBody.add("client_id", oneDriveClientId);
                requestBody.add("scope", ONEDRIVE_SCOPE);
                requestEndpoint = String.format(ONEDRIVE_AUTHORITY, oneDriveTenant) + "/devicecode";
            } else {
                requestBody.add("client_secret", Obfusticate.decrypt(CLIENT_SECRET));
                requestEndpoint = REQUEST_CODE_ENDPOINT;
            }
            Request request = new Request.Builder()
                .url(requestEndpoint)
                .post(requestBody.build())
                .build();
            JSONObject parsedResponse;
            int statusCode;
            boolean successful;
            try (Response response = DriveBackup.httpClient.newCall(request).execute()) {
                String responseBody = response.body().string();
                parsedResponse = new JSONObject(responseBody);
                statusCode = response.code();
                successful = response.isSuccessful();
            }
            if (!successful && provider == AuthenticationProvider.ONEDRIVE
                    && shouldRetryOneDriveConsumers(parsedResponse, oneDriveTenant)) {
                oneDriveTenant = "consumers";
                plugin.getLogger().info("OneDrive application is personal-account only; retrying authentication with tenant consumers");
                request = new Request.Builder()
                    .url(String.format(ONEDRIVE_AUTHORITY, oneDriveTenant) + "/devicecode")
                    .post(new FormBody.Builder()
                        .add("client_id", oneDriveClientId)
                        .add("scope", ONEDRIVE_SCOPE)
                        .build())
                    .build();
                try (Response response = DriveBackup.httpClient.newCall(request).execute()) {
                    String responseBody = response.body().string();
                    parsedResponse = new JSONObject(responseBody);
                    statusCode = response.code();
                    successful = response.isSuccessful();
                }
            }
            if (!successful) {
                throw new IOException(oauthError(parsedResponse, statusCode));
            }
            String userCode = parsedResponse.getString("user_code");
            String deviceCode = parsedResponse.getString("device_code");
            String verificationUri = parsedResponse.getString("verification_uri");
            String verificationUriComplete = parsedResponse.optString("verification_uri_complete", verificationUri);
            long intervalMillis = parsedResponse.optLong("interval", 5) * 1000L;
            long expiresAtMillis = System.currentTimeMillis() + parsedResponse.optLong("expires_in", 900) * 1000L;
            String finalOneDriveClientId = oneDriveClientId;
            String finalOneDriveTenant = oneDriveTenant;
            runSync(() -> logger.log(
                    intl("link-account-code"),
                    "link-url", verificationUri,
                    "complete-url", verificationUriComplete,
                    "link-code", userCode,
                    "provider", provider.getName()));
            plugin.getLogger().info(provider.getName() + " user code: [" + userCode + "]");
            if (provider == AuthenticationProvider.ONEDRIVE) {
                plugin.getLogger().info("OneDrive verification URI from Microsoft: " + verificationUri);
                plugin.getLogger().info("OneDrive fallback verification URI: " + ONEDRIVE_VERIFICATION_URI);
            }
            BukkitTask newPollTask = plugin.getServer().getScheduler().runTaskTimerAsynchronously(
                plugin,
                new TokenPoller(provider, initiator, logger, deviceCode, userCode, intervalMillis, expiresAtMillis,
                    finalOneDriveClientId, finalOneDriveTenant),
                SchedulerUtil.sToTicks(1),
                SchedulerUtil.sToTicks(1));
            synchronized (AUTHENTICATION_LOCK) {
                pollTask = newPollTask;
            }
            plugin.getLogger().info(provider.getName() + " authorization code created. Waiting for the account sign-in at "
                + verificationUri + " (the code expires in about "
                + Math.max(1L, (expiresAtMillis - System.currentTimeMillis()) / 60000L) + " minutes)");
        } catch (Exception exception) {
            cancelPollTask();
            NetUtil.catchException(exception, AUTH_URL, logger);
            runSync(() -> logger.log(intl("link-provider-failed"), "provider", provider.getName()));
            MessageUtil.sendConsoleException(exception);
        }
    }

    private static final class TokenPoller implements Runnable {
        private final AuthenticationProvider provider;
        private final CommandSender initiator;
        private final Logger logger;
        private final String deviceCode;
        private final String userCode;
        private final long expiresAtMillis;
        private final String oneDriveClientId;
        private final String oneDriveTenant;
        private long intervalMillis;
        private long nextPollMillis;

        private TokenPoller(AuthenticationProvider provider, CommandSender initiator, Logger logger,
                String deviceCode, String userCode, long intervalMillis, long expiresAtMillis,
                String oneDriveClientId, String oneDriveTenant) {
            this.provider = provider;
            this.initiator = initiator;
            this.logger = logger;
            this.deviceCode = deviceCode;
            this.userCode = userCode;
            this.intervalMillis = intervalMillis;
            this.expiresAtMillis = expiresAtMillis;
            this.oneDriveClientId = oneDriveClientId;
            this.oneDriveTenant = oneDriveTenant;
            this.nextPollMillis = System.currentTimeMillis() + intervalMillis;
        }

        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (now < nextPollMillis) {
                return;
            }
            if (now >= expiresAtMillis) {
                fail(new IOException("The Microsoft device code expired before sign-in completed"));
                return;
            }
            nextPollMillis = now + intervalMillis;
            try {
                FormBody.Builder requestBody = new FormBody.Builder().add("device_code", deviceCode);
                String requestEndpoint;
                if (provider == AuthenticationProvider.ONEDRIVE) {
                    requestBody
                        .add("client_id", oneDriveClientId)
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
                    requestEndpoint = String.format(ONEDRIVE_AUTHORITY, oneDriveTenant) + "/token";
                } else {
                    requestBody
                        .add("user_code", userCode)
                        .add("client_secret", decryptClientSecret());
                    requestEndpoint = POLL_VERIFICATION_ENDPOINT;
                }
                Request request = new Request.Builder().url(requestEndpoint).post(requestBody.build()).build();
                JSONObject parsedResponse;
                int statusCode;
                try (Response response = DriveBackup.httpClient.newCall(request).execute()) {
                    statusCode = response.code();
                    parsedResponse = new JSONObject(response.body().string());
                }
                if (parsedResponse.has("refresh_token")) {
                    saveRefreshToken(provider, parsedResponse.getString("refresh_token"), oneDriveClientId, oneDriveTenant);
                    cancelPollTask();
                    DriveBackup.getInstance().getLogger().info(provider.getName() + " account linked successfully");
                    runSync(() -> linkSuccess(initiator, provider, logger));
                    return;
                }
                String error = provider == AuthenticationProvider.ONEDRIVE
                    ? parsedResponse.optString("error")
                    : parsedResponse.optString("msg");
                if ("authorization_pending".equals(error) || "code_not_authenticated".equals(error)) {
                    return;
                }
                if ("slow_down".equals(error)) {
                    intervalMillis += 5000L;
                    return;
                }
                throw new IOException(oauthError(parsedResponse, statusCode));
            } catch (Exception exception) {
                fail(exception);
            }
        }

        private String decryptClientSecret() throws Exception {
            return Obfusticate.decrypt(CLIENT_SECRET);
        }

        private void fail(Exception exception) {
            DriveBackup.getInstance().getLogger().warning(provider.getName()
                + " account linking failed: " + exception.getMessage());
            NetUtil.catchException(exception, provider == AuthenticationProvider.ONEDRIVE
                ? "login.microsoftonline.com" : AUTH_URL, logger);
            runSync(() -> logger.log(intl("link-provider-failed"), "provider", provider.getName()));
            MessageUtil.sendConsoleException(exception);
            cancelPollTask();
        }
    }

    public static void unauthenticateUser(final AuthenticationProvider provider, final CommandSender initiator) {
        Logger logger = (input, placeholders) -> MessageUtil.Builder().mmText(input, placeholders).to(initiator).send();
        disableBackupMethod(provider, logger);
        try {
            File credStoreFile = new File(provider.getCredStoreLocation());
            if (credStoreFile.exists()) {
                credStoreFile.delete();
            }
        } catch (Exception exception) {
            logger.log(intl("unlink-provider-failed"), "provider", provider.getName());
            MessageUtil.sendConsoleException(exception);
        }
        logger.log(intl("unlink-provider-complete"), "provider", provider.getName());
    }

    private static void cancelPollTask() {
        BukkitTask task;
        synchronized (AUTHENTICATION_LOCK) {
            task = pollTask;
            pollTask = null;
            authenticationInProgress = false;
            pendingProvider = null;
        }
        if (task != null) {
            task.cancel();
        }
    }

    private static void runSync(Runnable action) {
        DriveBackup plugin = DriveBackup.getInstance();
        plugin.getServer().getScheduler().runTask(plugin, action);
    }

    private static String oauthError(@NotNull JSONObject response, int statusCode) {
        String error = response.optString("error", response.optString("msg", "oauth_error"));
        String description = response.optString("error_description", response.optString("message", ""));
        return "OAuth HTTP " + statusCode + " - " + error + (description.isEmpty() ? "" : ": " + description);
    }

    private static boolean shouldRetryOneDriveConsumers(@NotNull JSONObject response, String tenant) {
        if ("consumers".equalsIgnoreCase(tenant)) {
            return false;
        }
        String description = response.optString("error_description", "");
        return description.contains("AADSTS9002346") || description.contains("/consumers endpoint");
    }

    @NotNull
    public static String getOneDriveClientId() throws IOException {
        String configured = ConfigParser.getConfig().backupMethods.oneDrive.clientId;
        if (configured.isEmpty()) {
            throw new IOException("onedrive.client-id is required for direct OneDrive login. "
                + "Create a Microsoft Entra public-client application with device-code flow enabled, "
                + "or disable onedrive and use rclone instead. The legacy shared client ID was disabled for security.");
        }
        String clientId = configured;
        try {
            UUID.fromString(clientId);
        } catch (Exception exception) {
            throw new IOException("onedrive.client-id must be a valid Microsoft Application (client) ID", exception);
        }
        return clientId;
    }

    @NotNull
    public static String getOneDriveTenant() throws IOException {
        String tenant = ConfigParser.getConfig().backupMethods.oneDrive.tenant;
        return validateOneDriveTenant(tenant);
    }

    @NotNull
    private static String validateOneDriveTenant(String tenant) throws IOException {
        if (tenant.isEmpty()) {
            return "common";
        }
        tenant = tenant.toLowerCase(Locale.ROOT);
        if (!tenant.matches("[a-z0-9.-]+")) {
            throw new IOException("onedrive.tenant must be common, consumers, organizations, a tenant UUID, or a verified tenant domain");
        }
        return tenant;
    }

    @NotNull
    public static String getOneDriveCredentialClientId() throws IOException {
        String stored = getCredentialValue(AuthenticationProvider.ONEDRIVE, "client_id");
        if (!stored.isEmpty()) {
            try {
                UUID.fromString(stored);
                return stored;
            } catch (IllegalArgumentException exception) {
                throw new IOException("Stored OneDrive client_id is invalid; unlink and link the account again", exception);
            }
        }
        return getOneDriveClientId();
    }

    @NotNull
    public static String getOneDriveCredentialTenant() throws IOException {
        String stored = getCredentialValue(AuthenticationProvider.ONEDRIVE, "tenant");
        return stored.isEmpty() ? getOneDriveTenant() : validateOneDriveTenant(stored);
    }

    public static void linkSuccess(CommandSender initiator, @NotNull AuthenticationProvider provider, @NotNull Logger logger) {
        logger.log(intl("link-provider-complete"), "provider", provider.getName());
        enableBackupMethod(provider, logger);
        DriveBackup.reloadLocalConfig();
        BasicCommands.sendBriefBackupList(initiator);
    }

    public static void saveRefreshToken(@NotNull AuthenticationProvider provider, String token) throws IOException {
        if (provider == AuthenticationProvider.ONEDRIVE) {
            saveRefreshToken(provider, token, getOneDriveCredentialClientId(), getOneDriveCredentialTenant());
            return;
        }
        saveRefreshToken(provider, token, null, null);
    }

    public static void saveRefreshToken(@NotNull AuthenticationProvider provider, String token,
            String oneDriveClientId, String oneDriveTenant) throws IOException {
        JSONObject jsonObject = new JSONObject();
        jsonObject.put("refresh_token", token);
        if (provider == AuthenticationProvider.ONEDRIVE) {
            jsonObject.put("client_id", oneDriveClientId);
            jsonObject.put("tenant", oneDriveTenant);
        }
        try (FileWriter file = new FileWriter(provider.getCredStoreLocation())) {
            file.write(jsonObject.toString());
        }
    }

    private static void enableBackupMethod(@NotNull AuthenticationProvider provider, Logger logger) {
        DriveBackup plugin = DriveBackup.getInstance();
        if (!plugin.getConfig().getBoolean(provider.getId() + ".enabled")) {
            logger.log("Automatically enabled " + provider.getName() + " backups");
            plugin.getConfig().set(provider.getId() + ".enabled", true);
            plugin.saveConfig();
        }
    }

    private static void disableBackupMethod(@NotNull AuthenticationProvider provider, Logger logger) {
        DriveBackup plugin = DriveBackup.getInstance();
        if (plugin.getConfig().getBoolean(provider.getId() + ".enabled")) {
            logger.log("Disabled " + provider.getName() + " backups");
            plugin.getConfig().set(provider.getId() + ".enabled", false);
            plugin.saveConfig();
        }
    }

    @NotNull
    public static String getRefreshToken(AuthenticationProvider provider) {
        return getCredentialValue(provider, "refresh_token");
    }

    @NotNull
    private static String getCredentialValue(@NotNull AuthenticationProvider provider, @NotNull String key) {
        try {
            return new JSONObject(processCredentialJsonFile(provider)).optString(key, "");
        } catch (Exception exception) {
            return "";
        }
    }

    public static boolean hasRefreshToken(AuthenticationProvider provider) {
        // what am I doing with my life?
        return !getRefreshToken(provider).isEmpty();
    }

    @NotNull
    private static String processCredentialJsonFile(@NotNull AuthenticationProvider provider) throws IOException {
        try (BufferedReader br = new BufferedReader(new FileReader(provider.getCredStoreLocation()));) {
            StringBuilder sb = new StringBuilder();
            String line = br.readLine();
            while (line != null) {
                sb.append(line);
                line = br.readLine();
            }
            return sb.toString();
        }
    }
}
