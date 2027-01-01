#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
version=$(sh ci/version.sh)
[[ $version =~ ^test-[0-9a-f]{7}$ && $version == "test-${BUILD_SHA:0:7}" ]]
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/webroot" "$stage/licenses" dist
files=(module.prop skip_mount customize.sh service.sh action.sh control.sh core.sh uninstall.sh config.yaml
       webroot/index.html webroot/app.js webroot/style.css)
for file in "${files[@]}"; do cp "module/$file" "$stage/$file"; done
sed -i "s/@COMMIT@/${version#test-}/" "$stage/module.prop"
cp LICENSE "$stage/LICENSE"

# Build only the one-shot editor, not a proxy core. Copy notices from the
# exact toolchain and checksum-pinned module used to produce the executable.
controller=$stage/subscription-controller
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go -C module/subscription build \
    -mod=readonly -trimpath -buildvcs=false -buildmode=pie -ldflags='-s -w' -o "$controller" .
readelf -h "$controller" | grep -E 'Machine: +AArch64'
go version -m "$controller" | grep -F 'GOOS=android'
goroot=$(go -C module/subscription env GOROOT)
yaml=$(go -C module/subscription list -mod=readonly -m -f '{{.Dir}}' go.yaml.in/yaml/v3)
cp "$goroot/LICENSE" "$stage/licenses/Go-LICENSE"
cp "$yaml/LICENSE" "$stage/licenses/yaml-LICENSE"
cp "$yaml/NOTICE" "$stage/licenses/yaml-NOTICE"
files+=(LICENSE subscription-controller licenses/Go-LICENSE licenses/yaml-LICENSE licenses/yaml-NOTICE)
archive=$PWD/dist/ProxyLink-KernelSU-arm64.zip
rm -f "$archive"
(cd "$stage" && zip -q -9 "$archive" "${files[@]}")
unzip -tq "$archive"
unzip -p "$archive" LICENSE | cmp - LICENSE
unzip -p "$archive" subscription-controller | cmp - "$controller"
unzip -p "$archive" licenses/Go-LICENSE | cmp - "$goroot/LICENSE"
unzip -p "$archive" licenses/yaml-LICENSE | cmp - "$yaml/LICENSE"
unzip -p "$archive" licenses/yaml-NOTICE | cmp - "$yaml/NOTICE"
diff -u <(printf '%s\n' "${files[@]}" | sort) <(unzip -Z1 "$archive" | sort)
[[ $(stat -c %s "$archive") -lt $((2 * 1024 * 1024)) ]]
unzip -p "$archive" module.prop | grep -Fx 'id=proxylink'
unzip -p "$archive" module.prop | grep -Fx "version=$version"
unzip -p "$archive" module.prop | grep -Fx 'versionCode=1'
sha256sum "$archive"
