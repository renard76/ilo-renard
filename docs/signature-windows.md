# Signature de code des exécutables Windows

`dist/build-windows.sh` signe l'exe natif (`iLO Renard.exe`) puis l'installateur (`iLO-Renard-Setup-<version>.exe`)
quand un certificat est fourni ; sinon les fichiers restent non signés (aucun changement de comportement).

```bash
export ILO_SIGN_PFX=/chemin/vers/certificat.pfx
export ILO_SIGN_PASSWORD_FILE=/chemin/vers/mot-de-passe.txt   # fichier lisible par vous seul
# facultatif : serveur d'horodatage RFC 3161 (défaut http://timestamp.digicert.com ; vide = aucun horodatage)
export ILO_SIGN_TIMESTAMP_URL=http://timestamp.digicert.com
dist/build-windows.sh desktop/build/libs/iLO-Renard-Desktop-<version>.jar /tmp/ilo-windows-out
```

Prérequis : `osslsigncode` (apt : `osslsigncode`). Le script vérifie après signature que le condensé signé correspond
au fichier. Le mot de passe n'est lu que depuis le fichier indiqué, jamais depuis l'environnement ni écrit dans un log.

## Obtenir un certificat

| Option | Remarques |
|---|---|
| Certificat OV (Sectigo, DigiCert, SSL.com…) | Vérification de l'identité de l'éditeur ; la réputation SmartScreen se construit avec le temps et les téléchargements. |
| Certificat EV | Réputation SmartScreen immédiate ; clé sur jeton matériel (USB) : signature à faire sur le poste qui détient le jeton. |
| Azure Trusted Signing | Service Microsoft par abonnement ; signature depuis un pipeline CI. |

Un certificat auto-signé permet seulement de tester la chaîne de signature : Windows ne lui fait pas confiance et
SmartScreen avertit toujours. Sans certificat reconnu, l'avertissement « Windows a protégé votre ordinateur » reste
affiché au premier lancement (« Informations complémentaires » puis « Exécuter quand même »).
