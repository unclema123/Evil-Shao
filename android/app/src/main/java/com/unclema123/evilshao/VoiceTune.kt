package com.unclema123.evilshao

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/**
 * 发音的口味。
 *
 * 系统 TTS 的音色是装好的，学不了某个人的嗓子；能学的是「你爱听哪个音色、
 * 多快、多高」——挑一次、记下来，之后每次朗读都用这套。
 *
 * 数值和 ToneProfile（她自己的腔调）是叠乘/叠加关系：
 *   语速 = tone.speechRate() * rateMul
 *   音调 = tone.pitch() + pitchAdd
 */
class VoiceTune(context: Context) {

    private val prefs = context.getSharedPreferences("input", Context.MODE_PRIVATE)

    var voiceName: String = prefs.getString("tts_voice", "") ?: ""
        private set

    /** 讯飞这类引擎的 name 全是「ZH」，只靠名字分不出音色，得连 locale 一起记 */
    var voiceLocale: String = prefs.getString("tts_voice_locale", "") ?: ""
        private set
    var rateMul: Float = prefs.getFloat("tts_rate", 1f)
        private set
    var pitchAdd: Float = prefs.getFloat("tts_pitch", 0f)
        private set

    fun setVoice(name: String, locale: String = "") {
        voiceName = name
        voiceLocale = locale
        save()
    }

    fun stepRate(delta: Float) {
        rateMul = (rateMul + delta).coerceIn(0.70f, 1.40f)
        save()
    }

    fun stepPitch(delta: Float) {
        pitchAdd = (pitchAdd + delta).coerceIn(-0.25f, 0.35f)
        save()
    }

    fun reset() {
        rateMul = 1f
        pitchAdd = 0f
        save()
    }

    private fun save() {
        prefs.edit()
            .putString("tts_voice", voiceName)
            .putString("tts_voice_locale", voiceLocale)
            .putFloat("tts_rate", rateMul)
            .putFloat("tts_pitch", pitchAdd)
            .apply()
    }

    /** 机器上所有中文音色，女声/高质量排前面 */
    fun chineseVoices(tts: TextToSpeech?): List<Voice> {
        val all = try {
            tts?.voices?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        return all.filter { v ->
            v.locale != null && v.locale.language == "zh" && v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
        }.sortedWith(
            compareByDescending<Voice> { score(it) }.thenBy { it.name }
        )
    }

    private fun score(v: Voice): Int {
        var s = 0
        val n = v.name.lowercase()
        if (n.contains("female") || n.contains("woman") || n.contains("女")) s += 40
        if (v.locale.country.equals("CN", true)) s += 20
        if (!n.contains("network")) s += 10          // 本地的优先，离线也能念
        if (v.quality >= Voice.QUALITY_HIGH) s += 15
        if (v.latency <= Voice.LATENCY_LOW) s += 5
        return s
    }

    /** 当前选中的音色；没选过就挑分数最高的那个 */
    fun currentVoice(tts: TextToSpeech?): Voice? {
        val list = chineseVoices(tts)
        if (list.isEmpty()) return null
        // 名字一样时（讯飞三个音色都叫 ZH）再比 locale，否则会同时打勾
        return list.firstOrNull {
            it.name == voiceName && (voiceLocale.isBlank() || it.locale?.toString() == voiceLocale)
        } ?: list.first()
    }

    fun rate(base: Float): Float = (base * rateMul).coerceIn(0.5f, 2.0f)

    fun pitch(base: Float): Float = (base + pitchAdd).coerceIn(0.6f, 1.6f)
}