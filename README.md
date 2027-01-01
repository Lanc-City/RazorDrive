# RazorDrive

RazorDrive is a clean-room Android navigation app with no account, no login, and no API keys. It pairs a MapLibre map with key-free place search, live traffic-aware driving corridors, OSRM and Valhalla turn-by-turn guidance, live Waze road reports, DeFlock camera warnings, and a Waze-style driving view.

**Status:** v0.4.0, early development. The phone app works. Android Auto is only a placeholder.

## Features

### Map and free driving
- Full-screen [MapLibre](https://maplibre.org/) map with live GPS position, speed, and heading.
- Device fixes are checked before use: a fix that jumps farther than the device can have moved is dropped, a stale or very rough (>100 m) last known fix is skipped, a usable GPS fix replaces a network guess at once so the puck starts moving with the first real fix, and a bearing the phone rates as rough is ignored, so one bad fix cannot teleport the puck, skip route progress, or start a reroute for nothing.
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
- Debounced search (300 ms) with stale-reply protection and query-aware local ranking: places whose name or category matches the typed words come first, a name that starts with the typed text gets an extra boost, and distance from the current location or map center breaks ties, so nearby businesses win. When a place matches every query word in its name or category, unrelated results and partial matches are left out, so short prefixes such as "pa" or "pa fit" return the local name match instead of far-away addresses or state codes.
- **Home** and **Work** shortcuts, plus a recent destinations list stored on the device.
- Tapping a result opens a **place details** sheet first: the map centers a destination pin and the sheet shows the place name, an **Open now** / **Closed** badge, category, rating, distance, full address, **Save**, **Call**, **Share**, and **More** actions, expandable Monday–Sunday opening hours, and a pinned **View routes** button. Missing sections stay hidden.
- Google details come from the search reply. For OpenStreetMap results, missing phone, website, and opening hours load through a Nominatim lookup.
- **Save** keeps places in local storage on the device.

### Driving routes and preview
- An anonymous **Google** live route corridor gives the route line, live travel time, traffic samples, and road closure or restriction warnings. The request carries only the origin and destination coordinates, the driving travel mode, and options such as avoiding highways. It sends no account, profile, sign-in, or cookie data. While **Use without Google** is on, this corridor source is skipped.
- Turn-by-turn steps and street names come from the public **OSRM** server first, with the public **Valhalla** server as fallback. Each maneuver is projected onto the corridor line and step lengths are measured along it, so turn callouts and off-route checks follow the route drawn on the map. A left or right step that lands where the corridor runs straight is dropped, and a turn step that turns against the corridor takes the corridor's direction, so the banner never says "Turn left" on a line that goes straight or bends right.
- When the Google corridor is rate-limited, slow, fails, returns no data, or does not match a turn route, routing falls back to direct OSRM, then direct Valhalla. If no turn-by-turn source is available, the live corridor is kept without steps.
- Routes are requested only after **View routes** on the place details sheet. Up to three driving routes are drawn on the map.
- Route preview shows the selected route's live travel time, distance, destination, main roads ("Via …"), an **Avoid** pill, and **Go now**.
- Duration callout pills sit on every route: `13 min • Best` marks the fastest route, the other routes show their duration, and the selected route is highlighted. Tap a callout or route line to select it.
- Slow traffic from the live corridor samples is drawn on the route line: amber for moderate, orange for slow, red for heavy, and dark red for stopped traffic. Free-flow stretches keep the normal route color. The slow-traffic colors show on the selected route, on alternative routes that have corridor samples, and during navigation.
- Road closure and restriction warnings from the selected route's live corridor appear in the route preview sheet: red for closures and amber for other restrictions. The notice list scrolls when there are many notices.
- **Avoid** opens options for tolls, highways, and ferries. Changing an option requests routes again. Google receives an `avoid` list, Valhalla receives `use_tolls`, `use_highways`, and `use_ferries`, and OSRM tries the matching `exclude` classes. The public OSRM server rejects those exclusions, so OSRM falls back to its returned alternatives and, when highways are avoided, picks the fastest route that stays off highways. If every returned route uses a highway, the fastest route stays selected and the sheet says so.
- Route lines and the map follow the active light or dark theme.

### Turn-by-turn navigation
- Top instruction banner with maneuver icon, street instruction, and distance to the next maneuver.
- Bottom trip bar with arrival time, time left, distance left, and **End**.
- Off-route detection and automatic rerouting:
  - A 50 ft distance rule acts as the fallback and needs two good fixes in a row past it, so one noisy fix with the heading still on the road does not freeze guidance. It counts only fixes at 5 mph or more: a parked car or a car waiting at a light keeps its route line and banner even when its fix drifts or sits beside the line. The rule widens to the fix's own accuracy radius when that is larger, so a loose fix cannot mark the driver off-route while it is still within its own error of the line. The same limit decides whether a reroute reply fits the newest fix and whether a fix counts as back on the route; while the car moves slower than 5 mph, a reroute reply is shown as long as its line is within 50 m (or the fix's accuracy radius) of the fix, so a parked car with a biased fix is not left on "Rerouting…".
  - Fast checks confirm off-route on one good fix when the driver goes straight past a turn, or turns away while the distance to the route grows (heading divergence of 40° or more at 5 mph or more).
  - Normal turns, lane offsets, U-turns near the turn zone, and coarse fixes above 100 m do not trigger a false off-route. Guidance ignores those coarse fixes too, so they cannot move route progress or seed a reroute.
  - While off-route, the banner says "Off route · Rerouting…", the puck follows real GPS fixes instead of snapping back to the old route line, voice guidance pauses, and the old route's progress stays frozen where the driver left it.
  - Two good fixes in a row back on the current route line resume guidance at the real position on the line and drop the pending reroute.
  - A new route is requested at once from the latest good fix's position and heading. The reroute is streamed: as soon as the corridor route comes back, its line is drawn on the map and the "Rerouting…" banner clears, without waiting for OSRM or Valhalla. The turn steps, banner instruction, and any extra route options are added to the same route when the turn sources finish. The corridor waits up to 12.5 seconds, and OSRM and Valhalla up to 8 seconds each; OSRM retries a reduced URL only when the server rejects an option (HTTP 400), not on a network error. A slow turn server therefore leaves the shown corridor route without steps, or the other turn source, instead of leaving the screen on "Rerouting…" or letting the 20-second request deadline cancel the whole reroute. A slow request is abandoned after 20 seconds. Each route is checked against the newest good fix when it arrives: a route from an older fix whose line no longer sits under the car, whose next turn is already behind it, or that sends a moving car back the other way is held back instead of flashing on screen, and the same request keeps listening for a fitting option. After a request that returned routes, the next attempt starts from the next off-route fix after a 1-second pause; errors, timeouts, and empty replies wait out the 8-second cooldown. A single reroute job keeps requests from looping, and an off-route fix cancels a streamed route that was shown but is still waiting for its turn steps, so a new request starts at once from the current fix. Ending navigation cancels it.
  - Route progress never slips backwards on GPS noise, so the banner distance and maneuver step advance steadily.
  - During guidance the puck keeps its heading arrow from the route direction even at low speed, the camera stays in follow mode, and the viewport padding eases instead of jumping. Rotation, theme changes, and the Back button keep the active trip; only **End** (or choosing a new destination) leaves guidance.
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
- Optional voice warnings or a chime near enabled Waze alerts and cameras, with Near, Normal, or Early lead timing. The lead scales with speed between 100 m and 250 m. Traffic jam lines are never announced.
- Alerts work in free driving and active-route navigation. They stay quiet while stationary, during a short start-up guard, and for at least 5 mph. Free driving requires a moving car and, when a bearing is valid, an alert roughly ahead (about ±35°). Navigation projects alerts onto the active route ahead and ignores crossing or parallel roads outside a 30 m corridor.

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
- **DeFlock Cameras:** camera switch, voice/chime switch, alert timing.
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
| Nominatim fallback and place details | [Nominatim](https://nominatim.openstreetmap.org/) (OpenStreetMap Foundation) | Search query, search bias, and view box; or OSM place lookup with extra tags for phone, website, and opening hours |
| Live route corridor and reroutes | Google Maps directions web endpoint | Origin, destination, driving mode, optional avoid flags for highways, tolls, and ferries, and language/region. No API key, account, sign-in, or cookies. A browser User-Agent header is sent so Google returns the route page |
| Turn-by-turn steps | [OSRM](https://project-osrm.org/) demo server (primary), [Valhalla](https://valhalla.github.io/valhalla/) public server (fallback) | Origin, destination, optionally origin heading, and avoid options for tolls, highways, and ferries. No account or profile data |
| Live road reports | Waze app-server protocol and live-map feed | Anonymous in-memory session and bounding box around the driver or map view. Disabled while **Use without Google** is on |
| DeFlock cameras | OpenStreetMap via public Overpass mirrors | Bounding query around the driver or map view |
| Posted speed limits | OpenStreetMap via public Overpass mirrors | Road query around the driver |

Location is used on the device for the map, puck, navigation progress, route origin, speed HUD, and nearby report queries. Coordinates are sent to the services above when a feature needs them. Saving Home, Work, saved places, or recent destinations stores those places only in local app storage.

The public OSRM, Valhalla, Overpass, Photon, Nominatim, and Waze endpoints are shared services without an uptime guarantee. The Google live corridor uses a key-free web endpoint, not the paid Google Routes API; it can change or be rate-limited, and direct OSRM or Valhalla routing then takes over. Waze integrations are undocumented and may change or refuse requests. For a production app, point the clients at your own endpoints.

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
- **Network clients** use OkHttp and the platform `org.json` parser, with a shared `User-Agent`. The Google Maps directions page request uses a browser `User-Agent` so Google serves the route page.
- **Routing** lives in `data/routing/`. `CorridorRoutingService` combines the Google corridor with OSRM or Valhalla steps; `RouteCorridorAlignment.kt` matches the corridor and projects maneuvers onto it.

## Limitations

- The interface is English only, and distances, speeds, and limits use US customary units (miles, mph, feet).
- There are no offline maps. Map tiles, search, routes, and live reports need a network connection.
- **Avoid highways** is honored by Google and Valhalla. The public OSRM server rejects the motorway exclusion, so an OSRM-only fallback can still include highways.
- Google search and the Google live corridor use key-free web endpoints, not paid Google APIs. They can change or be rate-limited, so Photon and Nominatim remain as search fallbacks, and direct OSRM and Valhalla remain as routing fallbacks.
- Slow-traffic colors and closure or restriction notices appear only when the live Google corridor supplies samples or warnings. Routes from the direct OSRM or Valhalla fallback carry no traffic colors or notices.
- Waze data comes from undocumented endpoints and may stop working. If the live-map feed is refused (for example with HTTP 403), available reports are kept and other sources still load.
- Android Auto shows a "coming in a later milestone" placeholder screen.

## Credits and trademarks

Map data © OpenStreetMap contributors. Live route corridors by Google. Turn-by-turn routing by OSRM and Valhalla. Map tiles, fonts, and sprites by OpenFreeMap. Search by Google, Photon, and Nominatim. Live road reports from Waze. Camera and speed limit data from OpenStreetMap via Overpass.

RazorDrive is not affiliated with or endorsed by Waze, Google, DeFlock, OpenStreetMap, OSRM, Valhalla, MapLibre, OpenFreeMap, Komoot, or Nominatim. All third-party names and marks belong to their owners.
