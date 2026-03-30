# NMEA Forwarding Server

## Project Overview
- Android app acting as TCP server for NMEA sentence forwarding
- Receives NMEA via TCP, parses GGA/RMC, injects as mock device GPS location
- Native Android project using Kotlin
- Foreground service keeps server alive in background

## Technical Details
- Platform: Android (API 24+)
- Language: Kotlin
- Build system: Gradle (Kotlin DSL)
- Architecture: Single Activity + Bound Foreground Service
- Default TCP port: 10110

## Key Components
- `NmeaForwardingService` — TCP server + foreground service
- `NmeaParser` — Parses GGA/RMC NMEA sentences
- `MockLocationProvider` — Injects locations via Android test provider API
- `MainActivity` — Minimal UI with start/stop and status display

## Conventions
- Source files in `app/src/main/java/com/example/gpsnmeareceiver/`
- Resources in `app/src/main/res/`
- Package: `com.example.gpsnmeareceiver`
