package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.album
import dev.brahmkshatriya.echo.models.artist
import dev.brahmkshatriya.echo.models.playlist
import dev.brahmkshatriya.echo.models.toStreamMedia
import dev.brahmkshatriya.echo.models.track

internal const val STREAM_MODE_UNIVERSAL = "universal"
internal const val STREAM_MODE_DIRECT = "direct"

internal fun mimeTypeForContainer(container: String?): String? = when (
    container?.substringBefore(',')?.trim()?.lowercase()
) {
    "mp3" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "m4a", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "ogg", "oga" -> "audio/ogg"
    "opus" -> "audio/opus"
    "wav" -> "audio/wav"
    "webm", "webma" -> "audio/webm"
    else -> null
}

private fun JellyfinSession.imageHeaders(): Map<String, String> = mapOf(
    "Authorization" to embyAuthorizationHeader(token),
    "X-Emby-Token" to token,
)

internal fun JellyfinSession.primaryImage(
    itemId: String,
    tag: String?,
    maxHeight: Int = 512,
): ImageSource.Url? {
    val imageTag = tag?.takeIf { it.isNotBlank() } ?: return null
    return ImageSource.Url(
        url = "$serverUrl/Items/$itemId/Images/Primary?maxHeight=$maxHeight&tag=$imageTag&quality=90",
        headers = imageHeaders(),
        crop = true,
    )
}

internal fun JellyfinSession.backdropImage(itemId: String, tag: String?): ImageSource.Url? {
    val imageTag = tag?.takeIf { it.isNotBlank() } ?: return null
    return ImageSource.Url(
        url = "$serverUrl/Items/$itemId/Images/Backdrop?maxHeight=720&tag=$imageTag&quality=85",
        headers = imageHeaders(),
        crop = false,
    )
}

internal fun JellyfinSession.userImage(userId: String, tag: String?): ImageSource.Url? {
    val imageTag = tag?.takeIf { it.isNotBlank() } ?: return null
    return ImageSource.Url(
        url = "$serverUrl/Users/$userId/Images/Primary?maxHeight=256&tag=$imageTag&quality=90",
        headers = imageHeaders(),
        crop = true,
    )
}

internal fun JellyfinItemDto.artists(session: JellyfinSession): List<Artist> {
    val refs = artistItems.filter { !it.id.isNullOrBlank() }
        .ifEmpty { albumArtists.filter { !it.id.isNullOrBlank() } }
    if (refs.isNotEmpty()) {
        return refs.map { ref ->
            val artistId = ref.id.orEmpty()
            artist(artistId, ref.name?.takeIf { it.isNotBlank() } ?: "Unknown Artist") {
                cover = null
                extra("serverUrl", session.serverUrl)
            }
        }
    }
    val names = artists.filter { it.isNotBlank() }
        .ifEmpty { listOfNotNull(albumArtist?.takeIf { it.isNotBlank() }) }
    return names.map { name ->
        artist(name, name) {
            extra("serverUrl", session.serverUrl)
        }
    }
}

private fun JellyfinMediaSourceDto.streamableLabel(): String? {
    val kbps = bitRate?.let { it / 1000 }?.takeIf { it > 0 }
    val container = container?.substringBefore(',')?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
    return when {
        container != null && kbps != null -> "$container $kbps kbps"
        container != null -> container
        kbps != null -> "$kbps kbps"
        else -> null
    }
}

internal fun JellyfinItemDto.toTrack(session: JellyfinSession): Track {
    val trackArtists = artists(session)
    val albumCover = albumId?.takeIf { it.isNotBlank() }?.let { parentId ->
        session.primaryImage(parentId, albumPrimaryImageTag)
    }
    val ownCover = session.primaryImage(id, imageTags?.primary)
    val parentAlbum = albumId?.takeIf { it.isNotBlank() }?.let { parentId ->
        album(parentId, album?.takeIf { it.isNotBlank() } ?: "Unknown Album") {
            artists = trackArtists
            cover = albumCover
        }
    }
    val sources = mediaSources.filter { it.id.isNotBlank() }
    val audioStream = sources.firstOrNull()
        ?.mediaStreams
        ?.firstOrNull { it.type.equals("Audio", ignoreCase = true) }
    return track(id, name?.takeIf { it.isNotBlank() } ?: "Unknown Track") {
        artists = trackArtists
        album = parentAlbum
        durationMs = runTimeTicks?.let { it / 10_000L }
        albumOrderNumber = indexNumber
        albumDiscNumber = parentIndexNumber
        cover = albumCover ?: ownCover
        background = session.backdropImage(albumId.orEmpty(), backdropImageTags.firstOrNull())
        genres = this@toTrack.genres
        plays = userData?.playCount?.toLong()
        playability = Playability.Playable
        if (sources.isEmpty()) {
            // List endpoints can omit MediaSources; fall back to the item id so playback
            // still works through Jellyfin's universal audio endpoint.
            streamable(
                id = id,
                kind = Streamable.Kind.Audio,
                quality = 0,
                label = null,
                extras = mapOf(
                    "mediaSourceId" to id,
                    "container" to "",
                ),
            )
        }
        sources.forEach { source ->
            val bitrateKbps = source.bitRate?.let { it / 1000 }
            streamable(
                id = source.id,
                kind = Streamable.Kind.Audio,
                quality = bitrateKbps ?: 0,
                label = source.streamableLabel(),
                mimeType = mimeTypeForContainer(source.container),
                bitrate = bitrateKbps,
                sampleRate = audioStream?.sampleRate,
                extras = mapOf(
                    "mediaSourceId" to source.id,
                    "container" to source.container.orEmpty(),
                ),
            )
        }
        extra("serverUrl", session.serverUrl)
    }
}

