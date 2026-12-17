# Known issues & limitations

Honest list of what MRC VPN cannot (yet) do. Nothing here is hidden behind
a decorative button — unsupported items either don't appear as connectable
or explain themselves in the UI.

1. **OpenVPN is detected, not tunnelled.** `.ovpn` profiles and OpenVPN
   entries inside subscriptions are imported and shown in the server list
   (so your library stays complete), but selecting one explains that the
   sing-box core has no OpenVPN outbound, so no tunnel is started. A future
   release may add a dedicated OpenVPN engine.

2. **KCP transport is rejected.** The parser round-trips KCP links, but
   sing-box 1.11 has no KCP outbound; trying to connect shows an error
   instead of silently failing.

3. **Legacy protocols:** Hysteria **1** and TUIC **0.9** links belong to
   retired protocol generations that the core does not speak (Hysteria2
   and TUIC v5 are supported). Shadowsocks links that need external
   plugins (obfs-local/simple-obfs) cannot be tunnelled; `v2ray-plugin`
   in WebSocket mode is converted to a native WebSocket transport.

4. **Ping is not ICMP.** Without root, Android apps cannot send ICMP echo.
   When disconnected, "ping" is a real TCP-connect latency to the server
   address; when connected, latency comes from the core's HTTP URL-test
   through each outbound. Both are real measurements, just not ICMP.

5. **Kill Switch is best-effort.** It uses sing-box `strict_route` so all
   traffic is forced through the TUN while the VPN service runs. If the
   process is killed abruptly by the OS/OEM, there can be a brief window
   until Android tears the TUN down. It is not a hardware-level guarantee.

6. **Auto-connect on boot depends on the device.** Android requires the
   VPN permission to have been granted once, and aggressive OEM battery/
   autostart managers (Xiaomi, Huawei, Samsung, …) may block background
   starts unless the app is exempted from battery optimization.

7. **Test builds use the debug signing key.** Unless signing secrets are
   configured (see README), CI artifacts are debug-signed so anyone can
   install them. Switching between builds signed with different keys
   requires uninstalling first (standard Android behavior).

8. **Usage/expiry needs provider support.** Remaining traffic and expiry
   are shown only when the subscription server sends the standard
   `subscription-userinfo` header. The app never invents these numbers.

9. **Clash subscriptions are partially imported by design.** Only the
   `proxies:` node list is extracted (that is what a client needs to
   connect); rules, providers and other Clash features are not converted.

10. **Speed test needs Cloudflare reachability.** The built-in speed test
    measures against Cloudflare's public endpoints; in networks that block
    them it reports an error instead of fake numbers.
