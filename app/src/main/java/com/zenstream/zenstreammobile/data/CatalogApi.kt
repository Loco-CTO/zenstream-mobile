package com.zenstream.zenstreammobile.data

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.util.Log
import com.zenstream.zenstreammobile.BuildConfig
import com.zenstream.zenstreammobile.model.ArtistCredit
import com.zenstream.zenstreammobile.model.AudioLyrics
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.BazarrEpisodeStatus
import com.zenstream.zenstreammobile.model.BazarrMovieStatus
import com.zenstream.zenstreammobile.model.BazarrSearchResult
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.BazarrSubtitleMatch
import com.zenstream.zenstreammobile.model.BazarrSubtitleSummary
import com.zenstream.zenstreammobile.model.CalendarEvent
import com.zenstream.zenstreammobile.model.CalendarResponse
import com.zenstream.zenstreammobile.model.CatalogFilterOptions
import com.zenstream.zenstreammobile.model.DerivedHomeData
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.FavoriteSort
import com.zenstream.zenstreammobile.model.HomeData
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryData
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.LibrarySortBy
import com.zenstream.zenstreammobile.model.LyricLine
import com.zenstream.zenstreammobile.model.MediaChapter
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaPerson
import com.zenstream.zenstreammobile.model.MediaRow
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.MusicAlbumData
import com.zenstream.zenstreammobile.model.MusicArtistData
import com.zenstream.zenstreammobile.model.NotificationItem
import com.zenstream.zenstreammobile.model.NotificationPage
import com.zenstream.zenstreammobile.model.PagedFavorites
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.model.PagedSearch
import com.zenstream.zenstreammobile.model.PlaybackData
import com.zenstream.zenstreammobile.model.PlaybackOptions
import com.zenstream.zenstreammobile.model.PlaybackSegment
import com.zenstream.zenstreammobile.model.PlaybackSegmentType
import com.zenstream.zenstreammobile.model.PlaybackSessionStatus
import com.zenstream.zenstreammobile.model.PlaylistData
import com.zenstream.zenstreammobile.model.PlaylistEntry
import com.zenstream.zenstreammobile.model.PlaylistSummary
import com.zenstream.zenstreammobile.model.RowTitle
import com.zenstream.zenstreammobile.model.RowVariant
import com.zenstream.zenstreammobile.model.SearchFacets
import com.zenstream.zenstreammobile.model.SearchFilter
import com.zenstream.zenstreammobile.model.SortOrder
import com.zenstream.zenstreammobile.model.TrickplayManifest
import com.zenstream.zenstreammobile.model.TrickplaySheet
import com.zenstream.zenstreammobile.model.ViewerCommand
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import com.zenstream.zenstreammobile.model.ViewerEnd
import com.zenstream.zenstreammobile.model.ViewerHeartbeat
import com.zenstream.zenstreammobile.model.WatchlistStatus
import com.zenstream.zenstreammobile.model.orderedHomeRows
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

data class EpisodeNeighbors(
    val previous: MediaItem? = null,
    val next: MediaItem? = null,
)

data class PlaybackAccess(
    val ticket: String?,
    val expiresInSeconds: Long,
    val playbackAccessMode: String? = null,
    val expiresAt: String? = null,
)

internal fun isStablePlaybackLeaseRenewal(
    currentAccessMode: String?,
    renewedAccessMode: String?,
): Boolean = currentAccessMode == "lease-v1" && renewedAccessMode == "lease-v1"

internal const val HOME_FEATURED_LIST_LIMIT = 25
internal const val HOME_FEATURED_ITEM_LIMIT = 5
internal const val AUDIO_PLAYBACK_REQUEST_TIMEOUT_MILLIS = 15_000L
internal const val AUDIO_TELEMETRY_REQUEST_TIMEOUT_MILLIS = 3_000L
private const val CATALOG_ARTIST = "artist"
private const val AUTH_FLOW_HEADER = "X-ZenStream-Auth-Flow"
private const val AUTH_FLOW_VERSION = "refresh-v1"
private const val LOGIN_PATH = "/api/auth/login"
private const val DURATION_SECONDS_FIELD = "durationSeconds"