internal fun JellyfinItemDto.toAlbum(session: JellyfinSession): Album =
    album(id, name?.takeIf { it.isNotBlank() } ?: "Unknown Album") {
        artists = this@toAlbum.artists(session)
        cover = session.primaryImage(id, imageTags?.primary)
        background = session.backdropImage(id, backdropImageTags.firstOrNull())
        trackCount = childCount?.toLong()
        durationMs = runTimeTicks?.let { it / 10_000L }
        releaseDate = productionYear?.let { year -> PartialDate(year = year) }
        extra("serverUrl", session.serverUrl)
    }

internal fun JellyfinItemDto.toArtist(session: JellyfinSession): Artist =
    artist(id, name?.takeIf { it.isNotBlank() } ?: "Unknown Artist") {
        bio = overview?.takeIf { it.isNotBlank() }
        cover = session.primaryImage(id, imageTags?.primary)
        background = session.backdropImage(id, backdropImageTags.firstOrNull())
        extra("serverUrl", session.serverUrl)
    }

internal fun JellyfinItemDto.toPlaylist(session: JellyfinSession): Playlist =
    playlist(id, name?.takeIf { it.isNotBlank() } ?: "Unknown Playlist") {
        description = overview?.takeIf { it.isNotBlank() }
        cover = session.primaryImage(id, imageTags?.primary)
        background = session.backdropImage(id, backdropImageTags.firstOrNull())
        trackCount = childCount?.toLong()
        extra("serverUrl", session.serverUrl)
    }

internal fun JellyfinItemDto.toMediaItem(session: JellyfinSession): MediaItem? = when (type) {
    "Audio" -> toTrack(session)
    "MusicAlbum" -> toAlbum(session)
    "MusicArtist" -> toArtist(session)
    "Playlist" -> toPlaylist(session)
    else -> null
}

internal fun nextCursor(
    result: JellyfinQueryResultDto<JellyfinItemDto>,
    startIndex: Int,
): String? {
    if (result.items.isEmpty()) return null
    val consumed = startIndex + result.items.size
    return if (consumed < result.totalRecordCount) consumed.toString() else null
}

internal fun resolveStreamMedia(
    session: JellyfinSession,
    trackId: String,
    streamable: Streamable,
    mode: String,
    maxBitrateKbps: Int,
): StreamMedia.Http {
    val sourceId = streamable.extras["mediaSourceId"]?.takeIf { it.isNotBlank() }
        ?: streamable.id.takeIf { it.isNotBlank() }
        ?: trackId
    val container = streamable.extras["container"]
        ?.substringBefore(',')
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val headers = mapOf(
        "Authorization" to embyAuthorizationHeader(session.token),
        "X-Emby-Token" to session.token,
    )
    return if (mode == STREAM_MODE_DIRECT) {
        val extension = container ?: "mp3"
        val url = buildString {
            append(session.serverUrl)
            append("/Audio/").append(trackId).append("/stream.").append(extension)
            append("?static=true")
            append("&MediaSourceId=").append(sourceId)
            append("&DeviceId=").append(JELLYFIN_DEVICE_ID)
        }
        url.toStreamMedia(
            headers = headers,
            format = StreamMedia.Http.Format.Progressive,
            mimeType = mimeTypeForContainer(extension),
        )
    } else {
        val url = buildString {
            append(session.serverUrl)
            append("/Audio/").append(trackId).append("/universal")
            append("?UserId=").append(session.userId)
            append("&DeviceId=").append(JELLYFIN_DEVICE_ID)
            append("&MediaSourceId=").append(sourceId)
            append("&MaxStreamingBitrate=").append(maxBitrateKbps * 1000)
            append("&Container=mp3,opus,aac,m4a,flac,webma,webm,wav,ogg")
            append("&TranscodingContainer=mp3")
            append("&TranscodingProtocol=http")
            append("&AudioCodec=mp3")
        }
        url.toStreamMedia(
            headers = headers,
            format = StreamMedia.Http.Format.Progressive,
            mimeType = "audio/mpeg",
        )
    }
}
