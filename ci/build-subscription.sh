#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]]
out=$1
controller=$out/jniLibs/arm64-v8a/libproxylink_subscription.so
licenses=$out/assets/licenses
mkdir -p "${controller%/*}" "$licenses"
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go -C app/subscription build \
    -mod=readonly -trimpath -buildvcs=false -buildmode=pie -ldflags='-s -w' -o "$controller" .
readelf -h "$controller" | grep -E 'Machine: +AArch64'
go version -m "$controller" | grep -F 'GOOS=android'
goroot=$(go -C app/subscription env GOROOT)
yaml=$(go -C app/subscription list -mod=readonly -m -f '{{.Dir}}' go.yaml.in/yaml/v3)
cp "$goroot/LICENSE" "$licenses/Go-LICENSE"
cp "$yaml/LICENSE" "$licenses/yaml-LICENSE"
cp "$yaml/NOTICE" "$licenses/yaml-NOTICE"
