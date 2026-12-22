# Matrice de couverture : commandes RIBCL × génération

Généré à partir de `core/src/main/resources/ribcl-catalog.json` (même ordre). Périmètre : **toutes les commandes en lecture** des guides HP iLO 2 et iLO 3 et les **petites options en écriture** (alimentation, UID, régulateur de puissance, démarrage automatique, amorçage unique et persistant, média virtuel par URL). L'administration de l'iLO est hors périmètre (voir la fin du document).

Colonnes « iLO 2 » et « iLO 3 » : `oui, vérifiée` = commande lue avec succès (statut `0x0000`) sur le serveur de test de cette génération ; `oui` = décrite par le guide HP de la génération, sans lecture réussie en test (voir remarque) ; `—` = n'existe pas sur cette génération (guide ou mesure).

Toutes les lectures sont aussi accessibles depuis `ExplorerActivity` (éditeur RIBCL libre) ; la colonne « Écran » donne l'écran dédié.

Serveurs de test : iLO 2 = ProLiant ML350 G6, firmware 2.33 ; iLO 3 = ProLiant ML110 G7, firmware 1.94. Lectures exécutées serveurs éteints puis allumés (santé et alimentation recapturées allumées).


## USER_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_USER` | read | Lire un utilisateur | oui, vérifiée | oui, vérifiée | UsersActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_ALL_USERS` | read | Lister les identifiants | oui, vérifiée | oui, vérifiée | UsersActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_ALL_USER_INFO` | read | Lire tous les utilisateurs | oui, vérifiée | oui, vérifiée | UsersActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |

## RIB_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_EVENT_LOG` | read | Journal iLO | oui, vérifiée | oui, vérifiée | LogsActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | Dans le bloc SERVER_INFO la même commande renvoie le journal IML. |
| `GET_NETWORK_SETTINGS` | read | Lire les réglages réseau | oui, vérifiée | oui, vérifiée | NetworkActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_GLOBAL_SETTINGS` | read | Lire les réglages généraux | oui, vérifiée | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_SNMP_IM_SETTINGS` | read | Lire les réglages SNMP | oui, vérifiée | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_FW_VERSION` | read | Version du firmware et licence | oui, vérifiée | oui, vérifiée | FirmwareActivity, OverviewActivity, LicenseActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_HOTKEY_CONFIG` | read | Lire les raccourcis clavier | — | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 3) | voir le catalogue |
| `GET_ALL_LICENSES` | read | Lire les licences | — | oui, vérifiée | LicenseActivity | vérifiée en lecture sur le serveur de test (iLO 3) | voir le catalogue |
| `INSERT_VIRTUAL_MEDIA` | write | Monter une image par URL | oui | oui | VirtualMediaActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `EJECT_VIRTUAL_MEDIA` | write | Éjecter le média virtuel | oui | oui | VirtualMediaActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `GET_VM_STATUS` | read | État du média virtuel | oui, vérifiée | oui, vérifiée | VirtualMediaActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `SET_VM_STATUS` | write | Régler le média virtuel | oui | oui | VirtualMediaActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `GET_TWOFACTOR_SETTINGS` | read | Lire l'authentification à deux facteurs | oui, vérifiée | — | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2) | voir le catalogue |
| `GET_CERT_SUBJECT_INFO` | read | Lire le sujet du certificat | oui, vérifiée | — | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2) | Absente des guides ; mesurée sur l'iLO 2 (réponse CSR_CERT_SETTINGS). |
| `GET_LANGUAGE` | read | Langue actuelle | — | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 3) | voir le catalogue |
| `GET_ALL_LANGUAGES` | read | Langues disponibles | — | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 3) | voir le catalogue |
| `GET_SECURITY_MSG` | read | Lire la bannière de sécurité | — | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 3) | voir le catalogue |
| `GET_FIPS_STATUS` | read | État du mode FIPS | — | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 3) | Le guide écrit MODE="write" dans son exemple ; la lecture fonctionne en MODE="read". |

## DIR_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_DIR_CONFIG` | read | Lire la configuration d'annuaire | oui, vérifiée | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | Fonctionne en bloc DIR_INFO MODE="read" sur les deux iLO de test. |

## RACK_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_RACK_SETTINGS` | read | Réglages de la baie (lame) | oui | — | ExplorerActivity, CommandActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Lames c-Class uniquement. En test : iLO 2 0x002A « Server is NOT a rack server », iLO 3 0x003C. |
| `GET_DIAGPORT_SETTINGS` | read | Port de diagnostic (lame) | oui | — | ExplorerActivity, CommandActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Lames uniquement. En test : iLO 2 0x002A, iLO 3 0x003C. |
| `GET_ENCLOSURE_IP_SETTINGS` | read | Adresses IP du châssis (lame) | oui | — | ExplorerActivity, CommandActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Lames uniquement. En test : iLO 2 0x002A, iLO 3 0x003C. |
| `GET_TOPOLOGY` | read | Topologie du châssis (lame) | oui | — | ExplorerActivity, CommandActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Lames uniquement. En test : iLO 2 0x002A, iLO 3 0x003C. |

