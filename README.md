# BGMI NetFocus (Android)

Dedicated gaming network-focus launcher for **BGMI (`com.pubg.imobile`)** built with pure Kotlin + Android `VpnService`.

## How it works (no root, zero VPN latency on BGMI)

- **Direct Game Bypass (`addDisallowedApplication`)**: BGMI (`com.pubg.imobile`) and this app completely bypass the local VPN interface — **0 ms VPN overhead**, original IP address, and zero proxy/VPN routing on your game traffic.
- **Local Background App Firewall**: All other non-allowed apps (Play Store auto-updates, Instagram, YouTube, browsers, sync services) are routed into a local non-blocking TUN sinkhole (`Os.poll` + `Os.read`) so they consume **0 KB** while you play.
- **Fast TCP Reject (RST+ACK)**: Optional RFC-compliant IPv4 TCP RST+ACK responder for blocked SYN packets so background apps stop hammering the radio with retries.
- **Low-Latency Radio Locks**: Acquires `WIFI_MODE_FULL_LOW_LATENCY` (API 29+) and `PARTIAL_WAKE_LOCK` to minimize Wi-Fi power-save jitter.
- **Live Ping, Jitter & Packet Loss Monitor**: Lightweight TCP handshake probes to Cloudflare India (`1.1.1.1`), AWS Mumbai (`ap-south-1`), Google DNS (`8.8.8.8`), Quad9 (`9.9.9.9`), or any custom host:port.
- **Real-Time Diagnostics**: Active transport (Wi-Fi 5/2.4 GHz, 5G/4G LTE), RSSI signal strength, link speed, active DNS servers, Battery Saver & Data Saver warnings.
- **Optional Extras**: Squad Voice Bypass (Discord & WhatsApp), Safe Core (keeps calls/IMS/Google Play login intact), Do Not Disturb (auto-restores previous state), Auto-Stop after closing BGMI (Usage Access), and Quick Settings Tile.

## Build APK via GitHub Actions

1. Create a new GitHub repository (e.g. `bgmi-net-focus`).
2. Upload/push this project folder (keeping `.github/workflows/build-apk.yml` and `app/` intact).
3. Open **Actions** tab → **Build BGMI NetFocus APK** → download the **`bgmi-netfocus-apk`** artifact after the green check.
4. Install `app-debug.apk` on your Android phone (Android 7.0+ / API 24+).
