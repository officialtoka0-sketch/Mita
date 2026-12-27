package com.mita.ai.core

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChatMsg(val id: Long, val fromUser: Boolean, var text: String, val ts: Long = System.currentTimeMillis())
data class Topic(val id: Long, var title: String, val startedAt: Long, var lastLine: String, var count: Int)

/** Long-term memory: facts about the user, topics of past discussions, tail of the last chat. Stored as JSON in filesDir. */
class MemoryStore(ctx: Context) {
    private val file = File(ctx.filesDir, "memory.json")
    val facts = mutableStateListOf<String>()
    val topics = mutableStateListOf<Topic>()
    val messages = mutableStateListOf<ChatMsg>()
    var modelStamp: String = ""
    private var lastActivity = 0L

    init { load() }

    @Synchronized
    private fun load() {
        try {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            modelStamp = o.optString("modelStamp")
            o.optJSONArray("facts")?.let { for (i in 0 until it.length()) facts.add(it.getString(i)) }
            o.optJSONArray("topics")?.let {
                for (i in 0 until it.length()) {
                    val t = it.getJSONObject(i)
                    topics.add(Topic(t.getLong("id"), t.getString("title"), t.getLong("at"), t.optString("last"), t.optInt("n")))
                }
            }
            o.optJSONArray("messages")?.let {
                for (i in 0 until it.length()) {
                    val m = it.getJSONObject(i)
                    messages.add(ChatMsg(m.getLong("id"), m.getBoolean("u"), m.getString("t"), m.getLong("ts")))
                }
            }
            lastActivity = messages.lastOrNull()?.ts ?: 0L
        } catch (_: Exception) { /* corrupted file: start fresh */ }
    }

    @Synchronized
    fun save() {
        try {
            val o = JSONObject()
            o.put("modelStamp", modelStamp)
            o.put("facts", JSONArray(facts.toList()))
            o.put("topics", JSONArray().also { a -> topics.takeLast(100).forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("at", it.startedAt).put("last", it.lastLine).put("n", it.count)) } })
            o.put("messages", JSONArray().also { a -> messages.takeLast(80).forEach { a.put(JSONObject().put("id", it.id).put("u", it.fromUser).put("t", it.text).put("ts", it.ts)) } })
            val tmp = File(file.parentFile, "memory.json.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        } catch (_: Exception) { }
    }

    fun addFact(f: String) {
        val t = f.trim().take(200)
        if (t.length < 3 || facts.any { it.equals(t, true) }) return
        facts.add(t); if (facts.size > 60) facts.removeAt(0); save()
    }
    fun removeFact(f: String) { facts.remove(f); save() }
    fun removeTopic(t: Topic) { topics.remove(t); save() }

    fun clearAll() { facts.clear(); topics.clear(); messages.clear(); save() }

    /** Adds the user's message, opens a new topic if the last activity was long ago, extracts simple facts. */
    fun onUserMessage(text: String): ChatMsg {
        val now = System.currentTimeMillis()
        if (topics.isEmpty() || now - lastActivity > 30 * 60_000L) {
            topics.add(Topic(now, text.take(60), now, text.take(80), 1))
        } else {
            topics.last().let { it.count++; it.lastLine = text.take(80) }
            topics[topics.lastIndex] = topics.last().copy()
        }
        lastActivity = now
        extractFacts(text)
        val m = ChatMsg(now, true, text)
        messages.add(m); trim(); save()
        return m
    }

    fun newAssistantMessage(): ChatMsg {
        val m = ChatMsg(System.currentTimeMillis() + 1, false, "")
        messages.add(m); return m
    }

    fun touch(m: ChatMsg, text: String) {
        val i = messages.indexOfFirst { it.id == m.id }
        if (i >= 0) messages[i] = m.copy(text = text).also { it.text = text }
    }

    private fun trim() { while (messages.size > 120) messages.removeAt(0) }

    private val factRegexes = listOf(
        Regex("""(?i)\b(меня зовут|моё имя|мое имя)\s+([\p{L}\- ]{2,30})"""),
        Regex("""(?i)\b(my name is|call me)\s+([\p{L}\- ]{2,30})"""),
        Regex("""(?i)\b(запомни(?: что)?|remember(?: that)?)[:,]?\s+(.{4,160})"""),
        Regex("""(?i)\b(я люблю|мне нравится|i love|i like)\s+(.{3,80})"""),
        Regex("""(?i)\b(я работаю|я занимаюсь|i work (?:as|on|in)|i'm working on)\s+(.{3,80})"""),
    )

    private fun extractFacts(text: String) {
        for (r in factRegexes) {
            val m = r.find(text) ?: continue
            addFact(m.value.trim().trimEnd('.', '!', ','))
        }
    }

    /** Short text for the system prompt. */
    fun promptBlock(isRu: Boolean): String {
        val sb = StringBuilder()
        if (facts.isNotEmpty()) {
            sb.append(if (isRu) "Что ты знаешь о пользователе:\n" else "What you know about the user:\n")
            facts.takeLast(30).forEach { sb.append("- ").append(it).append('\n') }
        }
        if (topics.isNotEmpty()) {
            sb.append(if (isRu) "Последние темы разговоров:\n" else "Recent topics you discussed:\n")
            topics.takeLast(8).forEach { sb.append("- ").append(it.title).append('\n') }
        }
        val tail = messages.takeLast(8)
        if (tail.isNotEmpty()) {
            sb.append(if (isRu) "Конец прошлого разговора (для продолжения):\n" else "End of the previous conversation (for continuity):\n")
            tail.forEach { sb.append(if (it.fromUser) "User: " else "Mita: ").append(it.text.take(160).replace('\n', ' ')).append('\n') }
        }
        return sb.toString()
    }
}