class CatalogApi(
    private val httpClient: OkHttpClient =
        com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy.client(),
    private var deviceId: String = UUID.randomUUID().toString(),
) {
    fun setDeviceId(value: String) {
        if (value.isNotBlank()) deviceId = value
    }

    private fun deviceMetadata(): JSONObject =
        JSONObject()
            .put("deviceId", deviceId)
            .put("deviceType", "mobile")
            .put("operatingSystem", "Android ${Build.VERSION.RELEASE}")
            .put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            .put("clientName", "ZenStream Android")
            .put("clientVersion", BuildConfig.ZENSTREAM_VERSION)

    suspend fun authenticate(
        serverUrl: String,
        username: String,
        password: String,
        persistedDeviceId: String? = null,
    ): AuthSession =
        withContext(Dispatchers.IO) {
            persistedDeviceId?.let(::setDeviceId)
            val server = normalizeServerUrl(serverUrl)
            val body =
                JSONObject()
                    .put("username", username.trim())
                    .put("password", password)
                    .put("device", deviceMetadata())
                    .put("authFlow", AUTH_FLOW_VERSION)
                    .toString()
            val json =
                authenticationStep(AuthenticationStep.LOGIN) {
                    requestJson(
                        server = server,
                        path = LOGIN_PATH,
                        token = null,
                        method = "POST",
                        body = body,
                    )
                }
            val user = json.optJSONObject("user")
            val token =
                (json.opt("token") as? String)?.takeIf(String::isNotBlank)
                    ?: throw AuthenticationException(
                        AuthenticationFailure.UNEXPECTED_RESPONSE,
                        AuthenticationStep.LOGIN,
                    )
            val userId =
                (user?.opt("id") as? String)?.takeIf(String::isNotBlank)
                    ?: throw AuthenticationException(
                        AuthenticationFailure.UNEXPECTED_RESPONSE,
                        AuthenticationStep.LOGIN,
                    )
            val bootstrap =
                authenticationStep(AuthenticationStep.BOOTSTRAP) { authBootstrap(server, token) }
            val account =
                bootstrap?.optJSONObject("user")?.also {
                    if (it.opt("id") != userId) {
                        throw AuthenticationException(
                            AuthenticationFailure.SESSION_INITIALIZATION,
                            AuthenticationStep.BOOTSTRAP,
                        )
                    }
                } ?: user
            val ticket =
                bootstrap?.optString("resourceTicket")?.takeIf { it.isNotBlank() }
                    ?: authenticationStep(AuthenticationStep.RESOURCE_TICKET) {
                        requestJson(server, "/api/auth/resource-ticket", token = token)
                            .optString("ticket")
                            .takeIf { it.isNotBlank() }
                    }
            AuthSession(
                server,
                token,
                userId,
                account.optString("username").ifBlank { username.trim() },
                resourceTicket = ticket,
                avatarVersion = account.optNullableString("avatarVersion"),
                artworkTicket = bootstrap?.optString("artworkTicket")?.takeIf { it.isNotBlank() },
                refreshToken = json.optString("refreshToken").takeIf { it.isNotBlank() },
                accessExpiresAtMillis = json.optInstantMillis("expiresAt"),
                refreshExpiresAtMillis = json.optInstantMillis("refreshExpiresAt"),
            )
        }

    suspend fun refreshAccount(session: AuthSession): AuthSession =
        withContext(Dispatchers.IO) {
            val active = session
            val response = authBootstrap(active.serverUrl, active.token)
            val payload = response ?: requestJson(active, "/api/auth/me")
            val user =
                payload.optJSONObject("user")
                    ?: error("Server did not return the authenticated user")
            val userId =
                user.optString("id").takeIf { it.isNotBlank() }
                    ?: error("Server did not return a user ID")
            check(userId == session.userId) { "Server returned a different authenticated user" }
            active.copy(
                token = payload.optString("token").takeIf { it.isNotBlank() } ?: active.token,
                username = user.optString("username").ifBlank { session.username },
                avatarVersion = user.optNullableString("avatarVersion"),
                resourceTicket =
                    payload.optString("resourceTicket").takeIf { it.isNotBlank() }
                        ?: session.resourceTicket,
                artworkTicket =
                    payload.optString("artworkTicket").takeIf { it.isNotBlank() }
                        ?: session.artworkTicket,
                refreshToken =
                    payload.optString("refreshToken").takeIf { it.isNotBlank() }
                        ?: active.refreshToken,
                accessExpiresAtMillis =
                    payload.optInstantMillis("expiresAt") ?: active.accessExpiresAtMillis,
                refreshExpiresAtMillis =
                    payload.optInstantMillis("refreshExpiresAt") ?: active.refreshExpiresAtMillis,
            )
        }

    suspend fun refreshAccessToken(session: AuthSession): AuthSession =
        withContext(Dispatchers.IO) {
            val refreshToken =
                session.refreshToken?.takeIf { it.isNotBlank() }
                    ?: return@withContext refreshAccount(session)
            val json =
                requestJson(
                    server = session.serverUrl,
                    path = "/api/auth/refresh",
                    token = null,
                    method = "POST",
                    body =
                        JSONObject()
                            .put("refreshToken", refreshToken)
                            .apply {
                                session.refreshAttemptId?.let { put("refreshAttemptId", it) }
                            }
                            .toString(),
                )
            val token =
                json.optString("token").takeIf { it.isNotBlank() }
                    ?: throw CatalogException(502, "Server did not return an access token")
            val rotatedRefreshToken =
                json.optString("refreshToken").takeIf { it.isNotBlank() }
                    ?: throw CatalogException(502, "Server did not return a refresh token")
            val user = json.optJSONObject("user")
            session.copy(
                token = token,
                username = user?.optString("username")?.ifBlank { null } ?: session.username,
                avatarVersion = user?.optNullableString("avatarVersion") ?: session.avatarVersion,
                refreshToken = rotatedRefreshToken,
                accessExpiresAtMillis =
                    json.optInstantMillis("expiresAt") ?: session.accessExpiresAtMillis,
                refreshExpiresAtMillis =
                    json.optInstantMillis("refreshExpiresAt") ?: session.refreshExpiresAtMillis,
            )
        }

    private suspend fun authBootstrap(server: String, token: String): JSONObject? =
        try {
            requestJson(server, "/api/auth/bootstrap", token = token)
        } catch (error: CatalogException) {
            if (error.statusCode == 404 || error.statusCode == 405) null else throw error
        }

    suspend fun uploadAvatar(
        session: AuthSession,
        resolver: ContentResolver,
        uri: Uri,
        crop: AvatarCrop,
    ): String =
        withContext(Dispatchers.IO) {
            val source = resolver.avatarSourceInfo(uri)
            val body =
                AvatarUriRequestBody(
                    resolver = resolver,
                    uri = uri,
                    mimeType = source.mimeType.toMediaType(),
                    declaredSize = source.sizeBytes,
                )
            uploadAvatar(session, body, source.mimeType, crop)
        }

    internal suspend fun uploadAvatar(
        session: AuthSession,
        body: RequestBody,
        contentType: String,
        crop: AvatarCrop,
    ): String =
        withContext(Dispatchers.IO) {
            if (contentType.lowercase() !in AVATAR_MIME_TYPES) {
                throw AvatarUnsupportedFormatException()
            }
            val url =
                session.serverUrl
                    .toHttpUrl()
                    .newBuilder()
                    .addPathSegments("api/account/avatar")
                    .addQueryParameter("cropX", crop.cropX.toString())
                    .addQueryParameter("cropY", crop.cropY.toString())
                    .addQueryParameter("cropSize", crop.cropSize.toString())
                    .addQueryParameter("rotation", crop.rotation.toString())
                    .build()
            val request =
                Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header(AUTH_FLOW_HEADER, AUTH_FLOW_VERSION)
                    .header("Authorization", authorizationHeader(session.token))
                    .header("Content-Type", contentType)
                    .post(body)
                    .build()
            val response = httpClient.newCall(request).execute()
            response.use {
                if (!it.isSuccessful) {
                    throw CatalogException(it.code, "Avatar upload failed with ${it.code}")
                }
                JSONObject(it.body.string().orEmpty().ifBlank { "{}" })
                    .optNullableString("avatarVersion")
                    ?: error("Server did not return an avatar version")
            }
        }

    /** Verify the current account using a bounded authenticated request. */
    internal suspend fun verifyProfileConnection(session: AuthSession) {
        val user =
            requestJson(session, "/api/auth/me", requestTimeoutMillis = 5_000L)
                .optJSONObject("user")
        if (user?.optString("id") != session.userId) {
            throw CatalogException(502, "Server returned a different account")
        }
    }

    /** Fetch the signed-in account's versioned avatar without caching other image requests. */
    internal suspend fun ownAvatar(session: AuthSession): ByteArray =
        suspendCancellableCoroutine { continuation ->
            val version = requireNotNull(session.avatarVersion?.takeIf(String::isNotBlank))
            val request =
                Request.Builder()
                    .url(userAvatarUrl(session.serverUrl, session.userId, version))
                    .header("Authorization", authorizationHeader(session.token))
                    .header("Accept", "image/*")
                    .get()
                    .build()
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            if (!continuation.isActive) return
                            val result = runCatching {
                                if (!it.isSuccessful) {
                                    throw CatalogException(
                                        it.code,
                                        "Avatar request failed with ${it.code}",
                                    )
                                }
                                val body = it.body
                                if (body.contentLength() > AVATAR_MAX_BYTES) {
                                    throw AvatarFileTooLargeException()
                                }
                                val source = body.source()
                                if (source.request(AVATAR_MAX_BYTES + 1)) {
                                    throw AvatarFileTooLargeException()
                                }
                                source.readByteArray()
                            }
                            result
                                .onSuccess(continuation::resume)
                                .onFailure(continuation::resumeWithException)
                        }
                    }
                }
            )
        }

    suspend fun deleteAvatar(session: AuthSession) =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/account/avatar", method = "DELETE")
        }

    suspend fun changePassword(
        session: AuthSession,
        currentPassword: String,
        newPassword: String,
        confirmNewPassword: String,
    ) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/account/password",
                method = "POST",
                body =
                    JSONObject()
                        .put("currentPassword", currentPassword)
                        .put("newPassword", newPassword)
                        .put("confirmNewPassword", confirmNewPassword)
                        .toString(),
            )
        }

    suspend fun logout(session: AuthSession) =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/auth/logout", method = "POST")
        }

    suspend fun playback(
        session: AuthSession,
        itemId: String,
        options: PlaybackOptions = PlaybackOptions(),
    ): PlaybackData =
        withContext(Dispatchers.IO) {
            val item = getItem(session, itemId, AUDIO_PLAYBACK_REQUEST_TIMEOUT_MILLIS)
            val resumePositionSeconds =
                item.playbackPositionTicks?.div(10_000_000.0)?.takeIf { it.isFinite() && it > 0.0 }
                    ?: 0.0
            val negotiatedOptions =
                options.copy(
                    startPositionSeconds =
                        options.startPositionSeconds.takeIf { it > 0.0 } ?: resumePositionSeconds
                )
            val capabilities = playbackCapabilities(negotiatedOptions.engine)
            val requestedVideoProfile = negotiatedOptions.videoStreamingProfile
            val json =
                try {
                    requestJson(
                        session,
                        "/api/playback/items/${encodePathSegment(itemId)}/negotiate",
                        method = "POST",
                        body =
                            playbackNegotiationBody(
                                    capabilities = capabilities,
                                    device = deviceMetadata(),
                                    options = negotiatedOptions,
                                )
                                .toString(),
                        requestTimeoutMillis = AUDIO_PLAYBACK_REQUEST_TIMEOUT_MILLIS,
                    )
                } catch (error: CatalogException) {
                    if (
                        requestedVideoProfile != null &&
                            error.statusCode in setOf(400, 409, 429, 503)
                    ) {
                        throw InitialVideoProfileUnavailable(error)
                    }
                    throw error
                }
            val videoAcknowledgment = requestedVideoProfile?.let {
                requireVideoStreamingAcknowledgment(
                    json,
                    it,
                    negotiatedOptions.sourceId,
                    negotiatedOptions.audioStreamId,
                )
            }
            val audioAcknowledgment =
                negotiatedOptions.audioStreamingProfile?.let {
                    requireAudioStreamingAcknowledgment(json, it)
                }
            val sourcePayload =
                json.optJSONObject("source") ?: error("Server did not return a media source")
            // The negotiated stream URL belongs to the canonical response, rather
            // than the media-source inventory record. Preserve it on the source
            // consumed by the player so direct and HLS playback use the same path.
            val source =
                withNegotiatedPlaybackUrl(
                    parseMediaSource(sourcePayload),
                    json.optString("url"),
                )
            val sessionId = json.optString("sessionId").ifBlank { null }
            val sessionState = json.optString("sessionState").ifBlank { null }
            Log.i(
                PLAYBACK_TAG,
                "negotiated item=$itemId mode=${json.optString("mode")} sessionId=${sessionId ?: "none"} state=${sessionState ?: "none"} url=${redactPlaybackUrl(json.optString("url"))}",
            )
            if (sessionId != null && sessionState == "starting") {
                val status = awaitPlaybackReady(session, sessionId)
                json.put("sessionState", status.sessionState)
                Log.i(
                    PLAYBACK_TAG,
                    "session ready sessionId=$sessionId state=${status.sessionState} playlistReady=${status.playlistReady} segments=${status.segmentCount}",
                )
            }
            PlaybackData(
                item = item,
                source = source,
                audioTracks = source.mediaStreams.filter { it.type.equals("audio", true) },
                subtitles = source.mediaStreams.filter { it.type == "Subtitle" },
                segments = source.id?.let { playbackSegments(session, itemId, it) } ?: emptyList(),
                mode = json.optString("mode").ifBlank { null },
                sessionState = json.optString("sessionState").ifBlank { null },
                sessionId = sessionId,
                viewerSessionId = json.optString("viewerSessionId").ifBlank { null },
                viewerTracking = json.optNullableString("viewerTracking"),
                viewerControl = json.optNullableString("viewerControl"),
                url = json.optString("url").ifBlank { null },
                mimeType = json.optString("mimeType").ifBlank { null },
                durationSeconds = json.optDoubleOrNull(DURATION_SECONDS_FIELD),
                startPositionSeconds = json.optDoubleOrNull("startPositionSeconds") ?: 0.0,
                expiresAt = json.optString("expiresAt").ifBlank { null },
                accessExpiresIn = json.optLongOrNull("accessExpiresIn"),
                playbackAccessMode = json.optString("playbackAccessMode").ifBlank { null },
                playbackLeaseToken = json.optString("playbackLeaseToken").ifBlank { null },
                errorCode = json.optString("errorCode").ifBlank { null },
                errorDetail = json.optString("errorDetail").ifBlank { null },
                audioStreamingProfile = audioAcknowledgment?.profile,
                transport =
                    if (videoAcknowledgment != null) "hls" else audioAcknowledgment?.transport,
                videoStreamingProfile = videoAcknowledgment,
                negotiatedVideoAudioStreamId =
                    (json.opt("audioStreamId") as? Int).takeIf { videoAcknowledgment != null },
                audioTargetBitrate = audioAcknowledgment?.targetBitrate,
            )
        }

    suspend fun playbackSource(session: AuthSession, itemId: String): MediaSource =
        withContext(Dispatchers.IO) {
            parseMediaSource(
                requestJson(
                    session,
                    "/api/playback/items/${android.net.Uri.encode(itemId)}/source",
                )
            )
        }

    suspend fun refreshPlaybackAccess(
        session: AuthSession,
        itemId: String,
        sourceId: String,
        playbackSessionId: String? = null,
        playbackAccessMode: String? = null,
        playbackLeaseToken: String? = null,
    ): PlaybackAccess =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject().put("sourceId", sourceId).apply {
                    playbackSessionId?.let { put("sessionId", it) }
                    if (playbackAccessMode == "lease-v1" && !playbackLeaseToken.isNullOrBlank()) {
                        put("playbackAccessMode", playbackAccessMode)
                        put("playbackLeaseToken", playbackLeaseToken)
                    }
                }
            val json =
                requestJson(
                    session,
                    "/api/playback/items/${android.net.Uri.encode(itemId)}/access",
                    method = "POST",
                    body = body.toString(),
                )
            val responseAccessMode = json.optString("playbackAccessMode").ifBlank { null }
            val ticket =
                json
                    .optString("ticket")
                    .ifBlank { json.optString("access") }
                    .takeIf { it.isNotBlank() }
            if (responseAccessMode != "lease-v1" && ticket == null) {
                throw CatalogException(502, "Server did not return a playback ticket")
            }
            PlaybackAccess(
                ticket = ticket,
                expiresInSeconds = json.optLongOrNull("expiresIn")?.coerceAtLeast(1L) ?: 900L,
                playbackAccessMode = responseAccessMode,
                expiresAt = json.optString("expiresAt").ifBlank { null },
            )
        }

    suspend fun bazarrStatus(
        session: AuthSession,
        itemId: String,
        sourceId: String,
    ): BazarrStatus =
        withContext(Dispatchers.IO) {
            parseBazarrStatus(
                requestJson(
                    session,
                    "/api/catalog/items/${android.net.Uri.encode(itemId)}/bazarr/status",
                    query = mapOf("sourceId" to sourceId),
                )
            )
        }

    suspend fun searchBazarrSubtitles(
        session: AuthSession,
        itemId: String,
        sourceId: String,
    ): BazarrSearchResult =
        withContext(Dispatchers.IO) {
            parseBazarrSearchResult(
                requestJson(
                    session,
                    "/api/catalog/items/${android.net.Uri.encode(itemId)}/bazarr/search",
                    method = "POST",
                    body = JSONObject().put("sourceId", sourceId).toString(),
                )
            )
        }

    suspend fun downloadBazarrSubtitle(
        session: AuthSession,
        itemId: String,
        sourceId: String,
        matchId: String,
    ) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/catalog/items/${android.net.Uri.encode(itemId)}/bazarr/download",
                method = "POST",
                body = JSONObject().put("sourceId", sourceId).put("matchId", matchId).toString(),
            )
        }

    private suspend fun playbackSegments(
        session: AuthSession,
        itemId: String,
        sourceId: String,
    ): List<PlaybackSegment> =
        runCatching {
                val item =
                    requestJson(
                        session,
                        "/api/playback/items/${android.net.Uri.encode(itemId)}/segments?sourceId=${android.net.Uri.encode(sourceId)}",
                    )
                val values = item.optJSONArray("segments") ?: return@runCatching emptyList()
                List(values.length()) { index -> values.optJSONObject(index) ?: JSONObject() }
                    .mapNotNull { segment ->
                        val type =
                            when (segment.optString("type").lowercase()) {
                                "intro" -> PlaybackSegmentType.INTRO
                                "outro" -> PlaybackSegmentType.OUTRO
                                else -> return@mapNotNull null
                            }
                        marker(
                            type,
                            segment.optDouble("startSeconds", Double.NaN),
                            segment.optDouble("endSeconds", Double.NaN),
                        )
                    }
            }
            .getOrDefault(emptyList())

    suspend fun playbackStatus(
        session: AuthSession,
        sessionId: String,
    ): PlaybackSessionStatus =
        withContext(Dispatchers.IO) {
            parsePlaybackSessionStatus(
                sessionId,
                requestJson(session, "/api/playback/sessions/$sessionId"),
            )
        }

    suspend fun cancelPlaybackSession(session: AuthSession, sessionId: String) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/playback/sessions/${android.net.Uri.encode(sessionId)}",
                method = "DELETE",
            )
        }

    internal suspend fun playbackSocketTicket(session: AuthSession): String =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/auth/socket-ticket", method = "POST").getString("ticket")
        }

    suspend fun heartbeatPlaybackViewer(
        session: AuthSession,
        viewerSessionId: String,
        positionSeconds: Double,
        durationSeconds: Double,
        paused: Boolean,
        workerSessionId: String?,
        commandAcks: List<ViewerCommandAck> = emptyList(),
    ): ViewerHeartbeat =
        withContext(Dispatchers.IO) {
            val acks =
                JSONArray().apply {
                    commandAcks.take(32).forEach { ack ->
                        put(
                            JSONObject()
                                .put("id", ack.id)
                                .put("success", ack.success)
                                .put("error", ack.error)
                        )
                    }
                }
            val body =
                JSONObject()
                    .put("positionSeconds", positionSeconds.coerceAtLeast(0.0))
                    .put("paused", paused)
                    .put("commandAcks", acks)
            durationSeconds
                .takeIf { it.isFinite() && it > 0 }
                ?.let { body.put(DURATION_SECONDS_FIELD, it) }
            workerSessionId?.let { body.put("workerSessionId", it) }
            val json =
                requestJson(
                    session,
                    "/api/playback/viewers/${android.net.Uri.encode(viewerSessionId)}/heartbeat",
                    method = "POST",
                    body = body.toString(),
                )
            val commands = json.optJSONArray("commands")
            ViewerHeartbeat(
                commands =
                    if (commands == null) {
                        emptyList()
                    } else {
                        List(commands.length()) { index ->
                                commands.optJSONObject(index)
                            }
                            .mapNotNull { command ->
                                command
                                    ?.optString("id")
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let {
                                        ViewerCommand(
                                            id = it,
                                            action = command.optString("action"),
                                            issuedAt =
                                                command.optString("issuedAt").ifBlank { null },
                                        )
                                    }
                            }
                    }
            )
        }

    suspend fun endPlaybackViewer(
        session: AuthSession,
        viewerSessionId: String,
    ): ViewerEnd =
        withContext(Dispatchers.IO) {
            val json =
                requestJson(
                    session,
                    "/api/playback/viewers/${android.net.Uri.encode(viewerSessionId)}",
                    method = "DELETE",
                )
            ViewerEnd(
                workerSessionId = json.optString("workerSessionId").ifBlank { null },
                stopWorker = json.optBoolean("stopWorker", false),
            )
        }

    private suspend fun awaitPlaybackReady(
        session: AuthSession,
        sessionId: String,
    ): PlaybackSessionStatus {
        val deadline = android.os.SystemClock.elapsedRealtime() + PLAYBACK_READY_TIMEOUT_MILLIS
        var latest: PlaybackSessionStatus? = null
        while (android.os.SystemClock.elapsedRealtime() <= deadline) {
            latest = playbackStatus(session, sessionId)
            Log.i(
                PLAYBACK_TAG,
                "session status sessionId=$sessionId state=${latest.sessionState} playlistReady=${latest.playlistReady} segments=${latest.segmentCount} processAlive=${latest.processAlive}",
            )
            if (latest.hasPlayablePlaylist()) return latest
            if (latest.sessionState in setOf("failed", "stopping", "expired")) {
                val code = latest.errorCode ?: "unknown"
                val detail = latest.errorDetail ?: "unavailable"
                Log.e(PLAYBACK_TAG, "session failed sessionId=$sessionId code=$code detail=$detail")
                error(latest.errorCode ?: "Playback session failed before becoming ready")
            }
            delay(PLAYBACK_READY_INTERVAL_MILLIS)
        }
        error(latest?.errorCode ?: "Playback session did not become ready before the deadline")
    }

    private fun parsePlaybackSessionStatus(
        sessionId: String,
        json: JSONObject,
    ): PlaybackSessionStatus =
        PlaybackSessionStatus(
            sessionId = json.optString("sessionId").ifBlank { sessionId },
            sessionState = json.optString("sessionState"),
            playlistReady = json.optBoolean("playlistReady"),
            segmentCount = json.optInt("segmentCount"),
            processAlive = json.optBoolean("processAlive"),
            errorCode = json.optString("errorCode").ifBlank { null },
            errorDetail = json.optString("errorDetail").ifBlank { null },
            lastAccessedAt = json.optString("lastAccessedAt").ifBlank { null },
        )

    suspend fun trickplay(
        session: AuthSession,
        itemId: String,
        sourceId: String?,
    ): TrickplayManifest? =
        withContext(Dispatchers.IO) {
            val manifest =
                requestJson(
                    session,
                    "/api/playback/items/${android.net.Uri.encode(itemId)}/trickplay",
                    query =
                        buildMap {
                            sourceId?.takeIf(String::isNotBlank)?.let { put("sourceId", it) }
                        },
                )
            parseTrickplayManifest(manifest, session.serverUrl, sourceId).also { parsed ->
                if (parsed == null) {
                    val keys = manifest.keys().asSequence().take(12).joinToString(",")
                    Log.w(
                        PLAYBACK_TAG,
                        "trickplay manifest parse rejected item=$itemId source=${sourceId ?: "auto"} responseKeys=$keys",
                    )
                }
            }
        }

    suspend fun subtitleWebVtt(
        session: AuthSession,
        itemId: String,
        sourceId: String?,
        streamIndex: Int,
    ): String =
        withContext(Dispatchers.IO) {
            val source =
                requestJson(
                    session,
                    "/api/playback/items/${android.net.Uri.encode(itemId)}/source",
                )
            val streams = source.optJSONArray("streams")
            val mediaFileId =
                streams?.let { array ->
                    (0 until array.length())
                        .asSequence()
                        .mapNotNull { array.optJSONObject(it) }
                        .firstOrNull { it.optInt("index", -1) == streamIndex }
                        ?.optString("fileId")
                        ?.takeIf { it.isNotBlank() }
                } ?: error("Subtitle track is not an external text subtitle")
            val builder =
                "${session.serverUrl}/api/playback/items/$itemId/subtitles/$mediaFileId.vtt"
                    .toHttpUrl()
                    .newBuilder()
            session.resourceTicket?.let { builder.addQueryParameter("access", it) }
            val request =
                Request.Builder()
                    .url(builder.build())
                    .header("Accept", "text/vtt")
                    .header("Authorization", "Bearer ${session.token}")
                    .get()
                    .build()
            httpClient.newCall(request).execute().use {
                if (!it.isSuccessful)
                    throw CatalogException(
                        it.code,
                        "Subtitle request failed with ${it.code}",
                    )
                it.body.string().orEmpty()
            }
        }

    suspend fun reportPlayback(
        session: AuthSession,
        itemId: String,
        positionSeconds: Double,
        isPaused: Boolean,
        playSessionId: String?,
        durationSeconds: Double? = null,
    ) =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("positionSeconds", positionSeconds.coerceAtLeast(0.0))
            durationSeconds
                ?.takeIf { it.isFinite() && it > 0 }
                ?.let { body.put(DURATION_SECONDS_FIELD, it) }
            // Progress is deliberately separate from explicit state mutations.
            // `isPaused` and `playSessionId` remain part of the caller contract
            // for video compatibility, but the catalog progress endpoint owns
            // automatic history writes for both video and audio.
            requestJson(
                session,
                catalogProgressPath(itemId),
                method = "PATCH",
                body = body.toString(),
                requestTimeoutMillis = AUDIO_TELEMETRY_REQUEST_TIMEOUT_MILLIS,
            )
        }

    suspend fun recordAudioPlayStart(
        session: AuthSession,
        itemId: String,
        playbackInstanceId: String,
    ) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                audioPlayStartPath(itemId),
                method = "POST",
                body = JSONObject().put("playbackInstanceId", playbackInstanceId).toString(),
                requestTimeoutMillis = AUDIO_TELEMETRY_REQUEST_TIMEOUT_MILLIS,
            )
        }

    suspend fun audioLyrics(session: AuthSession, itemId: String): AudioLyrics? =
        withContext(Dispatchers.IO) {
            val payload =
                requestJson(
                    session,
                    audioLyricsPath(itemId),
                )
            parseAudioLyrics(payload.opt("lyrics"))
        }

    internal fun playbackQuery(
        session: AuthSession,
        options: PlaybackOptions,
    ): Map<String, String> = playbackParameters(session, options).mapValues { it.value.toString() }

    internal fun playbackBody(session: AuthSession, options: PlaybackOptions): String =
        JSONObject()
            .put("maxStreamingBitrate", options.maxStreamingBitrate)
            .put("startPositionSeconds", options.startPositionSeconds)
            .put("sourceId", options.sourceId)
            .put("audioStreamId", options.audioStreamId)
            .put("forceTranscoding", options.forceTranscoding)
            .put("directPlayOnly", options.directPlayOnly)
            .put("requestedMode", options.requestedMode)
            .put("DeviceProfile", deviceProfile(options))
            .toString()

    private fun playbackParameters(
        session: AuthSession,
        options: PlaybackOptions,
    ): Map<String, Any?> =
        mapOf(
                "startPositionSeconds" to options.startPositionSeconds,
                "maxStreamingBitrate" to options.maxStreamingBitrate,
                "sourceId" to options.sourceId,
                "audioStreamId" to options.audioStreamId,
                "forceTranscoding" to options.forceTranscoding,
                "directPlayOnly" to options.directPlayOnly,
                "requestedMode" to options.requestedMode,
            )
            .filterValues { it != null }

    private fun deviceProfile(options: PlaybackOptions): JSONObject {
        val directPlay =
            JSONArray()
                .put(
                    JSONObject()
                        .put("Type", "Video")
                        .put("VideoCodec", "h264,h265,vp9,av1")
                        .put("AudioCodec", "aac,ac3,opus,vorbis,mp3")
                        .put("Container", "mp4,mkv,webm")
                )
        val subtitles = JSONArray().put(JSONObject().put("Format", "vtt").put("Method", "External"))
        val transcoding =
            JSONArray()
                .put(
                    JSONObject()
                        .put("Type", "Video")
                        .put("Context", "Streaming")
                        .put("Protocol", "hls")
                        .put("Container", "ts")
                        .put("VideoCodec", "h264")
                        .put("AudioCodec", "aac")
                        .put("MaxAudioChannels", "2")
                        .put("MinSegments", 1)
                        .put("BreakOnNonKeyFrames", true)
                )
        return JSONObject()
            .put("Name", "ZenStream Android")
            .put("MaxStreamingBitrate", options.maxStreamingBitrate)
            .put("DirectPlayProfiles", directPlay)
            .put("SubtitleProfiles", subtitles)
            .put(
                "TranscodingProfiles",
                if (options.directPlayOnly) JSONArray() else transcoding,
            )
    }

    suspend fun fetchHome(session: AuthSession): HomeData =
        withContext(Dispatchers.IO) {
            parseHomeData(
                requestJson(
                    session,
                    "/api/catalog/home",
                    requestTimeoutMillis = HOME_REQUEST_TIMEOUT_MILLIS,
                )
            )
        }

    suspend fun fetchHomeFeatured(session: AuthSession): List<MediaItem> =
        withContext(Dispatchers.IO) {
            selectRandomFeaturedItems(
                catalogItems(
                    homeSection(session, "featured", HOME_FEATURED_LIST_LIMIT),
                    "latestItems",
                )
            )
        }

    suspend fun fetchHomeContinueWatching(session: AuthSession): List<MediaItem> =
        withContext(Dispatchers.IO) {
            catalogItems(homeSection(session, "continueWatching"), "continueWatching")
        }

    suspend fun fetchHomeNextUp(session: AuthSession): List<MediaItem> =
        withContext(Dispatchers.IO) {
            catalogItems(homeSection(session, "nextUp"), "nextUp")
        }

    suspend fun fetchHomeRecommendations(session: AuthSession): List<MediaItem> =
        withContext(Dispatchers.IO) {
            catalogItems(homeSection(session, "recommendations"), "recommendations")
        }

    suspend fun fetchHomeDerived(session: AuthSession): DerivedHomeData =
        withContext(Dispatchers.IO) {
            parseDerivedHomeData(homeSection(session, "derived"))
        }

    private suspend fun homeSection(
        session: AuthSession,
        section: String,
        limit: Int? = null,
    ): JSONObject =
        requestJson(
            session,
            homeSectionPath(section, limit),
            requestTimeoutMillis = HOME_REQUEST_TIMEOUT_MILLIS,
        )

    internal fun nextUpItemsQuery(userId: String): Map<String, String> =
        mapOf(
            "userId" to userId,
            "limit" to "18",
            "startIndex" to "0",
            "fields" to ITEM_FIELDS,
            "enableImages" to "true",
            "imageTypeLimit" to "1",
            "enableImageTypes" to ITEM_IMAGE_TYPES,
            "enableUserData" to "true",
            "enableTotalRecordCount" to "false",
            "disableFirstEpisode" to "true",
            "enableResumable" to "false",
            "enableRewatching" to "false",
        )

    internal fun latestItemsQuery(userId: String): Map<String, String> =
        mapOf(
            "userId" to userId,
            "startIndex" to "0",
            "limit" to "25",
            "recursive" to "true",
            "includeItemTypes" to "Series,Movie",
            "sortBy" to "added",
            "sortOrder" to "Descending",
            "fields" to ITEM_FIELDS,
            "enableImages" to "true",
            "imageTypeLimit" to "1",
            "enableImageTypes" to ITEM_IMAGE_TYPES,
            "enableUserData" to "true",
        )

    suspend fun getLibraries(
        session: AuthSession,
        requestTimeoutMillis: Long? = null,
    ): List<Library> =
        withContext(Dispatchers.IO) {
            val json =
                requestJson(
                    session,
                    "/api/catalog/libraries",
                    requestTimeoutMillis = requestTimeoutMillis,
                )
            parseLibraries(json)
        }

    suspend fun fetchLibraryData(
        session: AuthSession,
        library: Library,
        requestTimeoutMillis: Long? = null,
    ): LibraryData =
        withContext(Dispatchers.IO) {
            if (library.collectionType == "music") {
                val page =
                    fetchLibraryPage(
                        session,
                        library,
                        0,
                        18,
                        LibrarySort(LibrarySortBy.Title, SortOrder.Ascending),
                    )
                return@withContext LibraryData(
                    library,
                    page.items
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            listOf(
                                MediaRow(
                                    RowTitle.NewlyAdded,
                                    library.name,
                                    it,
                                    variant = RowVariant.Square,
                                )
                            )
                        }
                        .orEmpty(),
                )
            }
            val path =
                "/api/catalog/items?libraryId=${android.net.Uri.encode(library.id)}&pageSize=18&sortBy=${if (library.supportsLastAdded) "lastAdded" else "added"}&sortOrder=descending"
            val items =
                catalogItems(
                    requestJson(session, path, requestTimeoutMillis = requestTimeoutMillis)
                )
            LibraryData(
                library,
                items
                    .takeIf { it.isNotEmpty() }
                    ?.let {
                        listOf(MediaRow(RowTitle.NewlyAdded, library.name, it))
                    }
                    .orEmpty(),
            )
        }

    suspend fun fetchHomeLibraryData(
        session: AuthSession,
        library: Library,
        requestTimeoutMillis: Long? = null,
    ): LibraryData =
        withContext(Dispatchers.IO) {
            val dedicated =
                try {
                    requestJson(
                        session,
                        "/api/catalog/home?section=library&libraryId=${android.net.Uri.encode(library.id)}",
                        requestTimeoutMillis = requestTimeoutMillis,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
            val parsed = dedicated?.let { parseHomeLibraryData(it, library) }
            parsed ?: LibraryData(library, emptyList())
        }

    suspend fun fetchLibraryPage(
        session: AuthSession,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
        filters: LibraryFilters = LibraryFilters(),
        includeFilterOptions: Boolean = startIndex == 0,
    ): PagedLibrary =
        withContext(Dispatchers.IO) {
            val page = startIndex / limit + 1
            val filterQuery = buildList {
                filters.genres.distinct().forEach { add("genre" to it) }
                filters.officialRatings.distinct().forEach { add("officialRating" to it) }
                filters.yearFrom?.let { add("yearFrom" to it.toString()) }
                filters.yearTo?.let { add("yearTo" to it.toString()) }
                filters.watchState?.let { add("watchState" to it) }
                if (filters.favoritesOnly) add("favoritesOnly" to "true")
                filters.artists.distinct().forEach { add(CATALOG_ARTIST to it) }
                filters.albumArtists.distinct().forEach { add("albumArtist" to it) }
                filters.albumTypes.distinct().forEach { add("albumType" to it) }
                if (includeFilterOptions) add("includeFilterOptions" to "true")
            }
            if (library.collectionType == "music") {
                val json =
                    requestJson(
                        session,
                        "/api/catalog/music/albums",
                        query = musicAlbumsQuery(library.id, page, limit, sort),
                        additionalQueryParameters = filterQuery,
                    )
                val parsed = catalogItems(json)
                return@withContext PagedLibrary(
                    library = library,
                    items = parsed,
                    totalRecordCount = json.optInt("total", (page - 1) * limit + parsed.size),
                    filterOptions = parseCatalogFilterOptions(json),
                )
            }
            val sortBy = catalogSort(sort.sortBy)
            val json =
                requestJson(
                    session,
                    "/api/catalog/items",
                    query =
                        mapOf(
                            "libraryId" to library.id,
                            "page" to page.toString(),
                            "pageSize" to limit.toString(),
                            "sortBy" to sortBy,
                            "sortOrder" to sort.sortOrder.apiValue.lowercase(),
                        ),
                    additionalQueryParameters = filterQuery,
                )
            val parsed = catalogItems(json)
            PagedLibrary(
                library = library,
                items = parsed,
                totalRecordCount = json.optInt("total", parsed.size),
                filterOptions = parseCatalogFilterOptions(json),
            )
        }

    suspend fun musicAlbum(
        session: AuthSession,
        albumId: String,
    ): MusicAlbumData =
        withContext(Dispatchers.IO) {
            val payload =
                requestJson(
                    session,
                    musicAlbumPath(albumId),
                )
            val album = catalogMediaItem(payload.getJSONObject("album"))
            MusicAlbumData(
                album = album,
                artist = payload.optJSONObject(CATALOG_ARTIST)?.let(::catalogMediaItem),
                tracks =
                    catalogItems(payload, "tracks").map { track ->
                        track.withPrimaryArtworkFallback(album)
                    },
                relatedAlbums = catalogItems(payload, "relatedAlbums"),
                catalogGeneration = payload.optLongOrNull("catalogGeneration"),
            )
        }

    suspend fun musicArtist(
        session: AuthSession,
        artistId: String,
    ): MusicArtistData =
        withContext(Dispatchers.IO) {
            val payload =
                requestJson(
                    session,
                    musicArtistPath(artistId),
                    query = mapOf("includeTracks" to "false"),
                )
            val albums = catalogItems(payload, "albums")
            val albumsById = albums.associateBy { it.id }
            val tracks =
                catalogItems(payload, "tracks").map { track ->
                    track.withPrimaryArtworkFallback(albumsById[track.albumId])
                }
            MusicArtistData(
                artist = catalogMediaItem(payload.getJSONObject(CATALOG_ARTIST)),
                albums = albums,
                tracks = tracks,
                trackCount = payload.optInt("trackCount", tracks.size),
                appearsIn = catalogItems(payload, "appearsIn"),
                relatedArtists = catalogItems(payload, "relatedArtists"),
                catalogGeneration = payload.optLongOrNull("catalogGeneration"),
            )
        }

    suspend fun musicArtistTracks(session: AuthSession, artistId: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            catalogItems(
                requestJson(
                    session,
                    musicArtistTracksPath(artistId),
                ),
                "tracks",
            )
        }

    suspend fun fetchFavoritesPage(
        session: AuthSession,
        startIndex: Int,
        limit: Int,
        sort: FavoriteSort,
    ): PagedFavorites =
        withContext(Dispatchers.IO) {
            val page = startIndex / limit + 1
            val json =
                requestJson(
                    session,
                    "/api/catalog/favorites",
                    query =
                        mapOf(
                            "page" to page.toString(),
                            "pageSize" to limit.toString(),
                            "sortBy" to sort.sortBy.apiValue,
                            "sortOrder" to sort.sortOrder.apiValue,
                        ),
                )
            val parsed = catalogItems(json)
            PagedFavorites(
                items = parsed,
                totalRecordCount = json.optInt("total", startIndex + parsed.size),
            )
        }

    suspend fun fetchWatchlist(session: AuthSession): List<MediaItem> =
        withContext(Dispatchers.IO) {
            jsonArray(requestJson(session, "/api/catalog/following"), "items")
                .map { item ->
                    val status = item.optJSONObject("watchlistStatus")
                    catalogMediaItem(item)
                        .copy(
                            watchlistStatus =
                                status?.let {
                                    WatchlistStatus(
                                        kind = it.optString("kind"),
                                        seasonNumber = it.optIntOrNull("seasonNumber"),
                                        episodeNumber = it.optIntOrNull("episodeNumber"),
                                    )
                                }
                        )
                }
                .distinctBy { it.id }
        }

    suspend fun fetchPlaylists(
        session: AuthSession,
        membershipSourceId: String? = null,
    ): List<PlaylistSummary> =
        withContext(Dispatchers.IO) {
            val suffix =
                membershipSourceId?.let { "?membershipSourceId=${encodePathSegment(it)}" }.orEmpty()
            jsonArray(requestJson(session, "/api/account/playlists$suffix"), "items")
                .map(::parsePlaylistSummary)
        }

    suspend fun fetchPlaylist(
        session: AuthSession,
        playlistId: String,
        page: Int? = null,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val suffix = page?.let { "?page=$it&pageSize=20" }.orEmpty()
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}$suffix",
                )
            )
        }

    suspend fun fetchSharedPlaylist(
        session: AuthSession,
        shareToken: String,
        page: Int? = null,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val suffix = page?.let { "?page=$it&pageSize=20" }.orEmpty()
            parsePlaylist(
                requestJson(
                    session,
                    "/api/shared/playlists/${encodePathSegment(shareToken)}$suffix",
                )
            )
        }

    suspend fun createPlaylist(
        session: AuthSession,
        name: String,
        description: String?,
        isPrivate: Boolean,
        entityId: String? = null,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("name", name)
                    .put("description", description ?: JSONObject.NULL)
                    .put("isPrivate", isPrivate)
                    .apply { entityId?.let { put("entityId", it) } }
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists?view=summary",
                    method = "POST",
                    body = body.toString(),
                )
            )
        }

    suspend fun updatePlaylist(
        session: AuthSession,
        playlistId: String,
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("name", name)
                    .put("description", description ?: JSONObject.NULL)
                    .put("isPrivate", isPrivate)
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}?view=summary",
                    method = "PATCH",
                    body = body.toString(),
                )
            )
        }

    suspend fun deletePlaylist(session: AuthSession, playlistId: String) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/account/playlists/${encodePathSegment(playlistId)}",
                method = "DELETE",
            )
            Unit
        }

    suspend fun addPlaylistItems(
        session: AuthSession,
        playlistId: String,
        entityIds: List<String>,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("entityIds", JSONArray(entityIds))
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}/items?view=summary",
                    method = "POST",
                    body = body.toString(),
                )
            )
        }

    suspend fun removePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}/items/${encodePathSegment(entryId)}?view=summary",
                    method = "DELETE",
                )
            )
        }

    suspend fun reorderPlaylist(
        session: AuthSession,
        playlistId: String,
        entryIds: List<String>,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("entryIds", JSONArray(entryIds))
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}/order",
                    method = "PUT",
                    body = body.toString(),
                )
            )
        }

    suspend fun removePlaylistSource(
        session: AuthSession,
        playlistId: String,
        sourceId: String,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}/items/by-source/${encodePathSegment(sourceId)}",
                    method = "DELETE",
                )
            )
        }

    suspend fun movePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
        beforeEntryId: String? = null,
        afterEntryId: String? = null,
    ): PlaylistData =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject().apply {
                    beforeEntryId?.let { put("beforeEntryId", it) }
                    afterEntryId?.let { put("afterEntryId", it) }
                }
            parsePlaylist(
                requestJson(
                    session,
                    "/api/account/playlists/${encodePathSegment(playlistId)}/items/${encodePathSegment(entryId)}/move",
                    method = "PATCH",
                    body = body.toString(),
                )
            )
        }

    suspend fun search(
        session: AuthSession,
        query: String,
        page: Int,
        filter: SearchFilter = SearchFilter.All,
    ): PagedSearch =
        withContext(Dispatchers.IO) {
            if (query.trim().isEmpty()) return@withContext PagedSearch(emptyList(), 0)
            val pageSize = 20
            val pageNumber = page.coerceAtLeast(1)
            val json =
                requestJson(
                    session,
                    "/api/catalog/search",
                    query = searchQuery(session.userId, query, filter, pageNumber),
                )
            val parsed = catalogItems(json)
            PagedSearch(
                items = parsed,
                totalRecordCount =
                    json.optInt(
                        "total",
                        ((pageNumber - 1) * pageSize) + parsed.size,
                    ),
                facets = parseSearchFacets(json),
            )
        }

    internal fun searchQuery(
        userId: String,
        query: String,
        filter: SearchFilter = SearchFilter.All,
        page: Int = 1,
    ): Map<String, String> = buildMap {
        put("query", query.trim())
        put("page", page.coerceAtLeast(1).toString())
        put("pageSize", "20")
        put("view", "card")
        filter.apiValue?.let { put("type", it) }
    }

    internal fun parseSearchFacets(json: JSONObject): SearchFacets {
        val facets = json.optJSONObject("facets") ?: return SearchFacets()
        return SearchFacets(
            all = facets.optInt("all", 0),
            movie = facets.optInt("movie", 0),
            series = facets.optInt("series", 0),
            collection = facets.optInt("collection", 0),
            release = facets.optInt("release", 0),
            artist = facets.optInt(CATALOG_ARTIST, 0),
            track = facets.optInt("track", 0),
        )
    }

    internal fun libraryItemsQuery(
        userId: String,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
    ): Map<String, String> =
        mapOf(
            "userId" to userId,
            "parentId" to library.id,
            "startIndex" to startIndex.toString(),
            "limit" to limit.toString(),
            "recursive" to "true",
            "includeItemTypes" to itemTypes(library.collectionType),
            "sortBy" to sort.sortBy.apiValue,
            "sortOrder" to sort.sortOrder.apiValue,
            "fields" to ITEM_FIELDS,
            "enableImages" to "true",
            "imageTypeLimit" to "1",
            "enableImageTypes" to ITEM_IMAGE_TYPES,
            "enableUserData" to "true",
            "enableTotalRecordCount" to "true",
        )

    suspend fun detail(
        session: AuthSession,
        itemId: String,
        requestedSeasonId: String? = null,
        headerOnly: Boolean = false,
    ): DetailData =
        withContext(Dispatchers.IO) {
            try {
                val query = buildMap {
                    if (headerOnly) put("section", "header")
                    requestedSeasonId?.let { put("seasonId", it) }
                }
                val payload =
                    requestJson(
                        session,
                        "/api/catalog/items/${encodePathSegment(itemId)}/detail",
                        query = query,
                    )
                val data = parseDetailData(payload)
                return@withContext if (
                    data.item.type == "BoxSet" && !payload.has("collectionItems")
                ) {
                    data.copy(collectionItems = getChildren(session, data.item))
                } else {
                    data
                }
            } catch (error: CatalogException) {
                if (error.statusCode != 404 && error.statusCode != 405) throw error
            }
            val item = getItem(session, itemId)
            val parentSeries =
                if (item.type == "Episode" && !item.seriesId.isNullOrBlank()) {
                    getItem(session, item.seriesId)
                } else null
            val seriesId =
                when (item.type) {
                    "Series" -> item.id
                    "Episode" -> item.seriesId
                    else -> null
                }
            val children = if (seriesId != null) getSeasons(session, seriesId) else emptyList()
            val seasons = children.filterNot { it.type == "Episode" }
            val selectedSeason = selectInitialSeason(item, seasons, requestedSeasonId)
            val episodes =
                if (seriesId != null && selectedSeason != null) {
                    getEpisodes(session, seriesId, selectedSeason.id)
                } else {
                    children
                        .filter { it.type == "Episode" }
                        .sortedWith(compareBy(nullsLast()) { it.indexNumber })
                }
            val collectionItems =
                if (item.type == "BoxSet") getChildren(session, item) else emptyList()
            val similar = if (item.type == "Episode") emptyList() else getSimilar(session, item.id)
            DetailData(
                item = item,
                parentSeries = parentSeries,
                seasons = seasons,
                episodes = episodes,
                collectionItems = collectionItems,
                similar = similar,
                selectedSeasonId = selectedSeason?.id,
            )
        }

    suspend fun episodeNeighbors(session: AuthSession, item: MediaItem): EpisodeNeighbors =
        withContext(Dispatchers.IO) {
            val seriesId = item.seriesId ?: return@withContext EpisodeNeighbors()
            val seasons = getSeasons(session, seriesId)
            val seasonNumber = item.parentIndexNumber ?: return@withContext EpisodeNeighbors()
            val orderedSeasons =
                seasons.filter { it.indexNumber != null }.sortedBy { it.indexNumber }
            val currentIndex = orderedSeasons.indexOfFirst { it.indexNumber == seasonNumber }
            if (currentIndex < 0) return@withContext EpisodeNeighbors()
            val relevant =
                listOfNotNull(
                    orderedSeasons.getOrNull(currentIndex - 1),
                    orderedSeasons[currentIndex],
                    orderedSeasons.getOrNull(currentIndex + 1),
                )
            val cachedEpisodes = relevant.associate { season ->
                season.id to getEpisodes(session, seriesId, season.id)
            }
            resolveEpisodeNeighbors(item, orderedSeasons) { season ->
                cachedEpisodes[season.id].orEmpty()
            }
        }

    internal fun detailItemQuery(userId: String): Map<String, String> =
        mapOf(
            "userId" to userId,
            "fields" to ITEM_FIELDS,
            "enableImages" to "true",
            "imageTypeLimit" to "1",
            "enableImageTypes" to ITEM_IMAGE_TYPES,
            "enableUserData" to "true",
        )

    suspend fun setFavorite(session: AuthSession, itemId: String, favorite: Boolean) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/catalog/items/${encodePathSegment(itemId)}/state",
                method = "PATCH",
                body = JSONObject().put("favorite", favorite).toString(),
            )
        }

    suspend fun setPlayed(session: AuthSession, itemId: String, played: Boolean) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/catalog/items/${encodePathSegment(itemId)}/state",
                method = "PATCH",
                body = JSONObject().put("played", played).toString(),
            )
        }

    suspend fun setFollowing(session: AuthSession, itemId: String, following: Boolean) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/catalog/items/${encodePathSegment(itemId)}/state",
                method = "PATCH",
                body = JSONObject().put("following", following).toString(),
            )
        }

    suspend fun calendar(
        session: AuthSession,
        start: Instant,
        end: Instant,
    ): CalendarResponse =
        withContext(Dispatchers.IO) {
            parseCalendarResponse(
                requestJson(
                    session,
                    "/api/calendar",
                    query =
                        mapOf(
                            "start" to start.toString(),
                            "end" to end.toString(),
                        ),
                )
            )
        }

    suspend fun setCalendarFollowing(
        session: AuthSession,
        eventId: String,
        following: Boolean,
    ): Boolean =
        withContext(Dispatchers.IO) {
            requestJson(
                    session,
                    "/api/calendar/events/${android.net.Uri.encode(eventId)}/follow",
                    method = "PATCH",
                    body = JSONObject().put("following", following).toString(),
                )
                .optBoolean("following", following)
        }

    suspend fun notifications(
        session: AuthSession,
        limit: Int = 50,
        cursor: String? = null,
    ): NotificationPage =
        withContext(Dispatchers.IO) {
            val query = buildMap {
                put("limit", limit.coerceIn(1, 100).toString())
                cursor?.takeIf(String::isNotBlank)?.let { put("cursor", it) }
            }
            parseNotificationPage(requestJson(session, "/api/notifications", query = query))
        }

    suspend fun notificationSummary(session: AuthSession): Int =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/notifications/summary").optInt("unreadCount", 0)
        }

    suspend fun setNotificationRead(
        session: AuthSession,
        notificationId: String,
        read: Boolean,
    ) =
        withContext(Dispatchers.IO) {
            requestJson(
                session,
                "/api/notifications/$notificationId",
                method = "PATCH",
                body = JSONObject().put("read", read).toString(),
            )
        }

    suspend fun deleteNotification(session: AuthSession, notificationId: String) =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/notifications/$notificationId", method = "DELETE")
        }

    suspend fun markAllNotificationsRead(session: AuthSession) =
        withContext(Dispatchers.IO) {
            requestJson(session, "/api/notifications/read-all", method = "POST")
        }

    suspend fun catalogItem(
        session: AuthSession,
        itemId: String,
        requestTimeoutMillis: Long? = null,
    ): MediaItem =
        withContext(Dispatchers.IO) {
            catalogMediaItem(
                requestJson(
                    session,
                    "/api/catalog/items/${encodePathSegment(itemId)}",
                    requestTimeoutMillis = requestTimeoutMillis,
                )
            )
        }

    private suspend fun getItem(
        session: AuthSession,
        itemId: String,
        requestTimeoutMillis: Long? = null,
    ): MediaItem = catalogItem(session, itemId, requestTimeoutMillis)

    private suspend fun getChildren(
        session: AuthSession,
        parent: MediaItem,
        view: String? = null,
    ): List<MediaItem> {
        val libraryId = parent.libraryId ?: return emptyList()
        val viewSuffix = view?.let { "&view=${android.net.Uri.encode(it)}" }.orEmpty()
        val path =
            "/api/catalog/items?libraryId=${android.net.Uri.encode(libraryId)}&parentId=${android.net.Uri.encode(parent.id)}&pageSize=100$viewSuffix"
        return catalogItems(requestJson(session, path))
    }

    private suspend fun getSeasons(session: AuthSession, seriesId: String): List<MediaItem> =
        getChildren(session, getItem(session, seriesId))

    private suspend fun getEpisodes(
        session: AuthSession,
        seriesId: String,
        seasonId: String,
    ): List<MediaItem> {
        @Suppress("UNUSED_VARIABLE") val ignoredSeriesId = seriesId
        return getChildren(session, getItem(session, seasonId), view = "full")
            .sortedWith(compareBy(nullsLast()) { it.indexNumber })
    }

    private suspend fun getSimilar(session: AuthSession, itemId: String): List<MediaItem> =
        catalogItems(requestJson(session, "/api/catalog/items/$itemId/similar"))

    internal suspend fun offlineRequest(
        session: AuthSession,
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
    ): JSONObject {
        require(
            path.startsWith("/api/offline/") ||
                path == "/api/account/sync" ||
                path.matches(
                    Regex("/api/account/consolidation-preparations/[a-fA-F0-9-]{36}/recover-device")
                )
        )
        return requestJson(session, path, method = method, body = body?.toString())
    }

    internal suspend fun offlineSourceDetails(session: AuthSession, itemId: String): JSONObject =
        requestJson(session, "/api/playback/items/${android.net.Uri.encode(itemId)}/source")

    internal suspend fun offlineAccountTransferReceipt(
        session: AuthSession,
        operationId: String,
    ): JSONObject =
        requestJson(
            session,
            "/api/account/consolidation-preparations/${android.net.Uri.encode(operationId)}/receipt",
        )

    internal suspend fun offlineBinaryRequest(
        session: AuthSession,
        path: String,
        headers: Map<String, String>,
        receive: suspend (Response) -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            require(
                path.startsWith("/api/offline/assets/") ||
                    path.startsWith("/api/offline/items/") ||
                    path.startsWith("/api/catalog/items/") ||
                    path.startsWith("/api/playback/items/")
            )
            val request =
                Request.Builder()
                    .url(session.serverUrl + path)
                    .header("Authorization", "Bearer ${session.token}")
                    .header(AUTH_FLOW_HEADER, AUTH_FLOW_VERSION)
                    .apply { headers.forEach { (key, value) -> header(key, value) } }
                    .get()
                    .build()
            val call =
                com.zenstream.zenstreammobile.offline
                    .transferClient(
                        httpClient,
                        kotlin.coroutines.coroutineContext[
                                com.zenstream.zenstreammobile.offline.TransferNetwork]
                            ?.network,
                    )
                    .newCall(request)
            // A child job closes the socket immediately on cancellation, including while a
            // blocking execute/body read is waiting. The queue mutex can then be handed off.
            val lifetime = Job(currentCoroutineContext()[Job])
            lifetime.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful && response.code != 416) {
                        throw CatalogException(
                            response.code,
                            "Download authorization needs recovery.",
                        )
                    }
                    receive(response)
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                throw error
            } finally {
                lifetime.complete()
            }
        }

    private suspend fun requestJson(
        session: AuthSession,
        path: String,
        query: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: String? = null,
        requestTimeoutMillis: Long? = null,
        additionalQueryParameters: List<Pair<String, String>> = emptyList(),
    ): JSONObject =
        requestJson(
            session.serverUrl,
            path,
            query,
            session.token,
            method,
            body,
            requestTimeoutMillis,
            additionalQueryParameters,
        )

    private suspend fun requestJson(
        server: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        token: String?,
        method: String = "GET",
        body: String? = null,
        requestTimeoutMillis: Long? = null,
        additionalQueryParameters: List<Pair<String, String>> = emptyList(),
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        val urlBuilder = "$server$path".toHttpUrl().newBuilder()
        query.forEach { (key, value) -> urlBuilder.addQueryParameter(key, value) }
        additionalQueryParameters.forEach { (key, value) ->
            urlBuilder.addQueryParameter(key, value)
        }
        val request =
            Request.Builder()
                .url(urlBuilder.build())
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header(AUTH_FLOW_HEADER, AUTH_FLOW_VERSION)
                .apply {
                    token?.takeIf(String::isNotBlank)?.let { header("Authorization", "Bearer $it") }
                }
                .method(
                    method,
                    if (method == "GET") null else (body ?: "{}").toRequestBody(JSON_MEDIA_TYPE),
                )
                .build()
        val call =
            com.zenstream.zenstreammobile.offline
                .transferClient(
                    httpClient,
                    continuation.context[com.zenstream.zenstreammobile.offline.TransferNetwork]
                        ?.network,
                )
                .newCall(request)
        requestTimeoutMillis?.let {
            call.timeout().timeout(it, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!continuation.isActive) return
                        if (!it.isSuccessful) {
                            continuation.resumeWithException(
                                CatalogException(
                                    it.code,
                                    "ZenStream request failed with ${it.code}",
                                    serverCode = requestErrorCode(path, it),
                                )
                            )
                            return
                        }
                        runCatching {
                                val text = it.body.string()
                                JSONObject(if (path == LOGIN_PATH) text else text.ifBlank { "{}" })
                            }
                            .onSuccess(continuation::resume)
                            .onFailure { error ->
                                val failure =
                                    if (
                                        path == LOGIN_PATH &&
                                            error is Exception &&
                                            error !is CancellationException
                                    ) {
                                        authenticationException(
                                            AuthenticationStep.LOGIN,
                                            error,
                                            receivedStatusCode = it.code,
                                        )
                                    } else {
                                        error
                                    }
                                continuation.resumeWithException(failure)
                            }
                    }
                }
            }
        )
    }

    private fun requestErrorCode(path: String, response: Response): String? {
        return when {
            path == LOGIN_PATH && response.code == 401 ->
                runCatching {
                        val detail = JSONObject(response.peekBody(4096).string()).opt("detail")
                        INVALID_CREDENTIALS_CODE.takeIf { detail == "Invalid credentials." }
                    }
                    .getOrNull()
            path.endsWith("/negotiate") ->
                runCatching {
                        JSONObject(response.peekBody(4096).string())
                            .optJSONObject("detail")
                            ?.optString("code")
                    }
                    .getOrNull()
            else -> null
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val ITEM_FIELDS =
            "Overview,Genres,CommunityRating,ProductionYear,PremiereDate,People,Studios,Chapters"
        private const val ITEM_IMAGE_TYPES = "Primary,Backdrop,Logo,Banner"
        internal const val HOME_REQUEST_TIMEOUT_MILLIS = 30_000L
        private const val PLAYBACK_READY_TIMEOUT_MILLIS = 15_000L
        private const val PLAYBACK_READY_INTERVAL_MILLIS = 350L
        private const val PLAYBACK_TAG = "ZenStreamPlayback"

        fun authorizationHeader(token: String) = "Bearer $token"
    }
}

