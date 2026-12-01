package com.thenicebott.tiktokstickers.media

/** Pure timestamp normalization for sampled animated-WebP frames. */
object FrameTimeline {
    /** Selects at most maxFrames while always retaining the first and last input frames. */
    fun sampleIndices(frameCount: Int, maxFrames: Int): List<Int> {
        require(frameCount >= 0 && maxFrames > 0)
        if (frameCount <= maxFrames) return (0 until frameCount).toList()
        if (maxFrames == 1) return listOf(0)
        return (0 until maxFrames).map { sample ->
            (sample.toLong() * (frameCount - 1) / (maxFrames - 1)).toInt()
        }
    }

    fun normalize(timestampsMs: List<Long>, maxDurationMs: Long): List<Long> {
        if (timestampsMs.size < 2) return timestampsMs.map { 0L }
        require(maxDurationMs > timestampsMs.size) { "Animation duration limit is too small." }

        val maxLastStart = (maxDurationMs - 40L).coerceAtLeast(timestampsMs.size.toLong())
        val strictlyIncreasing = timestampsMs.zipWithNext().all { (a, b) -> b > a }
        val first = timestampsMs.first().toDouble()
        val offsets = if (strictlyIncreasing) timestampsMs.map { it.toDouble() - first }
            else timestampsMs.indices.map { it * 100.0 }
        val duration = offsets.last().coerceAtLeast(1.0)
        val scale = minOf(1.0, maxLastStart.toDouble() / duration)
        var previous = 0L
        return offsets.mapIndexed { index, value ->
            val minimum = if (index == 0) 0L else previous + 1L
            val maximum = maxLastStart - (timestampsMs.lastIndex - index)
            val normalized = (value * scale).toLong().coerceIn(minimum, maximum)
            previous = normalized
            normalized
        }
    }
}
