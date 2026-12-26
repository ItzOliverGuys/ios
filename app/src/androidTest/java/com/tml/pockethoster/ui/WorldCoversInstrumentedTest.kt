@file:Suppress("DEPRECATION")

package com.tml.pockethoster.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tml.pockethoster.ui.components.WorldCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WorldCoversInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun everyBundledCoverDecodesAsAnAnimation() {
        WorldCover.entries.forEach { cover ->
            val movie = cover.decode(context)
            requireNotNull(movie) { "Could not decode ${cover.key}" }
            assertEquals(224, movie.width())
            assertEquals(120, movie.height())
            assertTrue(cover.key, movie.duration() > 1000)
        }
    }

    @Test fun changingAndRemovingOneCoverDoesNotAffectAnother() {
        val one = UUID.randomUUID().toString()
        val two = UUID.randomUUID().toString()
        try {
            WorldCover.save(context, one, WorldCover.REEF)
            WorldCover.save(context, two, WorldCover.SKY)
            WorldCover.save(context, one, WorldCover.FROST)
            val store = WorldCover.prefs(context)
            assertEquals("frost", store.getString(one, null))
            WorldCover.save(context, one, null)
            assertNull(store.getString(one, null))
            assertEquals("sky", store.getString(two, null))
        } finally {
            WorldCover.save(context, one, null)
            WorldCover.save(context, two, null)
        }
    }
}
