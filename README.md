# Echo Jellyfin Extension

A [Jellyfin](https://jellyfin.org/) music extension for the **Echo** music player, written in Kotlin/Wasm and packaged as a single sandboxed `.ewasm` file.

## Features

- **Sign in** to any self-hosted Jellyfin server with your username and password (`POST /Users/AuthenticateByName`). The access token is stored in Echo's encrypted credential vault, per account.
- **Home**: Recent Albums, Recently Added tracks, Most Played tracks and Playlists.
- **Library**: one tab per music library (`/Users/{userId}/Views`).
- **Search**: All, Tracks, Albums, Artists and Playlists (`/Items?searchTerm=...`).
- **Playback**: track load + stream resolution with two modes:
  - **Auto (Direct Play / Transcode)** — `/Audio/{id}/universal`, lets Jellyfin transcode when needed (bitrate ceiling configurable in settings).
  - **Direct Play** — `/Audio/{id}/stream.{container}?static=true`.
- **Albums**, **Artists** (albums + top tracks) and **Playlists** pages with cursor pagination.

## Settings

- **Max Streaming Bitrate** — 320 / 192 / 128 / 96 kbps ceiling used when transcoding.
- **Stream Mode** — Auto (universal) or Direct Play (static file).
- **Clear Cache** — clears cached extension data.

## Permissions

The extension declares `http("*")`, `storage()` and `credentials()`:

- `http("*")` is required because Jellyfin servers are self-hosted, so the server host is only known at login time.
- `credentials()` stores the session (server URL, user id, access token) in Echo's encrypted vault.
- `storage()` is reserved for cached data.

## Development

Requirements: **JDK 21** (Gradle wrapper 9.9.4 is pinned by the template).

```bash
# Run commonTest suites offline on Wasmtime
./gradlew wasmWasiWasmtimeTest

# Validate @Extension id, assets, manifest and DSL capabilities
./gradlew echoCheck

# Headless host smoke checks (add -PechoTestLive=true for live HTTP)
./gradlew echoTest

# Build build/echo/jellyfin-1.0.0.ewasm + manifest.json
./gradlew echoPackage
```

### Project layout

```
build.gradle.kts                  # echoExtensionRepo metadata + permissions
src/commonMain/kotlin/
  JellyfinExtension.kt            # @Extension("jellyfin") + extension { } DSL
  JellyfinApi.kt                  # Ktor client, auth header, error mapping
  JellyfinModels.kt               # kotlinx.serialization DTOs
  JellyfinSession.kt              # in-memory + credential-vault session store
  JellyfinMapping.kt              # DTO -> Echo model mapping, image/stream URLs
src/commonTest/kotlin/
  JellyfinExtensionTest.kt        # mocked Jellyfin API tests
```

## Installing

Run `./gradlew echoPackage` and install `build/echo/jellyfin-1.0.0.ewasm` in Echo (open, share, or drag-and-drop it into the app on Android, Desktop, iOS, or Web). Then sign in with your Jellyfin server URL, username and password.

## Publishing

The included GitHub Actions workflow (`.github/workflows/build.yml`) tests, checks, packages and attaches the `.ewasm` to GitHub Releases on pushes to `main` (nightly pre-release) and `v*` tags (full release). Enable **Settings → Actions → General → Workflow permissions → Read and write permissions** in your repository.
