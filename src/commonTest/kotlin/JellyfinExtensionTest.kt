package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.album
import dev.brahmkshatriya.echo.models.artist
import dev.brahmkshatriya.echo.models.playlist
import dev.brahmkshatriya.echo.models.track
import dev.brahmkshatriya.echo.testing.EchoTestConfig
import dev.brahmkshatriya.echo.testing.jsonResponse
import dev.brahmkshatriya.echo.testing.test
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SERVER = "https://demo.jellyfin.test"
private const val SERVER_ID = "server-1"
private const val USER_ID = "user-1"
private const val TOKEN = "token-123"
private const val ACCOUNT_ID = "$SERVER_ID:$USER_ID"

private val SESSION_JSON = """
    {"accountId":"$ACCOUNT_ID","serverUrl":"$SERVER","userId":"$USER_ID","username":"alice","token":"$TOKEN"}
""".trimIndent()

private val AUTH_JSON = """
    {"AccessToken":"$TOKEN","ServerId":"$SERVER_ID","User":{"Id":"$USER_ID","Name":"alice","PrimaryImageTag":"usertag"}}
""".trimIndent()

private val VIEWS_JSON = """
    {"Items":[
      {"Id":"lib-music","Name":"Music","Type":"CollectionFolder","CollectionType":"music"},
      {"Id":"lib-movies","Name":"Movies","Type":"CollectionFolder","CollectionType":"movies"}
    ],"TotalRecordCount":2,"StartIndex":0}
""".trimIndent()

private val ALBUM_JSON = """
    {"Id":"album-1","Name":"Night Drive","Type":"MusicAlbum","ProductionYear":2024,"ChildCount":2,
     "RunTimeTicks":3600000000,"ImageTags":{"Primary":"albumtag"},
     "AlbumArtists":[{"Name":"Nova","Id":"artist-1"}]}
""".trimIndent()

private val ARTIST_JSON = """
    {"Id":"artist-1","Name":"Nova","Type":"MusicArtist","Overview":"Synth artist.",
     "ImageTags":{"Primary":"artisttag"}}
""".trimIndent()

private val TRACK_ITEM_JSON = """
    {"Id":"track-1","Name":"Midnight","Type":"Audio","Album":"Night Drive","AlbumId":"album-1",
     "AlbumPrimaryImageTag":"albumtag","AlbumArtist":"Nova","Artists":["Nova"],
     "ArtistItems":[{"Name":"Nova","Id":"artist-1"}],
     "RunTimeTicks":1800000000,"IndexNumber":1,"ParentIndexNumber":1,"Genres":["Synthwave"],
     "ImageTags":{"Primary":"tracktag"},
     "MediaSources":[{"Id":"source-1","Container":"flac","BitRate":900000,
       "MediaStreams":[{"Type":"Audio","Codec":"flac","BitRate":900000,"SampleRate":44100}]}],
     "UserData":{"PlayCount":4,"IsFavorite":false}}
""".trimIndent()

private val SECOND_TRACK_ITEM_JSON = """
    {"Id":"track-2","Name":"Dawn","Type":"Audio","Album":"Night Drive","AlbumId":"album-1",
     "AlbumPrimaryImageTag":"albumtag","AlbumArtist":"Nova","Artists":["Nova"],
     "ArtistItems":[{"Name":"Nova","Id":"artist-1"}],
     "RunTimeTicks":2100000000,"IndexNumber":2,"ParentIndexNumber":1,
     "MediaSources":[{"Id":"source-2","Container":"mp3","BitRate":320000,
       "MediaStreams":[{"Type":"Audio","Codec":"mp3","BitRate":320000,"SampleRate":44100}]}]}
""".trimIndent()

private val ALBUMS_JSON = """
    {"Items":[$ALBUM_JSON],"TotalRecordCount":31,"StartIndex":0}
""".trimIndent()

private val HOME_TRACKS_JSON = """
    {"Items":[$TRACK_ITEM_JSON,$SECOND_TRACK_ITEM_JSON],"TotalRecordCount":32,"StartIndex":0}
""".trimIndent()

