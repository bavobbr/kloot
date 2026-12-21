#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export CGO_ENABLED=0 GOARCH=amd64
mkdir -p bin
for target in linux windows; do
    GOOS="$target" go build -trimpath -ldflags="-s -w" -o "bin/kloot-$target" launcher.go
done
