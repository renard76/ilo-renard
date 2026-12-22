# iLO Renard

[Français](#français) · [English](#english)

---

## Français

Client de gestion à distance pour les vieux serveurs **HP ProLiant avec iLO 2, iLO 3 ou LO100** (par exemple ML350 G6,
ML110 G7, ML150 G6) : application **Android** et application de bureau **Windows / Linux**, sans applet Java ni
navigateur.

### Fonctions

- Console distante native (vidéo, clavier, souris), média virtuel (image ISO), alimentation, capteurs et santé,
  journaux, réseau, ordre de démarrage, explorateur RIBCL
- Vue multi-serveurs avec alertes de température et de santé, capture d'écran et enregistrement vidéo (AVI)
- Interface en français et en anglais, thème clair/sombre (bureau), mots de passe enregistrés chiffrés
- Souris : absolue sur iLO 2 ; relative sur LO100 et iLO 3, avec calibrage de la vitesse du pointeur de l'hôte

### Téléchargement

Les fichiers sont dans la page [Releases](https://github.com/renard76/ilo-renard/releases) :

| Plateforme | Fichier | Installation |
|---|---|---|
| Android | `iLO-Renard-x.y.z.apk` | Autoriser l'installation d'applications de cette source |
| Windows | `iLO-Renard-Setup-x.y.z.exe` | Installation sans droits administrateur. L'exe n'est **pas signé** : SmartScreen affiche un avertissement |
| Linux (Debian, Ubuntu) | `ilo-renard_x.y.z-1_amd64.deb` | `sudo apt install ./ilo-renard_x.y.z-1_amd64.deb` |

Vérifier un téléchargement : `sha256sum -c iLO-Renard-x.y.z-SHA256SUMS.txt`.

### Compiler

```
export JAVA_HOME=/chemin/vers/jdk-17 ANDROID_HOME=/chemin/vers/android-sdk
./gradlew :core:test :desktop:test :desktop:desktopJar   # jar du bureau : desktop/build/libs/
./gradlew :app:assembleRelease                           # Android (clé de signature requise, voir app/build.gradle)
```

Modules : `core` (protocoles, Java pur), `desktop` (Swing + FlatLaf), `app` (Android). Installeur Windows et paquets
Linux : voir `dist/`.

### État et limites

Testé sur du vrai matériel : ProLiant ML350 G6 (iLO 2, firmware 2.33), ML110 G7 (iLO 3, firmware 1.94), ML150 G6 (LO100,
firmware 4.26). **Non vérifiés** : la souris de l'iLO 3, l'installeur Windows sur un vrai Windows. L'installeur
Windows n'est pas signé (voir `docs/signature-windows.md`).

### Sécurité

Les iLO 2 et iLO 3 n'acceptent que d'anciennes versions de TLS (TLS 1.0 / 1.1, RC4 ou 3DES) : l'application les utilise
pour pouvoir se connecter, avec épinglage de l'empreinte du certificat à la première connexion. La console du LO100
n'est **pas chiffrée**. N'utilisez ces serveurs que sur un réseau de gestion isolé.

### Avertissement

« HPE », « Integrated Lights-Out », « iLO » et « ProLiant » sont des marques de Hewlett Packard Enterprise Development
LP. Ce projet n'est ni affilié à HPE ni approuvé par HPE. N'utilisez cet outil que sur des serveurs et des réseaux que
vous avez le droit de gérer.

### Licence

MIT (voir `LICENSE`). Composants tiers et code dérivé : `THIRD_PARTY_NOTICES.md` et `LICENSES/`.

---

## English

Remote management client for old **HP ProLiant servers with iLO 2, iLO 3 or LO100** (for example ML350 G6, ML110 G7,
ML150 G6): an **Android** app and a **Windows / Linux** desktop app, with no Java applet and no browser needed.

### Features

- Native remote console (video, keyboard, mouse), virtual media (ISO image), power, sensors and health, logs, network,
  boot order, RIBCL explorer
- Multi-server overview with temperature and health alerts, screen capture and video recording (AVI)
- French and English interface, light/dark theme (desktop), encrypted password storage
- Mouse: absolute on iLO 2; relative on LO100 and iLO 3, with host pointer-speed calibration

### Download

Files are on the [Releases](https://github.com/renard76/ilo-renard/releases) page:

| Platform | File | Installation |
|---|---|---|
| Android | `iLO-Renard-x.y.z.apk` | Allow installing apps from this source |
| Windows | `iLO-Renard-Setup-x.y.z.exe` | Per-user install, no administrator rights. The exe is **not code-signed**: SmartScreen shows a warning |
| Linux (Debian, Ubuntu) | `ilo-renard_x.y.z-1_amd64.deb` | `sudo apt install ./ilo-renard_x.y.z-1_amd64.deb` |

Check a download: `sha256sum -c iLO-Renard-x.y.z-SHA256SUMS.txt`.

### Build

```
export JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk
./gradlew :core:test :desktop:test :desktop:desktopJar   # desktop jar: desktop/build/libs/
./gradlew :app:assembleRelease                           # Android (signing key required, see app/build.gradle)
```

Modules: `core` (protocols, pure Java), `desktop` (Swing + FlatLaf), `app` (Android). Windows installer and Linux
packages: see `dist/`.

### Status and limits

Tested on real hardware: ProLiant ML350 G6 (iLO 2, firmware 2.33), ML110 G7 (iLO 3, firmware 1.94), ML150 G6 (LO100,
firmware 4.26). **Not verified**: the iLO 3 mouse, and the Windows installer on a real Windows system. The Windows
installer is not code-signed (see `docs/signature-windows.md`).

### Security

iLO 2 and iLO 3 only accept old TLS versions (TLS 1.0 / 1.1, RC4 or 3DES): the app uses them in order to connect,
pinning the certificate fingerprint on first connection. The LO100 console is **not encrypted**. Only use these servers
on an isolated management network.

### Disclaimer

"HPE", "Integrated Lights-Out", "iLO" and "ProLiant" are trademarks of Hewlett Packard Enterprise Development LP. This
project is not affiliated with or endorsed by HPE. Only use this tool on servers and networks you are allowed to manage.

### Licence

MIT (see `LICENSE`). Third-party components and derived code: `THIRD_PARTY_NOTICES.md` and `LICENSES/`.
