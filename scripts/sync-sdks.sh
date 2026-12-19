#!/usr/bin/env bash
# Copies the single-file SDKs into the website so customers can `curl -O https://HOST/sdk/linecause.py`.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p frontend/public/sdk
cp sdk-python/linecause.py frontend/public/sdk/linecause.py
cp sdk-node/linecause.js frontend/public/sdk/linecause.js
cp sdk-node/linecause.d.ts frontend/public/sdk/linecause.d.ts
echo "SDK files copied to frontend/public/sdk"
