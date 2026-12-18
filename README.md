# Centre

Application Android (`fr.centre.app`) du widget « Centre de commandement » : une ligne par application, dans l'ordre
MesHeures, Étal, MoneyPilot, Coffre. Centre lit en local la ligne que chaque application publie et l'affiche. Aucune
permission, donc pas d'accès à internet. Aucun calcul, aucun chiffre inventé.

## État

Version 0.2.0, en cours : widget aux tailles 5 × 3 et 5 × 4, en plus du diagnostic. La relecture sur signal arrive en 0.3.

## Code

- `Contract.kt` : les sources et le format publié (version 1).
- `Sources.kt` : relecture, ligne du jour gardée si une lecture échoue, raison de l'échec.
- `Lines.kt` : lignes à afficher.
- `PhoneFetcher.kt` : vérification du paquet et du certificat, puis lecture.
- `WidgetRenderer.kt` : dessin du widget, présentation choisie en mesurant le contenu.
- `CentreWidget.kt` : widget et relecture.
- `DiagnosticActivity.kt` : écran de diagnostic.

## Ce que Centre garde

Par source : la dernière ligne lue, effacée à la première relecture du lendemain, l'heure de la dernière réussite, l'heure
et la raison du dernier échec. Stockage privé, exclu des sauvegardes et des transferts.

## Compiler et signer

    ./gradlew testDebugUnitTest lintDebug
    CENTRE_KEYSTORE=/chemin/centre.jks CENTRE_KEYSTORE_PASSWORD=… ./gradlew assembleRelease

La clé et son mot de passe ne sont jamais dans le dépôt. Le flux GitHub « APK signée » se lance à la main seulement et
lit les secrets `CENTRE_KEYSTORE_BASE64` et `CENTRE_KEYSTORE_PASSWORD`.

Certificat de Centre (SHA-256) : `C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49`

Valeurs inventées partout dans les tests. Aucune donnée réelle dans ce dépôt.
