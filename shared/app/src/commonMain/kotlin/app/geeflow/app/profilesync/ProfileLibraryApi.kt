package app.geeflow.app.profilesync

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.annotation.Single

@Single
class ProfileLibraryApi {
    private val log = Logger.withTag("ProfileLibrarySync")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val client = HttpClient {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
        expectSuccess = false
    }

    suspend fun fetch(token: String): ProfileLibraryCatalog {
        val response = client.get(CATALOG_URL) {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
        }
        if (response.status != HttpStatusCode.OK) {
            val detail = response.bodyAsText().serverErrorDetail()
            log.w { "Catalog read returned HTTP ${response.status.value}" }
            throw ProfileLibraryRequestException(response.status.value, detail)
        }
        return json.decodeFromString(response.bodyAsText())
    }

    suspend fun replace(
        token: String,
        expectedRevision: Long,
        catalog: ProfileLibraryCatalog,
    ): ProfileLibraryCatalog {
        val response = client.put(CATALOG_URL) {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.IfMatch, "\"$expectedRevision\"")
            contentType(ContentType.Application.Json)
            setBody(catalog)
        }
        return when (response.status) {
            HttpStatusCode.OK -> json.decodeFromString(response.bodyAsText())
            HttpStatusCode.Conflict -> {
                val conflict = json.decodeFromString<ProfileLibraryConflict>(response.bodyAsText())
                throw ProfileLibraryRevisionConflict(conflict.catalog)
            }
            else -> {
                val detail = response.bodyAsText().serverErrorDetail()
                log.w { "Catalog write returned HTTP ${response.status.value}${detail?.let { ": $it" } ?: ""}" }
                throw ProfileLibraryRequestException(response.status.value, detail)
            }
        }
    }

    companion object {
        const val CATALOG_URL = "https://hostinghk.pangxinlabi.top/profile-library/api/v1/catalog"
        private const val CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val REQUEST_TIMEOUT_MILLIS = 20_000L
    }
}

private fun String.serverErrorDetail(): String? = runCatching {
    val body = Json.parseToJsonElement(this).jsonObject
    val code = body["error"]?.jsonPrimitive?.contentOrNull
    val message = body["message"]?.jsonPrimitive?.contentOrNull
    listOfNotNull(code, message)
        .joinToString(": ")
        .replace(Regex("\\s+"), " ")
        .take(240)
        .takeIf(String::isNotBlank)
}.getOrNull()

@Serializable
private data class ProfileLibraryConflict(
    val error: String,
    val catalog: ProfileLibraryCatalog,
)

class ProfileLibraryRequestException(val statusCode: Int, detail: String? = null) : IllegalStateException(
    when (statusCode) {
        401 -> "Profile library token was rejected"
        404 -> "Profile library service was not found"
        400 -> "Profile library rejected the catalog (HTTP 400)${detail?.let { ": $it" } ?: ""}"
        else -> "Profile library request failed with HTTP $statusCode"
    },
)

class ProfileLibraryRevisionConflict(val catalog: ProfileLibraryCatalog) : IllegalStateException(
    "Profile library changed while this device was syncing",
)
