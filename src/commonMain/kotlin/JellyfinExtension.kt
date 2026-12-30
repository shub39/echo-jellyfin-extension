package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.toFeedPage

private const val SETTING_MAX_BITRATE = "max_bitrate"
private const val SETTING_STREAM_MODE = "stream_mode"
private const val SETTING_CLEAR_CACHE = "clear_cache"
private const val LOGIN_METHOD_ID = "jellyfin_login"

@Extension("jellyfin")
val jellyfin = extension {
    val maxBitrate by settings.choice(
        key = SETTING_MAX_BITRATE,
        title = "Max Streaming Bitrate",
        options = listOf(
            ChoiceOption("320", "320 kbps"),
            ChoiceOption("192", "192 kbps"),
            ChoiceOption("128", "128 kbps"),
            ChoiceOption("96", "96 kbps"),
        ),
        default = "320",
        summary = "Bitrate ceiling used when Jellyfin transcodes audio.",
    )
    val streamMode by settings.choice(
        key = SETTING_STREAM_MODE,
        title = "Stream Mode",
        options = listOf(
            ChoiceOption(STREAM_MODE_UNIVERSAL, "Auto (Direct Play / Transcode)"),
            ChoiceOption(STREAM_MODE_DIRECT, "Direct Play"),
        ),
        default = STREAM_MODE_UNIVERSAL,
        summary = "Direct Play streams the original file; Auto lets Jellyfin transcode when needed.",
    )
    settings.action(
        key = SETTING_CLEAR_CACHE,
        title = "Clear Cache",
        summary = "Remove cached Jellyfin data.",
    ) {
        val area = EchoStorage.StorageArea.Cache
        for (entry in storage.list(area, "")) {
            storage.delete(area, entry)
        }
        messages.show("Cache cleared")
    }

    val api = JellyfinApi(http)
    val sessions = JellyfinSessionStore(credentials)

    onStart {
        log.info("Started ${info.name} v${info.version}")
    }
    onStop {
        sessions.set(null)
    }

    auth {
        onAccountChanged { account ->
            if (account == null) {
                sessions.set(null)
            } else {
                sessions.load(account.id)
            }
        }
        formLogin(LOGIN_METHOD_ID, "Sign in with Jellyfin") {
            field(
                key = "server",
                label = "Server URL",
                type = FormField.FieldType.Url,
                hint = "https://jellyfin.example.com",
            )
            field(key = "username", label = "Username")
            field(key = "password", label = "Password", type = FormField.FieldType.Password)
            onSubmit { values ->
                val serverInput = values["server"].orEmpty().trim()
                val username = values["username"].orEmpty().trim()
                val password = values["password"].orEmpty()
                if (serverInput.isBlank() || username.isBlank() || password.isBlank()) {
                    throw EchoError.Custom("invalid_input", "Server URL, username and password are required")
                        .asException()
                }
                val serverUrl = normalizeServerUrl(serverInput)
                val auth = api.authenticate(serverUrl, username, password)
                val userId = auth.user.id.takeIf { it.isNotBlank() }
                    ?: throw EchoError.LoginRequired.asException("Jellyfin did not return a user id")
                val token = auth.accessToken.takeIf { it.isNotBlank() }
                    ?: throw EchoError.LoginRequired.asException("Jellyfin did not return an access token")
                val serverKey = auth.serverId.ifBlank { serverUrl }
                val session = JellyfinSession(
                    accountId = "$serverKey:$userId",
                    serverUrl = serverUrl,
                    userId = userId,
                    username = auth.user.name.ifBlank { username },
                    token = token,
                )
                sessions.save(session)
                AuthResult(
                    account = Account(
                        id = session.accountId,
                        name = session.username,
                        subtitle = serverDisplayName(serverUrl),
                        avatar = session.userImage(userId, auth.user.primaryImageTag),
                    ),
                    secrets = mapOf("token" to token),
                )
            }
        }
    }

    home {
        feed {
            tabs(
                "recent_albums" to "Recent Albums",
                "recent_tracks" to "Recently Added",
                "most_played" to "Most Played",
                "playlists" to "Playlists",
            )
            page { tab, cursor ->
                val session = sessions.require()
                val startIndex = cursor?.toIntOrNull() ?: 0
                when (tab?.id) {
                    "recent_tracks" -> loadTracksPage(
                        api = api,
                        session = session,
                        startIndex = startIndex,
                        id = "recent_tracks",
                        title = "Recently Added",
                        params = listOf(
                            "IncludeItemTypes" to "Audio",
                            "Recursive" to "true",
                            "SortBy" to "DateCreated,SortName",
                            "SortOrder" to "Descending",
                        ),
                    )

                    "most_played" -> loadTracksPage(
                        api = api,
                        session = session,
                        startIndex = startIndex,
                        id = "most_played",
                        title = "Most Played",
                        params = listOf(
                            "IncludeItemTypes" to "Audio",
                            "Recursive" to "true",
                            "SortBy" to "PlayCount,SortName",
                            "SortOrder" to "Descending",
                        ),
                    )

                    "playlists" -> loadPlaylistsPage(api, session, startIndex)

                    else -> loadAlbumsPage(
                        api = api,
                        session = session,
                        startIndex = startIndex,
                        id = "recent_albums",
                        title = "Recent Albums",
                        params = listOf(
                            "IncludeItemTypes" to "MusicAlbum",
                            "Recursive" to "true",
                            "SortBy" to "DateCreated,SortName",
                            "SortOrder" to "Descending",
                        ),
                    )
                }
            }
        }
    }

    library {
        feed {
            tabs {
                val session = sessions.require()
                val views = api.getViews(session).items
                    .filter { it.collectionType.equals("music", ignoreCase = true) }
                if (views.isEmpty()) {
                    listOf(Tab("all", "All Music"))
                } else {
                    views.map { view ->
                        Tab(view.id, view.name?.takeIf { it.isNotBlank() } ?: "Music")
                    }
                }
            }
            page { tab, cursor ->
                val session = sessions.require()
                val startIndex = cursor?.toIntOrNull() ?: 0
                val params = buildList {
                    if (tab != null && tab.id != "all") add("ParentId" to tab.id)
                    add("IncludeItemTypes" to "MusicAlbum")
                    add("Recursive" to "true")
                    add("SortBy" to "SortName")
                    add("SortOrder" to "Ascending")
                }
                loadAlbumsPage(
                    api = api,
                    session = session,
                    startIndex = startIndex,
                    id = tab?.id ?: "all",
                    title = tab?.title ?: "Albums",
                    params = params,
                )
            }
        }
    }

    search {
        feed { query ->
            tabs(
                "all" to "All",
                "tracks" to "Tracks",
                "albums" to "Albums",
                "artists" to "Artists",
                "playlists" to "Playlists",
            )
            page { tab, cursor ->
                val session = sessions.require()
                val trimmed = query.trim()
                if (trimmed.isEmpty()) return@page emptyList<StandardFeedItem>().toFeedPage()
                val startIndex = cursor?.toIntOrNull() ?: 0
                val includeTypes = when (tab?.id) {
                    "tracks" -> "Audio"
                    "albums" -> "MusicAlbum"
                    "artists" -> "MusicArtist"
                    "playlists" -> "Playlist"
                    else -> "Audio,MusicAlbum,MusicArtist,Playlist"
                }
                val result = api.getItems(
                    session = session,
                    params = listOf(
                        "searchTerm" to trimmed,
                        "IncludeItemTypes" to includeTypes,
                        "Recursive" to "true",
                        "SortBy" to "SortName",
                        "SortOrder" to "Ascending",
                    ) + pagingParams(startIndex),
                )
                val items = result.items.mapNotNull { it.toMediaItem(session) }
                items.map { StandardFeedItem.Media(it) }
                    .toFeedPage(nextCursor = nextCursor(result, startIndex))
            }
        }
    }

    tracks {
        load { requested ->
            val session = sessions.require()
            if (requested.id.isBlank()) return@load requested
            api.getItem(session, requested.id).toTrack(session)
        }
        stream { track, streamable ->
            val session = sessions.require()
            resolveStreamMedia(
                session = session,
                trackId = track.id,
                streamable = streamable,
                mode = streamMode.value,
                maxBitrateKbps = maxBitrate.value.toIntOrNull() ?: 320,
            )
        }
    }

    albums {
        load { requested ->
            val session = sessions.require()
            api.getItem(session, requested.id).toAlbum(session)
        }
        tracks { album, cursor ->
            val session = sessions.require()
            val startIndex = cursor?.toIntOrNull() ?: 0
            val result = api.getItems(
                session = session,
                params = listOf(
                    "ParentId" to album.id,
                    "IncludeItemTypes" to "Audio",
                    "Recursive" to "false",
                    "SortBy" to "ParentIndexNumber,IndexNumber,SortName",
                    "SortOrder" to "Ascending",
                ) + pagingParams(startIndex),
            )
            result.items.map { it.toTrack(session) }
                .toFeedPage(nextCursor = nextCursor(result, startIndex))
        }
    }

    artists {
        load { requested ->
            val session = sessions.require()
            if (requested.id.isBlank()) return@load requested
            api.getItem(session, requested.id).toArtist(session)
        }
        feed { artist ->
            tabs("albums" to "Albums", "top_tracks" to "Top Tracks")
            page { tab, cursor ->
                val session = sessions.require()
                val startIndex = cursor?.toIntOrNull() ?: 0
                if (tab?.id == "top_tracks") {
                    loadTracksPage(
                        api = api,
                        session = session,
                        startIndex = startIndex,
                        id = "top_tracks",
                        title = "Top Tracks",
                        params = listOf(
                            "ArtistIds" to artist.id,
                            "IncludeItemTypes" to "Audio",
                            "Recursive" to "true",
                            "SortBy" to "PlayCount,SortName",
                            "SortOrder" to "Descending",
                        ),
                    )
                } else {
                    loadAlbumsPage(
                        api = api,
                        session = session,
                        startIndex = startIndex,
                        id = "albums",
                        title = "Albums",
                        params = listOf(
                            "ArtistIds" to artist.id,
                            "IncludeItemTypes" to "MusicAlbum",
                            "Recursive" to "true",
                            "SortBy" to "ProductionYear,SortName",
                            "SortOrder" to "Descending",
                        ),
                    )
                }
            }
        }
    }

    playlists {
        load { requested ->
            val session = sessions.require()
            api.getItem(session, requested.id).toPlaylist(session)
        }
        tracks { playlist, cursor ->
            val session = sessions.require()
            val startIndex = cursor?.toIntOrNull() ?: 0
            val result = api.getPlaylistItems(session, playlist.id, startIndex)
            result.items.map { it.toTrack(session) }
                .toFeedPage(nextCursor = nextCursor(result, startIndex))
        }
    }
}

