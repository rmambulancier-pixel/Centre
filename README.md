# Centre

Application Android (`fr.centre.app`) du widget « Centre de commandement » : une ligne par application, dans l'ordre
MesHeures, Étal, MoneyPilot, Coffre. Centre lit en local la ligne que chaque application publie et l'affiche. Pas
d'accès à internet ; seule permission, l'alarme précise. Aucun calcul, aucun chiffre inventé.

## État

Version 0.7.0, pour Android 17 (API 37.2 à la compilation, cible 37, Android 12 au minimum) : widget à 5 × 3 et 5 × 4, relecture sur signal et par alarme sans réveil, y compris en économie de batterie,
contrôle automatique des quatre sources, précisions publiées par les sources, mesures sur 7 jours,
écran clair ou sombre, rapport sans aucune valeur à partager.

## Code

- `Contract.kt` : les sources, le format publié (version 1) et les contrôles de ce format.
- `Sources.kt` : relecture, ligne du jour gardée si une lecture échoue, raison de l'échec.
- `Lines.kt` : lignes à afficher.
- `PhoneFetcher.kt` : vérification du paquet et du certificat, puis lecture.
- `WidgetRenderer.kt` : dessin du widget, présentation choisie en mesurant le contenu.
- `CentreWidget.kt` : widget, signal des sources, alarme et relecture.
- `Coalescer.kt` : demandes regroupées, aucune perdue.
- `Journal.kt` : les douze dernières relectures, sans valeur lue.
- `FaultLog.kt` : anomalies des sources, avec leur version, leur début et leur fin.
- `Stats.kt` : compteurs sur 7 jours, âge du widget à l'ouverture de Centre.
- `Exits.kt` : arrêts anormaux de Centre notés par Android.
- `Report.kt` : rapport à partager, sans valeur ni texte publié par les sources.
- `DiagnosticActivity.kt` : écran de Centre.

## Ce que Centre garde

Par source : la dernière ligne lue, sans ses précisions, effacée à la première relecture du lendemain ; l'heure de la
dernière réussite ; l'heure et la raison du dernier échec. En plus, sans aucune valeur lue : les douze dernières relectures,
les anomalies et les compteurs des 7 derniers jours. Stockage privé, exclu des sauvegardes et des transferts.

## Contrôles

À chaque relecture, Centre signale : lecture ratée, barres absentes pour MesHeures, pourcentage absent ou différent de la
valeur écrite, date des données illisible ou future, précision incomplète. L'en-tête du widget montre l'heure de lecture,
ou le nombre d'anomalies s'il y en a.

## Fraîcheur

1. Une source envoie `fr.centre.app.action.REFRESH` au paquet `fr.centre.app` quand sa ligne change.
2. Alarme précise toutes les 5 minutes, sans réveiller le téléphone : écran éteint, elle attend le rallumage. Elle est admise
   en économie de batterie (`setExactAndAllowWhileIdle`) : une alarme précise ordinaire y reste bloquée.
3. Rythme d'Android, 30 minutes.

Écran éteint, l'alarme et les signaux ne lisent ni ne dessinent rien : nouvel essai une minute après.

Des signaux rapprochés ne font pas lire les sources plus d'une fois par tranche de 30 secondes ; le dernier est servi par
l'alarme. Les mesures du widget sont gardées en mémoire tant que les lignes et l'écran ne changent pas.

## Compiler et signer

    ./gradlew testDebugUnitTest lintDebug
    CENTRE_KEYSTORE=/chemin/centre.jks CENTRE_KEYSTORE_PASSWORD=… outils/livrer.sh

`outils/livrer.sh` enchaîne tests, lint et signature, puis refuse tout APK signé d'un autre certificat.

La clé et son mot de passe ne sont jamais dans le dépôt. Le flux GitHub « APK signée » se lance à la main seulement et
lit les secrets `CENTRE_KEYSTORE_BASE64` et `CENTRE_KEYSTORE_PASSWORD`.

Certificat de Centre (SHA-256) : `C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49`

Valeurs inventées partout dans les tests. Aucune donnée réelle dans ce dépôt.
