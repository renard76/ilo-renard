# Protocole de la console distante HP iLO 2 (et média virtuel)

Réimplémentation native, sans Java, de l'applet « Remote Console » de l'iLO 2. Implémentation :
`core/src/main/java/eu/lerenard/ilo/core/kvm/ilo2/` (connexion, RC4, clavier) et `.../kvm/dvc/DvcDecoder.java`
(codec vidéo).

**Légende des preuves.** Chaque affirmation porte l'une de ces marques ; sans marque ou avec `unverified`, elle
n'est pas prouvée.

| Marque | Sens |
|---|---|
| **[live]** | observé sur le serveur de test réel : iLO 2 de `192.168.1.155`, ProLiant ML350 G6, firmware 2.33 (20 mars 2018), avec notre propre client et une capture `tcpdump` du port 23 |
| **[jar]** | lu dans le code décompilé (CFR 0.152) de `rc175p11.jar` (60 220 octets, classes du 2016-10-04, bannière `Version 20050808154652`) ou de `vtd191p09.jar` (127 178 octets), téléchargés depuis l'iLO du test |
| **[py]** | décrit et implémenté par ILO2Remastered (MIT, `ilo2/*.py`, `docs/PROTOCOL.md`) ; recoupé avec [jar] sauf mention |
| **[test]** | couvert par un test automatique du dépôt |
| `unverified` | non prouvé |

Le jar de l'applet console est `rc175p11.jar` (balise `<APPLET ARCHIVE=rc175p11.jar>`) **[live]** : identique au nom
cité par ILO2Remastered pour le firmware 2.22, donc inchangé en 2.33.

## 1. Séquence complète

1. Connexion web (HTTPS, TLS 1.0, `TLS_RSA_WITH_AES_128_CBC_SHA`, fractionnement 1/n-1 désactivé) : `GET /` →
   `sessionkey="<40 car.>"`, `sessionindex="<hex>"` ; cookie `hp-iLO-Login=<index>:<b64 user>:<b64 mdp>:<clé>` sur
   `GET /index.htm` → `Set-Cookie: hp-iLO-Session=…` **[live]**. Implémentation : `web/Ilo2Web`.
2. `GET /drc2fram.htm?restart=1` avec le cookie de session **[live]** : renvoie les paramètres de l'applet (§2) et
   arme l'écoute KVM du port `INFO6` (23) pour quelques secondes **[py]** (`unverified` : durée exacte ; la connexion
   immédiate qui suit réussit **[live]**).
3. TCP vers `host:INFO6` immédiatement après. Refus de connexion → toute la séquence (1 à 3) est rejouée, jusqu'à
   3 fois, avec une pause de 1,5 s **[test]** (`Ilo2ConsoleFakeServerTest.retriesWholeSequenceWhenPortIsRefused`).
4. Envoi de la chaîne de connexion (§3).
5. Réception : négociation Telnet, quelques octets chiffrés, puis le déclencheur `ESC [ R` (§4). Le déclencheur arrive
   environ 0,78 s après l'envoi de la chaîne de connexion **[live]** (capture du port 23).
6. À partir de l'octet suivant le déclencheur : flux vidéo DVC (§6), déchiffré par RC4 (§5).
7. En parallèle : envois clavier, souris, rafraîchissement et maintien de session (§7).
8. Fin : fermeture de la socket, puis `GET /logout.htm` **[live]** (le journal iLO 2 affiche « Remote console started
   by… », « Remote console session stopped by… », « Browser logout… » **[live]**).

La session web reste ouverte pendant toute la console (comme dans un navigateur) ; l'iLO 2 n'en tolère que très peu
à la fois : `close()` fait toujours le logout.

## 2. Paramètres de l'applet (`/drc2fram.htm?restart=1`)

La page définit des variables JavaScript (`info0="…";`) recopiées dans des balises `<PARAM NAME="INFOx">` **[live]**.

