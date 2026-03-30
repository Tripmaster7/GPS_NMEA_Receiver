# NMEA Forwarding Server

Android app that acts as a TCP server receiving NMEA sentences from a network client and injecting them as mock device location. This makes GPS-less devices behave as if they have GPS for all mapping apps.

## How It Works

1. The app starts a TCP server (default port 10110)
2. A client connects and sends NMEA sentences (GGA, RMC)
3. The app parses the sentences and injects the location as a mock GPS provider
4. All apps on the device see the forwarded location as real GPS

## Requirements

- Android device (API 24+ / Android 7.0+)
- **Developer Settings → Select mock location app → set to this app**
- A client that sends NMEA 0183 sentences over TCP

## Setup

1. Enable Developer Options on the Android device
2. Go to Developer Options → Select mock location app → choose "NMEA Forwarding Server"
3. Install and launch the app
4. Tap "Start Server" — the IP address and port are displayed
5. Connect a TCP client and start sending NMEA sentences

## Build

Open in Android Studio and build, or use Gradle:

```bash
./gradlew assembleDebug
```

## Supported NMEA Sentences

- **$xxGGA** — Position fix (lat, lon, altitude, satellite count)
- **$xxRMC** — Recommended minimum (lat, lon, speed, course)

## Permissions

- `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` — required for mock location provider
- `INTERNET` — TCP server
- `FOREGROUND_SERVICE` — keeps server running in background

## Security

- Only accepts connections from the same local network subnet
- Max 5 concurrent clients
- NMEA checksum validation enforced
- Coordinate bounds validation
- Per-client enable/disable toggle in the UI
- Socket read timeout (60s)

## Developers

- GitHub Copilot (AI pair programmer)
- Jens Hoevelmann

## Version

0.5.1
