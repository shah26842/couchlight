# Couchlight

A TV app for Android TV and Google TV that shows your Stremio account: your library, your add-ons and where you left off.

Couchlight is a changed version of [Alder](https://github.com/aradhyas8/Alder) 1.4 by aradhyas8, first changed in December 2026.
It isn't made or supported by Alder or Stremio.

## Install it on a TV

Open this address in the Downloader app:

`your-project.web.app/app`

It leads to the newest file on the [download branch](https://github.com/shah26842/couchlight/tree/download).

## What's different from Alder

- "Movies for you" and "Shows for you" stand on Home, and Discover opens on the full list. Both come from an add-on.
- "Not for me" on films and shows, and "Mark as watched" on films.
- Add-on rows check for new titles every 15 minutes, without a restart.
- Updates come from this repository. No crash reports are sent.

## Build

Needs Java 21, Gradle 9.4.1 and the Android SDK (platform 36, build-tools 36.0.0), with `sdk.dir` in `local.properties`.

    gradle assembleRelease testDebugUnitTest

If Maven Central refuses downloads, add `-I tools/mirror.gradle.kts`. Signing reads `keystore.properties`, which is never in
this repository: Android only accepts an update signed with the same key.

For each release, raise `versionCode` and `versionName` in `app/build.gradle.kts` and add the version to `CHANGELOG.md`.

## License

[GPL-3.0](LICENSE), the same as Alder.
