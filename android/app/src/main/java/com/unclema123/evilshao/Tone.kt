package com.unclema123.evilshao

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/**
 * 学「她自己的腔调」——不是学说什么，是学怎么说。
 *
 * 从她说过的话里统计四件事：
 *   - 句子长短（平均字数）
 *   - 爱用哪个语气词收尾（呀/啦/呢/吧…）
 *   - 句尾落在什么标点上（省略号 / 感叹号 / 问号 / 干脆不带）
 *   - 爱不爱叠词（哈哈、慢慢、好好）
 *
 * 学到之后用在三处：
 *   1. 走大模型时，往提示词里加一句「她的腔调」；
 *   2. 本地语料选出来的句子，按腔调换句尾标点、偶尔补一个语气词；
 *   3. 朗读时按腔调调语速和音调（短句多、语气词多 → 稍快稍高）。
 *
 * 数据存在 files/tone.json，全程离线。
 */
class ToneProfile(context: Context) {

    private val file = File(context.filesDir, "tone.json")

    var samples = 0
        private set
    var totalChars = 0
        private set
    var ellipsisEnds = 0
        private set
    var exclaimEnds = 0
        private set
    var questionEnds = 0
        private set
    var plainEnds = 0
        private set
    var redup = 0
        private set

    private val particles = HashMap<String, Int>()

    private val particleList = listOf(
        "啊", "呀", "呢", "吧", "哈", "嘛", "哦", "咯", "嗯", "唉", "呗", "啦", "诶", "哟"
    )
    private val redupRe = Regex("([\\u4e00-\\u9fa5])\\1")

    init {
        load()
    }

    val avgLen: Int
        get() = if (samples == 0) 0 else totalChars / samples

    fun observe(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return

        samples++
        totalChars += t.length

        val tail = t.last()
        when {
            t.endsWith("…") || t.endsWith("...") -> ellipsisEnds++
            tail == '！' || tail == '!' -> exclaimEnds++
            tail == '？' || tail == '?' -> questionEnds++
            tail == '。' || tail == '.' -> Unit          // 普通句号，不算特征
            else -> plainEnds++                           // 干脆没标点
        }

        for (p in particleList) {
            var i = t.indexOf(p)
            while (i >= 0) {
                particles[p] = (particles[p] ?: 0) + 1
                i = t.indexOf(p, i + p.length)
            }
        }
        redup += redupRe.findAll(t).count()
        save()
    }

    fun rebuild(lines: List<String>) {
        samples = 0
        totalChars = 0
        ellipsisEnds = 0
        exclaimEnds = 0
        questionEnds = 0
        plainEnds = 0
        redup = 0
        particles.clear()
        lines.forEach { observe(it) }
        save()
    }

    /** 她最常用的语气词（至少用过两次才算） */
    fun topParticle(): String? {
        val best = particles.entries.maxByOrNull { it.value } ?: return null
        return if (best.value >= 2) best.key else null
    }

    /** 给大模型的一句话腔调说明；样本太少就返回空 */
    fun hint(): String {
        if (samples < 3) return ""
        val sb = StringBuilder("她的腔调：")
        sb.append(
            when {
                avgLen <= 8 -> "句子很短，常常三五个字"
                avgLen <= 16 -> "句子偏短，多在十几个字"
                avgLen <= 26 -> "句子中等长度"
                else -> "句子偏长，爱把话展开说"
            }
        )
        topParticle()?.let { sb.append("；习惯用「").append(it).append("」收尾") }
        if (ellipsisEnds * 4 > samples) sb.append("；句尾常落成省略号")
        if (exclaimEnds * 4 > samples) sb.append("；感叹号用得勤")
        else if (exclaimEnds * 8 < samples) sb.append("；几乎不用感叹号")
        if (plainEnds * 2 > samples) sb.append("；常常不带标点")
        if (redup * 8 > samples) sb.append("；爱用叠词")
        return sb.toString()
    }

    /**
     * 本地语料选出来的句子按腔调微调：
     * 只动句尾——换标点、补一个她惯用的语气词，不改中间的意思。
     */
    fun recast(reply: String, rnd: Random = Random.Default): String {
        if (samples < 4 || reply.isBlank()) return reply
        var s = reply.trim()

        // 1. 句尾标点对齐她的习惯
        val tail = s.last()
        if (ellipsisEnds * 4 > samples) {
            if (tail == '。') s = s.dropLast(1) + "…"
            else if ((tail == '！' || tail == '!') && exclaimEnds * 6 < samples) s = s.dropLast(1) + "…"
        } else if ((tail == '！' || tail == '!') && exclaimEnds * 6 < samples) {
            s = s.dropLast(1) + "。"
        }

        // 2. 偶尔补一个她惯用的语气词
        val p = topParticle()
        if (p != null && s.length <= 18 && rnd.nextFloat() < 0.35f) {
            val endPunct = if (s.last() in "。！？…") s.last().toString() else ""
            val core = if (endPunct.isEmpty()) s else s.dropLast(1)
            if (core.isNotEmpty() && !core.contains(p)) s = core + p + endPunct
        }
        return s
    }

    /** 朗读语速：短句多 → 稍快；长句多 → 稍慢 */
    fun speechRate(): Float = when {
        samples < 4 -> 1.0f
        avgLen <= 8 -> 1.08f
        avgLen >= 26 -> 0.92f
        else -> 1.0f
    }.coerceIn(0.85f, 1.2f)

    /** 朗读音调：语气词用得越多，调门略高一点 */
    fun pitch(): Float {
        if (samples < 4) return 1.0f
        val particleTotal = particles.values.sum()
        val density = particleTotal.toFloat() / samples
        return (1.0f + density * 0.02f).coerceIn(0.95f, 1.12f)
    }

    /** 给「学习」面板看的一句话 */
    fun summary(): String {
        if (samples < 4) return "腔调：还没学够（她说过 $samples 句）"
        val p = topParticle() ?: "—"
        val end = when {
            ellipsisEnds * 4 > samples -> "省略号"
            exclaimEnds * 4 > samples -> "感叹号"
            plainEnds * 2 > samples -> "不带标点"
            else -> "句号"
        }
        return "腔调：平均 $avgLen 字 · 爱用「$p」 · 句尾常是$end · " +
            "语速 ${"%.2f".format(speechRate())} / 音调 ${"%.2f".format(pitch())}（样本 $samples）"
    }

    // ---------- 存取 ----------

    private fun save() {
        try {
            val o = JSONObject()
            o.put("samples", samples)
            o.put("chars", totalChars)
            o.put("ellipsis", ellipsisEnds)
            o.put("exclaim", exclaimEnds)
            o.put("question", questionEnds)
            o.put("plain", plainEnds)
            o.put("redup", redup)
            val p = JSONObject()
            particles.forEach { (k, v) -> p.put(k, v) }
            o.put("particles", p)
            file.writeText(o.toString())
        } catch (_: Exception) {
        }
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            samples = o.optInt("samples", 0)
            totalChars = o.optInt("chars", 0)
            ellipsisEnds = o.optInt("ellipsis", 0)
            exclaimEnds = o.optInt("exclaim", 0)
            questionEnds = o.optInt("question", 0)
            plainEnds = o.optInt("plain", 0)
            redup = o.optInt("redup", 0)
            val p = o.optJSONObject("particles")
            if (p != null) {
                for (k in p.keys()) particles[k] = p.optInt(k, 0)
            }
        } catch (_: Exception) {
        }
    }
}