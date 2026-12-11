#!/usr/bin/env bash
# Wrap the desktop executable jar in this OS's native installer: .deb and .AppImage on Linux, .dmg on macOS, .msi on
# Windows.
#
#   scripts/package-desktop.sh <label> <platform-id> <executable-jar> <out-dir>
#
# <label> is the version shown to people (0.1.0 or 0.1.0-SNAPSHOT-abc1234) and <platform-id> the suffix the files
# carry (linux-x64, linux-arm64, macos-arm64, windows-x64). The installer is
# out-dir/aether-<label>-desktop-<platform-id>.<ext>.
# It bundles a jlinked JetBrains Runtime, found in the Kotlin Toolchain's cache (run `./kotlin package` first, so the
# Toolchain has downloaded it) or at $AETHER_JDK, which must be a JBR SDK with jlink and jpackage.
# The AppImage downloads appimagetool and its runtime, pinned by SHA-256, and needs no FUSE to build. A release or
# snapshot one carries AppImageUpdate information for its channel's GitHub release, with an .AppImage.zsync beside it.
# On macOS the dmg carries the Bluetooth and local-network usage strings and is signed ad hoc.
# jpackage needs a numeric version: the leading X.Y.Z of <label>, with the major raised by one on macOS, which rejects 0.
# With AETHER_BUILD_CHANNEL=snapshot (set by CI) the installer is its own app, "Aether Snapshot": its own deb package,
# bundle identifier and Windows upgrade code, so it installs beside a release and never upgrades or replaces one.
# A snapshot deb's version also carries $AETHER_BUILD_CODE (0.2.0+180), so apt sees each snapshot as newer than the last.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)

[ $# -eq 4 ] || { sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
label=$1 id=$2 jar=$3 out=$4
[[ $label =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)([0-9A-Za-z.+-]*)$ ]] || { echo "not a label: '$label'" >&2; exit 2; }
major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
[ -f "$jar" ] || { echo "no jar at $jar" >&2; exit 2; }

case $id in
  linux-*) type=deb; ext=deb; icon=$root/desktopApp/resources/icon.png ;;
  macos-*) type=dmg; ext=dmg; icon=$root/desktopApp/packaging/icon.icns; major=$((10#$major + 1)) ;;
  windows-*) type=msi; ext=msi; icon=$root/desktopApp/packaging/icon.ico ;;
  *) echo "not a platform id: '$id'" >&2; exit 2 ;;
esac
version="$((10#$major)).$((10#$minor)).$((10#$patch))"
deb_version=$version
if [ "${AETHER_BUILD_CHANNEL:-}" = snapshot ] && [ "$type" = deb ]; then
  [[ ${AETHER_BUILD_CODE:-} =~ ^[0-9]+$ ]] || { echo "a snapshot deb needs AETHER_BUILD_CODE, got '${AETHER_BUILD_CODE:-}'" >&2; exit 2; }
  deb_version="$version+$AETHER_BUILD_CODE"
fi

if [ "${AETHER_BUILD_CHANNEL:-}" = snapshot ]; then
  name="Aether Snapshot" deb_name=aether-snapshot bundle_id=org.meshtastic.aether.snapshot
  upgrade_uuid=a6852a93-1a35-47ba-b403-df1dc3c08a74
else
  name=Aether deb_name=aether bundle_id=org.meshtastic.aether
  upgrade_uuid=6f3b8f0e-2d4a-4c57-9b1e-7a5d3c2e8f41
fi

find_jdk() {
  if [ -n "${AETHER_JDK:-}" ]; then echo "$AETHER_JDK"; return; fi
  local roots=() r tool
  [ -n "${KOTLIN_SHARED_CACHE_DIR:-}" ] && roots+=("$KOTLIN_SHARED_CACHE_DIR")
  roots+=("$HOME/.cache/JetBrains/Kotlin" "$HOME/Library/Caches/JetBrains/Kotlin")
  [ -n "${LOCALAPPDATA:-}" ] && roots+=("$LOCALAPPDATA/JetBrains/Kotlin")
  for r in "${roots[@]}"; do
    [ -d "$r" ] || continue
    tool=$(find "$r" -path '*jbrsdk*' -path '*/bin/jpackage*' 2>/dev/null | sort | tail -1)
    [ -n "$tool" ] && { dirname "$(dirname "$tool")"; return; }
  done
  echo "no JBR SDK found: run ./kotlin package first, or set AETHER_JDK" >&2
  return 1
}
jdk=$(find_jdk)

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/in" "$out"
cp "$jar" "$work/in/aether.jar"

