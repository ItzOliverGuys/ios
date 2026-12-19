package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessTreeTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun parsesParentEvenWhenCommHasSpacesAndParens() {
        assertEquals(1200, ProcessTree.parentOf("1300 (libproot.so) S 1200 1300 1200 0 -1"))
        assertEquals(77, ProcessTree.parentOf("88 (dotnet (x) y) R 77 88 1 0"))
        assertNull(ProcessTree.parentOf("garbage"))
    }

    @Test
    fun descendantsAreDeepestFirstAndExcludeOthers() {
        // 10 (app) -> 20 (proot) -> 30 (env->dotnet) -> 40 (child); 50 unrelated
        val parents = mapOf(20 to 10, 30 to 20, 40 to 30, 31 to 20, 50 to 1)
        val d = ProcessTree.descendants(20, parents)
        assertEquals(setOf(30, 40, 31), d.toSet())
        assertEquals(true, d.indexOf(40) < d.indexOf(30))
    }

    @Test
    fun snapshotReadsProcLikeTree() {
        val proc = temp.newFolder("proc")
        File(proc, "20").mkdirs(); File(proc, "20/stat").writeText("20 (libproot.so) S 10 20 10")
        File(proc, "30").mkdirs(); File(proc, "30/stat").writeText("30 (dotnet) S 20 20 10")
        File(proc, "self").mkdirs()
        File(proc, "30/cmdline").writeText("/opt/dotnet/dotnet\u0000tModLoader.dll\u0000")
        assertEquals(mapOf(20 to 10, 30 to 20), ProcessTree.snapshot(proc))
        assertEquals("/opt/dotnet/dotnet tModLoader.dll", ProcessTree.commandLine(30, proc))
        assertNull(ProcessTree.commandLine(99, proc))
    }
}
