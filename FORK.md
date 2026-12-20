# Wholphin Perso (fork)

Fork personnel de [Wholphin](https://github.com/damontecres/Wholphin), sous licence [GPLv2](LICENSE).

## Base

Basé sur la branche stable `develop/v1.1.x` de Wholphin, compatible Jellyfin 10.10 et plus.
La branche principale de Wholphin exige Jellyfin 12 : la même fonctionnalité portée dessus est
conservée dans `feature/mes-demandes-jf12`.

## Différences avec l'app officielle

- **Flavor `custom`** : s'installe à côté de l'app officielle (`com.github.damontecres.wholphin.custom`,
  nom « Wholphin Perso »), découverte Seerr activée, mise à jour intégrée désactivée.
- **Mes demandes** : entrée du tiroir de navigation qui liste uniquement les demandes Seerr de
  l'utilisateur connecté, avec un onglet Films et un onglet Séries. Filtre : tout, disponible, en cours.
- **Mot de passe Seerr chiffré** avec l'Android Keystore au lieu d'être stocké en clair.

## Compiler

```bash
./gradlew assembleCustomRelease    # APK de release, à signer (voir ci-dessous)
./gradlew assembleCustomDebug      # APK de debug, signé avec la clé de debug
```

Les APK sont dans `app/build/outputs/apk/custom/<debug|release>/`. Sur Fire TV Stick, prendre
l'APK `armeabi-v7a` (la plupart des Fire TV fonctionnent en 32 bits, même avec un processeur
64 bits) ou l'APK universel (sans suffixe d'architecture), qui fonctionne partout.

Pour signer la release, déclarer un `signingConfig` et ajouter dans `local.properties` (non versionné)
la ligne `release.signing.config=<nom>`, comme dans le projet upstream.

## Installer sur Fire TV

Activer d'abord sur le Fire TV : Paramètres > Ma Fire TV > Options pour les développeurs >
Débogage ADB, et autoriser les applications inconnues (pour Downloader).

Par ADB (même réseau, adresse IP dans Paramètres > Ma Fire TV > À propos > Réseau) :

```bash
adb connect <ip-du-firetv>:5555
adb install -r Wholphin-custom-debug-<version>-armeabi-v7a.apk
```

Par Downloader : héberger l'APK à une URL accessible depuis le Fire TV, puis saisir l'URL dans
l'app Downloader.

Ensuite, dans l'app : se connecter à Jellyfin, puis dans les paramètres, « Intégration Seerr » :
saisir l'URL du serveur, choisir « Utilisateur Jellyfin » et les mêmes identifiants (une seule fois).
L'entrée « Mes demandes » apparaît dans le tiroir.
