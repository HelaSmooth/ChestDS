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

## Troubleshooting

### Controller buttons are slow (about half a second), but the sticks are fine

**Cause:** an app on the device is running an accessibility service that intercepts button
presses. Android sends every button press to that service first and waits for it to answer,
up to a 500 ms limit, before the game gets it. Stick movement isn't intercepted, so it stays
instant. ChestDS and Controlify are not the cause.

It was found on an AYN Thor with **Back Button Hero** (`dev.steinhorst.backbuttonhero`)
installed. Any button-remapping, macro, gesture or "game assistant" app with permission to
filter key events can do the same.

**Fix:** uninstall the app, turn off its accessibility service (Settings → Accessibility), or
exclude ChestDS (`io.github.chestds.launcher`) in its settings if it has a per-app list.

**To check:**

```
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep "Service\[label"
```

A service whose `capabilities` value includes 8 (`CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS`)
can delay key presses. For example, Back Button Hero showed `capabilities=169` (1 + 8 + 32 + 128).

To measure the delay itself: in the game, every controller button press goes through
`GameHandler.shouldIgnoreKeyEvent`. Logging `SystemClock.uptimeMillis() - event.eventTime` there
shows how late Android delivered each press. With the problem it was 503–505 ms for every press;
without it, 1–5 ms.

## Licence

GPL-3.0, like Zalith Launcher. See [LICENSE](LICENSE). Fonts (Inter, Space Grotesk) are under the SIL Open Font License; see `licenses/`.
The ChestDS icon is original artwork made for this project.

---

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**
