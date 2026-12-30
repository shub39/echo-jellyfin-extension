plugins {
    id("dev.brahmkshatriya.echo.wasm") version "1.0.0"
}

echoExtensionRepo {
    packageId = "dev.brahmkshatriya.echo.extension.jellyfin"
    version = "1.0.0"
    versionCode = 1
    minEchoVersion = "0.1.0"
    author("shub39", "https://github.com/shub39")
    repoUrl = "https://github.com/shub39/echo-jellyfin-extension"
    license = "GPL-3.0"

    extension("jellyfin") {
        name = "Jellyfin"
        description = "Stream music from your self-hosted Jellyfin server."
        // icon = "icon.png" // optional: place in assets/icon.png
        tags("music", "streaming", "jellyfin", "self-hosted")
        // adultContent("no") // "no" (default), "maybe", or "yes"

        permissions {
            // Jellyfin servers are user-hosted, so the server host is only known at login time.
            http("*")
            storage()
            credentials()
        }
    }
}
