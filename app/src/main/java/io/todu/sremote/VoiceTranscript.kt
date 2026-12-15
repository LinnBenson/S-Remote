package io.todu.sremote

/** 同一时间位置只保留最新修订。整句定稿覆盖句内分块，保留不同时刻重复说出的内容。 */
internal class VoiceTranscript {
    private val sentences = sortedMapOf<Double, String>()
    private val chunks = sortedMapOf<Double, String>()
    private var draft = ""
    var preview = ""
        private set

    fun update(text: String, final: Boolean, sentence: Boolean, start: Double) {
        if (text.isBlank()) return
        if (sentence && final) {
            val last = if (sentences.isEmpty()) null else sentences.lastKey()
            // 缺少时间戳时不能让所有句子共用 NaN 键。
            val position = when {
                start.isFinite() -> start
                last == null -> 0.0
                sentences[last] == text -> return
                else -> Math.nextUp(last)
            }
            val revision = last != null && position <= last
            sentences[position] = text
            if (!revision) {
                chunks.clear()
                draft = ""
            }
            preview = sentences.values.joinToString("") + draft
            return
        }
        if (start.isFinite() && sentences.isNotEmpty() && start <= sentences.lastKey()) return
        val prefix = chunks.headMap(start).values.joinToString("")
        // 部分响应携带了前面分块的全文，只保存新增长度，避免下一帧又拼接一次。
        val suffix = if (prefix.isNotEmpty() && text.length > prefix.length) text.removePrefix(prefix) else text
        draft = prefix + suffix
        preview = sentences.values.joinToString("") + draft
        if (final) chunks[start] = suffix
    }

    fun finish(text: String): String {
        val last = preview.trim()
        val full = text.trim()
        if (full.isEmpty()) return last
        if (last.isNotEmpty() && full.startsWith(last) && full.substring(last.length).trim() == last &&
            sentences.values.joinToString("").trim() == last) return last
        return full
    }
}
