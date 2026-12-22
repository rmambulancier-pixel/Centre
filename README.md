# Centre

Application Android (`fr.centre.app`) du widget « Centre de commandement » : une ligne par application, dans l'ordre
MesHeures, Étal, MoneyPilot, Coffre. Centre lit en local la ligne que chaque application publie et l'affiche. Pas
d'accès à internet ; seule permission, l'alarme précise. Aucun calcul, aucun chiffre inventé.

## État

Version 0.4.0 : widget à 5 × 3 et 5 × 4, diagnostic, relecture sur signal et par alarme sans réveil, mesures sur 7 jours.

## Code

- `Contract.kt` : les sources et le format publié (version 1).
- `Sources.kt` : relecture, ligne du jour gardée si une lecture échoue, raison de l'échec.
- `Lines.kt` : lignes à afficher.
- `PhoneFetcher.kt` : vérification du paquet et du certificat, puis lecture.
- `WidgetRenderer.kt` : dessin du widget, présentation choisie en mesurant le contenu.
- `CentreWidget.kt` : widget, signal des sources, alarme et relecture.
- `Coalescer.kt` : demandes regroupées, aucune perdue.
- `Journal.kt` : les douze dernières relectures, sans valeur lue.
- `Stats.kt` : compteurs sur 7 jours, retard des alarmes.
- `DiagnosticActivity.kt` : écran de diagnostic.

## Ce que Centre garde

Par source : la dernière ligne lue, effacée à la première relecture du lendemain, l'heure de la dernière réussite, l'heure
et la raison du dernier échec. Plus l'heure et la cause des douze dernières relectures, et des compteurs par jour sur 7 jours (nombres seulement). Stockage privé, exclu des sauvegardes et des transferts.

## Fraîcheur

1. Une source envoie `fr.centre.app.action.REFRESH` au paquet `fr.centre.app` quand sa ligne change.
2. Alarme précise toutes les 5 minutes, sans réveiller le téléphone : écran éteint, elle attend le rallumage.
3. Rythme d'Android, 30 minutes.

## Compiler et signer

    ./gradlew testDebugUnitTest lintDebug
    CENTRE_KEYSTORE=/chemin/centre.jks CENTRE_KEYSTORE_PASSWORD=… ./gradlew assembleRelease

La clé et son mot de passe ne sont jamais dans le dépôt. Le flux GitHub « APK signée » se lance à la main seulement et
lit les secrets `CENTRE_KEYSTORE_BASE64` et `CENTRE_KEYSTORE_PASSWORD`.

Certificat de Centre (SHA-256) : `C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49`

Valeurs inventées partout dans les tests. Aucune donnée réelle dans ce dépôt.
