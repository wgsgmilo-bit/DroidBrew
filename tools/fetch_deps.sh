#!/bin/sh
# Fetches the jpgd JPEG decoder (public domain / Apache 2.0) into 3ds/source.
# Run this once before the first 3DS build.
set -e

cd "$(dirname "$0")/.."
BASE="https://raw.githubusercontent.com/richgel999/jpeg-compressor/master"

mkdir -p 3ds/source
curl -fL -o 3ds/source/jpgd.h "$BASE/jpgd.h"
curl -fL -o 3ds/source/jpgd.cpp "$BASE/jpgd.cpp"

echo "jpgd ready in 3ds/source"
