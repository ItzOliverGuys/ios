package com.tml.pockethoster.compat

import android.content.Context

/** Loads the bundled compatibility data from assets once per process. */
object CompatibilityRepository {
    @Volatile
    private var cached: CompatibilityData? = null

    fun load(context: Context): CompatibilityData {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val json = context.applicationContext.assets.open(CompatibilityDataParser.ASSET_PATH).bufferedReader().use { it.readText() }
            return CompatibilityDataParser.parse(json).also { cached = it }
        }
    }
}
