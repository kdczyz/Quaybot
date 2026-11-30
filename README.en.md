<div align="center">

<img src="./docs/images/logo.png" alt="QuayBot Logo" width="160" />

<h1>QuayBot</h1>

<p><strong>Carry your DeepSeek Harness (DSH) everywhere you go.</strong><br/>
A native, security-first Android client for orchestrating remote AI agents—with zero-exposure SSH tunnels, Remote Gateway muxing, multi-bot workspaces, virtual screen control, and live host telemetry.</p>

<p>
  <a href="https://github.com/kdczyz/Quaybot/releases"><img src="https://img.shields.io/badge/version-0.1.1-2563EB?style=flat-square" alt="Version" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/Kotlin-2.0.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/SDK-26%20~%2034-F97316?style=flat-square" alt="Android SDK" />
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-MIT-10B981?style=flat-square" alt="License" /></a>
</p>

<p>
  <a href="./README.md">简体中文</a> ·
  <strong>English</strong> ·
  <a href="./README.ja.md">日本語</a>
</p>

<p>
  <a href="#why-quaybot">Why QuayBot</a> •
  <a href="#key-features">Features</a> •
  <a href="#connection-modes">Connections</a> •
  <a href="#architecture">Architecture</a> •
  <a href="#getting-started">Getting Started</a> •
  <a href="#security-model">Security</a> •
  <a href="#documentation">Docs</a>
</p>

</div>

---

> [!NOTE]
> QuayBot is designed exclusively for connecting to DeepSeek Harness (DSH) hosts that you own or are explicitly authorized to operate.

## Why QuayBot?

Running autonomous coding and research agents on a workstation is great—until you step away from your desk. Mobile browsers drop WebSockets in the background, struggle with complex tool trajectories, and force you to expose ports just to check progress.

**QuayBot** solves this by putting a full, native Android control plane in your pocket:

- **Stay in the loop away from your desk** — Approve tool calls, inspect code diffs, steer running agents via interject/queue, and receive push alerts when long-running tasks finish or need input.
- **No public ports required** — Connect over an SSH-managed tunnel that automatically bootstraps `dsh web` and routes traffic strictly through `127.0.0.1`, or pair directly with a TLS-protected Remote Gateway.
- **Built for reliability and privacy** — Keystore-encrypted credentials and caches, TOFU SSH host-key pinning, foreground keep-alive, and 100% offline Markdown / Mermaid / KaTeX rendering.

---

## Key Features

### Agent Chat & Session Control
- **Desktop-Parity Workspace**: Manage sessions with folders, pinning, archiving, and search—backed by an encrypted local cache for instant (`0 ms`) session switching.
- **Rich Streaming & Steering**: Follow real-time text streams, reasoning blocks with adjustable thinking effort, tool execution traces, code-change diff & deliverable cards, slash commands (`/`), and Skill overlays.
- **Live Intervention**: Send **interject** or **queued** follow-ups while an agent is actively running, stop runaway tasks in one tap, or browse remote host directories directly from the chat screen.

### BOT Mode, Virtual Screen & Artifacts
- **Multi-BOT Workspaces**: Integrates with the `dsh-quay-bot` plugin via the same-origin `/botmode/api/...` channel to organize bot teams, group rooms, custom roles, and per-bot model bindings. When the gateway has no plugin yet, the BOT page installs the latest release in one tap.
- **Interactive Remote Virtual Screen**: Monitor and operate remote GUI sessions from a dedicated sidebar with landscape support, touch gestures, and keyboard input.
- **Artifact Exchange**: Preview text, Markdown, code, and images inline; stream single-file downloads; export multi-file ZIP bundles (with `manifest.json`); or upload files from your phone directly to a bot.
- **Download progress & one-tap open**: Live progress bars in the UI and in the notification shade, an "Open" action on the completion notification, and a configurable download directory (SAF picker, no storage permission needed).

### Host Telemetry & Background Keep-Alive
- **Live System Monitoring**: Inspect remote host CPU, memory, disk usage, uptime, token consumption, and live execution trajectories in the right sidebar.
- **Uninterrupted Background Sessions**: A lightweight foreground keep-alive service (`DshKeepAliveService`) prevents Android from freezing active WebSockets when the screen turns off, ensuring timely notifications for task completion, approvals, questions, and errors.

### Native Animated Bot Avatar
- **Pure Compose Rendering**: Drawn 100% natively on Jetpack Compose `Canvas` (no WebView overhead or blank-frame glitches), porting the Grok avatar engine—48-point closed eye rings, triple-buffered damped springs, 15 procedural expressions, 12 clay palettes, and orbital particles.
- **Trajectory-Driven Presence**: Automatically transitions across `idle`, `thinking`, `working`, `waiting`, `blocked`, and `done` states based on live agent signals.
- **Deep Customization**: Ships with 19 built-in gallery avatars, interactive 3D drag rotation, HSV color picker, clay shading toggle, and custom JSON import.