## BLADESYSTEM_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_OA_INFO` | read | Onboard Administrator (lame) | oui | oui | ExplorerActivity, CommandActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Guide iLO 3. Reconnue par les deux iLO de test, qui répondent 0x002A « Server is NOT a rack server » (serveurs tour). |

## SERVER_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_SERVER_NAME` | read | Nom du serveur | oui, vérifiée | oui, vérifiée | OverviewActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_PRODUCT_NAME` | read | Modèle du serveur | — | oui, vérifiée | OverviewActivity | vérifiée en lecture sur le serveur de test (iLO 3) | Absente des guides. En bloc SERVER_INFO sur iLO 3 (RIB_INFO : 0x0001) ; iLO 2 : 0x0001, lire le modèle dans <SPN> de /xmldata?item=all. |
| `GET_ASSET_TAG` | read | Étiquette d'inventaire | — | oui, vérifiée | OverviewActivity | vérifiée en lecture sur le serveur de test (iLO 3) | iLO 3 : statut 0x0000 avec message « No Asset Tag Information. » quand vide. iLO 2 : 0x0001. |
| `GET_HOST_DATA` | read | Inventaire SMBIOS | oui, vérifiée | oui, vérifiée | OverviewActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | Absente des guides ; mesurée (enregistrements SMBIOS_RECORD). |
| `GET_EMBEDDED_HEALTH` | read | Santé matérielle | oui, vérifiée | oui, vérifiée | HealthActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | iLO 2 : ventilateurs, températures, alimentations. iLO 3 : en plus processeurs, mémoire, NIC et firmware. |
| `GET_POWER_READINGS` | read | Consommation électrique | oui, vérifiée | — | HealthActivity, PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2) | iLO 2 : OK. iLO 3 en test : 0x003C ; le guide iLO 3 la décrit mais le firmware 1.94 du ML110 G7 ne la prend pas en charge. |
| `GET_POWER_CAP` | read | Plafond de puissance | oui, vérifiée | — | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2) | iLO 2 : OK. iLO 3 en test : 0x003C (guide iLO 3 : exige la licence Advanced). |
| `SET_POWER_CAP` | write | Régler le plafond de puissance | oui | — | PowerActivity | écriture non exécutée (dangereuse) | Réservée à l'iLO 2 comme GET_POWER_CAP (0x003C sur l'iLO 3 de test). |
| `GET_HOST_POWER_SAVER_STATUS` | read | Régulateur de puissance (lecture) | oui, vérifiée | oui, vérifiée | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `SET_HOST_POWER_SAVER` | write | Régler le régulateur de puissance | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `GET_HOST_POWER_REG_INFO` | read | Informations du régulateur de puissance | oui | — | PowerActivity | lecture envoyée au serveur de test, sans données exploitables (voir remarque) | Décrite dans le guide iLO 2. En test : iLO 2 0x004B « No data available », iLO 3 0x003C. |
| `GET_HOST_POWER_STATUS` | read | État d'alimentation | oui, vérifiée | oui, vérifiée | OverviewActivity, PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `SET_HOST_POWER` | write | Allumer ou éteindre le serveur | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | HOST_POWER=Yes allume, No éteint (arrêt brutal). |
| `GET_HOST_PWR_MICRO_VER` | read | Version du microcontrôleur d'alimentation | oui, vérifiée | oui, vérifiée | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_PWREG_CAPABILITIES` | read | Capacités du régulateur de puissance | oui, vérifiée | — | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2) | Absente du guide iLO 3 ; iLO 3 en test : 0x003C. |
| `GET_PWREG` | read | Régulateur et alerte de puissance | oui, vérifiée | oui, vérifiée | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `SET_PWREG` | write | Régler l'alerte de puissance | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | Exige la licence Advanced. |
| `RESET_SERVER` | write | Réinitialiser le serveur (reset à chaud) | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `PRESS_PWR_BTN` | write | Appui momentané sur le bouton d'alimentation | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `HOLD_PWR_BTN` | write | Appui maintenu sur le bouton d'alimentation | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `COLD_BOOT_SERVER` | write | Démarrage à froid | oui | — | PowerActivity | écriture non exécutée (dangereuse) | Décrite dans le guide iLO 2 ; absente du guide iLO 3. |
| `WARM_BOOT_SERVER` | write | Démarrage à chaud | oui | — | PowerActivity | écriture non exécutée (dangereuse) | Décrite dans le guide iLO 2 ; absente du guide iLO 3. |
| `SERVER_AUTO_PWR` | write | Démarrage automatique du serveur | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | voir le catalogue |
| `GET_SERVER_AUTO_PWR` | read | Démarrage automatique (lecture) | oui, vérifiée | oui, vérifiée | PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `GET_UID_STATUS` | read | État du voyant UID | oui, vérifiée | oui, vérifiée | OverviewActivity, PowerActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |
| `UID_CONTROL` | write | Allumer ou éteindre le voyant UID | oui | oui | PowerActivity | écriture non exécutée (dangereuse) | Nom donné par les guides ; SET_UID_STATUS (cité dans le plan) n'existe dans aucun guide. |
| `GET_SERVER_POWER_ON_TIME` | read | Durée sous tension | oui, vérifiée | oui, vérifiée | OverviewActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | Absente des guides ; réponse SERVER_POWER_ON_MINUTES. |
| `GET_ONE_TIME_BOOT` | read | Amorçage unique (lecture) | oui, vérifiée | oui, vérifiée | BootActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | iLO 2 : BOOT_TYPE DEVICE="NORMAL". iLO 3 : BOOT_TYPE VALUE="Normal". |
| `SET_ONE_TIME_BOOT` | write | Amorçage unique | oui | oui | BootActivity | écriture non exécutée (dangereuse) | Forme du guide iLO 3 (SET_ONE_TIME_BOOT value=...). Non décrite dans le guide iLO 2 ; non exécutée sur les serveurs de test. |
| `GET_PERSISTENT_BOOT` | read | Ordre d'amorçage (lecture) | oui, vérifiée | oui, vérifiée | BootActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | iLO 2 : attributs de rang (CDROM="1"…). iLO 3 : éléments DEVICE value=… ordonnés. |
| `SET_PERSISTENT_BOOT` | write | Ordre d'amorçage | oui | oui | BootActivity | écriture non exécutée (dangereuse) | Les périphériques non listés descendent en fin de liste. Forme du guide iLO 3 ; non exécutée sur les serveurs de test. |
| `GET_EVENT_LOG` | read | Journal IML | oui, vérifiée | oui, vérifiée | LogsActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | Dans le bloc RIB_INFO la même commande renvoie le journal de l'iLO. |

