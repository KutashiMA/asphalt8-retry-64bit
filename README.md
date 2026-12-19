# Asphalt 8 Retry 64-bit (unofficial)

Play the modded Asphalt 8 (the "Asphalt 8: Retry" mod) on an Android phone that only runs 64-bit apps.

Newer phones have dropped support for 32-bit apps, and Asphalt 8 Retry is a 32-bit game, so it refuses to install on them. This app runs it anyway. No root is needed, and the game itself is not installed on the phone.

**This app does not contain the game.** You bring your own copy of the mod. There are no game files here, and please do not ask for them or post links to them in the issues.

## What you need

- An arm64 phone with Android 12 or newer.
- Your own **Asphalt 8 Retry APK, version 1.6.0**. Other versions are refused.
- Your own **gameloft folder** (about 1.4 GB), the game data that comes with the mod. It must contain `games/GloftA8HP/main.sa2.Asphalt8.obb`.

## Setup

1. Copy the `gameloft` folder and the Retry APK to your phone.
2. Download the app from the [releases page](https://github.com/KutashiMA/asphalt8-retry-64bit/releases/latest) and install it.
3. Open **A8 Retry 64** and follow the steps:
   1. **Allow access to files.** This is the only permission it asks for.
   2. **Gameloft folder.** A folder in a usual place is found for you. It is used where it is, nothing is copied, so keep it on the phone.
   3. **Asphalt 8 Retry APK.** Choose the APK file.
   4. **Options.** See below.
   5. **Saved progress.** If your gameloft folder has a save in it, you can continue from it or start a new game.
4. Press **Play**. The mod then shows its own menu. Press **PLAY** there too.

After that the app opens straight on the Play button.

| Folder | APK | Options | Save |
|:---:|:---:|:---:|:---:|
| ![Gameloft folder](screenshots/1-folder.png) | ![Retry APK](screenshots/2-apk.png) | ![Options](screenshots/3-options.png) | ![Saved progress](screenshots/4-save.png) |

## Options

- **Daily bonus always Day 5 (+100%)**, on by default and recommended. The daily credits bonus stays at its highest level even if you miss a day. Turn it off for the normal streak.

Always on:

- The game runs at your screen's full resolution.
- A save made on another phone works. The game normally rejects it.
- Controllers work, in the menus and in races.

## Your saves

Your progress is stored in `A8x64/android` in the phone's storage. Removing the app leaves that folder in place. The mod's own backup button writes to the `save` folder inside `gameloft/games/GloftA8HP`, and that is the save the setup offers to use. Make a backup there before you change phones.

To update, install the new version over the old one. Your setup and progress stay.

## Known limits

- It has been tested on one phone so far, an Honor Magic 6 Pro with Android 17. Reports from other phones are welcome.
- A gameloft folder on an SD card should work but has not been tested.
- Only version 1.6.0 of the Retry mod works.

## If something goes wrong

Open an issue with your phone model, your Android version, and what you did. Attach `A8x64/logs/current.log` from the phone's storage if you can. The log lists file paths and your phone model, so read through it before you post it.

## How it works

This is a version of [Armbat](https://github.com/dima-xd/armbat) made for this one game. Armbat translates the game's 32-bit ARM code to 64-bit while it runs. This project adds:

- the guided setup and the Play screen
- use of the gameloft folder wherever you keep it
- fixes for the places where the mod stopped or crashed under Armbat
- two small changes to the game's engine, made when it is loaded: saves from any phone, and the daily bonus option. Your APK file is not modified.

If you want to run other 32-bit games, use Armbat itself.

## Build it yourself

You need JDK 21, Python 3.8 or newer, and the Android SDK with NDK 29.0.13113456 and CMake 3.31.6.

```sh
git clone --recursive https://github.com/KutashiMA/asphalt8-retry-64bit
cd asphalt8-retry-64bit
sdkmanager "system-images;android-24;default;armeabi-v7a"
python tools/extract-sysroot.py <path to your Android SDK>
./gradlew :app:assembleRelease
```

`extract-sysroot.py` takes eight Android system libraries from Google's official image and checks each one. They are not stored in this repository.

The release build is unsigned unless you set `ANDROID_KEYSTORE`, `KEYSTORE_PASSWORD`, `KEYSTORE_ALIAS` and `KEY_PASSWORD`.

## Credits

- [dima-xd](https://github.com/dima-xd) for Armbat, which does the hard part. Please support that project.
- The makers of the Asphalt 8: Retry mod.
- Gameloft for Asphalt 8.

## Licence

Apache License 2.0, the same as Armbat. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

This is a fan project. It is not made, approved or supported by Gameloft, the makers of the Retry mod, or the author of Armbat. Asphalt is a trademark of Gameloft.