### Complete Settings & Offline Rendering
- **Dynamic DSH Control Panel**: Renders DSH Schemastery settings natively—covering model discovery, provider credentials, plugin marketplace, account login, and agent presets.
- **100% Offline Rich Text**: Bundled Markdown, Mermaid diagram, and KaTeX math rendering with zero external network dependencies.

---

## Connection Modes

Choose the transport that best matches your network topology:

| Mode | Best For | Public Port Needed? | Transport & Auth | Diagnostics |
|---|---|---|---|---|
| **SSH Managed Tunnel** | Home servers, workstations behind NAT, zero-trust setups | **No** (SSH only) | JSch SSH + local loopback forward (`127.0.0.1:<localPort>`); auto-probes & idempotently starts/adopts `dsh web` | 5-leg per-stage test |
| **Remote Gateway** | Reverse-proxied or internal TLS deployments (e.g., Caddy) | Optional (LAN or TLS proxy) | Direct HTTP + WebSocket (`/api/remote.mux`) with Host Fence; launch token exchanged for cookie (never saved to disk) | 3-leg per-stage test |

Both modes support automatic exponential-backoff reconnection and seamless switching between multiple saved hosts.

---

## Architecture

```mermaid
flowchart LR
    subgraph Android["QuayBot (Android / Jetpack Compose)"]
        UI["Compose UI\nChat · BOT Teams · Virtual Screen · Settings"]
        VM["GatewayViewModel & LiveSession\nTranscript Reducer · SessionCache"]
        NET["Transport Layer\nDshMux (WS) · DshRpc (HTTP) · BotModeClient"]
        SEC["Security Store\nAndroid Keystore (AES256-GCM) · TOFU known_hosts"]
        UI <--> VM
        VM <--> NET
        VM <--> SEC
    end

    subgraph Transport["Connection Path"]
        SSH["SSH Managed Tunnel\nJSch + LocalForwarder -> 127.0.0.1"]
        GW["Remote Gateway\nTLS / Reverse Proxy + Host Fence"]
    end

    subgraph Host["Remote DSH Host"]
        DSH["dsh web\n/api/remote.mux · /api/*"]
        BOT["dsh-quay-bot Plugin\n/botmode/api/* · Telemetry · Artifacts"]
        DSH <--> BOT
    end

    NET --> SSH --> DSH
    NET --> GW --> DSH
```

<details>
<summary><strong>Source Layout & Wire Protocol</strong></summary>

```text
app/src/main/java/com/dsh/remote/
├── net/        DshMux (/api/remote.mux multiplexing), DshRpc (Typert RPC),
│               GatewayHttpClient (token -> cookie), MemoryCookieJar, LanBridgeClient (optional)
├── ssh/        SshSession (JSch), SshTunnelConnector, LocalForwarder, RemoteDshBootstrap,
│               KnownHostsStore (TOFU host-key pinning)
├── gateway/    LiveSession (connection/session/projection orchestration), ChatTranscript (event reducer),
│               BotModeClient, DshCards, DshSettingsSnapshot, DshDeliverables, SessionCache
├── notify/     DshKeepAliveService (foreground keep-alive), DshNotificationManager
├── ui/         GatewayViewModel, Compose screens (Chat, Sidebars, Bot Avatar, Virtual Screen, Settings)
└── store/      SecureGatewayStore (EncryptedFile + Android Keystore)
```

**Wire Protocol**: WebSocket multiplexing frames use `open` / `item` / `end` / `cancel`. Each connection generation is anchored by the `$events` `ready` frame. Transcripts stream over `session/follow` (`snapshot` / `event` / `assistant-stream`), interactive cards over `session/projections`, and control operations over Typert envelopes on `POST /api/<endpoint>`.

</details>

---

## Getting Started

### Prerequisites

- **JDK 17+** (CI uses JDK 21)
- **Android SDK 34** (`minSdk 26` / Android 8.0+)
- **Gradle Wrapper** (bundled in the repository; no separate Gradle install needed)

### Build from Source

```bash
git clone https://github.com/kdczyz/Quaybot.git
cd Quaybot
echo "sdk.dir=$HOME/android-sdk" > local.properties

# Build debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# Run unit tests
./gradlew :app:testDebugUnitTest
```

### Quick Setup

1. Install the APK, open **QuayBot**, and go to **Settings → DSH Gateway** to add a host.
2. Select **SSH** (host, port, user, private key) or **Remote Gateway** (URL, launch token).
3. Tap **Test Connection** to verify each stage of the link, then return to the chat screen.

