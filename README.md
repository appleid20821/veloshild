# Hiddify (Native Android — Kotlin & Jetpack Compose)

A native Android port of **Hiddify**, built with **Kotlin**, **Jetpack Compose**, and **Material Design 3**.

## Features

- **Home & Eclipse Connect UI**: Animated Eclipse connect button with solar/plasma live traffic glow, radar probing sweep, active profile summary, active proxy card, and bottom-docked Quick Settings sheet (VPN / Proxy mode, LAN sharing, Extra Security WARP / Unblocker Psiphon chains, TLS Fragmentation, and Kill Switch hold-to-stop).
- **Profiles Management**: Import proxy links (`vless://`, `vmess://`, `trojan://`, `ss://`, `hy2://`, `tuic://`, `wg://`, `warp://`) or sing-box JSON from clipboard, fetch remote HTTP(S) subscriptions with `subscription-userinfo` quota parsing, build manual proxy configs by protocol, or add built-in Free WARP & Free Psiphon profiles.
- **Proxies Overview**: Switch between Auto Fastest, Load Balance, or individual servers; run real TCP reachability/latency probes; sort by delay, name, or protocol; toggle numeric ms vs signal-bar style; flag insecure proxy configs.
- **Leak Test**: Real public IP & geolocation inspection alongside DNS, WebRTC, and IPv4/IPv6 privacy diagnostics.
- **Settings & Logs**: Persistent DataStore configuration for Theme (System / Light / Dark / True Black / Dynamic Material You), Chain routing, Kill Switch, Auto Select, Regional routing rules, DNS, Inbound port/MTU, TLS Tricks, JSON config export/import, and live filterable logs.

## Architecture & Limitations

- Built with Gradle 9.3.1, AGP 9.1.1, Kotlin 2.2.21, Jetpack Compose, Navigation Compose, and Preferences DataStore.
- The native Go `hiddify-core` / `sing-box` tunnel binary is not bundled in this pure Kotlin/Compose build; connection state and traffic telemetry are simulated while profile parsing, remote subscription fetching, TCP delay probing, and public IP lookup run natively.
