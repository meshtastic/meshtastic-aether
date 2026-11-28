#!/usr/bin/env bash
# Stamp a CI Android build with its version and identity, before it is built.
#
#   scripts/stamp-build.sh <label> <code> <channel>
#
# <label> is the version shown to people (0.1.0, or 0.1.0-SNAPSHOT-abc1234), <code> the commit count of the built
# commit and <channel> release, snapshot or dev. It writes the label and code as the Android versionName and
# versionCode into androidApp/module.yaml, which takes no variables. The code rises with every commit on main, so every
# build of a channel installs over the one before. A snapshot is also its own app: application id
# org.meshtastic.aether.snapshot and the label "Aether Snapshot", so it installs beside a release, updates only from
# snapshots and keeps its own settings. Its https deep links name aether-snapshot.meshtastic.org, the snapshot's web
# app. The namespace, and so the code, stays org.meshtastic.aether.
# BuildInfo carries the same values from the AETHER_BUILD_* variables (plugins/build-info).
# Never commit the result: a local build keeps the dev values.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
android="$root/androidApp/module.yaml"
strings="$root/androidApp/res/values/strings.xml"
manifest="$root/androidApp/src/AndroidManifest.xml"

[ $# -eq 3 ] || { sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
label=$1 code=$2 channel=$3
[[ $label =~ ^[0-9A-Za-z.+-]+$ ]] || { echo "not a label: '$label'" >&2; exit 2; }
[[ $code =~ ^[1-9][0-9]*$ ]] || { echo "not a build code: '$code'" >&2; exit 2; }
[[ $channel =~ ^(release|snapshot|dev)$ ]] || { echo "not a channel: '$channel'" >&2; exit 2; }

sed -i.bak -e "s/^    versionName: .*/    versionName: $label/" -e "s/^    versionCode: .*/    versionCode: $code/" "$android"
rm -f "$android.bak"
if ! grep -q "versionCode: $code\$" "$android" || ! grep -q "versionName: $label\$" "$android"; then
  echo "stamping did not take; check the patterns against $android" >&2
  exit 1
fi

if [ "$channel" = snapshot ]; then
  sed -i.bak -e "s/^    applicationId: org\.meshtastic\.aether\$/    applicationId: org.meshtastic.aether.snapshot/" "$android"
  sed -i.bak -e 's|<string name="app_name">Aether</string>|<string name="app_name">Aether Snapshot</string>|' "$strings"
  sed -i.bak -e 's|android:host="aether\.meshtastic\.org"|android:host="aether-snapshot.meshtastic.org"|' "$manifest"
  rm -f "$android.bak" "$strings.bak" "$manifest.bak"
  if ! grep -q "^    applicationId: org\.meshtastic\.aether\.snapshot\$" "$android" ||
    ! grep -q '<string name="app_name">Aether Snapshot</string>' "$strings" ||
    ! grep -q 'android:host="aether-snapshot.meshtastic.org"' "$manifest"; then
    echo "the snapshot identity did not take; check the patterns against $android, $strings and $manifest" >&2
    exit 1
  fi
fi
echo "stamped $label (code $code, $channel)"
