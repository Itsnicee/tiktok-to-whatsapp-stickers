package com.thenicebott.tiktokstickers.export

/** Pure planning rules for splitting selected sticker IDs into valid WhatsApp packs. */
object PackPlanner {
    const val MIN_PACK_SIZE = 3
    const val MAX_PACK_SIZE = 30

    data class PackPlan(
        /** Each complete group has 3..30 IDs; incomplete selections stay visible as a draft. */
        val packs: List<List<String>>,
        val draftStickerIds: List<String>,
        val omittedStickerIds: List<String> = emptyList()
    ) {
        val isLossless: Boolean
            get() = omittedStickerIds.isEmpty()
    }

    /**
     * Keeps the input order and distributes large selections as evenly as possible. A remainder
     * of one or two is borrowed from the preceding group (31 -> 28+3, 32 -> 29+3).
     */
    fun plan(stickerIds: List<String>): PackPlan {
        require(stickerIds.distinct().size == stickerIds.size) { "Sticker IDs must be unique" }
        val count = stickerIds.size
        if (count == 0) return PackPlan(emptyList(), emptyList())
        if (count < MIN_PACK_SIZE) return PackPlan(emptyList(), stickerIds.toList())

        val balancedSizes = mutableListOf<Int>()
        var remaining = count
        while (remaining > MAX_PACK_SIZE) {
            balancedSizes += MAX_PACK_SIZE
            remaining -= MAX_PACK_SIZE
        }
        if (remaining in 1 until MIN_PACK_SIZE) {
            val need = MIN_PACK_SIZE - remaining
            balancedSizes[balancedSizes.lastIndex] -= need
            remaining += need
        }
        balancedSizes += remaining

        val groups = mutableListOf<List<String>>()
        var offset = 0
        balancedSizes.forEach { size ->
            check(size in MIN_PACK_SIZE..MAX_PACK_SIZE)
            groups += stickerIds.subList(offset, offset + size).toList()
            offset += size
        }
        check(offset == count)
        return PackPlan(groups, emptyList())
    }
}