private fun redactPlaybackUrl(value: String): String =
    value.replace(Regex("(?i)([?&]access=)[^&\\s\\\"']+"), "$1<redacted>")

private fun JSONObject.optInstantMillis(key: String): Long? =
    optString(key)
        .takeIf { it.isNotBlank() }
        ?.let { value -> runCatching { Instant.parse(value).toEpochMilli() }.getOrNull() }

internal fun resolveEpisodeNeighbors(
    item: MediaItem,
    seasons: List<MediaItem>,
    episodesForSeason: (MediaItem) -> List<MediaItem>,
): EpisodeNeighbors {
    val seasonNumber = item.parentIndexNumber ?: return EpisodeNeighbors()
    val episodeNumber = item.indexNumber ?: return EpisodeNeighbors()
    if (item.type != "Episode" || item.seriesId.isNullOrBlank()) return EpisodeNeighbors()
    val orderedSeasons = seasons.filter { it.indexNumber != null }.sortedBy { it.indexNumber }
    val currentSeason =
        orderedSeasons.firstOrNull { it.indexNumber == seasonNumber } ?: return EpisodeNeighbors()
    val currentEpisodes = episodesForSeason(currentSeason)
    val previousInSeason =
        currentEpisodes
            .filter { (it.indexNumber ?: Int.MIN_VALUE) < episodeNumber }
            .maxByOrNull { it.indexNumber ?: Int.MIN_VALUE }
    val nextInSeason =
        currentEpisodes
            .filter { (it.indexNumber ?: Int.MAX_VALUE) > episodeNumber }
            .minByOrNull { it.indexNumber ?: Int.MAX_VALUE }
    val currentSeasonPosition = orderedSeasons.indexOf(currentSeason)
    val previous =
        previousInSeason
            ?: orderedSeasons
                .take(currentSeasonPosition)
                .lastOrNull()
                ?.let(episodesForSeason)
                ?.maxByOrNull { it.indexNumber ?: Int.MIN_VALUE }
    val next =
        nextInSeason
            ?: orderedSeasons
                .drop(currentSeasonPosition + 1)
                .firstOrNull()
                ?.let(episodesForSeason)
                ?.minByOrNull { it.indexNumber ?: Int.MAX_VALUE }
    return EpisodeNeighbors(previous, next)
}