# What the Compose desktop app and the SDK transports load; `jdeps` over the jar's libraries is the check for a new one.
modules=java.base,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.sql,jdk.httpserver,jdk.unsupported,jdk.crypto.ec
"$jdk/bin/jlink" --add-modules "$modules" --strip-debug --no-header-files --no-man-pages --output "$work/runtime"

common=(--input "$work/in" --main-jar aether.jar --runtime-image "$work/runtime"
  --name "$name" --app-version "$version" --vendor "Meshtastic LLC" --copyright "Meshtastic LLC"
  --description "Ambient music shaped by the packets your Meshtastic node hears" --icon "$icon"
  --java-options --enable-native-access=ALL-UNNAMED --dest "$work/dist")

# jpackage names each dependency by running `dpkg -S` on the build host, so a deb built on Ubuntu 24.04 or later
# requires libasound2t64 and libpng16-16t64, which Debian 12 and Raspberry Pi OS lack; the plain names resolve on both.
# jpackage takes only a numeric version, so a snapshot's build code goes into the control file here.
fix_deb_control() {
  local deb=$1 tree=$work/debtree
  dpkg-deb -R "$deb" "$tree"
  sed -i -E "s/^Version: .*/Version: $deb_version/" "$tree/DEBIAN/control"
  sed -i -E '/^(Depends|Pre-Depends|Recommends):/ s/(lib[a-z0-9.+-]*)t64([,( ]|$)/\1\2/g' "$tree/DEBIAN/control"
  ! grep -E '^(Depends|Pre-Depends|Recommends):.*t64' "$tree/DEBIAN/control" || { echo "a t64 dependency survived" >&2; return 1; }
  # jpackage finds the runtime's libraries with dpkg -S, so a build host without them yields a deb that installs and
  # cannot play.
  grep -qE '^Depends:.*\blibasound2\b' "$tree/DEBIAN/control" || { echo "the deb does not depend on libasound2" >&2; return 1; }
  # A headless system (Raspberry Pi OS Lite, a server) has no menu directory, where xdg-desktop-menu exits 3 and fails
  # the install or removal.
  sed -i -E '/xdg-desktop-menu (install|uninstall) / s/$/ || true/' "$tree/DEBIAN/postinst" "$tree/DEBIAN/prerm"
  grep -q 'xdg-desktop-menu install .* || true$' "$tree/DEBIAN/postinst" || { echo "postinst menu call not guarded" >&2; return 1; }
  grep -q 'xdg-desktop-menu uninstall .* || true$' "$tree/DEBIAN/prerm" || { echo "prerm menu call not guarded" >&2; return 1; }
  dpkg-deb -b --root-owner-group "$tree" "$deb" >/dev/null
}

# The same app as the deb, as one file that runs from anywhere: jpackage's app-image plus an AppRun and desktop entry,
# packed by appimagetool with the type2 runtime. Bump a version with both of its hashes.
build_appimage() {
  local arch tool_sha runtime_sha tools=$work/appimage-tools appdir=$work/$deb_name.AppDir
  case $id in
    linux-x64) arch=x86_64
      tool_sha=ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0
      runtime_sha=2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d ;;
    linux-arm64) arch=aarch64
      tool_sha=f0837e7448a0c1e4e650a93bb3e85802546e60654ef287576f46c71c126a9158
      runtime_sha=00cbdfcf917cc6c0ff6d3347d59e0ca1f7f45a6df1a428a0d6d8a78664d87444 ;;
    *) echo "no AppImage for '$id'" >&2; return 1 ;;
  esac
  mkdir -p "$tools"
  curl -fsSL --retry 5 --retry-delay 10 --connect-timeout 10 --max-time 300 -o "$tools/appimagetool" \
    "https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-$arch.AppImage"
  curl -fsSL --retry 5 --retry-delay 10 --connect-timeout 10 --max-time 300 -o "$tools/runtime" \
    "https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-$arch"
  printf '%s  %s\n' "$tool_sha" "$tools/appimagetool" "$runtime_sha" "$tools/runtime" | sha256sum -c --quiet -
  chmod +x "$tools/appimagetool"

  "$jdk/bin/jpackage" --type app-image "${common[@]}"
  mv "$work/dist/$name" "$appdir"
  cat >"$appdir/AppRun" <<EOF
#!/bin/sh
here=\$(dirname "\$(readlink -f "\$0")")
exec "\$here/bin/$name" "\$@"
EOF
  chmod +x "$appdir/AppRun"
  cp "$icon" "$appdir/$deb_name.png"
  cat >"$appdir/$deb_name.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=$name
