# Protocole de la console distante et du média virtuel — iLO 3

Document de travail du projet « iLO Renard ». Il décrit ce que `kvm/ilo3/` et `vmedia/` implémentent pour un
HP iLO 3 (ProLiant ML110 G7, firmware 1.94 du 6 déc. 2020). Chaque affirmation porte une preuve :

| Étiquette | Sens |
|---|---|
| **[applet]** | Lue dans l'applet Java officielle `intgapp3_231.jar` servie par l'iLO lui-même (`/html/java_irc.html`), décompilée avec CFR 0.152. |
| **[live]** | Observée en direct sur `192.168.1.238` avec notre client (lecture seule, entrées inoffensives). |
| **[firstlight]** | Spécification et code de Firstlight (`ILO-Wireprotokol.md` §11, §12, §14, Apache-2.0/MIT), contrôlés contre l'applet quand c'est possible. |
| **[test]** | Couverte par un test hors ligne (voir la fin). |
| `unverified` | Aucune preuve : à ne pas croire sans essai. |

Références : `ILO-Wireprotokol.md` du dépôt Firstlight (spec MIT) ; code Go `internal/ilo`, `internal/kvm`,
`internal/vmedia` (Apache-2.0).

## 1. Découverte et authentification web

1. `POST /json/login_session` `{"method":"login","user_login":…,"password":…}` renvoie `session_key` (32
   caractères) et le cookie `sessionKey`. **[live]**
2. `GET /json/rc_info` (cookie `sessionKey`) renvoie **[live]** :
   `enc_key` (32 hexa = 16 octets), `enc_type` 0, `rc_port` 17990, `vm_key`, `vm_port` 17988, `protocol_version`
   `"1.1"`, `optional_features` `"ENCRYPT_KEY;ENCRYPT_VMKEY"`, `server_name`, `ilo_fqdn`, `blade`… Les clés
   (`enc_key`, `vm_key`) sont des secrets : jamais journalisées ni stockées.
3. `GET /html/java_irc.html` référence `ARCHIVE=/html/intgapp3_231.jar` (376 209 octets, 49 classes) et passe à
   l'applet `RCINFO1` = clé de session (paramètre `sessionKey` de l'URL), `INFO0` (préfixe MD5 du média), `INFO1`
   = `vm_port`. **[applet]**
4. Fin de session : `POST /json/login_session` `{"method":"logout","session_key":…}`, dans un `finally`.
   **[firstlight]** (appliqué par `WebSession.close()` : `Ilo3Console` ferme la session web dans tous les
   chemins de sortie. **[live]** : deux ouvertures successives réussissent, pas de fuite.)

Le protocole est le **protocole IRC v1** (« legacy »), pas le v2 chiffré en AES-OFB/KDF HMAC de Firstlight
(`protocol_version` 1.1 < 2). Les clés de session sont masquées par XOR avec le **texte** de `enc_key`.

## 2. Canal console : connexion (port `rc_port`)

Deux connexions TCP vers `rc_port`, en clair (pas de TLS), ouvertes l'une après l'autre : KVM puis commandes.
**[applet]** `telnet.connect/requestRemoteConnection`, `cmd.connectCmd` ; **[live]** pour le canal KVM et le canal
de commandes.

```
iLO  -> client : 0x50 ('P')                       octet d'accueil
client -> iLO  : 34 octets : u16le commande | clé de session[32]
iLO  -> client : 1 octet de statut
```

- Commande : `0x2001` KVM, `0x2002` canal de commandes. Si `optional_features` contient `ENCRYPT_KEY`, la clé de
  session (octets ASCII, zéro-complétée à 32) est XORée octet par octet avec le texte hexadécimal de `enc_key`
  (32 caractères, répétés), et la commande est OR-ée avec `0x4000` si `ENCRYPT_VMKEY` est aussi annoncé
  (**notre iLO : les deux**, donc `0x6001` / `0x6002`), sinon `0x8000`. **[applet]** ; octets vérifiés **[test]**
  `Ilo3ProtocolTest`.
- Statut **[applet]** : `R` (0x52) succès ; `W` (0x57) « pas de licence » (l'applet abandonne ; nous continuons et
  signalons `onStatus("license", …)` — `unverified`, jamais reçu) ; `Q` (0x51) refus ; `X` (0x58) plus de session
  libre ; `S` (0x53) / `Y` (0x59) console occupée. **[live]** : `R` reçu sur les deux canaux.
