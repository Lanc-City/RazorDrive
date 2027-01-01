package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import java.util.Locale
import kotlin.random.Random
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Source of live Waze app-server data: driver reports and traffic jam lines. */
interface DriverReportSource {
    /** Returns the reports inside [bounds], or null when the service cannot be reached. */
    suspend fun fetchReports(bounds: AlertBounds): List<RoadAlert>?

    /**
     * Returns driver reports and live traffic jam lines inside [bounds], or null when the service
     * cannot be reached. Sources that only provide reports keep the default result.
     */
    suspend fun fetchAlertsAndTraffic(bounds: AlertBounds): AlertFeed? {
        val reports = fetchReports(bounds) ?: return null
        return AlertFeed(alerts = reports)
    }

    /**
     * Sends an anonymous thumbs-up for [alertId] to Waze through the app-server session. Returns
     * true only when Waze accepts the command. Reports without a Waze app-server id return false.
     */
    suspend fun thumbsUp(alertId: String): Boolean = false

    /**
     * Tells Waze that the report [alertId] is not there. Returns true only when Waze accepts it.
     * Reports without a Waze app-server id keep the default false result.
     */
    suspend fun notThere(alertId: String): Boolean = false

    /** Drops the anonymous session, cookies, and cached reports. */
    fun clear()
}

/**
 * Client for Waze's anonymous app-server report protocol.
 *
 * It registers one anonymous in-memory account, logs in, sends a `MapDisplayed` command for the
 * requested window, and keeps every report and traffic jam line Waze sends back during the
 * session. The session is refreshed when it has been idle, a refused session logs in again (at
 * most [MAX_REGISTRATIONS_PER_DAY] new accounts a day), and failures back off exponentially.
 * Nothing is written to disk, and [clear] drops the account, cookies, and cached reports.
 */
