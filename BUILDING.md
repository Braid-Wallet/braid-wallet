# Building Braid Wallet

## Requirements

- JDK 17
- Android SDK with platform 35 (Android Studio, or the command-line tools)
- Internet access for the first Gradle run (dependencies)

## Build and test

```sh
cd android
echo "sdk.dir=/path/to/Android/sdk" > local.properties   # not needed inside Android Studio
./gradlew assembleDebug testDebugUnitTest lintDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.

On Windows use `gradlew.bat` instead of `./gradlew`.

## Release builds

Release APKs are built the same way and then signed with `apksigner` (Android build-tools), using the project's release key. That key is not in this repository. A build you make yourself will have a different signature, so it installs as a separate app only after uninstalling an official build. **Uninstalling deletes the wallet from the phone: make sure your 24 recovery words are written down first.**

## Tests

The unit tests use disposable keys and made-up addresses only; they do not touch real funds. Some tests open local loopback sockets; a few tests that need a local TwistCoin node are skipped automatically.

## Project layout

- `android/app/src/main/java/org/twistcoin/wallet/` – the app (Kotlin, Jetpack Compose)
- `android/app/src/test/` – unit and UI tests (Robolectric)

The application ID `org.twistcoin.wallet.watchonly` is historical and kept so existing installs can update in place.
