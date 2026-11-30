#!/usr/bin/env bash
# Stamp a CI Android build with its version and identity, before it is built.
#
#   scripts/stamp-build.sh <label> <code> <channel>
#
# <label> is the version shown to people (0.1.0, or 0.1.0-SNAPSHOT-abc1234), <code> the commit count of the built
# commit and <channel> release, snapshot or dev. It writes the label and code as the Android versionName and
# versionCode into androidApp/module.yaml, which takes no variables. The code rises with every commit on main, so every
# build of a channel installs over the one before. Each channel is its own app, so the three install side by side,
# update only from their own channel and keep their own settings: the committed files are the dev identity
# (org.meshtastic.aether.dev, "Aether Dev"), a release is stamped org.meshtastic.aether and "Aether", and a snapshot
# org.meshtastic.aether.snapshot and "Aether Snapshot", with its https deep links on aether-snapshot.meshtastic.org,
# the snapshot's web app. The namespace, and so the code, stays org.meshtastic.aether.
# BuildInfo carries the same values from the AETHER_BUILD_* variables (plugins/build-info).
# Never commit the result: a local build keeps the dev values.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
android="$root/androidApp/module.yaml"
strings="$root/androidApp/res/values/strings.xml"
manifest="$root/androidApp/src/AndroidManifest.xml"

[ $# -eq 3 ] || { sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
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

case $channel in
  release) app_id=org.meshtastic.aether app_name=Aether host=aether.meshtastic.org ;;
  snapshot) app_id=org.meshtastic.aether.snapshot app_name="Aether Snapshot" host=aether-snapshot.meshtastic.org ;;
  dev) app_id=org.meshtastic.aether.dev app_name="Aether Dev" host=aether.meshtastic.org ;;
esac
sed -i.bak -e "s/^    applicationId: org\.meshtastic\.aether\.dev\$/    applicationId: $app_id/" "$android"
sed -i.bak -e "s|<string name=\"app_name\">Aether Dev</string>|<string name=\"app_name\">$app_name</string>|" "$strings"
sed -i.bak -e "s|android:host=\"aether\.meshtastic\.org\"|android:host=\"$host\"|" "$manifest"
rm -f "$android.bak" "$strings.bak" "$manifest.bak"
if ! grep -q "^    applicationId: ${app_id//./\\.}\$" "$android" ||
  ! grep -q "<string name=\"app_name\">$app_name</string>" "$strings" ||
  ! grep -q "android:host=\"$host\"" "$manifest"; then
  echo "the $channel identity did not take; check the patterns against $android, $strings and $manifest" >&2
  exit 1
fi
echo "stamped $label (code $code, $channel, $app_id)"
