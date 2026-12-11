#!/usr/bin/env bash
# CI only: puts the Ubuntu apt sources back when a runner came up without them. Some ubuntu-26.04 runners (image
# 20261207.23.1 on AWS, actions/runner-images#15501) boot with an empty /etc/apt/sources.list.d/ubuntu.sources, so
# apt reads only packages.microsoft.com and every Ubuntu package is "Unable to locate" (libvlc-dev, xdotool). Writing
# the deb822 source again, as cloud-init's template does, fixes such a runner; a runner with its sources is left as is.
set -u
src=${CI_APT_SOURCES:-/etc/apt/sources.list.d/ubuntu.sources}
list=${CI_APT_LIST:-/etc/apt/sources.list}
mirrors=${CI_APT_MIRRORS:-/etc/apt/apt-mirrors.txt}
osr=${CI_OS_RELEASE:-/etc/os-release}
[ -r "$osr" ] || exit 0
ID=; VERSION_CODENAME=; UBUNTU_CODENAME=
. "$osr"
[ "$ID" = ubuntu ] || exit 0
[ -s "$src" ] && exit 0
grep -qsE '^[[:space:]]*deb[[:space:]].*ubuntu' "$list" && exit 0
codename=${VERSION_CODENAME:-$UBUNTU_CODENAME}
[ -n "$codename" ] || { echo "::warning::$src is empty and the Ubuntu codename is unknown; apt sources left as they are"; exit 0; }
if [ -s "$mirrors" ]; then uris="mirror+file:$mirrors"; else uris=http://archive.ubuntu.com/ubuntu; fi
echo "::warning::$src was empty on this runner (actions/runner-images#15501); writing the Ubuntu sources for $codename again"
sudo=sudo
if [ "$(id -u)" = 0 ] || [ -n "${CI_APT_SOURCES:-}" ]; then sudo=; fi # a test writes its own file
$sudo tee "$src" > /dev/null <<SOURCES
Types: deb
URIs: $uris
Suites: $codename $codename-updates $codename-backports
Components: main restricted universe multiverse
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg

Types: deb
URIs: http://security.ubuntu.com/ubuntu
Suites: $codename-security
Components: main restricted universe multiverse
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
SOURCES