private fun catalogSort(value: LibrarySortBy): String = value.apiValue

private fun musicCatalogSort(value: LibrarySortBy): String =
    when (value) {
        LibrarySortBy.Year -> "year"
        LibrarySortBy.Added -> "added"
        LibrarySortBy.Title -> "title"
        else -> "title"
    }

internal fun musicAlbumsQuery(
    libraryId: String?,
    page: Int,
    pageSize: Int,
    sort: LibrarySort,
): Map<String, String> = buildMap {
    libraryId?.takeIf(String::isNotBlank)?.let { put("libraryId", it) }
    put("page", page.coerceAtLeast(1).toString())
    put("pageSize", pageSize.coerceIn(1, 100).toString())
    put("sortBy", musicCatalogSort(sort.sortBy))
    put("sortOrder", sort.sortOrder.apiValue.lowercase())
}

private fun parseCatalogFilterOptions(payload: JSONObject): CatalogFilterOptions? {
    val options = payload.optJSONObject("filterOptions") ?: return null
    fun strings(key: String): List<String> =
        options
            .optJSONArray(key)
            ?.let { values ->
                List(values.length()) { index -> values.optString(index).trim() }
                    .filter(String::isNotBlank)
                    .distinct()
            }
            .orEmpty()
    return CatalogFilterOptions(
        genres = strings("genres"),
        officialRatings = strings("officialRatings"),
        artists = strings("artists"),
        albumArtists = strings("albumArtists"),
        albumTypes = strings("albumTypes"),
    )
}