- Occupé : `ConsoleBusyException`. L'applet n'offre que « Prendre la main » : le client envoie `55 00`
  (`0x0055`) et attend `R`/`Q`. Implémenté pour `ConsoleMode.SEIZE` (`unverified` : jamais exercé, pour ne pas
  chasser un utilisateur). **Le partage (`0x0056`) n'est pas pris en charge par l'applet de l'iLO 3** (dans
  `requestRemoteConnection`, le cas « partage » sort avec échec) : `canShare()` vaut `false` et
  `ConsoleMode.SHARE` lève une `IOException`. La procédure de partage v1 de Firstlight (contre-écoute locale sur
  `rc_port`) n'est pas implémentée (`unverified` sur iLO 3).

## 3. Chiffrement

Clé = les 16 premiers octets décodés de `enc_key`. **[applet]** `intgapp.ApplyRcInfoParameters`.

- Le firmware annonce le mode dans le flux vidéo (commandes firmware 12 et 13, §4) : 0 aucun, 1 RC4, 2 AES-128, 3
  AES « 256 » (l'applet construit les deux AES avec `Aes(0, clé16)` : c'est le même AES-128). **[live]** : mode 1
  (RC4) annoncé par l'en-tête (`flags=9`, `bpc=5`, `licence=7`).
- RC4 standard, clé de 16 octets **[test]** (comparé à la JCE). AES-128 en OFB, IV nul : masque
  `E(IV), E(E(IV)), …` **[test]** (comparé à `AES/OFB/NoPadding`) ; jamais reçu en direct.
- Un flux de masque par sens, **créé une fois** et jamais réinitialisé : le masque n'avance que pour les octets
  traités pendant que le chiffrement est actif (Firstlight, au contraire, recrée le chiffreur à chaque annonce).
- Réception : le déchiffrement est **octet par octet** à l'intérieur de la boucle de décodage ; l'activation (fin
  de la commande 13) prend effet à l'octet suivant. Les octets émis (`transmit` de l'applet) sont masqués avec un
  second flux, de même clé mais d'état indépendant, tant que le chiffrement est actif.
