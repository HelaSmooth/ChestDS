# ChestDS

A Minecraft: Java Edition launcher for Android dual-screen handhelds, built for the AYN Thor.

- **Top screen:** your packs and worlds, with a big Play button.
- **Bottom screen:** pack picker, mod list and settings. In game it becomes a companion: map, inventory, recipe viewer and chat.
- Controller first: every screen works with the D-pad and face buttons.

ChestDS reads and manages a shared game folder (`/sdcard/ChestDS/.minecraft`).
For now the game itself is started through [Zalith Launcher](https://github.com/ZalithLauncher/ZalithLauncher2), which handles Microsoft sign-in.
A later version will be a fork of Zalith Launcher with its own approved sign-in.

You need to own Minecraft: Java Edition to play. ChestDS never includes or redistributes any game files;
everything is downloaded from Mojang's official servers and read from your own copy at runtime.

## Status

Early development. Not yet released.

## Building

Android Studio or `./gradlew :app:assembleDebug` (JDK 17+, Android SDK 36).

## Licence

GPL-3.0. See [LICENSE](LICENSE). Fonts (Inter, Space Grotesk) are under the SIL Open Font License; see `licenses/`.
The app icon is original artwork made for this project.

---

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**
