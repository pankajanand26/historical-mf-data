package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.NavPoint
import java.time.LocalDate

internal data class PeerGroupCacheKey(
    val peerGroupKey: String,
    val rawCategoriesKey: String,
    val optionType: String,
    val plan: String
)

internal data class PeerReturnCacheKey(
    val groupKey: PeerGroupCacheKey,
    val commonEndDate: LocalDate
)

/**
 * Bounded, versioned cache for peer-group NAV histories.
 *
 * Entries are tagged with the repository data version at load time; a read at a different
 * version clears both maps, and stores at a stale version are rejected, so a load racing a
 * data change can never serve pre-change data. Each map is access-ordered and capped, and
 * evicting a month-end group also evicts its return-window entries.
 */
internal class PeerDataCache(
    private val maxGroups: Int = DEFAULT_MAX_GROUPS,
    private val maxReturnKeys: Int = DEFAULT_MAX_RETURN_KEYS
) {
    private val lock = Any()
    private var version = -1L

    private val monthEndCache = object : LinkedHashMap<PeerGroupCacheKey, Map<Int, List<NavPoint>>>(
        /* initialCapacity = */ 16,
        /* loadFactor = */ 0.75f,
        /* accessOrder = */ true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<PeerGroupCacheKey, Map<Int, List<NavPoint>>>?
        ): Boolean {
            val evict = size > maxGroups
            if (evict && eldest != null) {
                val evictedGroup = eldest.key
                returnKeysCache.keys.removeAll { it.groupKey == evictedGroup }
            }
            return evict
        }
    }

    private val returnKeysCache = object : LinkedHashMap<PeerReturnCacheKey, Map<Int, List<NavPoint>>>(
        /* initialCapacity = */ 16,
        /* loadFactor = */ 0.75f,
        /* accessOrder = */ true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<PeerReturnCacheKey, Map<Int, List<NavPoint>>>?
        ): Boolean = size > maxReturnKeys
    }

    /** Returns the cached month-end histories at [forVersion], clearing stale state on mismatch. */
    fun monthEndHistories(
        forVersion: Long,
        groupKey: PeerGroupCacheKey
    ): Map<Int, List<NavPoint>>? = synchronized(lock) {
        if (version != forVersion) resetLocked(forVersion)
        monthEndCache[groupKey]
    }

    /** Returns the cached sparse return histories at [forVersion], clearing stale state on mismatch. */
    fun peerReturnHistories(
        forVersion: Long,
        returnKey: PeerReturnCacheKey
    ): Map<Int, List<NavPoint>>? = synchronized(lock) {
        if (version != forVersion) resetLocked(forVersion)
        returnKeysCache[returnKey]
    }

    /** Stores [value] only when [forVersion] is still current; returns whether it was stored. */
    fun putMonthEndHistories(
        forVersion: Long,
        groupKey: PeerGroupCacheKey,
        value: Map<Int, List<NavPoint>>
    ): Boolean = synchronized(lock) {
        if (!adoptVersionLocked(forVersion)) return@synchronized false
        monthEndCache[groupKey] = value
        true
    }

    /** Stores [value] only when [forVersion] is still current; returns whether it was stored. */
    fun putPeerReturnHistories(
        forVersion: Long,
        returnKey: PeerReturnCacheKey,
        value: Map<Int, List<NavPoint>>
    ): Boolean = synchronized(lock) {
        if (!adoptVersionLocked(forVersion)) return@synchronized false
        returnKeysCache[returnKey] = value
        true
    }

    // An uninitialized cache (version -1) adopts the first store's version; once tagged,
    // stale stores from an older version are rejected and newer stores require a reset read.
    private fun adoptVersionLocked(forVersion: Long): Boolean {
        if (version == -1L) {
            version = forVersion
            return true
        }
        return version == forVersion
    }

    fun invalidate() = synchronized(lock) {
        monthEndCache.clear()
        returnKeysCache.clear()
        version = -1L
    }

    // Access-ordered get() also reorders entries for LRU eviction; called under lock.
    private fun resetLocked(newVersion: Long) {
        monthEndCache.clear()
        returnKeysCache.clear()
        version = newVersion
    }

    companion object {
        const val DEFAULT_MAX_GROUPS = 4
        const val DEFAULT_MAX_RETURN_KEYS = 6
    }
}