- Avant l'en-tête, rien n'est chiffré (l'en-tête lui-même est en clair). **[live]**

## 4. Flux vidéo « DVC » (canal KVM, iLO → client)

Flux continu, sans trame englobante. Machine à 48 états, champs lus bit par bit (bit de poids faible de chaque
octet d'abord, chaque champ ensuite inversé). **[applet]** `cim.process_bits` ; décodage **[live]** : un écran de
console texte 1024×768 s'affiche correctement (3 168 blocs), `Ilo3VideoDecoder`.

**Tables et comportement** (identiques à §11 de la spec Firstlight, vérifiés dans l'applet) : états `RESET`…`MODE2`,
bits par état `{0,1,1,1,1,1,2,3,5,5,1,1,3,3,8,1,1,7,1,1,3,7,1,1,8,1,7,0,1,3,7,1,4,0,0,0,1,0,1,7,7,5,5,1,8,8,1,4}`,
cache de couleurs LRU de 17 entrées (états `PIXLRU*`, `PIXCODE*`, taille d'« éventail » `PIXFAN` mise à jour à
chaque insertion/élagage), répétitions, blocs de 16×16 (16×8 en « demi-hauteur »), commandes de déplacement
`MOVEXY`/`MOVESHORTX`/`MOVELONGX`, répétition de blocs `BLKDUP`/`BLKRPT*`, `TIMEOUT` (alignement sur l'octet), `HUNT`.

**Resynchronisation** : plus de 30 bits à zéro consécutifs mettent le décodeur en `HUNT` (43) ; le premier bit à 1
le renvoie à `RESET` et vide l'accumulateur. États « verrouillé » (38) : un rafraîchissement `05 00` est demandé
après 40, 11 680, 120 000 puis 12 000 000 symboles ; une machine « bloquée » (état suivant = état courant) ou la
sortie (état 37) renvoie aussi `05 00` et verrouille.

**Commandes firmware** (`CMD`→`EXTCMD`…`FIRMWARE` 8 bits, `CORP` 1 bit de continuation ; les octets avant le
dernier sont des paramètres, le dernier est l'opcode) :

| Opcode | Effet |
|---:|---|
| 1 | sortie du décodeur (verrouille + rafraîchit) |
| 2 | texte : canal (8 bits) puis octets jusqu'à 0 ; canaux 1 et 2 = champs d'état, 3 = journal, 4 = message |
| 3 | cadence (paramètre 0) |
| 4 / 5 | hôte allumé / éteint (5 efface aussi l'écran) |
| 6 | efface l'écran |
| 9 | alignement sur l'octet |
| 10 | notification « seize » |
| 11 | bits par couleur = 5 − (p0 & 3) |
| 12 | mode de chiffrement = p0 |
| 13 | en-tête : p0 bpc, p1 chiffrement, p2 licence (bit 0 = licencié), p3 drapeaux (bit 3 = demi-hauteur possible) |
| 16 | le client doit répondre `0c 00` |
| 128 | image complète, sans effet pour nous |

**Mode** : `START`=1, `CMD`=0, `CMD0`=1, `EXTCMD`=1, `EXTCMD1`=0, `EXTCMD2`=0, puis X (7 bits), Y (7 bits), reste de
hauteur (4 bits) : largeur = X×16, hauteur = Y×16 + reste. Largeur ou hauteur nulle = **pas de signal**
(`onStatus("video","Pas de signal vidéo")`, aucun `onResize`). Largeur > 1616 avec la capacité de demi-hauteur :
blocs de 8 lignes et champs de déplacement sur 8 bits.

**Couleurs** : 5/4/3/2 bits par composante, valeur étendue par décalage vers la gauche (`<< (8 − n)`), sans
réplication de bits. **Écart assumé** : pour 3 et 2 bits, les tables de l'applet sont incohérentes (masques de 4
bits) ; nous appliquons le décalage régulier. L'iLO testé n'annonce que 5 bits **[live]**.

**Écart assumé 2** : l'applet noircit la fin d'un bloc partiel avec l'indice `256 − 16·reste` ; ces pixels sont
hors de l'écran avec la formule « évidente » (`16·reste`), l'indice de l'applet effacerait des lignes visibles
quand `reste > 8`. Nous ne noircissons pas (aucun effet visible dans le cas sain). `unverified` pour 1680×1050.

**Sortie vers l'application** : blocs ARGB (alpha 0xFF) rognés à l'écran ; `onResize` à chaque nouvelle taille ou
effacement. Le décodeur de l'iLO 3 **n'est pas identique** à celui de l'iLO 2 (comparaison des deux `cim.process_bits`
décompilés : couleur fixe à 4 bits et blocs de 16×16 seulement côté iLO 2) ; il vit donc dans `kvm/ilo3/` et ne
remplace pas `kvm/dvc/`.

## 5. Entrées (client → iLO, canal KVM)

Chaque enregistrement est masqué comme le flux vidéo si le chiffrement est actif (§3). **[applet]** `telnet`, `cim` ;
formats comme §9 de Firstlight.

- **Clavier** : 10 octets `01 00 mod 00 k1…k6`. `mod` : bit `n` = usage HID `0xE0 + n` (Ctrl G, Maj G, Alt G, GUI G,
  puis les droits). `k1…k6` : usages HID non modificateurs. Tout relâché : `01 00 00 …`. Les usages HID de
  `ConsoleSession` sont envoyés tels quels. **[live]** : Maj gauche (appui/relâche) envoyé sans erreur ; effet côté
  hôte non observé (`unverified`). Ctrl+Alt+Suppr : `01 00 05 00 4c …`, 250 ms, `01 00 05 …`, 5 ms, tout relâché
  (l'applet attend 500 ms et n'envoie que les deux premières) — jamais exercé.
- **Souris** : 10 octets `02 00 absX(u16le) absY(u16le) relX relY boutons 00`. `abs` = `3000·x/largeur` (position
  intégrée par le client à partir des déplacements, bornée à l'écran), `relX`, `relY` = déplacement borné à ±127 en
  **complément à deux** (l'applet : `(byte)(n & 0xFF)`, ce qui diffère de la spec Firstlight « 0x80 + |v| »), **Y
  inversé** (précédent − courant). Boutons : 1 gauche, 2 droit, 4 milieu. **[live]** : deux déplacements envoyés
  sans erreur ; effet côté hôte non observé (`unverified`).
- **Rafraîchir** : `05 00`. **Acquittement** : `0c 00` en réponse à l'opcode 16.
- **Alimentation** : `00 00 opt 00` (0 appui court, 1 maintenu, 2 cycle à froid, 3 reset). **Jamais émis par ce
  code** ; l'iLO Renard passe par RIBCL.
- Pas de keepalive applicatif sur le canal KVM. **[applet]** (`send_keep_alive_msg` est vide).

## 6. Canal de commandes (iLO → client)

Après la connexion `0x2002`, enregistrements de 12 octets (`u32le` commande en octet 0, octet 10 = code de
permission) suivis d'une charge utile de taille fixe selon la commande. **[applet]** `cmd.run` ; **[live]** commandes
3 et 4 reçues en boucle.

| Cmd | Charge | Sens |
|---:|---|---|
| 2 | 0 | POST terminé |
| 3 | 1 | alimentation (0 = éteint) **[live]** |
| 4 | 1 | santé : 0 vert, 1 jaune, 2 rouge **[live]** `ok` |
| 5 | 2 | code POST (octet 1 puis octet 0 en hexa) |
| 6 | 128 | un autre client demande la main ; réponse `04 00 00 00` (accepter) ou `03 00 00 00` (refuser). Nous acceptons et fermons (`onSeized`). `unverified` |
| 7 | 4 | état du média virtuel (périphérique, connecté) |
| 9 | 128 | un client demande à partager ; nous refusons (`03 00 00 00`) |
| 10 | 0 | mise à jour du firmware en cours : fermeture |
| 11 | 0 | autorisation retirée (octet 10 : 2 console, 3 média, 4 alimentation) |
| 13 | 1 | notification média virtuel |
| 14 / 15 | 0 | non licencié / iLO en réinitialisation : fermeture |

## 7. Média virtuel local (port `vm_port`)

Tunnel SCSI en clair, sans chiffrement applicatif. **[applet]** `virtdevs.Connection`, `SCSI*`, `ReplyHeader` ;
**[firstlight]** §12 et §14.4. **Jamais exercé contre l'iLO réel** (interdit par la règle de sécurité du projet) :
la poignée de main et les réponses sont testées contre un faux iLO local **[test]** `VirtualCdTest`.

```
client -> iLO : 34 octets : 0x10 | périphérique | clé de session[32] (XOR enc_key si ENCRYPT_VMKEY)
iLO  -> client : 4 octets : 20 00 mineur majeur    (premier octet ≠ 0x20 : erreur)
```

- Périphérique : 1 disquette, 2 CD-ROM, 3 clé USB. L'applet ajoute le bit `0x80` quand la source est un fichier image
  (`targetIsDevice == 0`) et envoie donc `0x82` pour un ISO ; Firstlight (iLO 4) envoie `0x02`. `Ilo3VirtualCdFactory`
  essaie `0x82` puis `0x02` si l'iLO refuse (sauf codes 33, 35, 36, 38). Les deux sont `unverified` sur ce firmware.
- Erreurs (premier octet) : 33 lecteur déjà connecté, 34 clé invalide, 35 non licencié, 36 clé expirée, 37 lecteur non
  configuré, 38 permission requise.
- Ensuite l'iLO envoie des CDB de 12 octets ; réponse = en-tête de 16 octets `de c0 ad 0b | drapeaux u32le | média |
  clé | ASC | ASCQ | longueur u32le` puis la charge utile. Drapeaux : 1 protégé en écriture, 2 keepalive, 4
  déconnexion. Champs SCSI gros-boutistes, secteur de 2048 octets.
- Keepalive : en-tête `flags=2` après 1 s sans requête (l'applet : lecture avec délai de 1 s). Requête `0xFE` (12
  octets) : réponse de 16 octets, magie + drapeaux courants (0 ; Firstlight met 2) + octets 4 à 11 de la requête aux
  offsets 8 à 15. Déconnexion : en-tête `flags=4` puis fermeture.
- Commandes (`ScsiCdTarget`) : TEST UNIT READY (0x00), START STOP UNIT (0x1b, `LOEJ=1 START=0` = éjection et fin),
  SEND DIAGNOSTIC (0x1d, aucune réponse), PREVENT/ALLOW (0x1e), READ CAPACITY(10) (0x25 : dernier LBA et 2048, `u32be`),
  READ(10) (0x28) / READ(12) (0xa8), READ TOC (0x43, formats 0 et 1, MSF, 412 octets au plus), MODE SENSE(10) (0x5a :
  `00 08 01 00 00 00 00 00`), GET EVENT STATUS NOTIFICATION (0x4a, `IMMED` obligatoire). Autre commande : clé 5, ASC 0x24.
- États : l'état « média » monte de 0 à 2 à chaque requête : la première commande de disponibilité répond clé 6, ASC
  0x28 (« média changé »), puis le média est prêt. Lecture hors de l'image : clé 5, ASC 0x21 (contrôle plus strict que
  l'applet, qui ne vérifie que le début). Lecture par morceaux de 131 072 octets après un seul en-tête.
- Lecture seule : aucune commande d'écriture n'est traitée (WRITE(10) = commande inconnue).

### Média par URL (iLO 2 et iLO 3)

Commandes RIBCL, noms et attributs vérifiés dans les guides « Scripting and Command Line » iLO 2 et iLO 3
(`VmediaCommands`) : `<RIB_INFO MODE="write">` avec `<INSERT_VIRTUAL_MEDIA DEVICE="FLOPPY|CDROM" IMAGE_URL="http(s)://…"/>`,
`<EJECT_VIRTUAL_MEDIA DEVICE="…"/>`, `<SET_VM_STATUS DEVICE="…"><VM_BOOT_OPTION VALUE="BOOT_ALWAYS|BOOT_ONCE|NO_BOOT|CONNECT|DISCONNECT"/><VM_WRITE_PROTECT VALUE="Y|N"/></SET_VM_STATUS>` ;
lecture : `GET_VM_STATUS DEVICE=`. `DEVICE` est sensible à la casse. Jamais exécutés en direct.

### Média local iLO 2

**Non reconstitué.** L'applet console de l'iLO 2 (`rc175p11.jar`, décompilé par la tranche KVM iLO 2) ne contient que
le paquet `remcons` : le média virtuel de l'iLO 2 est dans une autre applet (`virtdevs`, non récupérée) dont le
protocole sur le port 17988 de l'iLO 2 n'est pas documenté ici. Repli : média par URL uniquement pour l'iLO 2.

## 8. Vérifications

| Quoi | Preuve |
|---|---|
| Console iLO 3 en direct (hôte allumé) | `LiveIlo3ConsoleTest` : connexion, RC4, 1024×768, ≈3 100 blocs, `power=on`, `health=ok`, fermeture propre deux fois de suite, aucune commande d'alimentation émise |
| Décodeur vs Go Firstlight (500 flux) | `Ilo3VideoDecoderTest` + `ilo3/dvc-vectors.txt` : 500/500 journaux identiques |
| Vrais octets vidéo | `Ilo3RealCaptureTest` + `ilo3/real-capture-ilo3-1024x768.bin` : image identique (CRC) à celle du décodeur Go |
| Poignées de main, RC4, AES | `Ilo3ProtocolTest` |
| SCSI, keepalive, sync, éjection, poignée de main média | `VirtualCdTest` (faux iLO octet pour octet) |

**Test différentiel Go** : le décodeur Go de Firstlight a été compilé tel quel (copié sous `/tmp/ilo3-go/`) avec des
sondes de journalisation et alimenté **octet par octet**, comme l'applet (alimenté d'un bloc, ses résultats
dépendent du découpage). Pour que la comparaison porte sur la machine à états et non sur des cas où Firstlight
(iLO 4) et l'applet de l'iLO 3 diffèrent, six comportements du Go ont été alignés sur l'applet : (1) `MOVEXY` ramène
X à 0 s'il dépasse la largeur ; (2) l'avance de bloc incrémente `lastX` même hors écran et s'arrête à la largeur ;
(3) X n'est masqué sur 7 bits qu'en blocs de 16 lignes et reste un entier ; (4) l'opcode 5 efface l'écran ; (5) la
sortie (opcode 1) verrouille au lieu d'arrêter définitivement ; (6) largeur ou hauteur nulle = pas de signal, et
`MODE1` n'efface pas l'écran. Les flux sont engendrés par un générateur identique en Go et en Java
(`DvcStreamGenerator`, xorshift64*, graine = numéro du flux) ; les deux produisent les mêmes empreintes de flux.
Chaque flux mêle des épisodes de resynchronisation, changement de mode, blocs de pixels (RGB neufs, gris, couleurs
en cache, répétitions), déplacements, répétitions de blocs, commandes firmware et bits aléatoires. Les
journaux comparés : blocs (position, taille, CRC des pixels), redimensionnements, effacements, changements de
chiffrement, textes firmware.

## 9. Limites connues

- Entrées clavier et souris : formats d'octets repris de l'applet, envoyés en direct sans erreur, mais l'effet côté
  hôte n'a pas été observé (consigne de sécurité : mouvement de souris et Maj seulement). `unverified`.
- AES-128 sur le flux, `W` (sans licence), « seize » (0x55 et notification 6), partage : non exercés. `unverified`.
- Média virtuel local : jamais monté sur un iLO réel.
- Écrans > 1616 de large (blocs de 16×8) : couverts par le test différentiel (flux synthétiques), pas par un flux réel.
