package com.tml.pockethoster.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreClrVersionPolicyTest {
    @Test
    fun prefersPinnedMajorOverNewerNet11() {
        assertEquals("10.0.16", CoreClrVersionPolicy.selectRuntimeVersion(listOf("11.0.0", "10.0.16"), "10.0.16"))
    }

    @Test
    fun ignoresNet11WhenOnlyNet11IsInstalled() {
        assertNull(CoreClrVersionPolicy.selectRuntimeVersion(listOf("11.0.0", "11.0.1"), "10.0.16"))
    }

    @Test
    fun picksHighestPatchNumerically() {
        assertEquals("10.0.16", CoreClrVersionPolicy.selectRuntimeVersion(listOf("10.0.9", "10.0.16", "10.0.2"), "10.0.16"))
    }

    @Test
    fun ignoresStagingFolders() {
        assertNull(CoreClrVersionPolicy.selectRuntimeVersion(listOf("10.0.16.staging"), "10.0.16"))
    }

    @Test
    fun compareVersionsHandlesPreRelease() {
        assertTrue(CoreClrVersionPolicy.compareVersions("10.0.0", "10.0.0-rc.2.25502.107") > 0)
        assertTrue(CoreClrVersionPolicy.compareVersions("10.0.16", "10.0.9") > 0)
        assertEquals(0, CoreClrVersionPolicy.compareVersions("10.0.16", "10.0.16"))
    }

    @Test
    fun installKeepsOtherMajorsAndRemovesSameMajor() {
        assertFalse(CoreClrVersionPolicy.shouldRemoveOnInstall("11.0.0", "10.0.16"))
        assertTrue(CoreClrVersionPolicy.shouldRemoveOnInstall("10.0.9", "10.0.16"))
        assertTrue(CoreClrVersionPolicy.shouldRemoveOnInstall("10.0.16.staging", "10.0.16"))
        assertFalse(CoreClrVersionPolicy.shouldRemoveOnInstall("10.0.16", "10.0.16"))
        assertFalse(CoreClrVersionPolicy.shouldRemoveOnInstall("notes", "10.0.16"))
    }

    @Test
    fun arm64IsPinnedToNet10WithExactRangedSize() {
        val option = CoreClrRuntimeManager.pinnedOptionFor(RuntimeEnvironment.ABI_ARM64, "10.0.16", "11.0.0")
        assertEquals("10.0.16", option.version)
        assertEquals("android-arm64", option.rid)
        assertEquals(32_518_144L, option.downloadSizeBytes)
    }

    @Test
    fun arm64DefaultBuildConfigIsNet10() {
        val option = CoreClrRuntimeManager.pinnedOptionFor(RuntimeEnvironment.ABI_ARM64)
        assertEquals(10, CoreClrVersionPolicy.majorOf(option.version))
    }

    @Test
    fun unmeasuredVersionHasUnknownSize() {
        val option = CoreClrRuntimeManager.pinnedOptionFor(RuntimeEnvironment.ABI_ARM64, "10.0.17", "11.0.0")
        assertNull(option.downloadSizeBytes)
    }
}
