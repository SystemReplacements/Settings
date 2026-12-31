# Settings

Settings for your phone, with Shizuku for what Android keeps for itself, and every app: uninstall, disable, permissions, privacy check. Part of [System Replacements](https://github.com/SystemReplacements/SystemReplacements).

## Build

```bash
./gradlew assembleGithubRelease    # JDK 17, Android SDK 35 (the build in the System Replacements F-Droid repository)
./gradlew assembleFdroidRelease    # F-Droid build, unsigned
```

The APK is in `app/build/outputs/apk/`. `common/` is the settings screen, theme and
texts shared by all System Replacements apps; `shizuku/` gives shell access through Shizuku.

Install and update it from the [System Replacements F-Droid repository](https://github.com/SystemReplacements/SystemReplacements#install).

## License

GPL-3.0, see LICENSE. Privacy policy: [PRIVACY.md](PRIVACY.md). Terms of use: [TERMS.md](TERMS.md).
