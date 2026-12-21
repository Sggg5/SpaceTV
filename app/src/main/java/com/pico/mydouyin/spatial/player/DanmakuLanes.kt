package com.pico.mydouyin.spatial.player

import dev.margbug.mydouyin.tv.core.DanmakuItem

// Reserve each row for the complete crossing so long comments never catch shorter ones.
internal class DanmakuLanes(private val seconds: Double = duration) {
    companion object { const val duration = 14.0 }
    private val active = mutableListOf<ActiveDanmaku>()
    private val seen = mutableMapOf<String, Double>()
    private var previous = Double.NaN
    private var count = 0
    private var cursor = 0

    fun reset() {
        active.clear()
        seen.clear()
        cursor = 0
        previous = Double.NaN
    }

    fun update(sorted: List<DanmakuItem>, now: Double, rows: Int): List<ActiveDanmaku> {
        val n = rows.coerceAtLeast(1)
        if (count != n || now < previous - .3 || now > previous + 2) reset()
        previous = now
        count = n
        val cutoff = now - seconds
        active.removeAll { it.startSec <= cutoff }
        seen.entries.removeAll { it.value <= cutoff }
        val occupied = BooleanArray(n)
        active.forEach { occupied[it.lane] = true }
        var i = sorted.binarySearch { if (it.timeSec <= cutoff) -1 else 1 }.inv()
        while (i < sorted.size) {
            val item = sorted[i++]
            if (item.timeSec > now) break
            if (item.text.isBlank()) continue
            val id = "${item.timeSec}:${item.text}"
            if (seen.put(id, item.timeSec) != null || active.size >= n) continue
            // Interleave upper and lower rows, including when traffic is sparse.
            val half = (n + 1) / 2
            var row: Int
            do {
                row = cursor / 2 + (cursor % 2) * half
                cursor = (cursor + 1) % n
            } while (occupied[row])
            occupied[row] = true
            active.add(ActiveDanmaku(id, item.text.replace('\n',' ').replace('\r',' '),
                DanmakuEngine.parseColor(item.color), row, 0f, item.timeSec))
        }
        return active.map { it.copy(progress = ((now - it.startSec) / seconds).toFloat().coerceIn(0f,1f)) }
    }
}
