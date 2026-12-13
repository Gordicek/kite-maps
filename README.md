<div align="center">
<img src="docs/icon.png" width="112" alt="Kite Driving logo">

# Kite Driving

Fast, open-source Material 3 maps for Android — built for everyday driving, live public transport, unified weather radar, and weekend hikes.

[Download APK (v1.16.0)](https://github.com/Gordicek/kite-maps/releases/latest) · [What's Changed](docs/ANDROID-CHANGES.md) · [Report an Issue](https://github.com/Gordicek/kite-maps/issues) · [Credits & Shoutouts](#credits-and-shoutouts)
</div>

---

## About Kite Driving

Hi, I'm **Gordicek**. Kite Driving started because I wanted one fast, clean Android map app that handles daily driving, Czech & European public transport, live precipitation radar, and weekend hikes — without ads, tracking, or jumping between four different apps.

It builds directly on [MatteoFX1's Kite Maps](https://github.com/MatteoFX1/kite-maps) and [PimpinPumpkin's Vela Maps](https://github.com/PimpinPumpkin/Vela), with transit inspiration from [elija-7580's Publit](https://github.com/elija-7580/Publit) and outdoor map inspiration from Mapy.cz. It's a community project tested every day on the road and shared freely under GPL-3.0.

> Ahoj, jsem Gordicek. Kite Driving vzniklo jednoduše proto, že jsem chtěl jednu rychlou mapovou aplikaci na Android, která zvládne jízdu autem, české MHD, srážkový radar i výlety do přírody — bez reklam a sledování. Staví na otevřené práci Kite Maps, Vela Maps a Publit.

---

## What Kite Driving Adds Over Kite Maps & Vela Maps

| Area | What's inside Kite Driving 1.16.0 |
| --- | --- |
| **Material 3 Expressive UI** | Full Android 17 / Material 3 Expressive design system with **Palette Studio** (5 palette variants: Tonal Spot, Neutral, Vibrant, Expressive, Monochrome; dynamic wallpaper or custom seed colors; live surface shading & UI scale sliders; gradient background; progressive blur; dedicated font picker; persistent collapsible accordions across Settings, Saved & Layers). |
| **Dual Map Engine** | Instant-boot **Mapbox Standard 3D** (with 3D buildings, trees, street lamps, Flyover tours & zero black startup flash) alongside **MapLibre / OpenFreeMap**, plus Google HD, ČÚZK Ortofoto & Esri satellite imagery and offline map regions. |
| **Driving & Navigation** | Smooth 60/120 Hz guidance, Material 3 road bloom & floating road-name callouts on upcoming turns (MapLibre & Mapbox), quick step scrubber pill, configurable **Road Ahead** event strip (speed cameras, traffic lights, rail crossings, live Waze reports), live CZ/AT/UK fuel prices, and Picture-in-Picture. |
| **Unified Weather Radar** | Seamless **ČHMÚ observed + COTREC forecast** radar in Central Europe using one unified meteorological color ramp (no jarring provider switch when scrubbing into the future!), automatic global RainViewer fallback outside Central Europe, and a dynamic HUD that adapts to active navigation & route cards. |
| **Live Public Transport** | Color-coded itineraries, platform filter pills, **Publit-inspired Wikimedia Commons station & entrance photos** (strictly open-licensed with attribution), OSM station exits/underpasses/lifts, front/middle/back boarding car hints, and live Czech vehicles via **Oběhy / PID / Transitous**. |
| **Outdoor, Hiking & Cycling** | Mapy.cz-inspired white-cased **KČT hiking trails** (red, blue, green, yellow) and **magenta dashed cycling routes**, Wikimedia Commons photos on peaks/viewpoints/shelters, elevation & surface profiles, and a **zero-AI Quick Trail Planner** (pick target km + nearby peaks/viewpoints for instant Valhalla trail loops). |
| **360° Street View & Places** | Interactive 360° Street View with Vela-style frosted ground discs & double-chevron arrows, smooth search cluster animations, Google & OSM search, indoor floor plans, and M3 bottom sheets for Saved lists & color picking. |

---

## Install on Android

1. Download **`Kite-Driving-1.16.0-arm64.apk`** from the [Latest Release](https://github.com/Gordicek/kite-maps/releases/latest). Package ID: `app.kite.driving`.
2. On first launch, you can optionally paste a public **Mapbox** token (`pk.…`) from your [Mapbox account](https://account.mapbox.com/access-tokens/) for Mapbox Standard 3D & traffic-aware routing, or use **OpenFreeMap / MapLibre** right away with no token required.
3. Choose whether to enable optional Google place details and Waze reports (you can toggle **Use Kite without Google** anytime in **Settings → Privacy & providers**).

Updates signed with the same release certificate install cleanly over previous Kite Driving builds without losing your saved places or settings.

---

## Privacy & Data

- Saved places, lists, shortcuts, and settings stay locally on your device (with optional JSON backup/restore).
- **Use Kite without Google** disables Google search/places/Street View and Waze completely while keeping OpenStreetMap, Valhalla/OSRM, Transitous, ČHMÚ radar, and Wikimedia Commons working.
- See **Settings → About → Credits and data sources** for the complete list of active services.

---

## Credits and Shoutouts

Huge thank you to every open-source project, developer, and open data provider that made Kite Driving possible:

| Project / Provider | Shoutout |
| --- | --- |
| [**Kite Maps** · MatteoFX1](https://github.com/MatteoFX1/kite-maps) | Upstream app, architecture, and the foundation Kite Driving builds upon |
| [**Vela Maps** · PimpinPumpkin](https://github.com/PimpinPumpkin/Vela) | Android map/navigation foundation, cluster design, 360° UX inspiration, and UK fuel feeds |
| [**Publit** · elija-7580](https://github.com/elija-7580/Publit) | Inspiration for transit station photos (Wikimedia Commons), exits, platform grouping & boarding hints |
| [**Horizon Maps**](https://github.com/benbishop028-arch/Horizon-Maps) | 3D map scenery and lane guidance references |
| [**Ausbloke's Kite fork**](https://github.com/NotDiscordOfficial/kite-maps) & [**SABRE Plus**](https://github.com/nicglazkov/highway-radar-sabre-plus) | Surveillance cameras, diagnostics, and Waze live reports integration |
| [**MapLibre Native**](https://maplibre.org/) & [**Mapbox**](https://www.mapbox.com/) | Open vector map renderer and optional Mapbox Standard 3D scenery ([Mapbox logo license](licenses/Mapbox-GL-JS.txt)) |
| [**OpenStreetMap**](https://www.openstreetmap.org/copyright), [**OpenFreeMap**](https://openfreemap.org/), [**Overpass**](https://wiki.openstreetmap.org/wiki/Overpass_API), [**Nominatim**](https://nominatim.openstreetmap.org/) | Roads, POIs, trails, peaks, station exits, indoor floors, and boundaries |
| [**Valhalla**](https://valhalla.github.io/valhalla/), [**OSRM**](https://project-osrm.org/) & [**FOSSGIS**](https://routing.openstreetmap.de/) | Open driving, cycling, and hiking/trail routing |
| [**ČHMÚ Open Data (CC BY 4.0)**](https://opendata.chmi.cz/) & [**RainViewer**](https://www.rainviewer.com/) | Unified Czech observed + forecast weather radar and global precipitation fallback |
| [**Wikimedia Commons**](https://commons.wikimedia.org/) | Open-licensed (CC0 / CC BY / CC BY-SA) station, entrance, and outdoor landmark photos |
| [**Transitous**](https://transitous.org/), [**Golemio / PID**](https://api.golemio.cz/), **Oběhy**, [**ČD**](https://www.cd.cz/), [**RegioJet**](https://www.regiojet.cz/), [**Leo Express**](https://www.leoexpress.com/) | Public transport itineraries, live vehicles, departures, and Czech rail notices |
| [**Waymarked Trails**](https://waymarkedtrails.org/), [**ČÚZK Ortofoto**](https://geoportal.cuzk.cz/), [**Open-Meteo**](https://open-meteo.com/), [**Esri**](https://www.arcgis.com/) | Hiking/cycling trail tiles, Czech orthophoto imagery, route weather, and hillshade |
| [**kdetankovat.cz**](https://www.kdetankovat.cz/), [**Tank ONO**](https://www.tank-ono.cz/), [**Globus**](https://www.globus.cz/), [**ČeskýBenzín**](https://www.ceskybenzin.cz/), [**E-Control**](https://www.spritpreisrechner.at/) | Live Czech & Austrian fuel prices |
| [**Google Maps / Street View**](https://maps.google.com/) & [**Waze**](https://www.waze.com/live-map) | Optional place details, traffic, panoramas, and road alerts |
| [**Nunito Font**](https://fonts.google.com/specimen/Nunito), [**Material Icons**](https://github.com/google/material-design-icons), [**Lucide**](https://lucide.dev/), [**OSM Carto**](https://github.com/openstreetmap-carto/openstreetmap-carto) | Typography and open-source map/UI iconography |

---

## Build Locally

With JDK 17 and the Android SDK installed:

```bash
cd android
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

Licensed under [GPL-3.0](LICENSE).