internal fun encodePathSegment(value: String): String = buildString {
    value.toByteArray(Charsets.UTF_8).forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val character = unsigned.toChar()
        if (
            character in 'a'..'z' ||
                character in 'A'..'Z' ||
                character in '0'..'9' ||
                character == '-' ||
                character == '_' ||
                character == '.' ||
                character == '!' ||
                character == '~' ||
                character == '*' ||
                character == '\'' ||
                character == '(' ||
                character == ')'
        ) {
            append(character)
        } else {
            append('%')
            append("0123456789ABCDEF"[unsigned ushr 4])
            append("0123456789ABCDEF"[unsigned and 0x0f])
        }
    }
}

internal fun musicAlbumPath(albumId: String): String =
    "/api/catalog/music/albums/${encodePathSegment(albumId)}"

internal fun musicArtistPath(artistId: String): String =
    "/api/catalog/music/artists/${encodePathSegment(artistId)}"

internal fun musicArtistTracksPath(artistId: String): String = "${musicArtistPath(artistId)}/tracks"

internal fun audioLyricsPath(itemId: String): String =
    "/api/playback/items/${encodePathSegment(itemId)}/lyrics?fallback=netease"

internal fun audioPlayStartPath(itemId: String): String =
    "/api/catalog/items/${encodePathSegment(itemId)}/play-start"

