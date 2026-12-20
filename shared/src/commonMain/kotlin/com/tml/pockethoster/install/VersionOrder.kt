package com.tml.pockethoster.install

/** Numeric-aware version order: 24.04.10 > 24.04.9, 13.8+20261123 > 13.8+20261101. */
object VersionOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val pa = a.split('.', '+', '-')
        val pb = b.split('.', '+', '-')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i) ?: return -1
            val y = pb.getOrNull(i) ?: return 1
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
            if (c != 0) return c
        }
        return 0
    }
}