## SSO_INFO

| Commande | Mode | Intitulé | iLO 2 | iLO 3 | Écran | Statut | Remarque |
|---|---|---|---|---|---|---|---|
| `GET_SSO_SETTINGS` | read | Lire les réglages SSO (HP SIM) | oui, vérifiée | oui, vérifiée | AccessActivity | vérifiée en lecture sur le serveur de test (iLO 2 + iLO 3) | voir le catalogue |

59 commandes au catalogue.

## Hors périmètre (administration)

L'application n'administre pas l'iLO : les familles suivantes existent dans les guides HP mais ne sont ni cataloguées, ni implémentées, ni testées. Chaque ligne est volontairement hors périmètre.

| Famille | Commandes RIBCL | Statut |
|---|---|---|
| Comptes utilisateurs | ADD_USER, MOD_USER, DELETE_USER, DELETE_CURRENT_USER, DEL_USERS_SSH_KEY | hors périmètre (administration) |
| Certificats, CSR et clés SSH | CERTIFICATE_SIGNING_REQUEST, IMPORT_CERTIFICATE, IMPORT_SSH_KEY | hors périmètre (administration) |
| Annuaire (LDAP, Kerberos) | MOD_DIR_CONFIG | hors périmètre (administration) |
| SSO HP SIM | MOD_SSO_SETTINGS, SSO_SERVER, DELETE_SERVER | hors périmètre (administration) |
| Bannière de sécurité | SET_SECURITY_MSG | hors périmètre (administration) |
| FIPS | FIPS_ENABLE (SET_FIPS_ENABLE) | hors périmètre (administration) |
| Authentification à deux facteurs (iLO 2) | MOD_TWOFACTOR_SETTINGS | hors périmètre (administration) |
| Mise à jour du firmware | UPDATE_RIB_FIRMWARE | hors périmètre (administration) |
| Réinitialisation de l'iLO | RESET_RIB | hors périmètre (administration) |
| Valeurs d'usine | FACTORY_DEFAULTS | hors périmètre (administration) |
| Réglages réseau, généraux et SNMP de l'iLO | MOD_NETWORK_SETTINGS, MOD_GLOBAL_SETTINGS, MOD_SNMP_IM_SETTINGS | hors périmètre (administration) |
| Effacement de journaux | CLEAR_EVENTLOG | hors périmètre (administration) |
| Licences en écriture | LICENSE | hors périmètre (administration) |
| Autres réglages de l'iLO | SERVER_NAME, SET_ASSET_TAG, SET_LANGUAGE, HOTKEY_CONFIG, COMPUTER_LOCK_CONFIG | hors périmètre (administration) |
| Lames (rack) | MOD_DIAGPORT_SETTINGS, MOD_ENCLOSURE_IP_SETTINGS, MOD_BLADE_RACK | hors périmètre (administration) |