internal fun catalogProgressPath(itemId: String): String =
    "/api/catalog/items/${encodePathSegment(itemId)}/progress"

private fun itemTypes(collectionType: String?, newlyAdded: Boolean = false): String {
    if (newlyAdded && collectionType == "tvshows") return "Episode"
    return when (collectionType) {
        "tvshows" -> "Series"
        "movies" -> "Movie"
        "boxsets" -> "BoxSet"
        else -> "Series,Movie"
    }
}

private fun jsonArray(root: JSONObject, key: String): List<JSONObject> =
    root
        .optJSONArray(key)
        ?.let { array ->
            List(array.length()) { array.optJSONObject(it) ?: JSONObject() }
        }
        .orEmpty()

internal fun parseLibraries(root: JSONObject): List<Library> =
    jsonArray(root, "libraries").mapNotNull { item ->
        val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val type = item.optString("type")
        val collectionType =
            when (type) {
                "tv_series" -> "tvshows"
                "movies" -> "movies"
                "collection" -> "boxsets"
                "music" -> "music"
                else -> null
            }
        if (collectionType == null) return@mapNotNull null
        Library(
            id = id,
            name = item.optString("name").ifBlank { "Library" },
            collectionType = collectionType,
            supportsLastAdded = item.optBoolean("supportsLastAdded", type != "movies"),
        )
    }

internal fun parseNotificationPage(root: JSONObject): NotificationPage {
    val items =
        jsonArray(root, "items").mapNotNull { item ->
            val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val thumbnail = item.optJSONObject("thumbnail")
            NotificationItem(
                id = id,
                kind = item.optString("kind"),
                title = item.optString("title").ifBlank { "ZenStream" },
                subtitle = item.optNullableString("subtitle"),
                itemId = item.optNullableString("itemId"),
                seriesId = item.optNullableString("seriesId"),
                artistId = item.optNullableString("artistId"),
                seasonNumber = item.optIntOrNull("seasonNumber"),
                episodeNumber = item.optIntOrNull("episodeNumber"),
                createdAt = item.optString("createdAt"),
                readAt = item.optNullableString("readAt"),
                navigationTarget = item.optNullableString("navigationTarget"),
                thumbnailUrl = thumbnail?.optNullableString("url"),
                thumbnailBlurHash = thumbnail?.optNullableString("blurHash"),
            )
        }
    return NotificationPage(
        items = items,
        unreadCount = root.optInt("unreadCount", 0).coerceAtLeast(0),
        nextCursor = root.optNullableString("nextCursor"),
    )
}

internal fun parseAudioLyrics(value: Any?): AudioLyrics? {
    val root = value as? JSONObject ?: return null
    val lines =
        root
            .optJSONArray("lines")
            ?.let { values ->
                List(values.length()) { index ->
                        val line = values.optJSONObject(index) ?: return@List null
                        val text = line.optString("text").trim()
                        if (text.isBlank()) return@List null
                        LyricLine(
                            text = text,
                            startSeconds = line.optDoubleOrNull("startSeconds")?.coerceAtLeast(0.0),
                            endSeconds = line.optDoubleOrNull("endSeconds")?.coerceAtLeast(0.0),
                        )
                    }
                    .filterNotNull()
            }
            .orEmpty()
    if (lines.isEmpty()) return null
    return AudioLyrics(
        source =
            when (val source = root.optString("source")) {
                "embedded",
                "netease" -> source
                else -> "sidecar"
            },
        timed = root.optBoolean("timed", false),
        language = root.optString("language").ifBlank { null },
        lines = lines,
    )
}

internal fun parseCalendarResponse(root: JSONObject): CalendarResponse {
    val events =
        jsonArray(root, "events")
            .mapNotNull { event ->
                val id = event.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                CalendarEvent(
                    id = id,
                    provider = event.optString("provider"),
                    libraryId = event.optString("libraryId"),
                    libraryName = event.optString("libraryName"),
                    kind = event.optString("kind"),
                    releaseType = event.optString("releaseType"),
                    eventAt = event.optString("eventAt"),
                    eventDate = event.optString("eventDate"),
                    allDay = event.optBoolean("allDay", false),
                    seasonNumber = event.optIntOrNull("seasonNumber"),
                    episodeNumber = event.optIntOrNull("episodeNumber"),
                    hasFile = event.optBoolean("hasFile", false),
                    monitored = event.optBoolean("monitored", false),
                    state = event.optString("state").ifBlank { "future" },
                    title = event.optNullableString("title"),
                    seriesTitle = event.optNullableString("seriesTitle"),
                    catalogItemId = event.optNullableString("catalogItemId"),
                    catalogSeriesId = event.optNullableString("catalogSeriesId"),
                    metadataStatus = event.optString("metadataStatus").ifBlank { "future" },
                    following = event.optBoolean("following", false),
                    followAvailable = event.optBoolean("followAvailable", false),
                )
            }
            .distinctBy { it.id }
    return CalendarResponse(
        start = root.optString("start"),
        end = root.optString("end"),
        events = events,
    )
}

internal fun catalogItems(root: JSONObject, key: String = "items"): List<MediaItem> =
    jsonArray(root, key).map(::catalogMediaItem).distinctBy { it.id }

private fun parsePlaylistSummary(payload: JSONObject): PlaylistSummary =
    PlaylistSummary(
        id = payload.optString("id"),
        name = payload.optString("name"),
        description = payload.optNullableString("description"),
        isPrivate = payload.optBoolean("isPrivate", true),
        shareToken = payload.optNullableString("shareToken"),
        itemCount = payload.optInt("itemCount"),
        artworkItems = jsonArray(payload, "artworkItems").map(::catalogMediaItem),
        createdAt = payload.optString("createdAt"),
        updatedAt = payload.optString("updatedAt"),
        isOwner = payload.optBoolean("isOwner", true),
        isMember = if (payload.has("isMember")) payload.optBoolean("isMember") else null,
    )

internal fun parsePlaylist(payload: JSONObject): PlaylistData {
    val summary = parsePlaylistSummary(payload)
    val entries =
        jsonArray(payload, "items").mapNotNull { entry ->
            val item = entry.optJSONObject("item") ?: return@mapNotNull null
            PlaylistEntry(
                entryId = entry.optString("entryId"),
                position = entry.optInt("position"),
                addedAt = entry.optString("addedAt"),
                item = catalogMediaItem(item),
            )
        }
    return PlaylistData(
        summary = summary,
        items = entries,
        page = if (payload.has("page")) payload.optInt("page") else null,
        pageSize = if (payload.has("pageSize")) payload.optInt("pageSize") else null,
        hasMore = payload.optBoolean("hasMore"),
    )
}

internal fun parseDetailData(payload: JSONObject): DetailData {
    val item = catalogMediaItem(payload.getJSONObject("item"))
    val children = catalogItems(payload, "seasons")
    val seasons = children.filterNot { it.type == "Episode" }
    val directEpisodes = children.filter { it.type == "Episode" }
    val episodes = catalogItems(payload, "episodes")
    return DetailData(
        item = item,
        playbackSourcePending = payload.optBoolean("playbackSourcePending"),
        playbackSource =
            payload
                .optJSONObject("playbackSource")
                ?.takeIf { it.optString("id").isNotBlank() && it.optJSONArray("streams") != null }
                ?.let(::parseMediaSource),
        parentSeries = payload.optJSONObject("backgroundItem")?.let(::catalogMediaItem),
        seasons = seasons,
        episodes =
            if (seasons.isEmpty()) (episodes + directEpisodes).distinctBy { it.id } else episodes,
        collectionItems = catalogItems(payload, "collectionItems"),
        similar = catalogItems(payload, "similar"),
        selectedSeasonId =
            payload
                .optString("selectedSeasonId")
                .ifBlank { null }
                ?.takeUnless { id -> directEpisodes.any { it.id == id } },
    )
}

internal fun selectRandomFeaturedItems(
    items: List<MediaItem>,
    random: Random = Random.Default,
): List<MediaItem> =
    items
        .filter { it.backdropImageTags.isNotEmpty() }
        .shuffled(random)
        .take(HOME_FEATURED_ITEM_LIMIT)

internal fun homeSectionPath(
    section: String,
    limit: Int? = null,
    encode: (String) -> String = android.net.Uri::encode,
): String = buildString {
    append("/api/catalog/home?section=")
    append(encode(section))
    if (limit != null) append("&limit=").append(limit)
}

internal fun parseHomeData(payload: JSONObject): HomeData {
    val globalRows =
        listOfNotNull(
            catalogItems(payload, "continueWatching")
                .takeIf { it.isNotEmpty() }
                ?.let { MediaRow(RowTitle.ContinueWatching, items = it, wide = true) },
            catalogItems(payload, "nextUp")
                .takeIf { it.isNotEmpty() }
                ?.let { MediaRow(RowTitle.NextUp, items = it, wide = true) },
            catalogItems(payload, "recommendations")
                .takeIf { it.isNotEmpty() }
                ?.let { MediaRow(RowTitle.Recommendations, items = it) },
        )
    val libraryRows =
        jsonArray(payload, "libraryRows").mapNotNull { row ->
            val title =
                when (row.optString("titleKey")) {
                    "newlyAddedOn" -> RowTitle.NewlyAdded
                    "topRated" -> RowTitle.TopRated
                    else -> return@mapNotNull null
                }
            val items = catalogItems(row)
            val libraryName =
                row.optString("libraryName").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            items
                .takeIf { it.isNotEmpty() }
                ?.let {
                    MediaRow(
                        title,
                        libraryName,
                        it,
                        stackEpisodes = row.optBoolean("stackEpisodes", false),
                        variant = rowVariant(row),
                        libraryId = row.optString("libraryId").takeIf { id -> id.isNotBlank() },
                    )
                }
        }
    return HomeData(
        featured = selectRandomFeaturedItems(catalogItems(payload, "latestItems")),
        rows = orderedHomeRows(globalRows + parseDerivedHomeData(payload).rows() + libraryRows),
    )
}

internal fun parseHomeLibraryData(payload: JSONObject, library: Library): LibraryData {
    fun belongsToLibrary(row: JSONObject): Boolean {
        val id = row.optString("libraryId")
        val name = row.optString("libraryName")
        return (id.isBlank() && name.isBlank()) || id == library.id || name == library.name
    }
    val canonicalRows =
        jsonArray(payload, "libraryRows")
            .filter(::belongsToLibrary)
            .mapNotNull { row ->
                val title =
                    when (row.optString("titleKey")) {
                        "newlyAddedOn" -> RowTitle.NewlyAdded
                        "topRated" -> RowTitle.TopRated
                        else -> return@mapNotNull null
                    }
                catalogItems(row)
                    .takeIf { it.isNotEmpty() }
                    ?.let {
                        MediaRow(
                            title,
                            library.name,
                            it,
                            stackEpisodes = row.optBoolean("stackEpisodes", false),
                            variant = rowVariant(row),
                            libraryId = library.id,
                        )
                    }
            }
            .sortedBy { if (it.title == RowTitle.NewlyAdded) 0 else 1 }
    if (canonicalRows.isNotEmpty()) return LibraryData(library, canonicalRows)

    val legacyRow =
        jsonArray(payload, "newlyAdded").firstOrNull(::belongsToLibrary)
            ?: return LibraryData(library, emptyList())
    val items = catalogItems(legacyRow)
    return LibraryData(
        library,
        items
            .takeIf { it.isNotEmpty() }
            ?.let {
                listOf(
                    MediaRow(
                        RowTitle.NewlyAdded,
                        library.name,
                        it,
                        stackEpisodes = legacyRow.optBoolean("stackEpisodes", false),
                        variant = rowVariant(legacyRow),
                        libraryId = library.id,
                    )
                )
            }
            .orEmpty(),
    )
}

internal fun parseDerivedHomeData(payload: JSONObject): DerivedHomeData =
    DerivedHomeData(
        myList = catalogItems(payload, "myList"),
        favoriteMusic = catalogItems(payload, "favoriteMusic"),
        recentlyPlayed = catalogItems(payload, "recentlyPlayed"),
        genreRows =
            jsonArray(payload, "genreRows").mapNotNull { row ->
                val genre =
                    row.optString("genre").trim().takeIf { it.isNotEmpty() }
                        ?: return@mapNotNull null
                val items = catalogItems(row)
                items
                    .takeIf { it.isNotEmpty() }
                    ?.let {
                        MediaRow(
                            RowTitle.Genre,
                            items = it,
                            label = genre,
                            key = "genre:${genre.lowercase()}",
                            variant = rowVariant(row),
                        )
                    }
            },
    )

