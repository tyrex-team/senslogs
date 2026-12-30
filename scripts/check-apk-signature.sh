#!/bin/bash
# Fails unless the APK is signed with the key that signed v2.3.
set -euo pipefail
EXPECTED="a55fc7c71767335b9b1fd6c33bd65d378be52dbd0219842303f6ed24ff3990b7"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
APKSIGNER="$(ls -d "$SDK"/build-tools/*/apksigner | sort -V | tail -1)"
DIGEST="$("$APKSIGNER" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
if [ "$DIGEST" != "$EXPECTED" ]; then
    echo "Signed with $DIGEST, expected $EXPECTED" >&2
    exit 1
fi
echo "Signed with the release key"
