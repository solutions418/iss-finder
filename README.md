# ISS Finder

An Android app that shows where the International Space Station is. Point the camera at the sky and the station is drawn where it is, with the path of its pass across the sky and an arrow at the screen edge when it's out of view. The main screen gives its direction, height and distance right now, and a list of the next passes you can see from where you are, with an optional alert before the bright ones. No ads, no tracking.

<img src="docs/screenshot.png" alt="Main screen: the station's azimuth, elevation and distance, and the next visible passes" width="260"> <img src="docs/camera.png" alt="Camera view during a pass: the station on its path, 29° up in the north-north-east" width="260"> <img src="docs/before.png" alt="Camera view before a pass: its path, where it starts, and an arrow to the station below the horizon" width="260">

<sub>Rendered off-device (no real camera, so the sky is drawn), at 40° N on Dec 26, 2026, around a 6:25 AM pass.</sub>

**Right now**
- **Azimuth** (compass direction), **elevation** and **distance** (km and miles), and whether it's **above or below the horizon**, in sunlight or in Earth's shadow, and visible now.
- The point on the Earth it's over, its height and speed; when it sets, or when it next rises.

**Visible passes**
- The passes over the next 10 days that you can see by eye: the station in sunlight, your sky dark enough (Sun more than 6° down) and at least 10° up.
- For each: **start, highest point and end** with times, directions and elevations; whether it comes out of or fades into Earth's shadow; how long it's visible; and its **brightness** (magnitude, with *very bright* / *bright* / *easy to see* / *faint*).
- Tap a pass to see its path with the camera.

**Pass alert** (optional)
- A notification 5, 10, 15 or 30 minutes before each visible pass of magnitude −2 or brighter. It's worked out on the phone from the saved orbit data; nothing is downloaded in the background. The alert is set again after the phone restarts.

**Camera view**
- The station drawn where it is (hollow when below the horizon), with an **arrow at the screen edge** when it's out of view, and the panel at the top telling you which way to turn.
- The **path of the pass** across the sky: solid where the station is sunlit, dashed in Earth's shadow, a dot each minute, chevrons for the direction it moves, and times at the start, highest point and end. Before a pass, an arrow points to where it will start.
- **Calibrate** (compass figure-8 help), **Nudge** (drag/pinch, or tap the station when you can see it, to line the overlay up; remembered), and **Snapshot** (saves the picture to *Pictures/ISSFinder*).

A small **ⓘ** in the corner shows the version and a link to [github.com/solutions418](https://github.com/solutions418).

## Orbit data and accuracy

The app downloads the ISS's orbit data (a two-line element set, TLE) from [CelesTrak](https://celestrak.org) when you open it, only if the saved copy is more than about a day old. Everything else is worked out on the phone, so it keeps working offline from the saved data. The *Orbit data* card shows how old the data is and when it was downloaded. If the data gets more than a week old (for example while you're offline), the app says it needs a refresh; after a month it stops showing the position and passes, since the station's orbit changes with reboosts and drag.

Positions use **SGP4**, the standard model TLEs are made for (Vallado et al., *Revisiting Spacetrack Report #3*, 2006). The tests check it against that paper's published verification results (agreeing to within micrometres), and check the visible passes against [Heavens-Above](https://www.heavens-above.com) for the same orbit data: all 20 passes in 10 days at Greenwich match, with times within a second or two, elevations within 1° and magnitudes within about 0.1. The brightness model is an estimate: the real station varies with how its solar panels are turned. Pass times are most reliable for the next few days; they drift as the orbit data ages. Compass directions are true north: the phone's magnetic compass is corrected with the declination for your location.

## Install

1. On your phone, open the [latest release](https://github.com/solutions418/iss-finder/releases/latest) and download `iss-finder-*.apk`.
2. Open the downloaded file. Android will ask you to allow your browser (or Files app) to install unknown apps. Allow it for that app, then go back and tap **Install**.
3. If Google Play Protect warns that it doesn't recognise the app, choose **Install anyway**. It only says this because the app isn't from the Play Store.
4. On first launch, allow location access. Camera access is asked for the first time you open the camera view, and notifications when you turn on the pass alert.

Requires Android 10 or newer. Portrait only.

**Permissions:** location (where you are), camera (the sky view), internet (only the orbit data download from CelesTrak), notifications, alarms and "run at startup" (only for the optional pass alert).

## Build from source

Needs JDK 17+ and the Android SDK (platform 36).

```
./gradlew testDebugUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. Release signing is read from
`~/.android-keys/iss-finder.properties` (keys `storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Without that file the release APK is unsigned.

The unit tests check SGP4 against the published verification cases, passes against Heavens-Above, the download timing, the pass alert, and render the screens off-device into `app/build/screenshots/`.

## License

GNU General Public License v3.0 or later. See [LICENSE](LICENSE).

Orbit data © CelesTrak. The SGP4 verification cases in `app/src/test/resources` are from Vallado et al. (AIAA 2006-6753).
