package com.pankajanand.historicalmf.data

/**
 * Storage/catalog operations used by [ensureSeedCatalogLoaded], abstracted so the
 * one-time repair ordering can be unit-tested without an Android Context.
 */
internal interface SeedCatalogBackend {
    fun isSeeded(): Boolean
    fun getMeta(key: String): String?
    fun setMeta(key: String, value: String)
    fun loadSeedCsv(): Int
    fun loadCatalogCsv(): Int
    fun refreshLatestNavForAllSchemes()
    fun pruneNonGrowthCompareEntries()
    fun notifyChanged()
}

/**
 * Loads the bundled seed/catalog and performs one-time option-type repair. Legacy
 * non-Growth compare pruning must run AFTER the repair reload so entries misstored as
 * IDCW pre-fix that are actually Growth are not deleted before they become valid.
 */
internal fun ensureSeedCatalogLoaded(
    backend: SeedCatalogBackend,
    nowTimestamp: () -> String
) {
    val needsSeed = !backend.isSeeded()
    val needsFullCatalog = backend.getMeta(MfDatabaseHelper.META_FULL_CATALOG_LOADED) != "true"
    val needsOptionFix = backend.getMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED) != "true"
    val needsOptionFixV3 = backend.getMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3) != "true"
    if (needsSeed || needsFullCatalog || needsOptionFix || needsOptionFixV3) {
        if (needsSeed || needsFullCatalog) {
            backend.loadSeedCsv()
            backend.setMeta(MfDatabaseHelper.META_SEED_LOADED, "true")
            backend.loadCatalogCsv()
            backend.setMeta(MfDatabaseHelper.META_FULL_CATALOG_LOADED, "true")
        } else {
            // One-time repair of option_type values stored by the pre-fix classifier
            // (e.g. Bonus plans of "Growth"-named funds stored as Growth, and Growth
            // plans of "Dividend Yield" funds stored as IDCW). Upserting the bundled
            // catalog overwrites option_type without clearing synced NAV history.
            backend.loadCatalogCsv()
        }
        backend.setMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED, "true")
        backend.setMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3, "true")
        backend.refreshLatestNavForAllSchemes()
        backend.setMeta(
            MfDatabaseHelper.META_DATA_SOURCE,
            "Bundled AMFI Catalog (9,240+ funds, 2006–2026 seed) — Sync GitHub Release for all history"
        )
        backend.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
        backend.notifyChanged()
    }
    // Legacy non-Growth compare entries are hidden by Growth-only compare queries;
    // prune them (and orphans) so they cannot strand invisibly in the table.
    backend.pruneNonGrowthCompareEntries()
}