Comment=Ambient music shaped by the packets your Meshtastic node hears
Exec=AppRun
Icon=$deb_name
Categories=AudioVideo;Audio;Network;
Terminal=false
EOF
  # A release or snapshot AppImage names its channel's GitHub release, so AppImageUpdate fetches only the changed blocks
  # of the newer one through the .zsync beside it. The .zsync names the AppImage by its file name, which is why this
  # packs under the uploaded name, from inside the output directory where appimagetool writes the .zsync.
  local update=() release
  case ${AETHER_BUILD_CHANNEL:-} in
    release) release=latest ;;
    snapshot) release=snapshot ;;
    *) release= ;;
  esac
  if [ -n "$release" ]; then
    local repo=${GITHUB_REPOSITORY:-meshtastic/meshtastic-aether}
    update=(-u "gh-releases-zsync|${repo%%/*}|${repo#*/}|$release|aether-*-desktop-$id.AppImage.zsync")
  fi
  # APPIMAGE_EXTRACT_AND_RUN runs appimagetool, itself an AppImage, without FUSE.
  (cd "$work/dist" && ARCH=$arch APPIMAGE_EXTRACT_AND_RUN=1 "$tools/appimagetool" --no-appstream \
    --runtime-file "$tools/runtime" "${update[@]}" "$appdir" "aether-$label-desktop-$id.AppImage" >&2)
  if [ -n "$release" ] && [ ! -f "$work/dist/aether-$label-desktop-$id.AppImage.zsync" ]; then
    echo "appimagetool wrote no .zsync" >&2
    return 1
  fi
}

case $type in
  deb)
    "$jdk/bin/jpackage" --type deb "${common[@]}" --license-file "$root/LICENSE" --linux-package-name "$deb_name" --linux-shortcut \
      --linux-menu-group "Audio;Network" --linux-app-category sound --linux-deb-maintainer developers@meshtastic.org
    fix_deb_control "$(find "$work/dist" -maxdepth 1 -name '*.deb')"
    build_appimage
    ;;
  dmg)
    # The Bluetooth and local-network strings are keys jpackage cannot add, and macOS ends the app on its first BLE use
    # without them, so build the bundle, add them, re-sign it ad hoc, and wrap that in the dmg.
    "$jdk/bin/jpackage" --type app-image "${common[@]}" --mac-package-name "$name" --mac-package-identifier "$bundle_id" \
      --mac-app-category utilities
    plist="$work/dist/$name.app/Contents/Info.plist"
    /usr/libexec/PlistBuddy -c "Add :NSBluetoothAlwaysUsageDescription string Aether uses Bluetooth to listen to a Meshtastic node." "$plist"
    /usr/libexec/PlistBuddy -c "Add :NSLocalNetworkUsageDescription string Aether uses your local network to reach a Meshtastic node over Wi-Fi." "$plist"
    codesign --force --deep --sign - "$work/dist/$name.app"
    "$jdk/bin/jpackage" --type dmg --app-image "$work/dist/$name.app" --name "$name" --app-version "$version" \
      --mac-package-name "$name" --mac-package-identifier "$bundle_id" --dest "$work/dmg"
    mv "$work"/dmg/*.dmg "$work/dist/"
    ;;
  msi)
    "$jdk/bin/jpackage" --type msi "${common[@]}" --win-menu --win-menu-group Meshtastic --win-shortcut --win-dir-chooser \
      --win-upgrade-uuid "$upgrade_uuid" # WiX shows a license as RTF, so LICENSE is left out
    ;;
esac

keep() {
  local built
  built=$(find "$work/dist" -maxdepth 1 -name "*.$1")
  [ "$(echo "$built" | wc -l)" -eq 1 ] && [ -n "$built" ] || { echo "expected one .$1 in $work/dist, got: $built" >&2; exit 1; }
  cp "$built" "$out/aether-$label-desktop-$id.$1"
  local shown=$version
  if [ "$1" = deb ]; then shown=$deb_version; fi
  echo "packaged $out/aether-$label-desktop-$id.$1 (app version $shown)"
}
keep "$ext"
if [ "$type" = deb ]; then keep AppImage; fi
if [ -f "$work/dist/aether-$label-desktop-$id.AppImage.zsync" ]; then
  cp "$work/dist/aether-$label-desktop-$id.AppImage.zsync" "$out/"
  echo "packaged $out/aether-$label-desktop-$id.AppImage.zsync"
fi
