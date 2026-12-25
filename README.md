# silent-launcher
A very minimalistic and simple launcher for Android

Swipe up on the home screen to open the app drawer: a focused search box, two rows of
recent apps (started from this launcher), and Personal / Work tabs sorted alphabetically.
No permissions, no network access.

## Build

Requires JDK 17+ and Android SDK 36.

    ./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew bundleRelease   # AAB for Google Play
    ./gradlew testDebugUnitTest

Release builds are signed when `keystore.properties` exists in the root directory, with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit it or the key.
Raise `versionCode` in `app/build.gradle.kts` before each upload to Google Play.
