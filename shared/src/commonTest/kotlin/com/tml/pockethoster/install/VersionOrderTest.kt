package com.tml.pockethoster.install

import kotlin.test.Test
import kotlin.test.assertTrue

class VersionOrderTest {
    @Test
    fun comparesNumericParts() {
        assertTrue(VersionOrder.compare("24.04.10", "24.04.9") > 0)
        assertTrue(VersionOrder.compare("13.8+20261123", "13.8+20261101") > 0)
        assertTrue(VersionOrder.compare("1.4.4", "1.4.4.1") < 0)
        assertTrue(VersionOrder.compare("8.0.34", "8.0.34") == 0)
    }

    @Test
    fun knownTerrariaVersionsAreNewestFirst() {
        val versions = TerrariaServerPackageSpec.KNOWN_VERSIONS
        assertTrue(versions.zipWithNext().all { (a, b) -> VersionOrder.compare(a, b) > 0 })
    }
}
