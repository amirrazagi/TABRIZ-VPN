# Test report

## v1.0.1 — subscription fetch hardening (2026-12-17)

After a user report that subscription links imported nothing, the fetch
path was hardened (CI run for the v1.0.1 tag):

- User-Agent rotation (sing-box → ClashForWindows → Shadowrocket → MRC VPN):
  many panels gate content by client identity and return an HTML challenge
  for unknown agents.
- Parser fallbacks: share links embedded in HTML/text pages and fully
  URL-encoded bodies are now found (2 new unit tests, 34 total).
- Forgiving URL normalization (quotes/brackets/line-wrapped pastes, missing
  scheme), longer timeouts, gzip via OkHttp defaults.
- Errors are now classified (network / HTTP code / empty / no-configs /
  invalid URL / duplicate / too large) and shown as clear localized
  messages; sanitized fetch diagnostics (host, HTTP code, body kind/size —
  never the URL token) are written to the in-app error report.

## CI verification — 2026-12-17 ✅

GitHub Actions run
[#50022207707](https://github.com/amirrazagi/TABRIZ-VPN/actions/runs/50022207707)
completed **successfully** end-to-end:

- sing-box **v1.11.15** `libbox.aar` built from official sources via gomobile
  (41,982,071 bytes) and SHA-256 recorded.
- **32/32 unit tests passed** (`:app:testDebugUnitTest`).
- `:app:lintDebug` executed (non-blocking reports only).
- `:app:assembleDebug` + `:app:bundleRelease` succeeded; every APK verified
  with `apksigner verify`. Artifacts: `MRC-VPN-APKs` (89,110,472 bytes,
  arm64-v8a / armeabi-v7a / x86_64), `MRC-VPN-AAB` (45,437,529 bytes),
  `SHA256SUMS.txt`.
- A `v1.0.0` tag publishes the same files as a GitHub Release.

Getting here took several fix iterations driven by CI annotations: build
script Kotlin DSL, aapt2 font-resource rules, parser nullability/destructure
bugs, missing imports hidden behind the 10-annotation cap, and a format
detection bug where a WireGuard INI body was misdetected as a JSON array.

## Automated unit tests (JVM, run in CI on every push)

Command: `./gradlew :app:testDebugUnitTest`
Sources: `app/src/test/java/com/mrcvpn/app/`

| Suite | Covers |
|---|---|
| `ShareLinkParserTest` | VLESS (Reality+WS), VMess base64-JSON, Trojan, Shadowsocks (SIP002 plain/base64 userinfo, v2ray-plugin), Hysteria2, TUIC, WireGuard, SOCKS5 parsing; invalid-link rejection; IPv6 hosts; export→re-parse round-trips |
| `SubscriptionBodyParserTest` | Plain link lists, base64 bodies, sing-box JSON (incl. WireGuard endpoints), Xray JSON (Reality), Clash YAML proxies, WireGuard INI, OpenVPN detection (stored non-connectable), garbage input |
| `SingBoxConfigBuilderTest` | Selector with all outbounds, TUN/DNS shape, Reality TLS block, Kill Switch (`strict_route`, split exclusions dropped), IPv6-off TUN, WireGuard endpoint, OpenVPN/KCP rejection |
| `CountryAndFormatTest` | Flag/keyword country detection, unknown names stay unknown, byte/duration formatting, `subscription-userinfo` parsing, log secret sanitization |

## Static checks (CI)

- `:app:lintDebug` runs on every build (non-blocking; reports are in the
  workflow log artifacts if enabled).
- APK signature verification with `apksigner verify` for every produced
  APK; SHA-256 checksums published next to the artifacts.
- Resource audit: every `R.string.*` referenced from Kotlin exists in both
  `values/` (EN) and `values-fa/` (FA) — 199 keys, verified before release.

## Manual / on-device verification

Live connection tests (real server handshake, subscription fetch from a
real provider, IP-leak check) require a physical device and a real
subscription, so they are performed on the CI-built APK and recorded here:

- [ ] Install CI APK on a physical Android device (arm64)
- [ ] Add a real subscription URL → servers appear, dedup works
- [ ] Connect to VLESS/Reality, Trojan, Shadowsocks, WireGuard servers
- [ ] Verify public IP changes and no DNS leak (external leak test)
- [ ] Subscription auto-update (manual + scheduled) with a live provider
- [ ] Speed test + traffic stats sanity vs provider panel
- [ ] Kill Switch / split tunneling spot checks
- [ ] Persian UI + RTL pass, dark/light themes

> This checklist is intentionally left unchecked until the device pass is
> done. CI verifies compilation, unit tests, packaging and signing; it
> cannot verify live tunnels from a runner.
