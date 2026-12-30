package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val JELLYFIN_CLIENT_NAME = "Echo"
internal const val JELLYFIN_DEVICE_NAME = "Echo"
internal const val JELLYFIN_CLIENT_VERSION = "1.0.0"
internal const val JELLYFIN_DEVICE_ID = "echo-jellyfin-extension"
internal const val JELLYFIN_PAGE_SIZE = 30

internal val jellyfinJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

internal fun normalizeServerUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}

internal fun serverDisplayName(serverUrl: String): String =
    serverUrl.substringAfter("://").substringBefore('/').ifBlank { serverUrl }

private fun embyAuthorizationHeader(): String =
    "MediaBrowser Client=\"$JELLYFIN_CLIENT_NAME\", Device=\"$JELLYFIN_DEVICE_NAME\", " +
        "DeviceId=\"$JELLYFIN_DEVICE_ID\", Version=\"$JELLYFIN_CLIENT_VERSION\""

internal class JellyfinApi(private val http: HttpClient) {

    suspend fun authenticate(
        serverUrl: String,
        username: String,
        password: String,
    ): JellyfinAuthResponseDto {
        val body = withNetworkErrors {
            val response = http.post("${normalizeServerUrl(serverUrl)}/Users/AuthenticateByName") {
                header("X-Emby-Authorization", embyAuthorizationHeader())
                contentType(ContentType.Application.Json)
                setBody(jellyfinJson.encodeToString(JellyfinLoginRequestDto(username, password)))
            }
            val text = response.bodyAsText()
            ensureOk(response, text)
            text
        }
        return withNetworkErrors { jellyfinJson.decodeFromString(body) }
    }

    suspend fun getViews(session: JellyfinSession): JellyfinQueryResultDto<JellyfinItemDto> =
        getItems(session, "/Users/${session.userId}/Views", emptyList())

    suspend fun getItem(session: JellyfinSession, itemId: String): JellyfinItemDto {
        val body = getText(
            session = session,
            path = "/Items/$itemId",
            params = listOf("userId" to session.userId),
        )
        return withNetworkErrors { jellyfinJson.decodeFromString(body) }
    }

    suspend fun getItems(
        session: JellyfinSession,
        path: String = "/Items",
        params: List<Pair<String, String>>,
    ): JellyfinQueryResultDto<JellyfinItemDto> {
        val query = if (path == "/Items") listOf("userId" to session.userId) + params else params
        val body = getText(session = session, path = path, params = query)
        return withNetworkErrors { jellyfinJson.decodeFromString(body) }
    }

    suspend fun getPlaylistItems(
        session: JellyfinSession,
        playlistId: String,
        startIndex: Int,
    ): JellyfinQueryResultDto<JellyfinItemDto> = getItems(
        session = session,
        path = "/Playlists/$playlistId/Items",
        params = listOf(
            "userId" to session.userId,
            "Limit" to JELLYFIN_PAGE_SIZE.toString(),
            "StartIndex" to startIndex.toString(),
            "Fields" to "PrimaryImageAspectRatio,Overview",
        ),
    )

    private suspend fun getText(
        session: JellyfinSession,
        path: String,
        params: List<Pair<String, String>>,
    ): String = withNetworkErrors {
        val response = http.get(session.serverUrl + path) {
            header("X-Emby-Token", session.token)
            params.forEach { entry -> parameter(entry.first, entry.second) }
        }
        val body = response.bodyAsText()
        ensureOk(response, body)
        body
    }

    private fun ensureOk(response: HttpResponse, body: String) {
        val code = response.status.value
        if (code in 200..299) return
        throw when (code) {
            401 -> EchoError.LoginRequired.asException("Jellyfin session expired or invalid")
            403 -> EchoError.Unauthorized.asException("Jellyfin denied access")
            404 -> EchoError.Custom("not_found", "Jellyfin item not found").asException()
            429 -> EchoError.RateLimited().asException()
            else -> EchoError.Network(code, body.take(200).ifBlank { null }).asException()
        }
    }

    private suspend fun <T> withNetworkErrors(block: suspend () -> T): T =
        try {
            block()
        } catch (e: EchoException) {
            throw e
        } catch (e: Throwable) {
            throw EchoError.Network(message = e.message?.take(200)).asException()
        }
}