private fun rowVariant(row: JSONObject): RowVariant =
    if (row.optString("variant").equals("square", ignoreCase = true)) {
        RowVariant.Square
    } else {
        RowVariant.Poster
    }

internal fun catalogMediaItem(item: JSONObject): MediaItem {
    val metadata = item.optJSONObject("metadata") ?: JSONObject()
    val state = item.optJSONObject("userState") ?: JSONObject()
    val images = metadata.optJSONObject("images") ?: JSONObject()
    fun image(category: String) = images.optJSONObject(category)?.optNullableString("url")
    fun imageBlurHash(category: String) =
        images.optJSONObject(category)?.optNullableString("blurHash")
    val type =
        when (item.optString("type")) {
            "movie" -> "Movie"
            "series" -> "Series"
            "season" -> "Season"
            "episode" -> "Episode"
            "collection" -> "BoxSet"
            CATALOG_ARTIST -> "MusicArtist"
            "release" -> "MusicAlbum"
            "track" -> "Audio"
            else -> item.optString("type")
        }
    val credits = metadata.optJSONObject("credits")
    val people =
        listOf("cast", "crew").flatMap { creditType ->
            val array = credits?.optJSONArray(creditType) ?: return@flatMap emptyList()
            List(array.length()) { index ->
                    val person = array.optJSONObject(index) ?: JSONObject()
                    val image = person.optJSONObject("image")
                    MediaPerson(
                        name = person.optString("name"),
                        role =
                            if (creditType == "cast") {
                                person.optNullableString("character")
                            } else {
                                person.optNullableString("job")
                            },
                        type = person.optNullableString("department"),
                        primaryImageTag = image?.optNullableString("url"),
                        id = person.optNullableString("id"),
                        creditType = creditType,
                        imageBlurHash = image?.optNullableString("blurHash"),
                    )
                }
                .filter { it.name.isNotBlank() }
        }
    val genres = metadata.optJSONArray("genres") ?: metadata.optJSONArray("tags")
    val studios =
        metadata
            .optJSONArray("studios")
            ?.let { array ->
                List(array.length()) { index ->
                        when (val value = array.opt(index)) {
                            is JSONObject -> value.optString("name")
                            else -> value?.toString().orEmpty()
                        }
                    }
                    .filter(String::isNotBlank)
            }
            .orEmpty()
    fun parseArtistCredits(array: JSONArray?): List<ArtistCredit> =
        array
            ?.let { values ->
                List(values.length()) { index ->
                        when (val value = values.opt(index)) {
                            is JSONObject -> {
                                val name =
                                    value.optString("name").ifBlank { value.optString("Name") }
                                ArtistCredit(
                                    id =
                                        value
                                            .optString("id")
                                            .ifBlank { value.optString("Id") }
                                            .ifBlank { null },
                                    name = name,
                                    joinPhrase =
                                        if (value.has("joinPhrase")) value.optString("joinPhrase")
                                        else if (value.has("JoinPhrase"))
                                            value.optString("JoinPhrase")
                                        else null,
                                )
                            }
                            else -> ArtistCredit(name = value?.toString().orEmpty())
                        }
                    }
                    .filter { it.name.isNotBlank() }
            }
            .orEmpty()
    fun names(array: JSONArray?): List<String> =
        parseArtistCredits(array).map { it.name }.filter(String::isNotBlank)
    val metadataArtists = parseArtistCredits(metadata.optJSONArray("artists"))
    val metadataContributingArtists =
        parseArtistCredits(metadata.optJSONArray("contributingArtists"))
    val explicitArtistCredits =
        parseArtistCredits(
            item.optJSONArray("artistCredits") ?: metadata.optJSONArray("artistCredits")
        )
    val artistCredits =
        if (explicitArtistCredits.isNotEmpty()) {
            normalizeArtistCredits(explicitArtistCredits)
        } else {
            normalizeArtistCredits(metadataArtists, metadataContributingArtists)
        }
    val audioArtists =
        if (metadataArtists.isNotEmpty()) names(metadata.optJSONArray("artists"))
        else names(metadata.optJSONArray("contributingArtists"))
    val releaseDate =
        item
            .optString("releaseDate")
            .ifBlank {
                metadata.optString("date").ifBlank { metadata.optString("releaseDate") }
            }
            .ifBlank { null }
    val durationSeconds =
        item.optDoubleOrNull(DURATION_SECONDS_FIELD)
            ?: metadata.optDoubleOrNull(DURATION_SECONDS_FIELD)
            ?: state.optDoubleOrNull(DURATION_SECONDS_FIELD)
    val albumId =
        item.optString("albumId").ifBlank { metadata.optString("albumId") }.ifBlank { null }
    val artistId =
        item.optString("artistId").ifBlank { metadata.optString("artistId") }.ifBlank { null }
    val albumArtist = metadata.optString("albumArtist").ifBlank { null }
    val albumType = metadata.optString("albumType").ifBlank { null }
    val albumSecondaryTypes = names(metadata.optJSONArray("albumSecondaryTypes"))
    return MediaItem(
        id = item.optString("id"),
        name =
            metadata.optString("title").ifBlank { item.optString("name").ifBlank { "Untitled" } },
        type = type,
        albumId = albumId,
        artistId = artistId,
        album = metadata.optString("album").ifBlank { null },
        albumArtist = albumArtist,
        albumType = albumType,
        albumSecondaryTypes = albumSecondaryTypes,
        artists = audioArtists,
        contributingArtists = names(metadata.optJSONArray("contributingArtists")),
        artistCredits = artistCredits,
        label = metadata.optString("label").ifBlank { null },
        tags =
            (metadata.optJSONArray("tags") ?: metadata.optJSONArray("genres"))
                ?.let { array ->
                    List(array.length()) { array.optString(it) }.filter(String::isNotBlank)
                }
                .orEmpty(),
        releaseDate = releaseDate,
        show = metadata.optString("show").ifBlank { null },
        discNumber = item.optIntOrNull("discNumber") ?: metadata.optIntOrNull("discNumber"),
        trackNumber = item.optIntOrNull("trackNumber") ?: metadata.optIntOrNull("trackNumber"),
        durationSeconds = durationSeconds,
        playCount = state.optIntOrNull("playCount"),
        lastPlayedAt = state.optString("lastPlayedAt").ifBlank { null },
        dateCreated = item.optString("dateAdded").ifBlank { null },
        seriesName = item.optString("seriesName").ifBlank { null },
        seriesId = item.optString("seriesId").ifBlank { null },
        seasonId = item.optString("seasonId").ifBlank { null },
        parentId = item.optString("parentId").ifBlank { null },
        libraryId = item.optString("libraryId").ifBlank { null },
        lastAddedAt = item.optString("lastAddedAt").ifBlank { null },
        parentIndexNumber = item.optIntOrNull("seasonNumber"),
        indexNumber =
            if (type == "Season") item.optIntOrNull("seasonNumber")
            else item.optIntOrNull("episodeNumber"),
        overview =
            metadata.optString("overview").ifBlank {
                metadata.optString("description").ifBlank { null }
            },
        premiereDate = releaseDate,
        productionYear =
            metadata.optString("year").take(4).takeIf { it.length == 4 }?.toIntOrNull()
                ?: releaseDate?.take(4)?.takeIf { it.length == 4 }?.toIntOrNull(),
        collectionYearRange = item.optString("collectionYearRange").ifBlank { null },
        officialRating =
            metadata
                .optString("officialRating")
                .ifBlank { metadata.optString("certification") }
                .ifBlank { null },
        communityRating = metadata.optDoubleOrNull("communityRating"),
        genres =
            genres
                ?.let { array ->
                    List(array.length()) { array.optString(it) }.filter(String::isNotBlank)
                }
                .orEmpty(),
        studios = studios,
        people = people,
        recursiveItemCount =
            item.optIntOrNull("recursiveItemCount")
                ?: item.optIntOrNull("childCount")
                ?: metadata.optIntOrNull("recursiveItemCount")
                ?: metadata.optIntOrNull("childCount"),
        runtimeTicks =
            durationSeconds?.let { (it * 10_000_000.0).toLong() }
                ?: metadata.optDoubleOrNull("runtimeMinutes")?.let {
                    (it * 60.0 * 10_000_000.0).toLong()
                },
        imageTags =
            buildMap {
                image("Primary")?.let { put("Primary", it) }
                image("Logo")?.let { put("Logo", it) }
                image("Banner")?.let { put("Banner", it) }
            },
        imageBlurHashes =
            buildMap {
                imageBlurHash("Primary")?.let { put("Primary", it) }
                imageBlurHash("Backdrop")?.let { put("Backdrop", it) }
                imageBlurHash("Banner")?.let { put("Banner", it) }
            },
        backdropImageTags = image("Backdrop")?.let(::listOf).orEmpty(),
        seriesPrimaryImageTag =
            item.optJSONObject("seriesPrimaryImage")?.optString("url")?.takeIf { it.isNotBlank() },
        seriesPrimaryImageBlurHash =
            item.optJSONObject("seriesPrimaryImage")?.optString("blurHash")?.takeIf {
                it.isNotBlank()
            },
        played = state.optBoolean("played", false),
        favorite = state.optBoolean("favorite", false),
        following =
            if (type == "Movie" || type == "Series" || type == "Episode" || type == "MusicArtist") {
                state.optBoolean("following", false)
            } else null,
        unplayedItemCount = state.optIntOrNull("unplayedItemCount"),
        playedPercentage = state.optDoubleOrNull("playedPercentage"),
        playbackPositionTicks =
            state.optDoubleOrNull("positionSeconds")?.let { (it * 10_000_000.0).toLong() },
    )
}

internal fun selectInitialSeason(
    item: MediaItem,
    seasons: List<MediaItem>,
    requestedSeasonId: String? = null,
): MediaItem? =
    requestedSeasonId?.let { id -> seasons.find { it.id == id } }
        ?: item.seasonId?.let { id -> seasons.find { it.id == id } }
        ?: seasons.find { it.indexNumber == 1 }
        ?: seasons.firstOrNull()

class CatalogException(val statusCode: Int, message: String, val serverCode: String? = null) :
    Exception(message)

internal val Throwable.catalogStatusCode: Int?
    get() = if (this is CatalogException) statusCode else null

private fun items(json: JSONObject): List<JSONObject> {
    val array = json.optJSONArray("Items") ?: return emptyList()
    return List(array.length()) { array.optJSONObject(it) ?: JSONObject() }
}

internal fun subtitleWebVttQuery(
    session: AuthSession,
    itemId: String,
    sourceId: String?,
): Map<String, String> = buildMap {
    put("sourceId", sourceId ?: itemId)
    put("format", "vtt")
    put("addVttTimeMap", "false")
    put("copyTimestamps", "false")
    // Keep cue timestamps on the item's absolute media timeline. The player
    // applies the playback source origin exactly once when selecting cues.
    put("startPositionTicks", "0")
    // The web client adds this ticket to subtitle requests. Without it the
    // gateway's upstream subtitle request can fail even though playback works.
    session.resourceTicket?.let { put("access", it) }
}

internal fun parseMediaSource(source: JSONObject): MediaSource {
    val streams =
        source.optJSONArray("streams")?.let { array ->
            List(array.length()) { index ->
                    val stream = array.optJSONObject(index) ?: JSONObject()
                    val codecType = stream.optString("codec_type").lowercase()
                    val type =
                        when (codecType) {
                            "video" -> "Video"
                            "audio" -> "Audio"
                            "subtitle" -> "Subtitle"
                            else -> stream.optString("type")
                        }
                    val tags = stream.optJSONObject("tags")
                    val disposition = stream.optJSONObject("disposition")
                    MediaStream(
                        index = stream.optInt("index", -1),
                        type = type,
                        displayTitle =
                            stream
                                .optString("displayTitle")
                                .ifBlank { tags?.optString("title").orEmpty() }
                                .ifBlank { null },
                        language =
                            stream
                                .optString("language")
                                .ifBlank { tags?.optString("language").orEmpty() }
                                .ifBlank { null },
                        isDefault =
                            stream.optBoolean("isDefault") ||
                                (disposition?.optInt("default", 0) ?: 0) == 1,
                        isLyrics =
                            stream.optString("kind") == "lyrics" ||
                                tags?.optString("handler_name") == "Lyrics" ||
                                tags?.optString("title") == "Lyrics",
                        codec = stream.optString("codec_name").ifBlank { null },
                        colorTransfer = stream.optString("color_transfer").ifBlank { null },
                        profile = stream.optString("profile").ifBlank { null },
                        pixelFormat = stream.optString("pix_fmt").ifBlank { null },
                        isAttachedPicture = disposition?.optInt("attached_pic", 0) == 1,
                        width = stream.optIntOrNull("width"),
                        height = stream.optIntOrNull("height"),
                        channels = stream.optIntOrNull("channels"),
                        bitrate = stream.optIntOrNull("bit_rate") ?: stream.optIntOrNull("bitrate"),
                        sampleRate =
                            stream.optIntOrNull("sample_rate") ?: stream.optIntOrNull("sampleRate"),
                    )
                }
                .filter { it.index >= 0 }
        } ?: emptyList()
    return MediaSource(
        id = source.optString("id").ifBlank { null },
        url = source.optString("url").ifBlank { null },
        mediaStreams = streams,
        durationSeconds = source.optDoubleOrNull(DURATION_SECONDS_FIELD),
        container = source.optString("container").ifBlank { null },
        transcodingContainer = source.optString("transcodingContainer").ifBlank { null },
        bitrate = source.optIntOrNull("bitrate"),
    )
}

