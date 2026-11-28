package io.github.alalkipgen.autoflow.core.lyrics

/**
 * P10-5 `mv-lyrics-stale` (D-116): what changed between the lyrics a storyboard version was made from (one hash per
 * sung line, [hashes]) and the current lyrics. Lines are matched in order (longest common subsequence), so each
 * occurrence of a repeated chorus is matched on its own; nothing is matched by text alone.
 */
object LyricsChange {
    /** A short stable hash of one sung line (trimmed); the same on every platform. */
    fun hash(line: String): String {
        var h = 0xcbf29ce484222325uL
        line.trim().encodeToByteArray().forEach { b -> h = (h xor b.toUByte().toULong()) * 0x100000001b3uL }
        return h.toString(16).padStart(16, '0')
    }

    fun hashes(lyrics: String): List<String> = LyricSync.lines(lyrics).map(::hash)

    /**
     * [oldToNew] = for each old line, its index in the new lines or null (removed / edited); [added] = new line indices
     * with no old line. [changedLines] counts edited + removed + added lines as the user sees them (an edit is one line).
     */
    data class Diff(val oldToNew: List<Int?>, val added: List<Int>) {
        val removed: List<Int> get() = oldToNew.indices.filter { oldToNew[it] == null }
        val changedLines: Int get() = maxOf(removed.size, added.size)
        val changed: Boolean get() = removed.isNotEmpty() || added.isNotEmpty()
    }

    fun diff(old: List<String>, new: List<String>): Diff {
        val n = old.size
        val m = new.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            lcs[i][j] = if (old[i] == new[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        val map = arrayOfNulls<Int>(n)
        val used = BooleanArray(m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                old[i] == new[j] -> { map[i] = j; used[j] = true; i++; j++ }
                lcs[i + 1][j] >= lcs[i][j + 1] -> i++
                else -> j++
            }
        }
        return Diff(map.toList(), (0 until m).filter { !used[it] })
    }

    /**
     * The current lyrics laid on the shots of a version made from [old] (hashes): [lyrics] = each shot's new lines
     * (original text, in order; "" when all its lines went), [affected] = shots that lost or gained a line.
     * A kept line stays with its shot; an edited line goes to the shot of the line it replaced; an added line joins the
     * shot of the line before it (the first shot with lyrics when it comes first).
     */
    data class Realigned(val lyrics: Map<Int, String>, val affected: List<Int>, val diff: Diff)

    fun realign(shots: List<Pair<Int, String>>, old: List<String>, lyrics: String): Realigned {
        val newLines = LyricSync.lines(lyrics)
        val d = diff(old, newLines.map(::hash))
        val owner = arrayOfNulls<Int>(old.size)
        var cursor = 0
        for ((number, text) in shots) for (line in LyricSync.lines(text)) {
            val h = hash(line)
            val i = (cursor until old.size).firstOrNull { old[it] == h } ?: continue
            owner[i] = number
            cursor = i + 1
        }
        val newOwner = arrayOfNulls<Int>(newLines.size)
        d.oldToNew.forEachIndexed { i, j -> if (j != null) newOwner[j] = owner[i] }
        val kept = newOwner.copyOf()
        // Added lines, gap by gap between kept lines: the k-th added line takes the shot of the k-th removed one.
        var k = 0
        var gapStart = -1
        for (j in d.added) {
            val prevOld = d.oldToNew.indices.lastOrNull { d.oldToNew[it]?.let { n -> n < j } == true } ?: -1
            if (prevOld != gapStart) { gapStart = prevOld; k = 0 }
            val nextOld = d.oldToNew.indices.firstOrNull { it > prevOld && d.oldToNew[it] != null } ?: old.size
            val replaced = (prevOld + 1 until nextOld).filter { owner[it] != null }
            newOwner[j] = replaced.getOrNull(minOf(k, replaced.size - 1).coerceAtLeast(0))?.let { owner[it] }
                ?: (j - 1 downTo 0).firstNotNullOfOrNull { newOwner[it] }
                ?: (j + 1 until newLines.size).firstNotNullOfOrNull { kept[it] }
                ?: shots.firstOrNull()?.first
            k++
        }
        val affected = (d.removed.mapNotNull { owner[it] } + d.added.mapNotNull { newOwner[it] }).distinct().sorted()
        val byShot = shots.associate { (number, _) ->
            number to newLines.indices.filter { newOwner[it] == number }.joinToString("\n") { newLines[it] }
        }
        return Realigned(byShot, affected, d)
    }
}
