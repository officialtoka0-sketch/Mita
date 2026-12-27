package com.mita.ai.gesture

/** One speakable piece of the reply together with the tags (gestures/commands) that came right before it. */
data class Segment(val text: String, val tags: List<String>)

/**
 * Incremental parser of the LLM token stream.
 * - removes <think>...</think> blocks (Qwen3 reasoning)
 * - cuts out [tags] and attaches them to the next sentence
 * - emits complete sentences for TTS
 */
class TagParser(private val onSegment: (Segment) -> Unit, private val onVisibleText: (String) -> Unit) {
    private val text = StringBuilder()
    private val tagBuf = StringBuilder()
    private val htmlBuf = StringBuilder()
    private var inTag = false
    private var inHtml = false
    private var inThink = false
    private var tags = ArrayList<String>()
    private val visible = StringBuilder()

    fun feed(chunk: String) {
        for (c in chunk) step(c)
        onVisibleText(visible.toString())
    }

    private fun step(c: Char) {
        if (inHtml) {
            // only <think>, </think> (and similar word tags) are swallowed; anything else that starts with '<' is plain text
            val first = htmlBuf.length == 1
            if (first && !(c.isLetter() || c == '/')) { abortHtml(c); return }
            htmlBuf.append(c)
            if (c == '>') {
                val t = htmlBuf.toString().lowercase()
                inHtml = false
                when {
                    t.startsWith("<think") -> inThink = true
                    t.startsWith("</think") -> inThink = false
                    !inThink -> addText(htmlBuf.toString())
                }
                htmlBuf.clear()
            } else if (htmlBuf.length > 12) abortHtml(null)
            return
        }
        if (c == '<') { inHtml = true; htmlBuf.append(c); return }
        if (inThink) return
        if (inTag) {
            if (c == ']') {
                inTag = false
                val t = tagBuf.toString().trim().lowercase()
                tagBuf.clear()
                if (t.isNotEmpty()) {
                    if (text.isNotBlank()) flush()          // the tag belongs to the NEXT sentence
                    tags.add(t)
                }
            } else {
                tagBuf.append(c)
                if (tagBuf.length > 60) { inTag = false; addText("[" + tagBuf); tagBuf.clear() }
            }
            return
        }
        if (c == '[') { inTag = true; return }
        addText(c.toString())
    }

    /** '<' did not start a think tag: emit it as text and re-process the characters that followed it. */
    private fun abortHtml(next: Char?) {
        val rest = htmlBuf.substring(1)
        htmlBuf.clear(); inHtml = false
        if (!inThink) addText("<")
        for (ch in rest) step(ch)
        if (next != null) step(next)
    }

    private fun addText(s: String) {
        text.append(s); visible.append(s)
        // sentence boundary: . ! ? … or newline, followed by what we already have
        val last = s.last()
        if (last == '\n' || ((last == '.' || last == '!' || last == '?' || last == '…') && text.length >= 12)) flush()
        else if (text.length > 220 && (last == ',' || last == ' ')) flush()
    }

    private fun flush() {
        val t = text.toString().replace(Regex("[*_#`~]"), "").trim()
        text.clear()
        if (t.isEmpty() && tags.isEmpty()) return
        onSegment(Segment(t, tags)); tags = ArrayList()
    }

    fun finish() {
        if (inTag) { inTag = false; tagBuf.clear() }
        flush()
        onVisibleText(visible.toString())
    }
}
