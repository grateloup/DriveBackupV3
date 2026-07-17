# Sauvegarder sur OneDrive avec rclone

Ce mode ne demande aucun `client-id` dans DriveBackupV2. Rclone gère lui-même
la connexion Microsoft et DriveBackupV2 lui transmet les fichiers ZIP.

## 1. Installer et connecter rclone

1. Installez rclone sur la machine qui exécute le serveur Minecraft :
   https://rclone.org/downloads/
2. Dans un terminal exécuté avec le même compte utilisateur que le serveur,
   lancez :

```text
rclone config
```

3. Choisissez `n` pour créer un remote, nommez-le `onedrive`, puis choisissez
   le stockage `Microsoft OneDrive`.
4. Laissez `client_id` et `client_secret` vides.
5. Acceptez l'ouverture du navigateur et connectez votre compte Microsoft.
6. Vérifiez la connexion :

```text
rclone lsd onedrive:
```

## 2. Configurer DriveBackupV2

Dans `plugins/DriveBackupV2/config.yml`, désactivez l'ancien uploader
OneDrive et activez rclone :

```yaml
onedrive:
  enabled: false

rclone:
  enabled: true
  executable: "rclone"
  config-file: ""
  remote: "onedrive"
  remote-save-directory: "backups"
  timeout-seconds: 3600
```

Sous Windows, si `rclone` n'est pas dans le `PATH`, utilisez son chemin complet :

```yaml
  executable: "C:/rclone/rclone.exe"
```

Si Minecraft est lancé comme service ou avec un autre utilisateur, obtenez le
chemin du fichier rclone avec `rclone config file`, puis renseignez-le :

```yaml
  config-file: "C:/Users/UTILISATEUR/AppData/Roaming/rclone/rclone.conf"
```

## 3. Tester

Redémarrez le serveur, puis exécutez :

```text
/drivebackup test rclone
/drivebackup backup
```

Le plugin utilise `rclone copyto` pour envoyer chaque sauvegarde, `rclone
lsjson` pour lire les sauvegardes distantes et `rclone deletefile` pour supprimer
les plus anciennes au-delà de `keep-count`.

Le fichier `rclone.conf` contient un jeton sensible. Ne le publiez jamais et ne
l'ajoutez pas à un rapport de diagnostic.
