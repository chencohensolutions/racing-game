#!/usr/bin/env bash
# Puts a bundle on Google Play's internal testing, so the testers' phones update by themselves.
#   PLAY_SERVICE_ACCOUNT_JSON='{...}' tools/play/upload.sh game.aab 0.38 notes.md
# The service account is a Google Cloud one that Play Console lets release this game to testing.
set -euo pipefail
aab="$1" version="$2" notes="$3"
package=com.scootovergames.racing
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

jq -r .private_key <<< "$PLAY_SERVICE_ACCOUNT_JSON" > "$work/key.pem"
email="$(jq -r .client_email <<< "$PLAY_SERVICE_ACCOUNT_JSON")"

# A signed token request, as Google's sign-in for service accounts wants it.
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
now="$(date +%s)"
header="$(printf '{"alg":"RS256","typ":"JWT"}' | b64)"
claims="$(jq -cn --arg iss "$email" --argjson iat "$now" \
  '{iss: $iss, scope: "https://www.googleapis.com/auth/androidpublisher", aud: "https://oauth2.googleapis.com/token", iat: $iat, exp: ($iat + 3600)}' | b64)"
signature="$(printf '%s.%s' "$header" "$claims" | openssl dgst -sha256 -sign "$work/key.pem" | b64)"
token="$(curl -sS https://oauth2.googleapis.com/token \
  --data-urlencode grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer \
  --data-urlencode "assertion=$header.$claims.$signature" | jq -r '.access_token // empty')"
[ -n "$token" ] || { echo "::error::Google refused the service account's sign-in."; exit 1; }

api="https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$package"
upload="https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$package"
answer="$work/answer.json"

# Asks Google Play and keeps its answer. False when it refuses.
ask() {
  local status
  status="$(curl -sS -o "$answer" -w '%{http_code}' -H "Authorization: Bearer $token" "$@")"
  [ "$status" -lt 400 ]
}
refused() {
  echo "::error::Google Play refused: $(jq -r '.error.message // empty' "$answer" 2>/dev/null)"
  cat "$answer"
  exit 1
}

ask -X POST -H "Content-Length: 0" "$api/edits" || refused
edit="$(jq -r .id "$answer")"
ask -X POST -H "Content-Type: application/octet-stream" --data-binary "@$aab" "$upload/edits/$edit/bundles?uploadType=media" || refused
code="$(jq -r .versionCode "$answer")"

release() {
  jq -n --arg code "$code" --arg name "$version" --arg status "$1" --rawfile notes "$notes" \
    '{track: "internal", releases: [{name: $name, versionCodes: [$code], status: $status, releaseNotes: [{language: "en-US", text: $notes[0:500]}]}]}' \
    > "$work/track.json"
  ask -X PUT -H "Content-Type: application/json" --data-binary "@$work/track.json" "$api/edits/$edit/tracks/internal" &&
    ask -X POST -H "Content-Length: 0" "$api/edits/$edit:commit"
}

if release completed; then
  echo "Version $version ($code) is on Google Play's internal testing."
elif grep -qi "draft app" "$answer"; then
  # Until the game's first release is approved, Google Play only takes drafts.
  release draft || refused
  echo "::warning::Version $version ($code) is a draft in Play Console. Open Internal testing there and release it by hand. This ends after the game's first approval."
else
  refused
fi