class WazeDriverReports(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : DriverReportSource {

    private val mutex = Mutex()
    private val cookieJar = MemoryCookieJar()
    private val reportCache = ConcurrentHashMap<String, RoadAlert>()
    private val alertNumericIds = ConcurrentHashMap<String, Long>()
    private val trafficStore = RtTrafficStore()
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .cookieJar(cookieJar)
            .build()
    }

    private val devices = listOf(
        RtDevice("Google", "Pixel 8", "15-SDK35", 1080, 2400),
        RtDevice("samsung", "SM-A546B", "15-SDK35", 1080, 2340),
        RtDevice("motorola", "moto g84", "15-SDK35", 1080, 2400),
    )

    @Volatile
    private var account: RtAccount? = null

    @Volatile
    private var session: RtSession? = null

    @Volatile
    private var generation: Int = 0

    private var sequence: Int = 1
    private var lastServerContactMillis: Long = 0L
    private var lastCenter: GeoPoint? = null
    private var handshakeSessionId: Long = -1L
    private var region: String = ""
    private var backoffUntilMillis: Long = 0L
    private var failures: Int = 0
    private var registrationDayStartSeconds: Double = 0.0
    private var registrationsToday: Int = 0

    override fun clear() {
        generation++
        account = null
        session = null
        sequence = 1
        lastServerContactMillis = 0L
        lastCenter = null
        handshakeSessionId = -1L
        region = ""
        backoffUntilMillis = 0L
        failures = 0
        registrationDayStartSeconds = 0.0
        registrationsToday = 0
        reportCache.clear()
        alertNumericIds.clear()
        trafficStore.clear()
        cookieJar.clear()
    }

    override suspend fun fetchReports(bounds: AlertBounds): List<RoadAlert>? =
        fetchAlertsAndTraffic(bounds)?.alerts

    override suspend fun fetchAlertsAndTraffic(bounds: AlertBounds): AlertFeed? {
        if (!bounds.isValid) return null
        return mutex.withLock {
            if (clock() < backoffUntilMillis) return@withLock null
            val startGeneration = generation
            val center = bounds.center
            try {
                try {
                    refresh(center, bounds)
                } catch (_: SessionExpiredException) {
                    session = null
                    refresh(center, bounds)
                } catch (_: SessionRejectedException) {
                    if (!canRegister()) throw SessionRejectedException("registration limit reached")
                    account = null
                    session = null
                    refresh(center, bounds)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@withLock onFailure()
            }
            if (startGeneration != generation) {
                clear()
                return@withLock null
            }
            failures = 0
            AlertFeed(
                alerts = reportCache.values.filter { bounds.contains(it.location) } +
                    trafficStore.closuresIn(bounds),
                jams = trafficStore.jamsIn(bounds),
            )
        }
    }

    override suspend fun thumbsUp(alertId: String): Boolean {
        val numericId = alertNumericIds[alertId] ?: return false
        return mutex.withLock {
            val startGeneration = generation
            val accepted = try {
                try {
                    command(WazeRtMessages.thumbsUpLine(numericId))
                } catch (_: SessionExpiredException) {
                    // The anonymous session expired: log in again and retry once.
                    session = null
                    val center = lastCenter ?: throw SessionExpiredException("no center")
                    if (account == null) throw SessionExpiredException("no account")
                    login(center)
                    command(WazeRtMessages.thumbsUpLine(numericId))
                }
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (startGeneration != generation) false else accepted
        }
    }

    override suspend fun notThere(alertId: String): Boolean {
        val numericId = alertNumericIds[alertId] ?: return false
        return mutex.withLock {
            val startGeneration = generation
            val accepted = try {
                try {
                    command(WazeRtMessages.notThereLine(numericId))
                } catch (_: SessionExpiredException) {
                    // The anonymous session expired: log in again and retry once.
                    session = null
                    val center = lastCenter ?: throw SessionExpiredException("no center")
                    if (account == null) throw SessionExpiredException("no account")
                    login(center)
                    command(WazeRtMessages.notThereLine(numericId))
                }
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (startGeneration != generation) {
                false
            } else {
                // Drop the accepted report at once, so the next poll cannot bring it back.
                if (accepted) {
                    reportCache.remove(alertId)
                    alertNumericIds.remove(alertId)
                }
                accepted
            }
        }
    }

    private suspend fun refresh(center: GeoPoint, bounds: AlertBounds) {
        lastCenter = center
        val nextRegion = rtRegionFor(center)
        if (nextRegion != region) {
            region = nextRegion
            session = null
            reportCache.clear()
            alertNumericIds.clear()
            trafficStore.clear()
        }
        if (account == null) register(center)
        if (session == null || clock() - lastServerContactMillis > SESSION_REFRESH_MILLIS) login(center)
        val active = session ?: throw SessionExpiredException("no session after login")
        if (active.id != handshakeSessionId) {
            reportCache.clear()
            alertNumericIds.clear()
            trafficStore.clear()
            val nearby = AlertBounds.around(center, HANDSHAKE_RADIUS_METERS)
            merge(
                command(
                    listOf(
                        WazeRtMessages.KEEP_ALIVE_LINE,
                        WazeRtMessages.MOOD_LINE,
                        WazeRtMessages.locationLine(center),
                        WazeRtMessages.mapDisplayedLine(nearby),
                    ).joinToString("\n"),
                ),
            )
            handshakeSessionId = active.id
        }
        merge(command(WazeRtMessages.mapDisplayedLine(bounds.shrunk(QUERY_SHRINK))))
    }

    private suspend fun register(center: GeoPoint) {
        if (!canRegister()) throw SessionRejectedException("registration limit reached")
        val deviceIndex = Random.nextInt(devices.size)
        val installationId = newId()
        val body = WazeRtMessages.clientHello(devices[deviceIndex], installationId, center, clock(), newId()) +
            "\n" + WazeRtMessages.registerLine()
        val (bytes, code) = post(
            path = "static",
            body = body,
            headers = mapOf("User-Agent" to WazeRtMessages.APP_VERSION, "x-waze-network-version" to "3"),
        )
        if (code >= 400 || bytes.isEmpty()) throw ServiceUnavailableException("register HTTP $code")
        val batch = WazeRtParser.parse(bytes)
        checkErrors(batch)
        val registered = batch.registered ?: throw ServiceUnavailableException("register: no account in response")
        account = RtAccount(registered.first, registered.second, deviceIndex, installationId)
        noteRegistration()
    }

    private suspend fun login(center: GeoPoint) {
        val current = account ?: throw ServiceUnavailableException("login without account")
        cookieJar.clear()
        val body = WazeRtMessages.clientHello(devices[current.deviceIndex], current.installationId, center, clock(), newId()) +
            "\n" + WazeRtMessages.loginRequestLine(current.user, current.pass) +
            "\n" + WazeRtMessages.loginFinishLine()
        sequence = 1
        val (bytes, code) = post(
            path = "login",
            body = body,
            headers = mapOf(
                "User-Agent" to "waze/${WazeRtMessages.APP_VERSION}",
                "cache-control" to "no-cache",
                "x-waze-network-version" to "3",
                "x-waze-wait-timeout" to "8500",
            ),
        )
        if (code in 400..499) throw SessionRejectedException("login HTTP $code")
        if (code >= 400 || bytes.isEmpty()) throw ServiceUnavailableException("login HTTP $code")
        val batch = WazeRtParser.parse(bytes)
        if (batch.session == null) batch.loginErrorType?.let { throw classifyLoginError(it) }
        checkErrors(batch)
        val loggedIn = batch.session ?: throw SessionRejectedException("login: no session in response")
        if (loggedIn.id == 0L || loggedIn.secret.isEmpty()) throw ServiceUnavailableException("login: empty session")
        session = loggedIn
        sequence = 2
        lastServerContactMillis = clock()
    }

    private suspend fun command(body: String): RtBatch {
        val active = session ?: throw SessionExpiredException("command without session")
        val (bytes, code) = post(
            path = "command",
            body = body,
            headers = mapOf(
                "User-Agent" to WazeRtMessages.APP_VERSION,
                "cache-control" to "no-cache",
                "x-waze-network-version" to "3",
                "x-waze-wait-timeout" to "10500",
                "uid" to WazeRtMessages.sessionHeader(active),
            ),
        )
        if (code in 400..499) throw SessionExpiredException("command HTTP $code")
        if (code >= 400 || bytes.isEmpty()) throw ServiceUnavailableException("command HTTP $code")
        val batch = WazeRtParser.parse(bytes)
        checkErrors(batch)
        lastServerContactMillis = clock()
        return batch
    }

    private suspend fun post(path: String, body: String, headers: Map<String, String>): Pair<ByteArray, Int> =
        withContext(ioDispatcher) {
            val builder = Request.Builder()
                .url("https://${rtHostFor(region)}/rtserver/distrib/$path")
                .post(body.toByteArray(Charsets.UTF_8).toRequestBody(CONTENT_TYPE))
            builder.header("sequence-number", sequence.toString())
            sequence += 1
            for ((key, value) in headers) builder.header(key, value)
            http.newCall(builder.build()).execute().use { response ->
                (response.body?.bytes() ?: ByteArray(0)) to response.code
            }
        }

    private fun merge(batch: RtBatch) {
        batch.removedAlertIds.forEach { alertId ->
            reportCache.remove(alertId)
            alertNumericIds.remove(alertId)
        }
        batch.alerts.forEach { alert ->
            reportCache[alert.id] = alert
            batch.alertNumericIds[alert.id]?.let { numericId -> alertNumericIds[alert.id] = numericId }
        }
        trafficStore.merge(batch)
    }

    private fun checkErrors(batch: RtBatch) {
        for (error in batch.errors) {
            val text = error.text.lowercase(Locale.US)
            if (text.contains("relogin") || text.contains("unknown userid") ||
                text.contains("secretkey missing") || text.contains("secret key missing")
            ) {
                throw SessionExpiredException(text)
            }
            if (error.code in 400..499) throw SessionRejectedException("${error.code} $text")
            if (error.code >= 500) throw ServiceUnavailableException("${error.code} $text")
        }
    }

    private fun classifyLoginError(type: Int): Exception =
        if (type == 0 || type == 2) ServiceUnavailableException("login error $type") else SessionRejectedException("login error $type")

    /** At most [MAX_REGISTRATIONS_PER_DAY] new accounts a day, so refusals cannot use up Waze's allowance. */
    private fun canRegister(): Boolean {
        if (clock() / 1000.0 - registrationDayStartSeconds > SECONDS_PER_DAY) return true
        return registrationsToday < MAX_REGISTRATIONS_PER_DAY
    }

    private fun noteRegistration() {
        val nowSeconds = clock() / 1000.0
        if (nowSeconds - registrationDayStartSeconds > SECONDS_PER_DAY) {
            registrationDayStartSeconds = nowSeconds
            registrationsToday = 0
        }
        registrationsToday += 1
    }

    private fun onFailure(): AlertFeed? {
        failures += 1
        val backoffSeconds = min(30.0 * 2.0.pow(failures - 1), MAX_BACKOFF_SECONDS)
        backoffUntilMillis = clock() + (backoffSeconds * 1000.0).toLong()
        return null
    }

    private fun newId(): String = UUID.randomUUID().toString().lowercase(Locale.US)

    private data class RtAccount(
        val user: String,
        val pass: String,
        val deviceIndex: Int,
        val installationId: String,
    )

    private class SessionExpiredException(message: String) : Exception(message)
    private class SessionRejectedException(message: String) : Exception(message)
    private class ServiceUnavailableException(message: String) : Exception(message)

    private companion object {
        val CONTENT_TYPE = "binary/octet-stream".toMediaType()
        const val SESSION_REFRESH_MILLIS = 95_000L
        const val MAX_REGISTRATIONS_PER_DAY = 3
        const val MAX_BACKOFF_SECONDS = 600.0
        const val SECONDS_PER_DAY = 86_400.0
        const val HANDSHAKE_RADIUS_METERS = 1_800.0
        const val QUERY_SHRINK = 0.75
    }
}

/** Waze app-server region for a position: North America, Israel, or rest of world. */
internal fun rtRegionFor(point: GeoPoint): String = when {
    point.latitude in 29.5..33.5 && point.longitude in 34.0..36.0 -> "il"
    point.latitude in -15.0..73.0 && point.longitude in -170.0..-52.0 -> "na"
    else -> "row"
}

private fun rtHostFor(region: String): String = when (region) {
    "na" -> "rt-xlb-am.waze.com"
    "il" -> "rt-xlb-il.waze.com"
    else -> "rt-xlb-row.waze.com"
}

/** In-memory cookie jar for the Waze app servers. Cleared when reports are turned off. */
private class MemoryCookieJar : CookieJar {
    private val cookies = ArrayList<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        this.cookies.removeAll { existing ->
            existing.expiresAt <= now || cookies.any { it.name == existing.name && it.domain == existing.domain }
        }
        this.cookies.addAll(cookies.filter { it.expiresAt > now })
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt <= now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    fun clear() {
        cookies.clear()
    }
}