private val SINGLE_TRACK_JSON = """
    {"Items":[$TRACK_ITEM_JSON],"TotalRecordCount":1,"StartIndex":0}
""".trimIndent()

private val TRACK_JSON = TRACK_ITEM_JSON

private val TRACK_WITHOUT_SOURCES_JSON = """
    {"Id":"track-2","Name":"Dawn","Type":"Audio","Album":"Night Drive","AlbumId":"album-1",
     "RunTimeTicks":2100000000,"IndexNumber":2,"ParentIndexNumber":1}
""".trimIndent()

private val PLAYLIST_JSON = """
    {"Id":"playlist-1","Name":"Late Night","Type":"Playlist","ChildCount":3}
""".trimIndent()

private val PLAYLISTS_JSON = """
    {"Items":[$PLAYLIST_JSON],"TotalRecordCount":1,"StartIndex":0}
""".trimIndent()

private val SEARCH_TRACKS_JSON = """
    {"Items":[$TRACK_ITEM_JSON],"TotalRecordCount":1,"StartIndex":0}
""".trimIndent()

private val SEARCH_ALL_JSON = """
    {"Items":[$TRACK_ITEM_JSON,$ALBUM_JSON],"TotalRecordCount":2,"StartIndex":0}
""".trimIndent()

private val EMPTY_JSON = """{"Items":[],"TotalRecordCount":0,"StartIndex":0}"""

private fun parseQuery(url: String): Map<String, String> =
    url.substringAfter('?', "")
        .split('&')
        .filter { it.isNotBlank() }
        .associate { entry ->
            entry.substringBefore('=') to entry.substringAfter('=', "")
        }

private fun EchoTestConfig.configureJellyfin(seedSession: Boolean = true) {
    id = "jellyfin"
    packageId = "dev.brahmkshatriya.echo.extension.jellyfin"
    name = "Jellyfin"
    version = "1.0.0"
    permissions {
        http("*")
        storage()
        credentials()
    }
    if (seedSession) {
        credential(sessionKey(ACCOUNT_ID), SESSION_JSON)
    }
    http { request ->
        val path = request.url.substringBefore('?')
        val query = parseQuery(request.url)
        val types = query["IncludeItemTypes"].orEmpty()
            .replace("%2C", ",")
            .replace("%2c", ",")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        when {
            path.endsWith("/Users/AuthenticateByName") -> jsonResponse(AUTH_JSON)
            path.endsWith("/Users/$USER_ID/Views") -> jsonResponse(VIEWS_JSON)
            path.contains("/Playlists/") -> jsonResponse(SINGLE_TRACK_JSON)
            path.endsWith("/Items/album-1") -> jsonResponse(ALBUM_JSON)
            path.endsWith("/Items/artist-1") -> jsonResponse(ARTIST_JSON)
            path.endsWith("/Items/playlist-1") -> jsonResponse(PLAYLIST_JSON)
            path.endsWith("/Items/track-1") -> jsonResponse(TRACK_JSON)
            path.endsWith("/Items/track-2") -> jsonResponse(TRACK_WITHOUT_SOURCES_JSON)
            query["ParentId"] == "album-1" -> jsonResponse(SINGLE_TRACK_JSON)
            query["ArtistIds"] == "artist-1" && "MusicAlbum" in types -> jsonResponse(ALBUMS_JSON)
            query["ArtistIds"] == "artist-1" -> jsonResponse(SINGLE_TRACK_JSON)
            query["searchTerm"] == "night" && types == listOf("Audio") -> jsonResponse(SEARCH_TRACKS_JSON)
            query["searchTerm"] == "night" -> jsonResponse(SEARCH_ALL_JSON)
            "Playlist" in types -> jsonResponse(PLAYLISTS_JSON)
            "Audio" in types -> jsonResponse(HOME_TRACKS_JSON)
            "MusicAlbum" in types -> jsonResponse(ALBUMS_JSON)
            else -> jsonResponse(EMPTY_JSON)
        }
    }
}

class JellyfinExtensionTest {

