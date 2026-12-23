package com.tml.pockethoster.domain

/**
 * The single port a server uses: the game listens on it (serverconfig.txt `port=`) and the frp
 * relay opens the same number publicly, so players join `<relay>:<port>`.
 */
object ServerPort {
    fun of(server: ServerConfig): Int = server.world.port
}
