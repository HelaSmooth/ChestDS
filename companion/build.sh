#!/bin/bash
# Builds the ChestDS companion mod for Minecraft 26.3 (unobfuscated, so plain javac against the game jar).
set -euo pipefail
cd "$(dirname "$0")"
C=.cache
[ -f $C/client.jar ] || { echo "Run fetch-libs first (see README)"; exit 1; }
CP=$(ls $C/libs/*.jar | tr '\n' ':')$C/client.jar
rm -rf build/classes && mkdir -p build/classes
javac --release 25 -nowarn -cp "$CP" -d build/classes $(find src -name '*.java')
cp src/fabric.mod.json build/classes/
V=$(python3 -I -c "import json;print(json.load(open('src/fabric.mod.json'))['version'])")
rm -f build/chestds-companion-$V.jar
(cd build/classes && zip -qr ../chestds-companion-$V.jar .)
echo "build/chestds-companion-$V.jar"
# ChestDS bundles it and adds it to 26.3 packs
cp "build/chestds-companion-$V.jar" ../ZalithLauncher/src/main/assets/builtin/chestds-companion.jar
