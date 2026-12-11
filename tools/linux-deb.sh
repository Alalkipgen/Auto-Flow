#!/usr/bin/env bash
# The Linux .deb — build it (jpackage, :app-desktop:packageDeb), label it with its SHA-256 and a manifest,
# then on this disposable runner install it with apt, launch the INSTALLED app headlessly (tools/desktop-smoke.sh) and
# remove it again. Only a package that passed is copied to $DEB_DIST for the artifact. Usage: tools/linux-deb.sh
set -euo pipefail
out="${SMOKE_OUT:?Set SMOKE_OUT to the evidence directory}"
dist="${DEB_DIST:?Set DEB_DIST to the artifact directory}"
mkdir -p "$out" "$dist"
command -v fakeroot > /dev/null || bash "$(dirname "$0")/ci-apt-install.sh" fakeroot

bash gradlew :app-desktop:packageDeb --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx1600m -Dfile.encoding=UTF-8' \
    -Pkotlin.compiler.execution.strategy=in-process -Pcompose.desktop.verbose=true 2>&1 | tee "$out/package-deb.log"

shopt -s nullglob
built=(app-desktop/build/compose/binaries/main/deb/*.deb)
[ "${#built[@]}" -eq 1 ] || { echo "::error title=Linux .deb::expected exactly one .deb, found ${#built[@]}"; exit 1; }
name="$(basename "${built[0]}")"
[[ "$name" =~ ^autoflow_([0-9]+\.[0-9]+\.[0-9]+)(-[0-9]+)?_amd64\.deb$ ]] || { echo "::error title=Linux .deb::unexpected name $name"; exit 1; }
version="${BASH_REMATCH[1]}"
dpkg-deb --info "${built[0]}" > "$out/deb-info.txt"
dpkg-deb --contents "${built[0]}" > "$out/deb-contents.txt"
grep -q '^ Package: autoflow$' "$out/deb-info.txt" || { echo "::error title=Linux .deb::the package is not called autoflow"; exit 1; }
grep -q "^ Version: $version" "$out/deb-info.txt" || { echo "::error title=Linux .deb::the package version is not $version"; exit 1; }
grep -q '\./opt/autoflow/bin/AutoFlow$' "$out/deb-contents.txt" || { echo "::error title=Linux .deb::no /opt/autoflow/bin/AutoFlow"; exit 1; }

# Install -> launch the installed app -> remove (user data in ~/.autoflow is never part of the package).
# jpackage's postinst adds the menu entry with xdg-desktop-menu, which stops with "No writable system menu directory
# found" when /usr/share/desktop-directories is missing. A desktop Debian / Ubuntu has it (its menu packages); the runner
# is a server image, so it gets the empty directory a desktop has (release notes: the same line for a desktop-less
# system). Every apt line goes to the evidence, and to the log when the install fails.
[ -d /usr/share/desktop-directories ] || { echo "::notice title=Linux .deb::runner has no /usr/share/desktop-directories (server image) - created as on a desktop"; sudo mkdir -p /usr/share/desktop-directories; }
bash "$(dirname "$0")/ci-apt-sources.sh"
sudo timeout 240 apt-get -o Acquire::Retries=3 update -qq || true
if ! sudo timeout 600 apt-get -o Acquire::Retries=3 install -y --no-install-recommends "./${built[0]}" > "$out/apt-install.log" 2>&1; then
    cat "$out/apt-install.log"; echo "::error title=Linux .deb::apt could not install the package (apt-install.log)"; exit 1
fi
menus=(); for d in /usr/share/applications /usr/local/share/applications; do [ -d "$d" ] && menus+=("$d"); done
grep -rl "AutoFlow" "${menus[@]}" > "$out/menu-entry.txt" || { echo "::error title=Linux .deb::no menu entry in ${menus[*]}"; exit 1; }
test -x /opt/autoflow/bin/AutoFlow
SMOKE_OUT="$out" bash "$(dirname "$0")/desktop-smoke.sh" /opt/autoflow/bin/AutoFlow
sudo apt-get remove -y autoflow > "$out/apt-remove.log" 2>&1 || { cat "$out/apt-remove.log"; echo "::error title=Linux .deb::apt could not remove the package"; exit 1; }
[ ! -e /opt/autoflow/bin/AutoFlow ] || { echo "::error title=Linux .deb::apt remove left /opt/autoflow/bin/AutoFlow"; exit 1; }

sha7="${GITHUB_SHA:-$(git rev-parse HEAD)}"; sha7="${sha7:0:7}"
cp "${built[0]}" "$dist/$name"
(cd "$dist" && sha256sum "$name" > "$name.sha256")
sha="$(cut -d' ' -f1 < "$dist/$name.sha256")"
{
    echo "Auto Flow $version Linux package (.deb, amd64) - Debian / Ubuntu. Install: sudo apt install ./$name"
    echo "file: $name"; echo "bytes: $(stat -c %s "$dist/$name")"; echo "sha256: $sha"
    echo "source commit: ${GITHUB_SHA:-$(git rev-parse HEAD)}"
    echo "run: ${GITHUB_SERVER_URL:-}/${GITHUB_REPOSITORY:-}/actions/runs/${GITHUB_RUN_ID:-}"
    echo "installs to /opt/autoflow (menu: Auto Flow); remove: sudo apt remove autoflow; user data in ~/.autoflow is kept."
    echo "playback needs VLC 3.0.x (sudo apt install vlc); still frames and Exact frame do not."
} > "$dist/MANIFEST.txt"
cp docs/V1-QA.md "$dist/V1-QA.md"
echo "DEB_ARTIFACT=autoflow-linux-deb-$sha7" >> "${GITHUB_ENV:-/dev/null}"
echo "::notice title=Linux .deb SHA-256::$sha  $name"