> [!TIP]
> On the first successful connection, QuayBot automatically syncs your DSH settings and session history. Credentials, SSH keys, and cached transcripts are encrypted at rest with Android Keystore.

---

## Build Variants & Release Signing

| Variant | Command | Details |
|---|---|---|
| **Debug** | `./gradlew :app:assembleDebug` | Development build (~22 MB, including offline Mermaid 3.2 MB & KaTeX 0.6 MB assets) |
| **Release** | `./gradlew :app:assembleRelease` | Enables R8 `minify` + `shrinkResources` and strips `Log.d/v/i`; falls back to debug signing when no keystore is provided |

For signed release builds, add a git-ignored `keystore.properties` in the repository root:

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

> [!NOTE]
> Setting up a remote host? Ready-to-use initialization scripts, `systemd` / `launchd` units, and a `Caddyfile` reverse-proxy template live in [`server/`](./server/).

---

## Security Model

| Surface | Protection |
|---|---|
| **Gateway Registry / Tokens / Passwords** | Stored in `EncryptedFile` backed by Android Keystore (`AES256-GCM`). |
| **SSH Private Keys** | Encrypted on disk; decrypted to a private cache temp file solely during handshake and deleted immediately afterward. |
| **SSH Host Keys** | **TOFU** (Trust On First Use) pinned in a private `known_hosts` store; mismatched keys are rejected and resettable in Settings. |
| **Session Cache** | Encrypted at rest; bounded to 800 lines per session and 64 MB total with oldest-first eviction. |
| **Self-Signed / Internal CA** | Relaxed TLS verification is strictly isolated to gateways with *"Allow self-signed TLS certificates"* explicitly checked. |
| **Desktop `secret_*` Keys** | Strictly in-memory—**never persisted** to the gateway registry or cookie snapshots. |
| **LAN Chunked Bridge** | Opt-in experimental feature (off by default); uses plaintext HTTP with forwarded cookies and is intended only for fully trusted LANs. |
| **WebView (Mermaid / KaTeX)** | 100% offline assets + strict CSP + `securityLevel: 'strict'`, no JS bridge, zero network / file / content / mixed-content access. |
| **Logging** | Release builds strip `Log.d/v/i`; diagnostic outputs automatically redact tokens. |

---

## Tech Stack

- **Language & UI**: Kotlin `2.0.20`, Jetpack Compose (BOM `2024.09.02`), Material 3
- **Networking & SSH**: OkHttp `4.12.0` (HTTP + WebSocket), JSch (`com.github.mwiede:jsch:0.2.17`)
- **Concurrency & Serialization**: Kotlinx Coroutines `1.8.1`, Kotlinx Serialization JSON `1.7.2`
- **Security**: AndroidX Security Crypto (`EncryptedFile` / Android Keystore)

---

## Documentation

- [Build & Deployment Guide](./docs/BUILD.md)
- [Bot Avatar Engine (Image-bot / Grok)](./docs/BOT-AVATAR.md)
- [Dark / Light Theme (dark, light, follow system — theme switch never recreates the Activity)](./docs/THEME-DARK-MODE.md)
- [Troubleshooting & Post-Mortems](./docs/DELIVERY.md)
- [Session Menu API Mapping](./docs/SESSION-MENU-API-MAPPING.md) & [Settings API Mapping](./docs/SETTINGS-API-MAPPING.md)
- [`server/`](./server/) — Remote bootstrap script, `launchd` / `systemd` units, and `Caddyfile`

### Continuous Integration

Copy [`ci/github-actions-android.yml`](./ci/github-actions-android.yml) to `.github/workflows/android.yml` to enable automated unit tests and APK builds on GitHub Actions. When pushing workflow files via `gh`, make sure the `workflow` scope is enabled:

```bash
gh auth refresh -s workflow
```

---

## Known Limitations

- **Schema Alignment**: Targets DSH `0.2.2-rc.2` Typert and projection schemas without runtime version negotiation; upstream server updates may require client adjustments for specific panels.
- **LAN Bridge**: Experimental and disabled by default; prefer SSH tunneling or TLS-backed gateways.
- **In-App Localization**: UI strings inside the Android app are currently Simplified Chinese (`zh`) only; multi-language Android string resources are not yet wired up.
- **Test Scope**: Automated unit tests cover reducers, parsers, avatar geometry, and state logic; transport layers (mux / RPC / bridge) are primarily validated via on-device replay.

---

## Contributing

Issues and pull requests are always welcome. When reporting a bug, please share your DSH version, connection mode (SSH / Gateway), and reproduction steps.

1. Fork the repository and create a feature branch.
2. Verify all unit tests pass: `./gradlew :app:testDebugUnitTest`.
3. Submit a Pull Request clearly describing your changes and how they were tested.

---

## License

Licensed under the **MIT License**. See [LICENSE](./LICENSE) for the full text.
