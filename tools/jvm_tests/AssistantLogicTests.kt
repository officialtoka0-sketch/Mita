import com.mita.ai.gesture.*
import com.mita.ai.avatar.*
import kotlin.math.*

var fails = 0
fun check(c: Boolean, msg: String) { if (!c) { fails++; println("FAIL: $msg") } }

fun parse(chunks: List<String>): Pair<List<Segment>, String> {
    val segs = ArrayList<Segment>(); var vis = ""
    val p = TagParser({ segs.add(it) }, { vis = it })
    for (c in chunks) p.feed(c); p.finish()
    return segs to vis
}

fun main() {
    // ---- TagParser ----
    var (s, v) = parse(listOf("[wa", "ve] При", "вет! [smile_gentle] Как дела", "? Ну ра", "сскажи."))
    println("T1 " + s.map { it.tags to it.text })
    check(s.size >= 2 && s[0].tags == listOf("wave") && s[0].text == "Привет!" && s[1].tags == listOf("smile_gentle") && s[1].text.startsWith("Как дела?"), "tags split over chunks")
    val (s2, v2) = parse(listOf("<think>\nhmm, user says [wave] hi.\n</think>\n\n[nod] Ага! Понятно."))
    println("T2 " + s2.map { it.tags to it.text } + " vis=" + v2.trim())
    check(s2.all { !it.text.contains("think") && !it.text.contains("hmm") } && s2.any { it.tags == listOf("nod") }, "think block removed")
    val (s3, _) = parse("<think>\n\n</think>\n\nHello there! I am fine.".chunked(3))
    println("T3 " + s3.map { it.tags to it.text }); check(s3.joinToString(" ") { it.text } == "Hello there! I am fine.", "empty think + tiny chunks")
    val (s4, _) = parse(listOf("Цена 3.14 рубля. 2 < 3 и [remember:любит чай] окей. [tp]"))
    println("T4 " + s4.map { it.tags to it.text }); check(s4.any { it.tags.contains("remember:любит чай") }, "remember tag"); check(s4.last().tags == listOf("tp"), "trailing tag-only segment")
    val (s5, v5) = parse(listOf("Привет *мир* # тест `код`. [не закрыт"))
    println("T5 " + s5.map { it.tags to it.text } + " vis=" + v5); check(s5.none { it.text.contains('*') || it.text.contains('#') || it.text.contains('`') }, "markdown stripped")
    val (s6, _) = parse(listOf("Ха-ха... Да ну? Правда!!! Ладно."))
    println("T6 " + s6.map { it.text }); check(s6.size >= 2, "ellipsis/multi punct split")

    // ---- Gestures registry ----
    val ids = Gestures.all.keys
    println("GESTURES " + ids.size + " cats=" + Gestures.categories.mapValues { it.value.size })
    check(ids.size == 168 + 0 || ids.size >= 168, "gesture count ${ids.size}")
    for (a in listOf("hi","hello","bye","smile","laugh","yes","no","sad","angry","shy","blush","dance","teleport","heart","kiss","think","sleep","walk","jump","love","cry","happy","surprise","tp_random")) check(Gestures.get(a) != null, "alias $a")
    for (g in Gestures.all.values) {
        check(g.dur > 0.5f && g.dur < 10f, "${g.id} dur ${g.dur}")
        for ((j, vv) in g.pose) check(vv.p.isFinite() && vv.r.isFinite() && vv.y.isFinite() && abs(vv.p) <= 180 && abs(vv.r) <= 180 && abs(vv.y) <= 180, "${g.id} pose $j $vv")
        for (o in g.osc) check(o.amp.isFinite() && o.hz in 0.05f..12f, "${g.id} osc $o")
        for ((e, w) in g.expr) check(w in 0f..1f, "${g.id} expr $e $w")
    }

    // ---- Avatar driver simulation ----
    Avatar.sleeping(false)
    val dt = 1f / 30f
    for (g in Gestures.all.values) {
        if (g.cat == "state") continue
        Avatar.play(g.id)
        var t = 0f; var maxScale = 0f; var minScale = 9f
        while (t < g.dur + 2.5f) {
            val f = Avatar.step(dt); t += dt
            for (i in 0 until f.n) check(f.p[i].isFinite() && f.r[i].isFinite() && f.y[i].isFinite() && abs(f.p[i]) < 400 && abs(f.r[i]) < 400, "${g.id} NaN/huge joint $i at $t")
            for (c in f.ch.indices) check(f.ch[c].isFinite() && f.ch[c] in -0.01f..1.01f, "${g.id} channel $c=${f.ch[c]}")
            check(f.rootScale.isFinite() && f.rootScale > 0f && f.rootScale <= 1.01f, "${g.id} rootScale ${f.rootScale}")
            check(f.rootYaw.isFinite(), "${g.id} yaw")
            maxScale = max(maxScale, f.rootScale); minScale = min(minScale, f.rootScale)
        }
        check(Avatar.currentGesture == null, "${g.id} did not finish")
    }
    // sleeping ignores non-state gestures
    Avatar.sleeping(true); Avatar.play("wave"); Avatar.step(dt); check(Avatar.currentGesture == null, "wave must be ignored while sleeping")
    Avatar.play("wake_up"); Avatar.step(dt)
    // mouth/lipsync
    Avatar.sleeping(false); Avatar.mouth(1f); var f = Avatar.step(dt); repeat(10) { f = Avatar.step(dt) }
    check(f.ch[Ch.MOUTH.ordinal] > 0.8f, "mouth follows level ${f.ch[Ch.MOUTH.ordinal]}")
    // ---- Math3D ----
    val q = Quat.axisAngle(Vec(0.3f, 0.5f, 0.2f), 73f)
    val m = M4.compose(Vec(1f, 2f, 3f), q, Vec(2f, 2f, 2f)); val q2 = M4.rotation(m)
    check(abs(q.w * q2.w + q.x * q2.x + q.y * q2.y + q.z * q2.z).let { abs(it - 1f) < 1e-4f }, "quat<->matrix roundtrip")
    val r = q.rotate(Vec.X); val r2 = Vec(m[0] / 2f, m[1] / 2f, m[2] / 2f); check((r - r2).len() < 1e-4f, "rotate == matrix column")
    println(if (fails == 0) "ALL JVM TESTS PASSED" else "FAILURES: $fails")
}
