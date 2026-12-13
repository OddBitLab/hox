#!/bin/sh
# Sign a Hox update manifest with the publisher's Ed25519 private key.
# Usage: scripts/sign-update-manifest.sh <manifest> <private-key.pem>
# Writes <manifest>.sig containing the base64-encoded detached signature.
set -eu
if [ "$#" -ne 2 ]; then
    echo "usage: $0 <manifest> <private-key.pem>" >&2
    exit 2
fi
manifest=$1
key=$2
[ -f "$manifest" ] || { echo "manifest not found: $manifest" >&2; exit 1; }
[ -f "$key" ] || { echo "private key not found: $key" >&2; exit 1; }
raw="$manifest.sig.raw"
trap 'rm -f "$raw"' EXIT HUP INT TERM
openssl pkeyutl -sign -rawin -inkey "$key" -in "$manifest" -out "$raw"
openssl base64 -A -in "$raw" > "$manifest.sig"
printf '\n' >> "$manifest.sig"
rm -f "$raw"
trap - EXIT HUP INT TERM
