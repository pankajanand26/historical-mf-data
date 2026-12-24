package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.MfDatabaseHelper
import com.pankajanand.historicalmf.data.SeedCatalogBackend
import com.pankajanand.historicalmf.data.ensureSeedCatalogLoaded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeedCatalogMaintenanceTest {

    private class FakeBackend(
        var seeded: Boolean,
        val meta: MutableMap<String, String> = mutableMapOf()
    ) : SeedCatalogBackend {
        val events = mutableListOf<String>()

        override fun isSeeded(): Boolean = seeded

        override fun getMeta(key: String): String? = meta[key]

        override fun setMeta(key: String, value: String) {
            events.add("setMeta:$key=$value")
            meta[key] = value
        }

        override fun loadSeedCsv(): Int {
            events.add("loadSeedCsv")
            return 10
        }

        override fun loadCatalogCsv(): Int {
            events.add("loadCatalogCsv")
            return 20
        }

        override fun refreshLatestNavForAllSchemes() {
            events.add("refreshLatestNav")
        }

        override fun pruneNonGrowthCompareEntries() {
            events.add("pruneCompare")
        }

        override fun notifyChanged() {
            events.add("notifyChanged")
        }
    }

    @Test
    fun catalogRepairRunsBeforeComparePruneOnUpgrade() {
        val backend = FakeBackend(
            seeded = true,
            meta = mutableMapOf(
                MfDatabaseHelper.META_FULL_CATALOG_LOADED to "true",
                MfDatabaseHelper.META_OPTION_TYPES_FIXED to "true"
            )
        )

        ensureSeedCatalogLoaded(backend) { "2025-06-01T10:00:00" }

        assertFalse(backend.events.contains("loadSeedCsv"))
        assertEquals(listOf("loadCatalogCsv", "pruneCompare"), backend.events.filter { it == "loadCatalogCsv" || it == "pruneCompare" })
        assertTrue(backend.events.indexOf("loadCatalogCsv") < backend.events.indexOf("pruneCompare"))
        assertEquals("true", backend.meta[MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3])
        assertEquals("2025-06-01T10:00:00", backend.meta[MfDatabaseHelper.META_LAST_SYNC])
        assertTrue(backend.events.contains("refreshLatestNav"))
        assertTrue(backend.events.contains("notifyChanged"))
    }

    @Test
    fun freshDatabaseLoadsSeedCatalogThenRefreshesAndPrunes() {
        val backend = FakeBackend(seeded = false)

        ensureSeedCatalogLoaded(backend) { "T" }

        val order = backend.events.filter {
            it in setOf("loadSeedCsv", "loadCatalogCsv", "refreshLatestNav", "notifyChanged", "pruneCompare")
        }
        assertEquals(
            listOf("loadSeedCsv", "loadCatalogCsv", "refreshLatestNav", "notifyChanged", "pruneCompare"),
            order
        )
        assertEquals("true", backend.meta[MfDatabaseHelper.META_SEED_LOADED])
        assertEquals("true", backend.meta[MfDatabaseHelper.META_FULL_CATALOG_LOADED])
        assertEquals("true", backend.meta[MfDatabaseHelper.META_OPTION_TYPES_FIXED])
        assertEquals("true", backend.meta[MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3])
        assertTrue(backend.meta[MfDatabaseHelper.META_DATA_SOURCE]!!.contains("Bundled AMFI Catalog"))
    }

    @Test
    fun noOpStartupOnlyPrunesLegacyCompareEntries() {
        val backend = FakeBackend(
            seeded = true,
            meta = mutableMapOf(
                MfDatabaseHelper.META_FULL_CATALOG_LOADED to "true",
                MfDatabaseHelper.META_OPTION_TYPES_FIXED to "true",
                MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3 to "true"
            )
        )

        ensureSeedCatalogLoaded(backend) { "T" }

        assertEquals(listOf("pruneCompare"), backend.events)
    }

    @Test
    fun missingCatalogMetaReloadsSeedAndCatalogEvenWhenSeeded() {
        val backend = FakeBackend(
            seeded = true,
            meta = mutableMapOf(
                MfDatabaseHelper.META_OPTION_TYPES_FIXED to "true",
                MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3 to "true"
            )
        )

        ensureSeedCatalogLoaded(backend) { "T" }

        assertTrue(backend.events.contains("loadSeedCsv"))
        assertTrue(backend.events.indexOf("loadSeedCsv") < backend.events.indexOf("loadCatalogCsv"))
        assertTrue(backend.events.indexOf("loadCatalogCsv") < backend.events.indexOf("pruneCompare"))
    }
}
