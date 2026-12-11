#!/usr/bin/env bash
# Turn a directory holding the release's debs (amd64 and arm64) into a signed flat apt repository, so a deb installed
# from a GitHub release updates with apt like any other package.
#
#   scripts/apt-repo.sh <channel> <dir>
#
# <channel> is snapshot or release. Writes Packages, Packages.gz, Release, InRelease, Release.gpg and the public key
# aether-archive-keyring.gpg into <dir>, all uploaded beside the debs as release files. The armored private key comes
# from $APT_SIGNING_KEY. A snapshot's repository is the `snapshot` prerelease (releases/download/snapshot/) and a
# release's is whichever release is latest (releases/latest/download/), which GitHub moves only once every file of a
# new release is up. docs/install.md has the sources line.
set -euo pipefail

[ $# -eq 2 ] || { sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
channel=$1 dir=$2
case $channel in
  snapshot) suite=snapshot label="Aether Snapshot" ;;
  release) suite=stable label=Aether ;;
  *) echo "not a channel: '$channel'" >&2; exit 2 ;;
esac
[ -n "${APT_SIGNING_KEY:-}" ] || { echo "APT_SIGNING_KEY is not set" >&2; exit 2; }
debs=("$dir"/*.deb)
[ -f "${debs[0]}" ] || { echo "no .deb in $dir" >&2; exit 2; }
# The architectures the debs are built for (amd64, arm64), which the Release file lists for apt.
arches=$(for d in "${debs[@]}"; do dpkg-deb -f "$d" Architecture; done | sort -u | paste -sd' ' -)

GNUPGHOME=$(mktemp -d)
export GNUPGHOME
trap 'rm -rf "$GNUPGHOME"' EXIT
gpg --batch --quiet --import <<<"$APT_SIGNING_KEY"
key=$(gpg --batch --with-colons --list-secret-keys | awk -F: '$1 == "fpr" { print $10; exit }')
[ -n "$key" ] || { echo "APT_SIGNING_KEY holds no secret key" >&2; exit 2; }

cd "$dir"
# apt joins the base URL and Filename as text, so a leading ./ would reach GitHub as /./ in the path.
apt-ftparchive packages . | sed 's|^Filename: \./|Filename: |' > Packages
gzip -9nkf Packages
# The suite and label never change: apt refuses a repository whose Release changes them until the person accepts it.
apt-ftparchive -o "APT::FTPArchive::Release::Origin=Meshtastic" -o "APT::FTPArchive::Release::Label=$label" \
  -o "APT::FTPArchive::Release::Suite=$suite" -o "APT::FTPArchive::Release::Codename=$suite" \
  -o "APT::FTPArchive::Release::Architectures=$arches" release . > "$GNUPGHOME/Release"
mv "$GNUPGHOME/Release" Release
gpg --batch --yes --local-user "$key" --clearsign --digest-algo SHA512 --output InRelease Release
gpg --batch --yes --local-user "$key" --armor --detach-sign --digest-algo SHA512 --output Release.gpg Release
gpg --batch --export "$key" > aether-archive-keyring.gpg
echo "signed the $channel apt repository in $dir with $key: $(grep -c '^Package:' Packages) package(s)"
