# Restaurer une sauvegarde complète

Chaque fichier `Backup-server-....zip` contient la racine complète du serveur :
les mondes, les plugins, leurs configurations, `server.properties`, les listes
de joueurs et les autres fichiers accessibles pendant la sauvegarde.

## Restauration

1. Arrêtez complètement le serveur Minecraft.
2. Conservez une copie du serveur actuel au cas où.
3. Videz le dossier du serveur, sauf si votre hébergeur propose directement
   une fonction **Importer un serveur**.
4. Extrayez le contenu du ZIP directement dans la racine du serveur.
5. Vérifiez que `server.properties`, `plugins/` et les dossiers `world.../`
   sont directement visibles dans cette racine.
6. Redémarrez le serveur.

Le dossier `backups` n'est volontairement pas inclus dans les ZIP. Les fichiers
verrouillés par le système peuvent être ignorés avec un avertissement dans la
console ; les données essentielles des mondes sont enregistrées après la mise
en pause temporaire de l'auto-save par le plugin.
