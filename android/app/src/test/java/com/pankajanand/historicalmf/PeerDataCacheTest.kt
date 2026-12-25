package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PeerDataCache
import com.pankajanand.historicalmf.data.PeerGroupCacheKey
import com.pankajanand.historicalmf.data.PeerReturnCacheKey
import com.pankajanand.historicalmf.domain.NavPoint
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerDataCacheTest {

    private fun groupKey(name: String) = PeerGroupCacheKey(
        peerGroupKey = name,
        rawCategoriesKey = "raw-$name",
        optionType = "Growth",
        plan = "Direct"
    )

    private fun histories(vararg codes: Int): Map<Int, List<NavPoint>> = codes.associateWith { code ->
        listOf(NavPoint(LocalDate.of(2025, 1, 31), 100.0 + code))
    }

    @Test
    fun storedEntriesAreReturnedAtSameVersionAndRejectedAfterVersionMoves() {
        val cache = PeerDataCache()
        val key = groupKey("a")
        val value = histories(1, 2, 3)

        assertTrue(cache.putMonthEndHistories(1L, key, value))
        assertEquals(value, cache.monthEndHistories(1L, key))

        // A read at a newer version clears stale state, so a late store tagged with the
        // old version must be rejected and the entry must not become visible again.
        assertNull(cache.monthEndHistories(2L, key))
        assertFalse(cache.putMonthEndHistories(1L, key, value))
        assertNull(cache.monthEndHistories(2L, key))
    }

    @Test
    fun versionMismatchOnReadClearsBothMaps() {
        val cache = PeerDataCache()
        val group = groupKey("a")
        val returnKey = PeerReturnCacheKey(group, LocalDate.of(2025, 1, 31))
        val monthEnd = histories(1)
        val returns = histories(2)

        assertTrue(cache.putMonthEndHistories(1L, group, monthEnd))
        assertTrue(cache.putPeerReturnHistories(1L, returnKey, returns))
        assertEquals(returns, cache.peerReturnHistories(1L, returnKey))

        // Reading returns at a new version must clear month-end entries too (and vice versa).
        assertNull(cache.peerReturnHistories(2L, returnKey))
        assertTrue(cache.putPeerReturnHistories(2L, returnKey, returns))
        assertNull(cache.monthEndHistories(3L, group))
        assertNull(cache.peerReturnHistories(3L, returnKey))
    }

    @Test
    fun invalidateClearsBothMapsAndAllowsFreshVersion() {
        val cache = PeerDataCache()
        val group = groupKey("a")
        val returnKey = PeerReturnCacheKey(group, LocalDate.of(2025, 1, 31))

        assertTrue(cache.putMonthEndHistories(1L, group, histories(1)))
        assertTrue(cache.putPeerReturnHistories(1L, returnKey, histories(1)))
        cache.invalidate()
        assertNull(cache.monthEndHistories(2L, group))
        assertNull(cache.peerReturnHistories(2L, returnKey))

        assertTrue(cache.putMonthEndHistories(2L, group, histories(9)))
        assertEquals(histories(9), cache.monthEndHistories(2L, group))
    }

    @Test
    fun monthEndEvictionAlsoEvictsReturnEntriesForEvictedGroup() {
        val cache = PeerDataCache(maxGroups = 2, maxReturnKeys = 10)
        val end = LocalDate.of(2025, 1, 31)
        (1..3).forEach { i ->
            val group = groupKey("g$i")
            assertTrue(cache.putMonthEndHistories(1L, group, histories(i)))
            assertTrue(
                cache.putPeerReturnHistories(
                    1L,
                    PeerReturnCacheKey(group, end),
                    histories(i * 10)
                )
            )
        }

        // g1 is the eldest and must be evicted from both maps; g2/g3 remain.
        assertNull(cache.monthEndHistories(1L, groupKey("g1")))
        assertNull(cache.peerReturnHistories(1L, PeerReturnCacheKey(groupKey("g1"), end)))
        assertEquals(histories(2), cache.monthEndHistories(1L, groupKey("g2")))
        assertEquals(histories(3), cache.monthEndHistories(1L, groupKey("g3")))
        assertEquals(
            histories(30),
            cache.peerReturnHistories(1L, PeerReturnCacheKey(groupKey("g3"), end))
        )
    }

    @Test
    fun groupCacheIsTargetIndependentAndSupersetCorrectAcrossTargets() {
        // The cache stores whole-group maps (target included); switching the viewed fund
        // within the group reuses the same entry and each target derives its own peer subset.
        val cache = PeerDataCache()
        val group = groupKey("flexi")
        val wholeGroup = histories(1, 2, 3)
        assertTrue(cache.putMonthEndHistories(7L, group, wholeGroup))

        val reused = cache.monthEndHistories(7L, group)!!
        // Target 1 sees peers {2,3}; target 2 sees peers {1,3} — same cached superset.
        assertEquals(setOf(2, 3), reused.keys - 1)
        assertEquals(setOf(1, 3), reused.keys - 2)
        assertEquals(wholeGroup, reused)
    }
}
