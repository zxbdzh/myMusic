package com.github.mytv.music.ui

/** 没有逐字时间轴的行，逐字填色扫完整行时长的这么多，和原型一致，留一点停顿再换行。 */
private const val LinearSweepShare = 0.8f
/** 逐字线性扫的上限：间奏前最后一句不会慢慢扫十几秒。 */
private const val LinearSweepMaxMsPerChar = 500L
/** 最后一句后面没有下一行时，按这么长扫。 */
internal const val LyricLastLineMs = 5_000L

/**
 * 一句歌词的结束时刻：优先下一句的开始，其次歌曲时长，都没有才按行首 + [LyricLastLineMs]。
 * 浮窗、海报墙等所有“按整行时长估算逐字”的地方共用这一条规则。
 */
internal fun lyricLineEnd(startMs: Long, nextStartMs: Long?, durationMs: Long): Long =
    nextStartMs?.takeIf { it > startMs }
        ?: durationMs.takeIf { it > startMs }
        ?: (startMs + LyricLastLineMs)

/**
 * 把一行文字按字切成逐字数据，时长按字数平均分：中日韩文字一字一段，西文一个词一段（连着后面的空格），
 * 这样逐字填色的 FlowRow 换行时不会把一个英文词拆开。扫的总时长是行长的 [LinearSweepShare]，每字不超过 [LinearSweepMaxMsPerChar]。
 */
internal fun linearWords(text: String, startMs: Long, endMs: Long): List<LyricWord> {
    val tokens = ArrayList<String>()
    val weights = ArrayList<Int>()
    val current = StringBuilder()
    var weight = 0
    var wide = false
    var trailingSpace = false
    fun flush() {
        if (current.isNotEmpty()) {
            tokens += current.toString()
            weights += weight.coerceAtLeast(1)
        }
        current.clear()
        weight = 0
        trailingSpace = false
    }
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val n = Character.charCount(cp)
        if (Character.isWhitespace(cp)) {
            // 空白跟在前一段后面；行首的空白丢掉（播放页的整行文本也是去掉首尾空白的）
            if (current.isNotEmpty()) {
                current.appendCodePoint(cp)
                trailingSpace = true
            }
        } else {
            val isWide = cp >= WideCodePoint
            if (current.isNotEmpty() && (isWide || wide || trailingSpace)) flush()
            current.appendCodePoint(cp)
            weight++
            wide = isWide
        }
        i += n
    }
    flush()
    if (tokens.isEmpty()) return emptyList()
    val total = weights.sum()
    val span = ((endMs - startMs).coerceAtLeast(1L) * LinearSweepShare).toLong()
        .coerceAtMost(total * LinearSweepMaxMsPerChar)
        .coerceAtLeast(1L)
    var at = startMs
    var sum = 0
    return tokens.mapIndexed { index, token ->
        sum += weights[index]
        val end = startMs + span * sum / total
        LyricWord(at, end, token).also { at = end }
    }
}

/** 从 CJK 部首补充区起都按“宽字”一字一段：中日韩文字、全角标点、谚文。 */
private const val WideCodePoint = 0x2E80
