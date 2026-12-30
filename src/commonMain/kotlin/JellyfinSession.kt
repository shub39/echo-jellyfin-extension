package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.dsl.EchoCredentials
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

@Serializable
internal data class JellyfinSession(
    val accountId: String,
    val serverUrl: String,
    val userId: String,
    val username: String,
    val token: String,
)

internal fun sessionKey(accountId: String): String = "session:$accountId"

/**
 * Holds the active [JellyfinSession] in memory and persists its JSON payload (server URL, user id,
 * access token) inside Echo's encrypted credential vault, keyed per account id.
 */
internal class JellyfinSessionStore(private val credentials: EchoCredentials) {
    private var current: JellyfinSession? = null

    fun set(session: JellyfinSession?) {
        current = session
    }

    fun require(): JellyfinSession =
        current ?: throw EchoError.LoginRequired.asException("Sign in to Jellyfin to continue")

    suspend fun save(session: JellyfinSession) {
        current = session
        credentials.put(sessionKey(session.accountId), jellyfinJson.encodeToString(session))
    }

    suspend fun load(accountId: String): JellyfinSession? {
        val raw = credentials.get(sessionKey(accountId)) ?: return null
        val session = runCatching {
            jellyfinJson.decodeFromString<JellyfinSession>(raw)
        }.getOrNull() ?: return null
        current = session
        return session
    }

    suspend fun remove(accountId: String) {
        if (current?.accountId == accountId) current = null
        credentials.remove(sessionKey(accountId))
    }
}
