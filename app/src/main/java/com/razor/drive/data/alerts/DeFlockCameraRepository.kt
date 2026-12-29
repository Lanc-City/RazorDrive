package com.razor.drive.data.alerts

import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.distanceMiles
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Supplies DeFlock license plate reader cameras around the driver. */
interface DeFlockCameraRepository {
    /**
     * Cameras within the search radius of [center], or null when no fetch was possible and nothing
     * is cached. Reuses the last result while the driver stays close and the cache is fresh.
     */
    suspend fun camerasNear(center: GeoPoint): List<DeFlockCamera>?

    /** Drops the cached cameras. A fetch already in flight will not refill the cache. */
    fun clear()
}

/**
 * [DeFlockCameraRepository] that caches the last Overpass result for [CACHE_TTL_MILLIS] while the
 * driver stays within [REUSE_RADIUS_METERS] of the last query center. A failed fetch keeps the last
 * cached cameras, so pins do not flicker when a mirror is briefly unreachable.
 */
class OverpassDeFlockCameraRepository(
    private val source: DeFlockCameraSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeFlockCameraRepository {

    private val mutex = Mutex()
    private val generation = AtomicInteger(0)

    @Volatile
    private var cached: List<DeFlockCamera>? = null

    @Volatile
    private var lastCenter: GeoPoint? = null

    @Volatile
    private var lastFetchAtMillis: Long = 0L

    override suspend fun camerasNear(center: GeoPoint): List<DeFlockCamera>? = mutex.withLock {
        val now = clock()
        val anchor = lastCenter
        val fresh = anchor != null &&
            cached != null &&
            now - lastFetchAtMillis < CACHE_TTL_MILLIS &&
            distanceMiles(anchor, center) * DrivingRoute.METERS_PER_MILE < REUSE_RADIUS_METERS
        if (fresh) return@withLock cached
        val startedAt = generation.get()
        val fetched = try {
            source.fetchNear(center, SEARCH_RADIUS_METERS)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (generation.get() != startedAt) return@withLock null
        if (fetched != null) {
            cached = fetched
            lastCenter = center
            lastFetchAtMillis = clock()
        }
        cached
    }

    override fun clear() {
        generation.incrementAndGet()
        cached = null
        lastCenter = null
        lastFetchAtMillis = 0L
    }

    private companion object {
        const val SEARCH_RADIUS_METERS = 5_000
        const val CACHE_TTL_MILLIS = 5 * 60_000L
        const val REUSE_RADIUS_METERS = 2_000.0
    }
}
