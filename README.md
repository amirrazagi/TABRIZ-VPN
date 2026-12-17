[![Build MRC VPN](https://github.com/amirrazagi/TABRIZ-VPN/actions/workflows/build.yml/badge.svg)](https://github.com/amirrazagi/TABRIZ-VPN/actions/workflows/build.yml)

# MRC VPN

A full Persian/English Android VPN client built with Kotlin + Jetpack Compose
on top of the real **sing-box** core (libbox v1.11.15, compiled from the
official sources in CI). No mock servers, no fake data — every button is
wired to real functionality.

- **Min Android:** 8.0 (API 26) · **Target:** Android 15 (API 35)
- **ABIs:** `arm64-v8a`, `armeabi-v7a`, `x86_64`
- **Languages:** English + فارسی (full RTL UI, Vazirmatn font bundled)

## Download & install

CI builds installable APKs on every push (see the
[Actions tab](https://github.com/amirrazagi/TABRIZ-VPN/actions/workflows/build.yml)):
open the latest successful run → artifacts → **MRC-VPN-APKs** → pick the APK
for your CPU (`arm64-v8a` fits almost all modern phones). Tag builds
(`v*`) also publish a GitHub Release with the APKs, the AAB and
`SHA256SUMS.txt`.

Step-by-step: [docs/INSTALLATION.md](docs/INSTALLATION.md) ·
Adding servers/subscriptions: [docs/SUBSCRIPTION-GUIDE.md](docs/SUBSCRIPTION-GUIDE.md)

## Features

- **Real VPN engine** — sing-box libbox core running inside a proper
  `VpnService` with TUN interface management, socket protection, interface
  monitoring and network-change handling.
- **Protocols** (connectable, parsed to the real standard formats):
  VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC v5, WireGuard,
  SOCKS5, HTTP — over TCP/WS/gRPC/HTTP/HTTPUpgrade/SplitHTTP, QUIC
  transports where applicable. OpenVPN profiles are detected and shown
  but are **not** connectable (see Known issues).
- **Subscriptions:** multiple subscription URLs, clipboard import, manual
  link/file import, automatic refresh (manual + scheduled WorkManager
  updates with configurable interval), dedup, rename/edit/delete, and
  traffic/expiry display when the provider sends the standard
  `subscription-userinfo` header.
- **Servers:** full list with country flags, search, filters (country,
  protocol, favourites), sort by ping/name, real latency tests (TCP connect
  when disconnected; core URL-test when connected), fastest-server picker,
  last-connected marker, share/copy links.
- **Network tools:** ping, download/upload speed test (Cloudflare
  endpoints), live up/down traffic, per-session and per-day statistics with
  a 7-day chart, public-IP check.
- **Advanced settings:** DNS presets (Cloudflare/Google/Quad9/Shecan/auto/
  custom DoH), DNS strategy, IPv4/IPv6 toggle, MTU slider, Kill Switch
  (`strict_route`), split tunneling (include/exclude per app with a real
  app picker), auto-connect on boot, disconnect-on-screen-off, auto-retry,
  log level, encrypted backup export/import (password-protected).
- **Security:** credentials and subscription URLs encrypted at rest with
  AES-256-GCM (Android Keystore), PBKDF2-protected backups, TLS certificate
  validation always on, secrets redacted from logs, no analytics/trackers,
  no backend — everything stays on the device.
- **UI:** premium navy-black + blue theme with gold accents, glassmorphism
  cards, animated connect button, dark/light/system themes, fully
  responsive layouts, error-report screen with sanitized logs.

## Project structure

```
app/src/main/java/com/mrcvpn/app/
├── core/        models, parsers (share links / subscriptions / sing-box &
│                Xray JSON / Clash YAML / WG INI), sing-box config builder,
│                crypto, ping/speed/IP tools
├── data/        Room database, settings, repositories, encrypted backup
├── vpn/         MrcVpnService (PlatformInterface), controller, state bus,
│                boot receiver
├── work/        scheduled subscription updates (WorkManager)
├── ui/          theme, components, screens (Home, Servers, Subscriptions,
│                Configs, Stats, Speed, Settings, Apps, About, Logs)
└── di/          manual dependency graph + libbox bootstrap
```

Clean Architecture layered as UI → ViewModels → repositories → (Room /
DataStore / Keystore) + VPN service driven by a generated sing-box config.

## Build

### CI (recommended — this is how releases are produced)

`.github/workflows/build.yml`:

1. **libbox job** — checks out `SagerNet/sing-box` **v1.11.15**, installs
   Go + JDK 17 + Android NDK, runs `make lib_install && make lib_android`
   (official gomobile recipe) and uploads `libbox.aar`.
2. **app job** — downloads the AAR into `app/libs/`, runs
   `:app:testDebugUnitTest`, lint, then `:app:assembleDebug` and
   `:app:bundleRelease`, verifies APK signatures with `apksigner`, writes
   `SHA256SUMS.txt` and uploads artifacts. Push a `v*` tag to publish a
   GitHub Release.

Optional release signing via repository secrets (`SIGNING_STORE_BASE64`,
`SIGNING_KEY_ALIAS`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_PASSWORD`);
without them the release artifacts are signed with the debug key so tester
APKs remain installable.

### Local

```bash
# 1) Build libbox.aar from sing-box v1.11.15 (needs Go, JDK 17, Android NDK)
git clone --branch v1.11.15 --depth 1 https://github.com/SagerNet/sing-box
cd sing-box && make lib_install && make lib_android
cp libbox.aar /path/to/TABRIZ-VPN/app/libs/

# 2) Build the app (needs JDK 17 + Android SDK 35)
cd TABRIZ-VPN
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APKs: app/build/outputs/apk/debug/app-<abi>-debug.apk
```

`app/libs/libbox.aar` is git-ignored on purpose (large, reproducible from
the pinned sing-box sources).

## Known limitations

See [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md). Highlights: OpenVPN
profiles are imported but cannot be tunnelled by the sing-box core; KCP
transport is rejected; ping without root is TCP-connect latency (no ICMP).

## Tests

JVM unit tests (`app/src/test`) cover share-link parsing/round-trips, all
subscription body formats, country/format helpers, log sanitization and the
sing-box config builder (selector/TUN/DNS/Kill-Switch/WireGuard rules).
They run in CI on every push (`:app:testDebugUnitTest`).
Latest results: [docs/TEST-REPORT.md](docs/TEST-REPORT.md).

## License

MRC VPN (this application code) is licensed under **GPL-3.0** because it
links the sing-box libbox core, which is GPL-3.0. sing-box:
https://github.com/SagerNet/sing-box (© SagerNet).
