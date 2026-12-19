package com.tml.pockethoster.manifest

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Guards the permissions the installer needs in the main manifest. Phase 4.1 shipped without
 * INTERNET, so every download failed with "Permission denied (missing INTERNET permission?)".
 * The instrumented RequestedPermissionsTest checks the same on the installed (merged) APK.
 */
class ManifestPermissionsTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val toolsNs = "http://schemas.android.com/tools"

    private fun manifestFiles(): List<File> {
        // Gradle runs unit tests with the module directory as the working directory.
        val src = listOf(File("src"), File("app/src")).first { it.isDirectory }
        return src.listFiles()!!.map { File(it, "AndroidManifest.xml") }.filter { it.isFile }
    }

    private fun permissions(file: File): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("uses-permission")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun mainManifestDeclaresNetworkServiceAndNotificationPermissions() {
        val main = manifestFiles().single { it.parentFile!!.name == "main" }
        val declared = permissions(main).map { it.getAttributeNS(androidNs, "name") }.toSet()
        for (required in REQUIRED) {
            assertTrue("$required missing from ${main.path}", required in declared)
        }
    }

    @Test
    fun noManifestRemovesARequiredPermission() {
        for (file in manifestFiles()) {
            for (element in permissions(file)) {
                val name = element.getAttributeNS(androidNs, "name")
                val node = element.getAttributeNS(toolsNs, "node")
                assertTrue("${file.path} removes $name", !(name in REQUIRED && node == "remove"))
            }
        }
    }

    private fun services(file: File): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName("service")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun serverHostIsSpecialUseWithItsSubtypeAndInstallsStayDataSync() {
        val main = manifestFiles().single { it.parentFile!!.name == "main" }
        val byName = services(main).associateBy { it.getAttributeNS(androidNs, "name") }
        val host = byName.getValue(".service.ServerHostService")
        // dataSync is time-limited on Android 15+ and was refused on a real device.
        assertEquals("specialUse", host.getAttributeNS(androidNs, "foregroundServiceType"))
        val properties = host.getElementsByTagName("property")
        val subtype = (0 until properties.length).map { properties.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" }
        assertTrue(subtype.getAttributeNS(androidNs, "value").isNotBlank())
        assertEquals("dataSync", byName.getValue(".service.InstallService").getAttributeNS(androidNs, "foregroundServiceType"))
    }

    companion object {
        val REQUIRED = listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        )
    }
}