private fun parseBazarrStatus(value: JSONObject): BazarrStatus {
    val episode = value.optJSONObject("episode")
    val movie = value.optJSONObject("movie")

    fun parseSubtitles(owner: JSONObject?): List<BazarrSubtitleSummary> =
        owner
            ?.optJSONArray("subtitles")
            ?.let { array ->
                List(array.length()) { index -> array.optJSONObject(index) ?: JSONObject() }
                    .map { subtitle ->
                        BazarrSubtitleSummary(
                            language = subtitle.optNullableString("language"),
                            name = subtitle.optNullableString("name"),
                            provider = subtitle.optNullableString("provider"),
                            hearingImpaired = subtitle.optBoolean("hearingImpaired"),
                            forced = subtitle.optBoolean("forced"),
                            format = subtitle.optNullableString("format"),
                        )
                    }
            }
            .orEmpty()
    val episodeSubtitles = parseSubtitles(episode)
    val movieSubtitles = parseSubtitles(movie)
    return BazarrStatus(
        state = value.optString("state").ifBlank { "unknown" },
        relativePath = value.optNullableString("relativePath"),
        hasLocalSubtitle = value.optBoolean("hasLocalSubtitle"),
        message = value.optNullableString("message"),
        subtitles = episodeSubtitles.ifEmpty { movieSubtitles },
        episode =
            episode?.let {
                BazarrEpisodeStatus(
                    seriesId = it.optIntOrNull("seriesId"),
                    episodeId = it.optIntOrNull("episodeId"),
                    title = it.optNullableString("title"),
                    season = it.optIntOrNull("season"),
                    episode = it.optIntOrNull("episode"),
                    subtitles = episodeSubtitles,
                )
            },
        movie =
            movie?.let {
                BazarrMovieStatus(
                    movieId = it.optIntOrNull("movieId"),
                    title = it.optNullableString("title"),
                    subtitles = movieSubtitles,
                )
            },
    )
}

private fun parseBazarrSearchResult(value: JSONObject): BazarrSearchResult {
    val matches =
        value
            .optJSONArray("matches")
            ?.let { array ->
                List(array.length()) { index -> array.optJSONObject(index) ?: JSONObject() }
                    .mapNotNull { match ->
                        val matchId =
                            match.optString("matchId").takeIf { it.isNotBlank() }
                                ?: return@mapNotNull null
                        BazarrSubtitleMatch(
                            matchId = matchId,
                            name = match.optString("name").ifBlank { "Subtitle" },
                            releaseName = match.optNullableString("releaseName"),
                            provider = match.optNullableString("provider"),
                            language = match.optNullableString("language"),
                            score = match.optDoubleOrNull("score"),
                            uploader = match.optNullableString("uploader"),
                            format = match.optNullableString("format"),
                            hearingImpaired = match.optBoolean("hearingImpaired"),
                            forced = match.optBoolean("forced"),
                        )
                    }
            }
            .orEmpty()
    return BazarrSearchResult(
        state = value.optString("state").ifBlank { "no_matches" },
        matches = matches,
    )
}

internal fun withNegotiatedPlaybackUrl(source: MediaSource, url: String?): MediaSource =
    source.copy(url = url?.trim()?.takeIf(String::isNotBlank) ?: source.url)

internal fun parseTrickplayManifest(
    value: JSONObject?,
    serverUrl: String,
    requestedSourceId: String? = null,
): TrickplayManifest? {
    val response = value ?: return null
    val manifest =
        response.optJSONObject("trickplay")
            ?: response.optJSONObject("sources")?.let { sources ->
                when {
                    requestedSourceId != null -> sources.optJSONObject(requestedSourceId)
                    sources.length() == 1 -> sources.optJSONObject(sources.keys().next())
                    else -> null
                }
            }
            ?: response.takeUnless { response.has("sources") }
            ?: return null
    val sheets = manifest.optJSONArray("sheets") ?: manifest.optJSONArray("sheetList")
    val parsedSheets =
        List(sheets?.length() ?: 0) { sheets?.optJSONObject(it) }
            .mapNotNull { sheet ->
                sheet ?: return@mapNotNull null
                val index = sheet.optIntAny("index", "sheetIndex") ?: return@mapNotNull null
                val frameCount = sheet.optIntAny("frameCount", "frames") ?: return@mapNotNull null
                val rawUrl = sheet.optStringAny("url", "sheetUrl") ?: return@mapNotNull null
                val url = resolveTrickplayUrl(serverUrl, rawUrl) ?: return@mapNotNull null
                TrickplaySheet(index, frameCount, url)
            }
    return TrickplayManifest(
        state = manifest.optStringAny("state", "status")?.lowercase() ?: return null,
        sourceId =
            manifest.optStringAny("sourceId", "source_id") ?: requestedSourceId ?: return null,
        frameWidth =
            manifest.optIntAny("frameWidth", "frame_width", "width", "Width") ?: return null,
        frameHeight =
            manifest.optIntAny("frameHeight", "frame_height", "height", "Height") ?: return null,
        intervalSeconds =
            manifest.optDoubleAny("intervalSeconds", "interval_seconds")
                ?: manifest.optDoubleAny("interval", "Interval")?.div(1_000.0)
                ?: return null,
        columns = manifest.optIntAny("columns", "tileWidth", "TileWidth") ?: return null,
        rows = manifest.optIntAny("rows", "tileHeight", "TileHeight") ?: return null,
        frameCount =
            manifest.optIntAny("frameCount", "frame_count", "thumbnailCount", "ThumbnailCount")
                ?: parsedSheets.sumOf { it.frameCount },
        sheets = parsedSheets,
    )
}

private fun JSONObject.optStringAny(vararg keys: String): String? =
    keys.asSequence().map { optString(it).trim() }.firstOrNull { it.isNotBlank() }

private fun JSONObject.optIntAny(vararg keys: String): Int? =
    keys.asSequence().mapNotNull { optIntOrNull(it) }.firstOrNull()

private fun JSONObject.optDoubleAny(vararg keys: String): Double? =
    keys.asSequence().mapNotNull { optDoubleOrNull(it) }.firstOrNull()

private fun resolveTrickplayUrl(serverUrl: String, value: String): String? =
    runCatching { value.trim().toHttpUrl().toString() }.getOrNull()
        ?: runCatching { serverUrl.toHttpUrl().resolve(value.trim())?.toString() }.getOrNull()

fun playbackUrl(
    session: AuthSession,
    itemId: String,
    source: MediaSource,
    bitrate: Int = 0,
    startPositionSeconds: Double = 0.0,
): String {
    val negotiated = source.url
    if (negotiated != null) {
        val gateway = session.serverUrl.toHttpUrl()
        val resolved = gateway.resolve(negotiated)
        if (
            resolved != null &&
                resolved.scheme == gateway.scheme &&
                resolved.host == gateway.host &&
                resolved.port == gateway.port
        ) {
            return resolved.toString()
        }
    }
    error("Canonical playback response did not include a usable URL")
}

fun playbackUrlWithAccess(
    session: AuthSession,
    itemId: String,
    source: MediaSource,
    access: String,
): String =
    playbackUrl(session, itemId, source)
        .toHttpUrl()
        .newBuilder()
        .setQueryParameter("access", access)
        .build()
        .toString()

fun playbackStreamStartPositionSeconds(
    session: AuthSession,
    source: MediaSource,
    requestedStartSeconds: Double = 0.0,
    streamStartsAtRequestedPosition: Boolean = false,
): Double {
    return 0.0
}

fun playbackLocalPositionSeconds(
    absolutePositionSeconds: Double,
    streamOriginSeconds: Double,
): Double = absolutePositionSeconds.coerceAtLeast(0.0)

fun parseMediaItems(json: JSONObject): List<MediaItem> =
    items(json).mapNotNull { item ->
        val id = item.optString("Id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val userData = item.optJSONObject("UserData")
        val imageTags = buildMap {
            item.optJSONObject("ImageTags")?.keys()?.forEach { key ->
                item
                    .optJSONObject("ImageTags")
                    ?.optString(key)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { put(key, it) }
            }
        }
        val backdropTags =
            item.optJSONArray("BackdropImageTags")?.let { array ->
                List(array.length()) { array.optString(it) }.filter(String::isNotBlank)
            } ?: emptyList()
        MediaItem(
            id = id,
            name = item.optString("Name").ifBlank { "Untitled" },
            type = item.optString("Type").ifBlank { null },
            seriesName = item.optString("SeriesName").ifBlank { null },
            seriesId = item.optString("SeriesId").ifBlank { null },
            seasonId = item.optString("SeasonId").ifBlank { null },
            parentId = item.optString("ParentId").ifBlank { null },
            parentIndexNumber = item.optIntOrNull("ParentIndexNumber"),
            indexNumber = item.optIntOrNull("IndexNumber"),
            overview = item.optString("Overview").ifBlank { null },
            premiereDate = item.optString("PremiereDate").ifBlank { null },
            productionYear = item.optIntOrNull("ProductionYear"),
            collectionYearRange = item.optString("CollectionYearRange").ifBlank { null },
            officialRating = item.optString("OfficialRating").ifBlank { null },
            communityRating = item.optDoubleOrNull("CommunityRating"),
            genres = stringArray(item, "Genres"),
            studios = objectNameArray(item, "Studios"),
            people = people(item),
            recursiveItemCount =
                item.optIntOrNull("RecursiveItemCount") ?: item.optIntOrNull("ChildCount"),
            runtimeTicks = item.optLongOrNull("RunTimeTicks"),
            imageTags = imageTags,
            backdropImageTags = backdropTags,
            seriesPrimaryImageTag = item.optString("SeriesPrimaryImageTag").ifBlank { null },
            played = userData?.optBoolean("Played") ?: false,
            favorite = userData?.optBoolean("IsFavorite") ?: false,
            following =
                if (
                    item.optString("Type").equals("Movie", ignoreCase = true) ||
                        item.optString("Type").equals("Series", ignoreCase = true) ||
                        item.optString("Type").equals(CATALOG_ARTIST, ignoreCase = true)
                ) {
                    userData?.optBoolean("IsFollowing") ?: false
                } else null,
            unplayedItemCount = userData?.optIntOrNull("UnplayedItemCount"),
            playedPercentage = userData?.optDoubleOrNull("PlayedPercentage"),
            playbackPositionTicks = userData?.optLongOrNull("PlaybackPositionTicks"),
            chapters = parseChapters(item),
        )
    }

internal fun parseChapters(item: JSONObject): List<MediaChapter> =
    item.optJSONArray("Chapters")?.let { array ->
        List(array.length()) { index ->
                val chapter = array.optJSONObject(index) ?: JSONObject()
                MediaChapter(
                    startPositionTicks = chapter.optLong("StartPositionTicks", -1L),
                    name = chapter.optString("Name").ifBlank { null },
                )
            }
            .filter { it.startPositionTicks >= 0L }
            .sortedBy { it.startPositionTicks }
    } ?: emptyList()

private fun marker(type: PlaybackSegmentType, rawStart: Double, rawEnd: Double): PlaybackSegment? {
    val start = rawStart.toPlaybackSeconds()
    val end = rawEnd.toPlaybackSeconds()
    return if (start.isFinite() && end.isFinite() && end > start) {
        PlaybackSegment(type, start, end)
    } else null
}

private fun Double.toPlaybackSeconds(): Double =
    if (this > 1_000_000.0) this / 10_000_000.0 else this

private fun stringArray(item: JSONObject, key: String): List<String> =
    item.optJSONArray(key)?.let { array ->
        List(array.length()) { array.optString(it) }.filter(String::isNotBlank)
    } ?: emptyList()

private fun objectNameArray(item: JSONObject, key: String): List<String> =
    item.optJSONArray(key)?.let { array ->
        List(array.length()) { array.optJSONObject(it)?.optString("Name").orEmpty() }
            .filter(String::isNotBlank)
    } ?: emptyList()

private fun people(item: JSONObject): List<MediaPerson> =
    item.optJSONArray("People")?.let { array ->
        List(array.length()) { index ->
                val person = array.optJSONObject(index) ?: JSONObject()
                person
                    .optString("Name")
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        MediaPerson(
                            name = it,
                            role = person.optNullableString("Role"),
                            type = person.optNullableString("Type"),
                            primaryImageTag = person.optNullableString("PrimaryImageTag"),
                        )
                    }
            }
            .filterNotNull()
    } ?: emptyList()

internal fun JSONObject.optNullableString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key) else null

internal fun playbackNegotiationBody(
    capabilities: PlaybackCapabilities,
    device: JSONObject,
    options: PlaybackOptions,
): JSONObject =
    JSONObject()
        .put("playbackAccessMode", "lease-v1")
        .put("viewerTracking", "hls-v1")
        .put("viewerControl", "socket-v1")
        .put("engine", capabilities.engine)
        .put("device", device)
        .put("sourceId", options.sourceId)
        .put("requestedMode", options.requestedMode)
        .put("forceTranscoding", options.forceTranscoding)
        .put("containers", JSONArray(capabilities.containers))
        .put("videoCodecs", JSONArray(capabilities.videoCodecs))
        .put("audioCodecs", JSONArray(capabilities.audioCodecs))
        .put("maxAudioChannels", capabilities.maxAudioChannels)
        .put("maxStreamingBitrate", options.maxStreamingBitrate)
        .put("startPositionSeconds", options.startPositionSeconds)
        .put("audioStreamId", options.audioStreamId)
        .put(
            "audioStreamingProfile",
            options.audioStreamingProfile.takeUnless { it == AUDIO_LOW_BITRATE_PROFILE },
        )
        .put(
            "videoStreamingProfile",
            options.videoStreamingProfile.takeUnless { it == VIDEO_ADAPTIVE_PROFILE },
        )
        .put(
            "mobileStreamingProfile",
            options.audioStreamingProfile.takeIf { it == AUDIO_LOW_BITRATE_PROFILE }
                ?: options.videoStreamingProfile.takeIf { it == VIDEO_ADAPTIVE_PROFILE },
        )
