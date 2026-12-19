package com.tml.pockethoster.manifest

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The app draws edge to edge and every screen pads itself for the keyboard (imePadding or
 * safeDrawing). MainActivity therefore has to be adjustResize: without it Android picks
 * adjustPan, pans the whole window up AND the Compose IME padding lifts the content again,
 * which left the Console header off screen and a keyboard-tall empty gap above the keyboard.
 * The instrumented SoftInputModeTest checks the same on the installed APK.
 */
class SoftInputModeManifestTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun mainManifest(): File {
        val src = listOf(File("src"), File("app/src")).first { it.isDirectory }
        return File(src, "main/AndroidManifest.xml").also { assertTrue("${it.path} missing", it.isFile) }
    }

    private fun mainActivity(): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val nodes = factory.newDocumentBuilder().parse(mainManifest()).getElementsByTagName("activity")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name").endsWith("MainActivity") }
    }

    @Test
    fun mainActivityResizesForTheKeyboardInsteadOfPanning() {
        val mode = mainActivity().getAttributeNS(androidNs, "windowSoftInputMode")
        val flags = mode.split('|').map { it.trim() }
        assertTrue("MainActivity windowSoftInputMode is \"$mode\", expected adjustResize", "adjustResize" in flags)
        assertFalse("MainActivity must not pan the window for the keyboard", "adjustPan" in flags)
        assertFalse("MainActivity must not ignore the keyboard", "adjustNothing" in flags)
    }
}
