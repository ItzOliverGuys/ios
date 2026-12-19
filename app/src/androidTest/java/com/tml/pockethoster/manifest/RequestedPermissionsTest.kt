package com.tml.pockethoster.manifest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks the installed APK (the merged manifest) asks for what the installer needs. */
@RunWith(AndroidJUnit4::class)
class RequestedPermissionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun mergedManifestRequestsInstallerPermissions() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions.orEmpty().toSet()
        for (permission in listOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.FOREGROUND_SERVICE,
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
        )) {
            assertTrue("$permission is not requested by the app", permission in requested)
        }
        // INTERNET and ACCESS_NETWORK_STATE are normal permissions: granted at install time.
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.INTERNET))
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE))
    }

    @Test
    fun appProcessCanOpenSockets() {
        // Without INTERNET the kernel refuses socket() with EACCES and Java throws
        // "Permission denied (missing INTERNET permission?)". A loopback connection needs no network.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            Socket("127.0.0.1", server.localPort).use { client ->
                server.accept().use { assertTrue(client.isConnected) }
            }
        }
    }
}
