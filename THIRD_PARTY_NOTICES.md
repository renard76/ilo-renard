# Notices de composants tiers

## Firstlight — console distante et média virtuel de l'iLO 3 (`kvm/ilo3/`, `vmedia/`)

Source : https://github.com/ThatIsCraZy/Firstlight — Copyright 2026 Benjamin Dittmaier, licence Apache-2.0
(`LICENSE` et `NOTICE` du dépôt d'origine). La spécification `ILO-Wireprotokol.md` du même dépôt est sous licence MIT.

Éléments dont nous nous sommes inspirés ou que nous avons réécrits en Java à partir de la spécification et du code Go
(`internal/kvm/decoder.go`, `legacy.go`, `input.go`, `internal/vmedia/session.go`, `legacy.go`, `reply.go`) :
- `kvm/ilo3/Ilo3VideoDecoder.java` : machine à états DVC, cache de couleurs, commandes firmware (comportement
  contrôlé contre l'applet Java de l'iLO 3 et contre le décodeur Go) ;
- `kvm/ilo3/Ilo3Console.java`, `Ilo3RcInfo.java` : négociation IRC v1 (octet `0x50`, requête de 34 octets, clé de
  session masquée par `enc_key`, statuts `R W S Y Q X`), enregistrements clavier/souris/rafraîchissement ;
- `vmedia/ScsiCdTarget.java`, `Ilo3VirtualCd.java`, `Ilo3VirtualCdFactory.java` : tunnel SCSI du média virtuel (message
  d'accueil de 34 octets, en-tête de réponse de 16 octets, READ(10)/READ(12), READ CAPACITY, READ TOC, GET EVENT STATUS) ;
- tests `core/src/test/resources/ilo3/dvc-vectors.txt` : journaux produits par le décodeur Go de Firstlight (non modifié
  sauf six alignements sur l'applet listés dans `docs/protocol-ilo3.md`).

Rappel de l'avis de non-affiliation de Firstlight : « HPE », « Integrated Lights-Out », « iLO » et « ProLiant » sont des
marques de Hewlett Packard Enterprise Development LP ; ce projet n'est ni affilié ni approuvé par HPE.

## ILO2Remastered — console distante de l'iLO 2 (`kvm/dvc/`, `kvm/ilo2/`)

Source : https://github.com/deddy2101/ILO2Remastered — Copyright (c) 2026 Davide Patrone, licence MIT
(texte complet de la licence reproduit en tête de `kvm/dvc/DvcDecoder.java`).

Éléments portés en Java ou réécrits d'après `ilo2/dvc.py`, `ilo2/crypto.py`, `ilo2/console.py`, `ilo2/session.py` et
`docs/PROTOCOL.md`, puis recoupés avec l'applet de l'iLO 2 décompilée (`rc175p11.jar`) :
- `kvm/dvc/DvcDecoder.java` : machine à 48 états du codec vidéo DVC, cache LRU de 17 couleurs ;
- `kvm/ilo2/Ilo2Rc4.java` : RC4 de la console (clé dérivée par `MD5(graine ‖ clé)`, rotation des clés) ;
- `kvm/ilo2/Ilo2Console.java`, `Ilo2ConsoleSession.java`, `Ilo2ConsoleParams.java` : séquence de connexion (paramètres
  `INFO0` à `INFOD`, chaîne de connexion, déclencheur `ESC [ R`, messages clavier/souris) ;
- `core/src/test/python/dvc_reference.py` et `core/src/test/resources/dvc/` : le script importe `ilo2/dvc.py` sans le
  modifier et produit les résumés de référence du test différentiel.

L'applet HP (`com.hp.ilo2.remcons`, `com.hp.ilo2.virtdevs`) n'est pas redistribuée : elle a été décompilée uniquement
pour vérifier les comportements (aucun fichier source ni binaire HPE n'est inclus dans ce dépôt).

## ipmi-java — IPMI 2.0 du LO100 (`core/.../lo100/`)

Bibliothèque `org.metricshub:ipmi-java:2.3.00` (MetricsHub, https://github.com/metricshub/ipmi-java), licence LGPL-3.0.
Elle est utilisée telle que publiée sur Maven Central, sans modification, comme dépendance Gradle du module `core`
(`implementation`) ; son code source et son texte de licence sont disponibles à l'adresse ci-dessus. Le texte complet
de la LGPL-3.0 : https://www.gnu.org/licenses/lgpl-3.0.html.

## Composants embarqués dans les applications distribuées

- **Bouncy Castle** (`bcprov`, `bctls`, `bcutil`, 1.87) — TLS 1.0/1.1 hérité des iLO 2 et iLO 3. Licence MIT
  (« Bouncy Castle License »), Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. — https://www.bouncycastle.org/
- **FlatLaf** (3.6.1) — apparence de l'application de bureau. Licence Apache-2.0 (texte : `LICENSES/Apache-2.0.txt`),
  Copyright FormDev Software GmbH — https://www.formdev.com/flatlaf/
- **OpenJDK 17** — runtime Java embarqué dans l'installeur Windows (Eclipse Temurin 17, x64) et dans le paquet `.deb`
  (runtime créé par `jpackage` à partir d'OpenJDK 17). Licence GNU GPL version 2 avec « Classpath Exception ».
  Les textes de licence accompagnent le runtime (dossier `runtime/legal` ou `lib/runtime/legal`). Code source :
  https://github.com/adoptium/jdk17u et https://openjdk.org/ . Le runtime peut être remplacé par un autre JDK 17.

Les bibliothèques de test (JUnit, etc.) ne sont pas distribuées.