private fun pagingParams(startIndex: Int): List<Pair<String, String>> = listOf(
    "Limit" to JELLYFIN_PAGE_SIZE.toString(),
    "StartIndex" to startIndex.toString(),
    "Fields" to JELLYFIN_ITEM_FIELDS,
)

private suspend fun loadAlbumsPage(
    api: JellyfinApi,
    session: JellyfinSession,
    startIndex: Int,
    id: String,
    title: String,
    params: List<Pair<String, String>>,
): FeedPage<StandardFeedItem> {
    val result = api.getItems(session = session, params = params + pagingParams(startIndex))
    val albums = result.items.map { it.toAlbum(session) }
    val section = StandardFeedItem.Section(id = id, title = title, items = albums)
    return listOf(section).toFeedPage(nextCursor = nextCursor(result, startIndex))
}

private suspend fun loadTracksPage(
    api: JellyfinApi,
    session: JellyfinSession,
    startIndex: Int,
    id: String,
    title: String,
    params: List<Pair<String, String>>,
): FeedPage<StandardFeedItem> {
    val result = api.getItems(session = session, params = params + pagingParams(startIndex))
    val tracks = result.items.map { it.toTrack(session) }
    val list = StandardFeedItem.TrackList(id = id, title = title, tracks = tracks)
    return listOf(list).toFeedPage(nextCursor = nextCursor(result, startIndex))
}

private suspend fun loadPlaylistsPage(
    api: JellyfinApi,
    session: JellyfinSession,
    startIndex: Int,
): FeedPage<StandardFeedItem> {
    val result = api.getItems(
        session = session,
        params = listOf(
            "IncludeItemTypes" to "Playlist",
            "Recursive" to "true",
            "SortBy" to "SortName",
            "SortOrder" to "Ascending",
        ) + pagingParams(startIndex),
    )
    val playlists = result.items.map { it.toPlaylist(session) }
    val section = StandardFeedItem.Section(id = "playlists", title = "Playlists", items = playlists)
    return listOf(section).toFeedPage(nextCursor = nextCursor(result, startIndex))
}
