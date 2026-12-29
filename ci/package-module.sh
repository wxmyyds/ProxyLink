#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
version=v1.19.34
revision=0455d0d28c4526937380505153e65a843d8612e8
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/bin" "$stage/webroot" dist
cp module/{module.prop,skip_mount,customize.sh,service.sh,action.sh,control.sh,uninstall.sh,config.yaml} "$stage/"
cp module/webroot/{index.html,app.js,style.css} "$stage/webroot/"
fetch() { curl --proto '=https' --proto-redir '=https' -fsSL --retry 3 --max-time 150 "$1" -o "$2"; }
fetch "https://github.com/MetaCubeX/mihomo/releases/download/$version/mihomo-android-arm64-v8-$version.gz" "$stage/core.gz"
echo "48a71fc6a68e2909587176e0ab7185d8f2fac298fa96ccdacf30ea86ab2359b5  $stage/core.gz" | sha256sum -c -
gzip -dc "$stage/core.gz" > "$stage/bin/mihomo"
rm "$stage/core.gz"
echo "1369bebba2b7a6fe971fe6ece0cb5aa18c81e49c89dd8340f43e5e7583d3da36  $stage/bin/mihomo" | sha256sum -c -
chmod 700 "$stage/bin/mihomo"
fetch "https://raw.githubusercontent.com/MetaCubeX/mihomo/$revision/LICENSE" "$stage/LICENSE-Mihomo"
echo "3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986  $stage/LICENSE-Mihomo" | sha256sum -c -
printf 'Mihomo %s (GPL-3.0) · MetaCubeX and contributors\nSource: https://github.com/MetaCubeX/mihomo/tree/%s\n' "$version" "$revision" > "$stage/NOTICE"
archive=$PWD/dist/ProxyLink-KernelSU-arm64.zip
(cd "$stage" && zip -q -r "$archive" .)
unzip -tq "$archive"
unzip -p "$archive" module.prop | grep -Fx 'id=proxylink'