| Variable | Contenu | Preuve |
|---|---|---|
| `info0` | ticket de connexion, Base64 standard ; l'octet décodé `0x3A` (`:`) est rétabli en `0x0D` (CR). Décodé : `0x<index hex>` CR `<32 car. hex>` | **[live]** + **[jar]** `remcons.base64_decode` |
| `info1` | présent ou absent ; seule la présence compte (valeur observée : 16 car., sans usage connu) | **[jar]** `init_params` |
| `info6` | port KVM : `23` | **[live]** |
| `info7` | délai d'inactivité de session en minutes (`30`) | **[jar]**, valeur **[live]** |
| `infoa` | `1` : flux chiffré RC4 | **[live]** |
| `infob` | 32 car. hex = graine RC4 du sens **serveur → client** | **[jar]** (`session_decrypt_key`) |
| `infoc` | 32 car. hex = graine RC4 du sens **client → serveur** | **[jar]** (`session_encrypt_key`) |
| `infod` | indice de clé, décimal | **[jar]** |
| `infom` / `infomm` | mode souris (`0` relatif) / souris haute performance | **[jar]** ; seule la souris relative est implémentée |
| `infon` / `infoo` | Terminal Services (type/port RDP) | **[jar]**, hors périmètre |
| `infomp`, `infoscp` | valeurs `9300`, `17990` ; rôle `unverified` | **[live]** |
| `rcseize_rcinuse` | `1` quand un autre client occupe la console : alors `infoa/b/c/d` sont absents | **[live]** (page d'occupation) ; absent de la page tant que la console est libre **[live]** |

`INFOB`, `INFOC` et le ticket sont des secrets de session : jamais journalisés, jamais enregistrés dans le dépôt.

## 3. Chaîne de connexion (client → serveur)

Construction **[jar]** (`remcons.init_params` / `cim.connect`) :

```
login = decode(INFO0) + CR                       // CR final ajouté ; ':' décodés → CR
si INFO1 est présent : login = ESC "[4" + login
login = ESC "[7" ESC "[9" + login
```

Si `INFOA = 1` (cas réel **[live]**), le premier envoi est :

```
FF C0 | indice(4 octets, big-endian) | RC4_chiffre(login)
```

`FF C0` et l'indice partent **en clair** ; le flux RC4 client → serveur commence au premier octet de `login` et se
poursuit sans interruption pour tout ce qui est envoyé ensuite **[jar]** (`cim.transmit`, état `sending_encrypt_command`).
Sans chiffrement : `login` brut, sans en-tête.

**[live]** : le premier segment client fait 52 octets = 6 (en-tête) + 46 (`ESC [ 7 ESC [ 9 ESC [ 4` = 9, ticket
`0x1` CR + 32 hexa + CR = 37), conforme à la construction.

## 4. Phase Telnet et déclencheur (serveur → client)

**[live]** (capture du port 23, serveur allumé) : après la chaîne de connexion, l'iLO envoie

1. 15 octets de négociation Telnet : `FF FB 00 FF FD 00 FF FB 01 FF FB 03 FF FD 03` (WILL/DO BINARY, WILL ECHO,
   WILL/DO SGA) ;
2. `FF C0` ;
3. 65 octets d'allure aléatoire (en deux segments de 13 et 52 octets) ; contenu `unverified` (l'applet les ignore) ;
4. `1B 5B 52` (`ESC [ R`) : début du flux vidéo chiffré (`ESC [ r` = flux vidéo non chiffré).

L'applet (`telnet.run`) parcourt les octets un par un en machine à trois états (hors mode DVC) : `ESC` → état 1 ;
`[` en état 1 → état 2 ; `R`/`r` en état 2 → mode DVC (chiffré/clair) ; tout autre octet → état 0. Aucun octet n'est
déchiffré avant le déclencheur **[jar]**. Ce balayage est dans `Ilo2ConsoleSession.process`.

## 5. Chiffrement RC4

Classe `RC4` + `VMD5` de l'applet **[jar]** ; `VMD5` est un MD5 standard **[py]**. La clé effective n'est pas la graine :

```
clé₀ = 16 octets à zéro
clé  = MD5(graine ‖ clé)                      // 16 octets
S    = permutation RC4 standard, clé = clé[i mod 16]   (KSA)
i = j = 0 ; octet suivant = PRGA standard
```

