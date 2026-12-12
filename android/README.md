# Sous Chef for Android

An early native Kotlin and Jetpack Compose build for Android 8.0 and later.
The app starts with an empty local kitchen. It needs no account to use Pantry
and Shopping. This build doesn't sync those lists with an iPhone or a server.
Uninstalling deletes the local kitchen.

- Add, edit, search and remove pantry items. Choose a storage location or
  accept the suggestion from the same food vocabulary as iOS and the web.
  Optional expiry dates sort first. Tap a row to edit or copy it to Shopping.
- Add purchases with quantities and storage locations. Check off the ones
  you bought, then tap **Put away**. One SQLite transaction moves the checked
  rows into the pantry. Matching names, dates, units and locations combine.
  Different units remain separate. Unchecked rows stay on the list.
- The debug build includes a separate CloudKit household experiment. There
  is no native account login, permanent cloud session or background sync.

## Build and check

Open this directory in Android Studio or use JDK 17, Android SDK platform 35,
Build Tools 35.0.0 and platform tools. Set ANDROID_HOME to the SDK location.
Run from this directory in a full checkout. Gradle imports the shared food
data and debug web assets directly from the repository.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. It uses the
package `com.georgevina.souschef.debug`. The debug signing key is local to the
build machine. Keep it for future updates that preserve the device database.

## CloudKit on a test phone

With the debug APK installed, open **Household → Open CloudKit test**.
Use a trusted test phone and browser. Follow the [account and invitation
checklist](../docs/ANDROID_CLOUDKIT_PROBE.md). The app handles hosting the
page on the phone, so skip the workstation server and USB forwarding.
Don't run both methods at the same time.

The debug app temporarily serves four static files on IPv4 loopback port
8794 under a random path. The listener stops after two minutes or when
leaving the Household screen. Reopen the test from the app if loading fails.
Once loaded, the browser talks to Apple directly. Close the browser tab
after sign-out. The release build omits the listener, browser assets and
test entry point.