    @Test
    fun capabilitiesSettingsAndAuthMethodsAreRegistered() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin(seedSession = false) }) {
            val capabilities = extension.capabilities
            listOf(
                Capability.Auth,
                Capability.HomeFeed,
                Capability.LibraryFeed,
                Capability.SearchFeed,
                Capability.TrackLoad,
                Capability.TrackStream,
                Capability.AlbumLoad,
                Capability.AlbumTracks,
                Capability.ArtistLoad,
                Capability.ArtistFeed,
                Capability.PlaylistLoad,
                Capability.PlaylistTracks,
            ).forEach { capability ->
                assertTrue(capability in capabilities, "Missing capability: $capability")
            }

            val choiceKeys = extension.settingsSchema
                .filterIsInstance<SettingSchemaItem.Choice>()
                .map { it.key }
            assertEquals(listOf("max_bitrate", "stream_mode"), choiceKeys)
            val actionKeys = extension.settingsSchema
                .filterIsInstance<SettingSchemaItem.Action>()
                .map { it.key }
            assertEquals(listOf("clear_cache"), actionKeys)
            assertEquals(listOf("jellyfin_login"), extension.authMethods.map { it.id })
        }
    }

    @Test
    fun formLoginAuthenticatesAndStoresSession() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin(seedSession = false) }) {
            val result = extension.submitFormLogin(
                "jellyfin_login",
                mapOf(
                    "server" to "$SERVER/",
                    "username" to "alice",
                    "password" to "secret",
                ),
            )
            val account = result.accounts.single()
            assertEquals(ACCOUNT_ID, account.id)
            assertEquals("alice", account.name)
            assertEquals("demo.jellyfin.test", account.subtitle)
            assertEquals(mapOf("token" to TOKEN), result.secrets.data)
            assertNotNull(account.avatar)

            val stored = credentials.snapshot()
            assertTrue(stored.keys.any { it == "session:$ACCOUNT_ID" })

            val authRequest = httpRequests.first { it.url.contains("/Users/AuthenticateByName") }
            assertEquals("POST", authRequest.method)
            assertTrue(authRequest.header("Authorization").orEmpty().contains("MediaBrowser"))
            assertTrue(authRequest.header("X-Emby-Authorization").orEmpty().contains("MediaBrowser"))
            assertTrue(authRequest.bodyAsText().contains("\"Username\":\"alice\""))
            assertTrue(authRequest.bodyAsText().contains("\"Pw\":\"secret\""))
        }
    }

    @Test
    fun signedOutHomeRequiresLogin() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin(seedSession = false) }) {
            val error = assertFailsWith<EchoException> {
                extension.homePage(tab = Tab("recent_albums", "Recent Albums"), cursor = null)
            }
            assertEquals(EchoError.LoginRequired, error.error)
            assertTrue(httpRequests.isEmpty())
        }
    }

    @Test
    fun homeFeedMapsAlbumsTracksAndPaginates() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val tabs = extension.homeTabs()
            assertEquals(
                listOf("recent_albums", "recent_tracks", "most_played", "playlists"),
                tabs.map { it.id },
            )

            val albumsPage = extension.homePage(tab = tabs[0], cursor = null)
            val section = assertIs<StandardFeedItem.Section>(albumsPage.items.single())
            assertEquals("Recent Albums", section.title)
            val albumItem = assertIs<Album>(section.items.single())
            assertEquals("album-1", albumItem.id)
            assertEquals("Night Drive", albumItem.title)
            assertEquals("Nova", albumItem.artists.single().name)
            assertEquals(2L, albumItem.trackCount)
            val cover = assertIs<ImageSource.Url>(albumItem.cover)
            assertTrue(cover.url.contains("/Items/album-1/Images/Primary"))
            assertEquals(TOKEN, cover.headers["X-Emby-Token"])
            assertTrue(cover.headers["Authorization"].orEmpty().contains("Token=\"$TOKEN\""))
            assertEquals("1", albumsPage.nextCursor)

            val albumRequest = httpRequests.last { it.url.contains("IncludeItemTypes=MusicAlbum") }
            assertEquals(TOKEN, albumRequest.header("X-Emby-Token"))
            assertTrue(albumRequest.header("Authorization").orEmpty().contains("Token=\"$TOKEN\""))
            assertTrue(albumRequest.url.contains("userId=$USER_ID"))
            assertTrue(albumRequest.url.contains("Limit=30"))
            assertTrue(albumRequest.url.contains("StartIndex=0"))
            assertTrue(albumRequest.url.contains("Fields=MediaSources"))

            val tracksPage = extension.homePage(tab = tabs[1], cursor = null)
            val trackList = assertIs<StandardFeedItem.TrackList>(tracksPage.items.single())
            assertEquals("Recently Added", trackList.title)
            val firstTrack = trackList.tracks.first()
            assertEquals("track-1", firstTrack.id)
            assertEquals("Midnight", firstTrack.title)
            assertEquals("Nova", firstTrack.artists.single().name)
            assertEquals("Night Drive", firstTrack.album?.title)
            assertEquals(180_000L, firstTrack.durationMs)
            assertEquals("2", tracksPage.nextCursor)

            val playlistsPage = extension.homePage(tab = tabs[3], cursor = null)
            val playlistSection = assertIs<StandardFeedItem.Section>(playlistsPage.items.single())
            assertEquals("playlist-1", playlistSection.items.single().id)
        }
    }

    @Test
    fun libraryFeedUsesMusicViewsAsTabs() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val tabs = extension.libraryTabs()
            assertEquals(listOf("lib-music"), tabs.map { it.id })
            assertEquals("Music", tabs.single().title)

            val page = extension.libraryPage(tab = tabs.single(), cursor = null)
            val section = assertIs<StandardFeedItem.Section>(page.items.single())
            assertEquals("Music", section.title)
            assertEquals("album-1", section.items.single().id)

            val request = httpRequests.last()
            assertTrue(request.url.contains("ParentId=lib-music"))
            assertTrue(request.url.contains("IncludeItemTypes=MusicAlbum"))
        }
    }

    @Test
    fun searchFiltersByTabAndMapsItemTypes() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val trackPage = extension.searchResults(
                "night",
                tab = Tab("tracks", "Tracks"),
                cursor = null,
            )
            val media = assertIs<StandardFeedItem.Media>(trackPage.items.single())
            val trackItem = assertIs<Track>(media.item)
            assertEquals("track-1", trackItem.id)
            val trackRequest = httpRequests.last()
            assertTrue(trackRequest.url.contains("searchTerm=night"))
            assertTrue(trackRequest.url.contains("IncludeItemTypes=Audio"))
            assertEquals(TOKEN, trackRequest.header("X-Emby-Token"))

            val allPage = extension.searchResults(
                "night",
                tab = Tab("all", "All"),
                cursor = null,
            )
            assertEquals(2, allPage.items.size)
            assertIs<Track>(assertIs<StandardFeedItem.Media>(allPage.items[0]).item)
            assertIs<Album>(assertIs<StandardFeedItem.Media>(allPage.items[1]).item)

            val blankPage = extension.searchResults("   ", tab = null, cursor = null)
            assertTrue(blankPage.items.isEmpty())
        }
    }

    @Test
    fun trackLoadAndUniversalStreamResolve() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val loaded = extension.loadTrack(track("track-1", "Midnight"))
            assertEquals("Night Drive", loaded.album?.title)
            assertEquals("flac", loaded.streamables.single().extras["container"])
            val streamable = loaded.streamables.single()
            assertEquals("source-1", streamable.id)
            assertEquals(900, streamable.quality)

            val media = assertIs<StreamMedia.Http>(
                extension.resolveStream(loaded, streamable),
            )
            assertTrue(media.url.contains("/Audio/track-1/universal"))
            assertTrue(media.url.contains("UserId=$USER_ID"))
            assertTrue(media.url.contains("MediaSourceId=source-1"))
            assertTrue(media.url.contains("MaxStreamingBitrate=320000"))
            assertEquals(TOKEN, media.headers["X-Emby-Token"])
            assertTrue(media.headers["Authorization"].orEmpty().contains("Token=\"$TOKEN\""))
        }
    }

    @Test
    fun trackWithoutMediaSourcesStillPlaysThroughUniversalEndpoint() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val loaded = extension.loadTrack(track("track-2", "Dawn"))
            assertEquals(Playability.Playable, loaded.playability)
            val streamable = loaded.streamables.single()
            assertEquals("track-2", streamable.id)

            val media = assertIs<StreamMedia.Http>(
                extension.resolveStream(loaded, streamable),
            )
            assertTrue(media.url.contains("/Audio/track-2/universal"))
            assertTrue(media.url.contains("MediaSourceId=track-2"))

            val request = httpRequests.last { it.url.contains("/Items/track-2") }
            assertTrue(request.url.contains("Fields=MediaSources"))
        }
    }

    @Test
    fun directPlayStreamUsesStaticFileUrl() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = {
            configureJellyfin()
            setting("stream_mode", "direct")
        }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val loaded = extension.loadTrack(track("track-1", "Midnight"))
            val media = assertIs<StreamMedia.Http>(
                extension.resolveStream(loaded, loaded.streamables.single()),
            )
            assertTrue(media.url.contains("/Audio/track-1/stream.flac?static=true"))
            assertTrue(media.url.contains("MediaSourceId=source-1"))
            assertEquals("audio/flac", media.mimeType)
        }
    }

    @Test
    fun albumsArtistsAndPlaylistsLoadDetailsAndChildren() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin() }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val albumDetails = extension.loadAlbum(album("album-1", "Night Drive"))
            assertEquals("Night Drive", albumDetails.title)
            assertEquals(2024, albumDetails.releaseDate?.year)
            val albumTracks = extension.loadAlbumTracks(albumDetails, cursor = null)
            assertEquals("track-1", albumTracks.items.single().id)
            assertTrue(httpRequests.last().url.contains("ParentId=album-1"))

            val artistDetails = extension.loadArtist(artist("artist-1", "Nova"))
            assertEquals("Synth artist.", artistDetails.bio)
            val artistTabs = extension.loadArtistFeedTabs(artistDetails)
            assertEquals(listOf("albums", "top_tracks"), artistTabs.map { it.id })
            val artistAlbums = extension.loadArtistFeed(artistDetails, artistTabs[0], null)
            val albumSection = assertIs<StandardFeedItem.Section>(artistAlbums.items.single())
            assertEquals("album-1", albumSection.items.single().id)
            val topTracks = extension.loadArtistFeed(artistDetails, artistTabs[1], null)
            val topList = assertIs<StandardFeedItem.TrackList>(topTracks.items.single())
            assertEquals("track-1", topList.tracks.single().id)

            val playlistDetails = extension.loadPlaylist(playlist("playlist-1", "Late Night"))
            assertEquals(3L, playlistDetails.trackCount)
            val playlistTracks = extension.loadPlaylistTracks(playlistDetails, cursor = null)
            assertEquals("track-1", playlistTracks.items.single().id)
            assertTrue(httpRequests.last().url.contains("/Playlists/playlist-1/Items"))
        }
    }

    @Test
    fun unauthorizedResponseMapsToLoginRequired() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = {
            configureJellyfin()
            httpInterceptor { request, proceed ->
                if (request.url.contains("IncludeItemTypes=MusicAlbum")) {
                    jsonResponse("{}", statusCode = 401)
                } else {
                    proceed(request)
                }
            }
        }) {
            extension.notifyAccountChanged(Account(ACCOUNT_ID, "alice"))

            val error = assertFailsWith<EchoException> {
                extension.homePage(tab = Tab("recent_albums", "Recent Albums"), cursor = null)
            }
            assertEquals(EchoError.LoginRequired, error.error)
        }
    }

    @Test
    fun clearCacheActionShowsMessage() = runTest(timeout = 30.seconds) {
        jellyfin.test(start = true, configure = { configureJellyfin(seedSession = false) }) {
            extension.invokeSettingAction("clear_cache")
            assertTrue(messages.any { it.text == "Cache cleared" })
        }
    }
}
