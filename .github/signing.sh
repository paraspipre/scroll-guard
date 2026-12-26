#!/bin/bash
# restore: turns the repo secret DEBUG_KEYSTORE_B64 back into the key file and tells Gradle about it.
# check:   fails unless the app is signed with that key. Its fingerprint is public, the key is not.
set -euo pipefail
WANT=$(tr -d ' \n' < "$(dirname "$0")/signing-key.sha256")
case "$1" in
  restore)
    [ -n "${KEY:-}" ] || { echo "::error::The secret DEBUG_KEYSTORE_B64 is missing."; exit 1; }
    FILE="$RUNNER_TEMP/pixie.keystore"
    (umask 077; printf '%s' "$KEY" | tr -d ' \r\n\t' | base64 -d > "$FILE") || { echo "::error::The secret is not complete. Copy the whole text again."; exit 1; }
    GOT=$(keytool -exportcert -keystore "$FILE" -storepass android -alias androiddebugkey 2>/dev/null | sha256sum | cut -d' ' -f1) || true
    [ "$GOT" = "$WANT" ] || { echo "::error::The secret holds a different or incomplete key."; exit 1; }
    echo "PIXIE_KEY=$FILE" >> "$GITHUB_ENV"
    echo "The key is right." ;;
  check)
    TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
    GOT=$("$TOOLS/apksigner" verify --print-certs "$2" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
    [ "$GOT" = "$WANT" ] || { echo "::error::The app is signed with another key ($GOT)."; exit 1; }
    echo "The app is signed with the right key." ;;
esac
