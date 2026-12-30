# RazorDrive

RazorDrive is a clean-room Android navigation app with no account, no login, and no API keys. It pairs a MapLibre map with key-free place search, OSRM driving routes, turn-by-turn guidance, live Waze road reports, DeFlock camera warnings, and a Waze-style driving view.

**Status:** v0.3.0, early development. The phone app works. Android Auto is only a placeholder.

## Features

### Map and free driving
- Full-screen [MapLibre](https://maplibre.org/) map with live GPS position, speed, and heading.
- Four bundled map styles: **Day**, **Dusk**, **Google**, and **Night**.
- Optional 3D buildings.
- Waze-style driving view: a 55° forward tilt, heading-up, close city zoom (18.2), and a capped highway zoom (17.0 at 65 mph and above).
- **Map view** selector in Map settings with three modes:
  - **3D:** tilted view whenever the camera follows the driver, in free driving and navigation, even when stopped.
  - **Auto:** tilted view while driving or navigating. It lies flat when stopped, while browsing, or when zoomed out.
  - **2D:** flat overhead view (0° pitch) in free driving and navigation.
- **Auto zoom** switch: speed-based zoom can be on or off in every map view mode. When off, the map keeps the close city zoom.
- The puck sits low and slightly left, clear of the trip bar and the speed cluster.
- Free driving and navigation use the selected map view. A pan, drag, or zoom stops camera following without changing the view mode; the **Recenter** button brings it back.

### Search and saved places
- Key-free place search. **Google** web search runs first, with **Photon** and **Nominatim** fallbacks.
- **Use without Google** skips Google search and turns off all Waze requests.
- The search fallback switch can stop the Nominatim fallback.
- Debounced search with stale-reply protection, a top-match card, and **Go** buttons.
- **Home** and **Work** shortcuts, plus a recent destinations list stored on the device.
- Search is biased around the current location, with the map center as a fallback.

### Driving routes and preview
- Driving-only routes from the public **OSRM** server, with alternatives when OSRM returns them.
- Route preview shows travel time, distance, destination, main roads ("Via …"), and one chip per route option.
- Time and distance bubbles on the map. Tap a route line or bubble to select it.
- **Avoid highways** picks the fastest returned route that stays off motorway-style highways. If every returned route uses a highway, the fastest route stays selected and the sheet says so.
- Route lines and the map follow the active light or dark theme.

### Turn-by-turn navigation
- Top instruction banner with maneuver icon, street instruction, and distance to the next maneuver.
- Bottom trip bar with arrival time, time left, distance left, and **End**.
- Off-route detection and automatic rerouting:
  - A 50 ft distance rule acts as the fallback.
  - Fast checks confirm off-route on one good fix when the driver goes straight past a turn, or turns away while the distance to the route grows (heading divergence of 40° or more at 5 mph or more).
  - Normal turns, lane offsets, U-turns near the turn zone, and coarse fixes above 100 m do not trigger a false off-route.
  - While off-route, the puck follows real GPS fixes instead of snapping back to the old route line.
  - A new route is requested at once from the latest position and heading, with an 8-second cooldown and a single reroute job. Ending navigation cancels it.
- Spoken guidance with Android TextToSpeech: the first instruction plays shortly after guidance starts, each maneuver is announced once as the driver approaches (about 450 m before a turn and 160 m before arrival), and speech ducks other audio with transient audio focus.

### Live road reports and alerts
- Anonymous live **Waze** reports on the map, split into switchable categories:
  - Police and speed traps
  - Crashes
  - Hazards
  - Roadworks
  - Road closures
  - Traffic jam lines
- Report detail cards show the road or area, distance, age, note, and a thumbs-up count.
- Anonymous **Thumbs up** button on Waze alert cards. The confirmation goes one way to Waze, and the count rises only after Waze accepts it. A failed send leaves the count unchanged. Each alert can be confirmed once.
- Reports stay in memory for 45 minutes. The anonymous Waze session, cookies, and cached data are cleared when alerts are turned off or **Use without Google** is on.
- Optional voice warnings or a chime near enabled Waze alerts and cameras, at 0.25 mi, 0.4 mi, or 0.5 mi. Traffic jam lines are never announced.

### DeFlock camera warnings
- License plate readers mapped by **DeFlock** in OpenStreetMap, fetched through key-free Overpass mirrors.
- Camera pins with a detail card, distance, and source note.
- Optional voice warning or chime when approaching a camera. The camera switch stops requests and hides pins.

### Speed HUD and speed limits
- Circular MPH readout and a US-style posted speed limit sign.
- Posted limits come from OpenStreetMap `maxspeed` tags via Overpass, with mph, km/h, and knots converted to mph.
- The MPH readout turns red above the posted limit when **Speed limit warning** is on.

### Settings, onboarding, and privacy
- First-launch Welcome screen explains the features and privacy choices, and asks for location and notification permission with separate optional buttons.
- **Appearance:** system, light, or dark theme, plus dynamic color on Android 12 and later.
- **Map:** map style, map view (3D, Auto, 2D), Auto zoom, 3D buildings, speed limit warning.
- **Waze Alerts:** master switch plus one switch per report category.
- **DeFlock Cameras:** camera switch, voice/chime switch, alert distance.
- **Search & Privacy:** **Use without Google** and search fallback switches with a live summary of the active search mode.
- Settings and saved places persist locally in Jetpack DataStore.
- No accounts, no API keys, no ads, and no analytics SDK.

## Data sources and privacy

RazorDrive sends requests only to the services needed for the feature you use. It does not collect or store a user profile.

| Feature | Source | Requests |
| --- | --- | --- |
| Map tiles, fonts, sprites | [OpenFreeMap](https://openfreemap.org/) | Tile, sprite, and glyph requests around the map view |
| Map rendering | [MapLibre Android SDK](https://github.com/maplibre/maplibre-native) | Runs on the device |
| Google place search | Google Maps web search | Query and viewport around the search bias. No API key, account, sign-in, or cookies |
| Photon place search | [Photon](https://photon.komoot.io/) (Komoot) | Query and search bias |
| Nominatim fallback | [Nominatim](https://nominatim.openstreetmap.org/) (OpenStreetMap Foundation) | Query, search bias, and view box |
| Driving routes and reroutes | [OSRM](https://project-osrm.org/) demo server | Origin, destination, and optionally origin heading |
| Live road reports | Waze app-server protocol and live-map feed | Anonymous in-memory session and bounding box around the driver or map view. Disabled while **Use without Google** is on |
| DeFlock cameras | OpenStreetMap via public Overpass mirrors | Bounding query around the driver or map view |
| Posted speed limits | OpenStreetMap via public Overpass mirrors | Road query around the driver |

Location is used on the device for the map, puck, navigation progress, route origin, speed HUD, and nearby report queries. Coordinates are sent to the services above when a feature needs them. Saving Home, Work, or recent destinations stores those places only in local app storage.

The public OSRM, Overpass, Photon, Nominatim, and Waze endpoints are shared services without an uptime guarantee. Waze integrations are undocumented and may change or refuse requests. For a production app, point the clients at your own endpoints.

## Requirements

- Android 8.0 (API 26) or later
- JDK 17
- Android SDK with compile SDK 36
- Android Studio or the Gradle wrapper (Gradle 8.14.3)

The app targets SDK 36 and is written in Kotlin with Jetpack Compose. It does not use Google Play Services.

## Build

Set `ANDROID_HOME` to your Android SDK path, then run:

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it on a device or emulator with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the JVM unit tests with:

```bash
./gradlew :app:testDebugUnitTest
```

Location and notification permissions are optional. The map and key-free search work without them. Location enables the puck, speed HUD, route origin, and navigation. Internet access is required.

## Project layout

```text
app/src/main/
  AndroidManifest.xml
  assets/styles/                  Bundled MapLibre styles (Day, Dusk, Google, Night)
  java/com/razor/drive/
    RazorDriveApplication.kt      App container and dependency wiring
    auto/                         Android Auto service and placeholder screen
    data/                         Network, location, search, routing, alerts, roads, voice
    model/                        Pure Kotlin geometry, route progress, off-route detection, settings
    ui/                           Compose map, search, navigation, settings, onboarding, theme
  res/                            Strings, drawables, icons, themes
app/src/test/                     JVM unit tests for models, data, and view models
```

Key implementation notes:
- **Pure Kotlin logic** for route snapping, route progress, off-route detection, speed limits, saved places, and alert retention is unit tested without Android dependencies.
- **Off-route geometry** lives in `model/RouteProgress.kt` and `model/OffRouteDetector.kt`.
- **Camera behavior** lives in `ui/map/CameraController.kt`. The driving view uses a 55° tilt, zoom 18.2 to 17.0, and a 72% / 46% screen anchor. The Map view mode sets the pitch, and Auto zoom sets the speed-based zoom. A manual pan, drag, or zoom keeps the camera lock until **Recenter**.
- **Map and puck rendering** live in `ui/map/MapCanvas.kt`, `ui/map/MapController.kt`, and `ui/map/NavGlide.kt`.
- **Search, route preview, navigation, and rerouting** are owned by `ui/search/SearchViewModel.kt`.
- **Network clients** use OkHttp and the platform `org.json` parser, with a shared `User-Agent`.

## Limitations

- The interface is English only, and distances, speeds, and limits use US customary units (miles, mph, feet).
- There are no offline maps. Map tiles, search, routes, and live reports need a network connection.
- **Avoid highways** only chooses among the alternatives OSRM returns. The public OSRM server does not compute avoided routes on request.
- Google search uses a key-free web endpoint, not the paid Google Places API. It can change or be rate-limited, so Photon and Nominatim remain as fallbacks.
- Waze data comes from undocumented endpoints and may stop working. If the live-map feed is refused (for example with HTTP 403), available reports are kept and other sources still load.
- Android Auto shows a "coming in a later milestone" placeholder screen.

## Credits and trademarks

Map data © OpenStreetMap contributors. Routing by OSRM. Map tiles, fonts, and sprites by OpenFreeMap. Search by Google, Photon, and Nominatim. Live road reports from Waze. Camera and speed limit data from OpenStreetMap via Overpass.

RazorDrive is not affiliated with or endorsed by Waze, Google, DeFlock, OpenStreetMap, OSRM, MapLibre, OpenFreeMap, Komoot, or Nominatim. All third-party names and marks belong to their owners.
