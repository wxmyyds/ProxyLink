#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
version=$(sh ci/version.sh)
[[ $version =~ ^test-[0-9a-f]{7}$ && $version == "test-${BUILD_SHA:0:7}" ]]
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/webroot" dist
files=(module.prop skip_mount customize.sh service.sh action.sh control.sh core.sh uninstall.sh config.yaml
       webroot/index.html webroot/app.js webroot/style.css)
for file in "${files[@]}"; do cp "module/$file" "$stage/$file"; done
sed -i "s/@COMMIT@/${version#test-}/" "$stage/module.prop"
cp LICENSE "$stage/LICENSE"
files+=(LICENSE)
archive=$PWD/dist/ProxyLink-KernelSU-arm64.zip
rm -f "$archive"
(cd "$stage" && zip -q -9 "$archive" "${files[@]}")
unzip -tq "$archive"
unzip -p "$archive" LICENSE | cmp - LICENSE
diff -u <(printf '%s\n' "${files[@]}" | sort) <(unzip -Z1 "$archive" | sort)
[[ $(stat -c %s "$archive") -lt 131072 ]]
unzip -p "$archive" module.prop | grep -Fx 'id=proxylink'
unzip -p "$archive" module.prop | grep -Fx "version=$version"
unzip -p "$archive" module.prop | grep -Fx 'versionCode=1'
sha256sum "$archive"
