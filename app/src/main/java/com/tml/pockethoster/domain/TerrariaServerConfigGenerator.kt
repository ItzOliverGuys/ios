package com.tml.pockethoster.domain

import java.io.File

/**
 * Generates standard Terraria / tModLoader `serverconfig.txt` files from Oliver's [ServerConfig].
 * The text itself comes from the shared [TerrariaServerConfigText]; this wrapper only turns the
 * Android side's [File] locations into absolute paths.
 */
object TerrariaServerConfigGenerator {
    /** The world's file name without ".wld": its name with characters files cannot hold replaced. */
    fun worldFileName(server: ServerConfig): String = TerrariaServerConfigText.worldFileName(server)

    fun buildConfigText(
        server: ServerConfig,
        worldsDir: File,
        modsDir: File,
    ): String {
        val worldFile = File(worldsDir, "${worldFileName(server)}.wld")
        return TerrariaServerConfigText.build(
            server = server,
            worldFilePath = worldFile.absolutePath,
            worldsDirPath = worldsDir.absolutePath,
            modsDirPath = modsDir.absolutePath,
        )
    }
}
