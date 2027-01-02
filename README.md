# racing-game

A funny cartoon kart racing game for phones. Android first, iOS later.

- `shared`: the whole race in plain Kotlin Multiplatform code: karts, track, computer drivers, rules, awards. No drawing.
  Karts drive on a flat plan of the track. `Track.toWorld` bends a place on it over hills and around loops, as the last step before drawing.
  For races between phones, one phone hosts the real race (`HostSession`). The others run the same race a moment ahead and correct themselves (`GuestSession`). They only need a `Link`, so each phone system can bring its own connection.
  "Race my streets" makes a track from the real streets around the player. `StreetMap` reads OpenStreetMap tiles and joins the streets, `StreetRoute` looks for a lap, and `City` builds the race: it makes everything 1.8 times as large, moves buildings out of the way and adds rails. `CityGeometry` gives the walls and roofs.
- `androidApp`: the Android view: Filament for 3D, Jetpack Compose for the buttons and menus.
- `assets`: models, sky and material, used by every phone's view. Built by `tools`.
- `tools`: scripts that make everything in `assets` (Blender's Python package and Filament's desktop tools).

An iOS view would be SwiftUI on top of the same `shared` code.

## Build

Needs JDK 21 and the Android SDK (platform 37).

```
./gradlew :shared:jvmTest              # test the race logic
./gradlew :androidApp:installGithubRelease   # fast build on a connected phone
./gradlew :androidApp:installGithubDebug -PwithEmulator   # on an x86_64 emulator
./gradlew :androidApp:bundlePlayRelease   # for Google Play, signed with PLAY_UPLOAD_KEYSTORE and PLAY_UPLOAD_PASSWORD
```

`tools/build_assets.sh` rebuilds the models, sky and material. Filament's `matc` must be the same version as in
`gradle/libs.versions.toml`.

The `github` version updates itself from the releases here. The `play` version has no updater, and hosting a race with
friends is a one-time purchase there (`PlayHosting.kt`, product `host_races`). Joining is free in both.

## Release

Merge `main` into the `release` branch with a pull request. `release.yml` then makes a GitHub release, which the phones
with the `github` version update from, and puts the `play` version on Google Play's internal testing. The pull request's
description becomes the release notes. A merge into `main` publishes nothing.

## Licences

Everything used allows free commercial use. The list is in `androidApp/src/main/assets/licences`.
