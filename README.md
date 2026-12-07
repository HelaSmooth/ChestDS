# ChestDS

A Minecraft: Java Edition launcher for Android dual-screen handhelds, built for the AYN Thor.

- **Top screen:** your packs and worlds, with a big Play button.
- **Bottom screen:** pack picker, mods, resource packs, shaders and settings. In game it becomes a companion: map, inventory, recipe viewer and chat.
- Controller first: every screen works with the D-pad and face buttons.

ChestDS keeps its packs in a shared game folder (`/sdcard/ChestDS/.minecraft`) and runs the game itself.

You need to own Minecraft: Java Edition to play. ChestDS never includes or redistributes any game files;
everything is downloaded from Mojang's official servers and read from your own copy at runtime.

## Built on Zalith Launcher

ChestDS is a fork of [Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2) by MovTery and contributors,
which in turn builds on [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher) and its many contributors.
Their engine (Java runtimes, LWJGL for Android, renderers, game launching and installing) does the heavy lifting;
ChestDS replaces the interface with its own dual-screen one.

- ChestDS's own code: `ZalithLauncher/src/main/java/io/github/chestds/launcher` and `.../zalithlauncher/chestds`
- Engine code keeps its original copyright notices.

## Status

Early development. Not yet released.

## Building

Needs JDK 17+, the Android SDK and NDK, and Rust with `cargo-ndk` and the Android targets
(`rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android`, `cargo install cargo-ndk`).

```
./gradlew :ZalithLauncher:assembleDebug
```

## Licence

GPL-3.0, like Zalith Launcher. See [LICENSE](LICENSE). Fonts (Inter, Space Grotesk) are under the SIL Open Font License; see `licenses/`.
The ChestDS icon is original artwork made for this project.

---

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**
