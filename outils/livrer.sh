#!/bin/sh
# Contrôle puis signe l'APK sur le poste, sans minute GitHub Actions.
# Attend ANDROID_HOME, CENTRE_KEYSTORE et CENTRE_KEYSTORE_PASSWORD ; n'affiche jamais le mot de passe.
# Usage : outils/livrer.sh [commande gradle]
set -eu
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?ANDROID_HOME manquant}" "${CENTRE_KEYSTORE:?CENTRE_KEYSTORE manquant}" "${CENTRE_KEYSTORE_PASSWORD:?mot de passe manquant}"
GRADLE=${1:-./gradlew}
CERTIFICAT=C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49

"$GRADLE" testDebugUnitTest lintDebug assembleRelease

APK=app/build/outputs/apk/release/app-release.apk
SIGNER=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
VU=$("$SIGNER" verify --print-certs "$APK" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1 | tr 'a-f' 'A-F')
[ "$VU" = "$CERTIFICAT" ] || { echo "REFUSÉ : certificat inattendu ($VU)" >&2; exit 1; }
echo "Certificat conforme : $VU"
sha256sum "$APK"
