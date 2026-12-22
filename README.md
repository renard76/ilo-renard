# iLO Renard

Remote management client for **HP iLO 2**, **iLO 3** and **LO100** (ProLiant ML150 G6 and similar) servers:
Android app and Windows/Linux desktop app, without Java applets or a browser.

Client de gestion à distance pour serveurs **HP iLO 2**, **iLO 3** et **LO100** : application Android et application
de bureau Windows/Linux, sans applet Java ni navigateur.

- Native KVM console (video, keyboard, mouse), virtual media (ISO), power, sensors, logs, network
- Multi-server overview with temperature/health alerts, screen capture and AVI recording
- French and English interface, light/dark theme (desktop), encrypted password storage
- iLO 2: absolute mouse; LO100 / iLO 3: relative mouse with host pointer-speed calibration

## Build

```
export JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk
./gradlew :core:test :desktop:test :desktop:desktopJar          # desktop jar: desktop/build/libs/
./gradlew :app:assembleRelease                                  # Android (needs a signing key, see app/build.gradle)
```

Modules: `core` (pure Java protocols), `desktop` (Swing + FlatLaf), `app` (Android). Windows installer and Linux
packages: see `dist/`.

## Status and limits

Tested on real hardware: ProLiant ML350 G6 (iLO 2, firmware 2.33), ML110 G7 (iLO 3, firmware 1.94), ML150 G6 (LO100,
firmware 4.26). The iLO 3 mouse and the Windows installer on a real Windows system are not verified. The Windows
installer is not code-signed (see `docs/signature-windows.md`).

## Disclaimer

"HPE", "Integrated Lights-Out", "iLO" and "ProLiant" are trademarks of Hewlett Packard Enterprise Development LP.
This project is not affiliated with or endorsed by HPE. Use it only on networks and servers you are allowed to manage;
the LO100 console protocol is unencrypted.

## Licence

MIT (see `LICENSE`). Third-party components and derived code: `THIRD_PARTY_NOTICES.md`, `LICENSES/`.
