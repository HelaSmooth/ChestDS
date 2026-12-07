#!/bin/bash
# Builds the Controlify Android Bridge mod and puts it where ChestDS ships it from.
#
# No Loom: Minecraft 26.x is unobfuscated, so plain javac against the game jar works.
# .cache/ (git-ignored) holds the jars it compiles against:
#   mc.jar        the Minecraft 26.3 client jar
#   mixin.jar     Fabric's sponge-mixin (0.17.5+mixin.0.8.7, from the game's libraries)
#   lwjgl.jar, lwjgl-sdl.jar   LWJGL 3.4.1 (Maven Central, org.lwjgl)
#   sdl-api.jar   the SDL API jar embedded in Controlify (META-INF/embeddedJars/sdl-api-*.jar)
#   sodium.jar    Sodium for 26.3 (only for the optional video-settings navigation mixin)
set -e
cd "$(dirname "$0")"
V=$(python3 -I -c 'import json;print(json.load(open("src/fabric.mod.json"))["version"])')
L=.cache
rm -rf build/classes && mkdir -p build/classes
javac --release 25 -nowarn -cp "$L/mc.jar:$L/mixin.jar:$L/lwjgl.jar:$L/lwjgl-sdl.jar:$L/sdl-api.jar:$L/sodium.jar" \
  -d build/classes $(find src -name "*.java")
cp src/*.json build/classes/
JAR=build/controlify-android-bridge-$V.jar
rm -f "$JAR"; (cd build/classes && zip -qr "../$(basename "$JAR")" .)
mkdir -p ../ZalithLauncher/src/main/assets/builtin
cp "$JAR" ../ZalithLauncher/src/main/assets/builtin/
echo "$JAR"
echo "Ship it: Packs.kt BRIDGE_ASSET must name controlify-android-bridge-$V.jar"
