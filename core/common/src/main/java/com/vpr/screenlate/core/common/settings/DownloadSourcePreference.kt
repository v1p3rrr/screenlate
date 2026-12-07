package com.vpr.screenlate.core.common.settings

/** Preferred source route for catalog dictionary downloads, updates, and repairs. */
enum class DownloadSourcePreference {
    /** Try the original upstream source first, falling back to a Screenlate mirror when available. */
    ORIGINAL_FIRST,

    /** Stay on the Screenlate mirror route when a catalog entry has a mirror; use original otherwise. */
    SCREENLATE_FIRST,
}