Deux instances indépendantes : `INFOC` (émission) et `INFOB` (réception) ; chacune est un flux unique pour toute la
connexion (pas d'IV par message). **Rotation** : la commande firmware 9 (§6.4) fait `clé = MD5(graine ‖ clé)` puis
refait le KSA et remet `i = j = 0`, **sur les deux instances** (`cim.change_key` : émission, puis `telnet.change_key` :
réception) **[jar]**. Vecteurs de test (graine `00 01 … 0f`) produits par `ilo2/crypto.py` : `Ilo2Rc4Test` **[test]**.

Preuve sur matériel : le déchiffrement RC4 (graine `INFOB`) du flux reçu après `ESC [ R` donne un flux DVC valide
(remise à zéro, mode, statut) **[live]**, et la chaîne de connexion chiffrée est acceptée (sinon pas de déclencheur).

## 6. Codec vidéo DVC

Portage : `kvm/dvc/DvcDecoder.java`, indépendant du transport (octets déjà déchiffrés), mêmes noms d'états que
l'applet (`cim.process_bits`, 48 états) **[jar]** et que `ilo2/dvc.py` **[py]**.

### 6.1 Bits
Un accumulateur reçoit les octets (bits de poids faible d'abord). `get_bits(n)` lit `n` bits puis les **inverse** (table
de renversement) pour les présenter comme un champ de poids fort d'abord. Un octet est compté dans `zero_count` par ses
zéros de queue (`right`) et, s'il est non nul, `zero_count` repart de ses zéros de tête (`left`) ; plus de 30 zéros
consécutifs forcent l'état `HUNT` (marqueur de resynchronisation). Sortie de `HUNT` : un bit à 1, ce qui **vide** le
reste de l'accumulateur.

### 6.2 États
Chaque état lit `BITS_TO_READ[état]` bits ; la valeur choisit `NEXT_0`/`NEXT_1`. Tables reprises telles quelles
(`DvcDecoder`) ; groupes : pixels via cache LRU de 17 couleurs (`PIXLRU0/1`, `PIXCODE1-4`, `PIXGREY`, `PIXRGBR/G/B`,
conversion RGB444 → RGB888 par `n × 17`), répétitions (`PIXRPT*`, `PIXDUP`), répétitions de blocs (`BLKRPT*`,
`BLKDUP`), positionnement (`MOVEXY0/1`, `MOVESHORTX`, `MOVELONGX`), mode (`MODE0` largeur en blocs, `MODE1` hauteur en
blocs, `MODE2` lignes supplémentaires 0 à 15), firmware (`FIRMWARE`, `CORP`, `PRINT0/1`), erreur (`LATCHED`, `HUNT`,
`TIMEOUT`, `EXIT`). Écran : `largeur = W × 16`, `hauteur = H × 16 + C`. `W = 0` ou `H+C = 0` : **pas de signal vidéo**.
Blocs de 16×16 pixels livrés par `onBlock(x, y, 16, 16, argb[256])` (alpha `0xFF`), à rogner aux dimensions de l'écran
(`FrameBuffer`).

### 6.3 Écarts entre sources, tranchés
* `video_detected` vaut **faux** au démarrage dans l'applet (champ statique non initialisé) ; le module Python le met à
  vrai. Le décodeur suit l'applet : pas de bloc avant le premier `MODE2` valide.
* L'applet modifie `next_1[31]` (variable statique partagée) quand le cache change ; le portage Java en a une copie
  par instance. `dvc_pixcode` vaut `LATCHED` au départ (module Python ; l'applet : 0, cas qui n'arrive pas dans un flux
  valide car le premier pixel fixe `dvc_pixcode`).
* Les paramètres de commande firmware sont bornés à 256 dans le Python ; le Java ne retient que `cmd_p_buff[0]`, le
  seul lu par l'applet.
* Statut « 6 » (machine bloquée dans un état) → `LATCHED` + demande de rafraîchissement : identique.

### 6.4 Commandes firmware (`CORP`, octet `cmd_last`)
`1` fin gracieuse (`EXIT` → `LATCHED` + rafraîchissement) ; `2` message texte (`PRINT0` canal, `PRINT1` caractères
jusqu'à 0 : canaux 1 et 2 → statuts de champ `"3"` et `"4"`, canal 4 → statut `"text"`, canal 3 → journal) ;
`3` cadence (statut `"framerate"`) ; `4`, `5` sans effet ; `6` « Video suspended » (statut `"text"`) ; `7`, `8`
lancement/arrêt Terminal Services (ignorés) ; `9` rotation des clés RC4 (§5) après avoir jeté les bits restants de
l'octet ; `10` **prise de contrôle** : un autre client a pris la console (`onSeized`, fermeture).

### 6.5 Preuves du décodeur
* **[test] différentiel** (`DvcDifferentialTest`) : 500 flux pseudo-aléatoires reproductibles (SplitMix64, graine fixe,
  longueurs 64 à 20 000, six familles dont des remises à zéro et des en-têtes de mode valides), plus 40 flux guidés
  (oracle Python, insertion de commandes valides : mode, répétitions de blocs, impression, cadence, suspension, rotation
  de clé, prise de contrôle, blocs unis complets). Pour chacun, la suite d'événements (taille, blocs avec CRC32 des
  pixels, statuts, rafraîchissements, rotations de clé, prise de contrôle) est identique à celle du module Python de
  ILO2Remastered ; résumés dans `core/src/test/resources/dvc/`, régénérables par
  `core/src/test/python/dvc_reference.py`. Un autre test vérifie que ces flux visitent les 48 états.
* **[live]** : un vrai flux DVC déchiffré (85 octets, hôte allumé mais l'iLO annonce « No Video ») est enregistré
  (`real-ilo2-novideo.txt`) et donne la même suite d'événements en Java et en Python : remise à zéro, mode 0×0 →
  `status text=No Video`, ligne d'état vide (canal 2 → champ `"4"`), répétée environ toutes les 24 s et à chaque
  demande de rafraîchissement.
* **Pas de preuve sur une vraie image** : sur le serveur de test, l'iLO annonce « No Video » (voir §10) ; aucun bloc
  réel n'a donc été reçu. `unverified` : rendu d'une image réelle.

## 7. Messages client → serveur

Tous passent par le RC4 d'émission (§5). Format **[jar]** (`cim`), confirmé **[live]** pour la longueur des messages
souris (capture : 4 octets par déplacement) :

| Action | Octets |
|---|---|
| Rafraîchir l'écran | `ESC [ ~` |
| Maintien de session (activité récente) | `ESC [ (` |
| Maintien de session (auto-alive) | `ESC [ &` |
| Ctrl+Alt+Suppr | `ESC [ 2 ESC [ 0x7F` |
| Souris relative | `FF D0 dx dy` (octets signés ; l'implémentation découpe en pas de ±127) |
| Bouton enfoncé / relâché | `FF D1 b` / `FF D2 b` ; clic : `FF D3 b n` |
| Mode souris haute performance | `FF D5 (1|2)` (non implémenté) |
| Texte / touches | voir §7.1 |

Codes de bouton : gauche `4`, milieu `2`, droit `1` (`MouseSync`) ; `ConsoleSession` : 1 gauche, 2 droit, 3 milieu.

Maintien de session : toutes les 30 s l'applet envoie `ESC [ (` s'il y a eu de l'activité, sinon `ESC [ &`
(`remcons.timeout`) **[jar]** ; implémenté de même (`ilo2-console-keepalive`). Une session inactive est fermée par
l'iLO après `INFO7` minutes `unverified`.

### 7.1 Clavier
L'iLO 2 n'utilise pas de codes de touches : l'applet envoie des **caractères** (disposition US, table de locale
identité) et des séquences d'échappement. `Ilo2Keyboard` traduit les usages HID **[jar]**, **[test]** :

* Caractères imprimables : ASCII (Maj → caractère majuscule/symbole US). Ctrl + lettre → caractère de contrôle
  (`c & 0x1F`). Alt + caractère → `ESC [ 1` + caractère.
* Priorité des modificateurs comme dans l'applet : Maj (1) > Ctrl (2) > Alt (3). Pour les touches spéciales le
  préfixe est `ESC [ 3` (Maj), `ESC [ 2` (Ctrl), `ESC [ 1` (Alt).
* Entrée : `CR`, Maj `ESC [ 3 CR`, Ctrl `LF`, Alt `ESC [ 1 CR`. Retour arrière : `BS`, Maj `ESC [ 3 BS`, Ctrl
  `DEL`, Alt `ESC [ 1 BS`. Tab, Échap : `HT`, `ESC` (avec préfixe de modificateur). Suppr : `DEL` (0x7F).
* Flèches `ESC [ A/B/C/D` (haut, bas, droite, gauche), Origine `ESC [ H`, Fin `ESC [ F`, Page préc. `ESC [ I`, Page
  suiv. `ESC [ G`, Inser `ESC [ L` (avec préfixe de modificateur).
* F1 à F12 : `ESC [` + une lettre selon le niveau (aucun / Maj / Ctrl / Alt) : F1 `M Y k w`, F2 `N Z l x`, F3
  `O a m y`, F4 `P b n z`, F5 `Q c o @`, F6 `R d p [`, F7 `S e q \`, F8 `T f r ]`, F9 `U g s ^`, F10 `V h t _`,
  F11 `W i u \``, F12 `X j v '`.
* Aucun message de relâchement (l'applet n'en émet que pour des touches de claviers asiatiques) : les modificateurs
  seuls n'envoient **rien** ; ils s'appliquent à la touche suivante. Touches sans équivalent (Verr. maj., Impr. écran,
  Pause, touche Windows) : ignorées. `typeText` envoie l'ASCII (LF → CR) et ignore le reste ; les dispositions non US
  de l'applet (`LocaleTranslator`) ne sont pas reprises.

## 8. Console occupée et prise de contrôle

* Console déjà utilisée : `drc2fram.htm?restart=1` renvoie une page d'occupation (15 Ko, « The Remote Console is
  unavailable, it is already in use by a different client ») avec `rcseize_rcinuse=1`, `rcseize_pending=0`,
  `rcseize_timeout=0`, `index_rcseize=1`, sans `infoa/b/c/d` **[live]** (relevée pendant qu'une console du test était
  ouverte ; la console déjà ouverte n'a pas été interrompue par cette lecture). `Ilo2Console` lève
  `ConsoleBusyException(canShare = false)` **[test]** ; l'iLO 2 n'offre pas de partage.
* Prise de contrôle **par le client** (`ConsoleMode.SEIZE`) : la page d'occupation affiche le bouton « Acquire » seulement
  si `index_rcseize == 0` (prise de contrôle autorisée dans la configuration de l'iLO), actif après `rcseize_timeout`
  secondes ; il demande confirmation puis charge **`/seizepg.htm`** (« peut durer 30 secondes ou plus ») **[live]**
  (code JavaScript de la page, lu ; le bouton n'a pas été actionné : pas d'expulsion d'un client sur le serveur de
  test). Implémenté ainsi : attente `rcseize_timeout`, `GET /seizepg.htm`, puis relecture de la page console toutes
  les 3 s (25 fois au plus) jusqu'à `rcseize_rcinuse != 1` **[test]** avec un faux iLO. Réponse réelle de
  `/seizepg.htm` : `unverified`. Si `index_rcseize != 0` (cas du serveur de test) : `ConsoleBusyException`.
* Prise de contrôle **subie** : commande firmware 10 → `onSeized()` puis `onClosed("Console prise par un autre client")`
  et logout web **[test]**.

## 9. Média virtuel iLO 2

Applet distinct : page `/vtd028.htm` (ouverte par l'onglet « Virtual Media » de `header.htm`, `startVirtualMedia()`),
`ARCHIVE=vtd191p09.jar`, classe `com.hp.ilo2.virtdevs.virtdevs` **[live]**. Paramètres : `INFO0` = 32 car. hex (graine
`pre`), `INFO1` = port TCP (`17988`), `INFO2` = configuration USB (`composite`), `INFO3` = nom du serveur **[live]**.
`Ilo2VirtualCdFactory` ouvre la page après connexion web, monte les ISO en lecture seule et ferme la session web au
démontage ou en cas d'échec. Le protocole est décrit d'après l'applet **[jar]** et le montage est exercé en boucle
locale par `Ilo2VirtualCdFactoryTest` ; aucun montage n'a été testé sur le ML350 G6 (`unverified` sur matériel).

* **Connexion** : TCP vers `host:INFO1`. Message d'accueil de 18 octets :
  `10 | périphérique | MD5(pre ‖ clé)[16]`, où `clé` vaut 16 zéros à la première connexion puis le dernier condensé ;
  `périphérique` = 1 disquette, 2 CD-ROM, 3 clé USB (disquette de plus de 0x2D0000 octets) ; bit `0x80` si la source
  est un fichier image et non un lecteur réel.
* **Réponse** de 4 octets : `20 00 vMin vMaj` = succès ; sinon premier octet = erreur : `33` autre client VM
  connecté, `34` identifiants invalides (l'applet recharge `vtdframe.htm` pour relire `info0="…"` : nouvelle graine),
  `35` iLO sans licence média virtuel, `37` périphérique non configuré comme disquette (changer la configuration par
  `GET /modusb.cgi?usb=<config>`).
  Le client renvoie les refus sans réessayer et sans modifier la configuration USB.
* **Échanges** : l'iLO envoie des requêtes de 12 octets (CDB SCSI) ; le client répond par un en-tête de 16 octets
  `DE C0 AD 0B | indicateurs (LE32 : 1 protégé en écriture, 2 keepalive) | média présent | sense key | ASC | ASCQ |
  longueur des données (LE32)` suivi des données. Premier octet `0xFE` : synchronisation (le client renvoie
  l'en-tête construit sur les octets 4 à 11 de la requête). Sans requête pendant 1 s, le client envoie un en-tête
  keepalive.
* **Commandes SCSI traitées pour le CD** : TEST UNIT READY (0x00), PREVENT/ALLOW MEDIUM REMOVAL (0x1E), READ CAPACITY
  (0x25), READ(10) (0x28) et READ(12) (0xA8) (adresse en blocs de 2048 octets), START STOP UNIT (0x1B), READ TOC (0x43),
  MODE SENSE(10) (0x5A), GET EVENT STATUS NOTIFICATION (0x4A), SEND DIAGNOSTIC (0x1D) ; autre → sense `5/0x24/0`.
  États de sense : média absent `2/0x3A/0`, média changé `6/0x28/0`, adresse invalide `5/0x21/0`.
* Le flux VM n'est pas chiffré par RC4 dans ce code (lectures/écritures directes sur la socket) **[jar]**.

## 10. Résultats sur le serveur de test

* Chaîne de connexion, déclencheur `ESC [ R`, déchiffrement RC4, décodage DVC, statut « No Video », entrées souris,
  rafraîchissement, maintien de session, fermeture et logout : fonctionnent sur l'iLO 2 réel (ML350 G6, firmware
  2.33), hôte allumé **[live]** (`LiveIlo2ConsoleTest`, deux ouvertures successives sans session web ni console
  restée occupée). Ouverture complète (connexion web, page console, TCP, déclencheur) en 3 à 10 s, jusqu'à 30 s quand
  l'iLO est lent. Un test avec l'hôte éteint n'a pas pu être rejoué (l'hôte a été allumé entre-temps) : `unverified`.
* Hôte allumé (`HOST_POWER=ON`, POST terminé : le journal IML contient les erreurs POST) : l'iLO continue d'annoncer
  « No Video » (mode 0×0 répété, y compris après des rafraîchissements et des mouvements de souris répétés). Cause
  probable (non établie) : l'iLO 2 ne capte pas de signal, cas documenté par ILO2Remastered (carte vidéo principale
  non intégrée, écran en veille DPMS). **Aucune image réelle n'a pu être décodée** ; le décodeur est validé par le
  test différentiel et par le flux réel « sans signal ».
