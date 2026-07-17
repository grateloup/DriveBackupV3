# Configuration OneDrive - DriveBackupV2 1.8.4-fullserver

Le client ID Microsoft est intégré au plugin et n'apparaît pas dans
`config.yml`. Aucun `client secret` ni mot de passe Microsoft n'est demandé.

## Installation et liaison

1. Arrêtez complètement le serveur Minecraft.
2. Remplacez l'ancien JAR par `DriveBackupV2-1.8.4-FullServer.jar`.
3. Démarrez le serveur.
4. Exécutez `/drivebackup linkaccount onedrive`.
5. Ouvrez l'adresse Microsoft affichée et saisissez le code.
6. Exécutez `/drivebackup test onedrive` puis `/drivebackup backup`.

Configuration minimale :

```yaml
onedrive:
  enabled: true
  tenant: "common"
```

Utilisez `common` pour accepter les comptes personnels et professionnels. Le
fichier `OneDriveCredential.json` contient le jeton de connexion : ne le
publiez jamais.

## Sauvegarde complète

La version 3 de la configuration remplace automatiquement les anciennes
sauvegardes séparées de `world` et `plugins` par :

```yaml
backup-list:
- path: "."
  format: "Backup-server-%FORMAT.zip"
  create: true
```

Le dossier local `backups` est exclu de l'archive pour éviter une récursion.
Les fichiers du serveur se trouvent directement à la racine du ZIP.
