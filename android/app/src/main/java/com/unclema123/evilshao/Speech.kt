package com.unclema123.evilshao

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 让软件自己出声：三条路，按「云端 → 系统 → 提示音」依次兜底，保证一定有反馈。
 *
 * 1) CLOUD  用主接口的 baseUrl + Key 调 OpenAI 兼容的 /audio/speech，合成 mp3 再播；
 * 2) SYSTEM 手机自带 TTS，离线可用，但要有中文音色；
 * 3) TONE   极短的提示音，不依赖任何引擎和网络。
 */
class Speech(context: Context) {

    enum class Mode { CLOUD, SYSTEM, TONE }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("input", Context.MODE_PRIVATE)
    private val llm = LlmClient(app)
    private val tone: ToneGenerator by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 55) }
            .getOrElse { ToneGenerator(AudioManager.STREAM_MUSIC, 40) }
    }
    private val ui = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null

    @Volatile
    var ready = false
        private set

    var tts: TextToSpeech? = null
        private set

    var onUnavailable: (() -> Unit)? = null

    /** TTS 就绪后回调一次，让界面把记住的音色装上 */
    var onReady: ((TextToSpeech) -> Unit)? = null

    var mode: Mode
        get() = runCatching { Mode.valueOf(prefs.getString("speechMode", Mode.SYSTEM.name)!!) }
            .getOrDefault(Mode.SYSTEM)
        set(value) = prefs.edit().putString("speechMode", value.name).apply()

    var cloudModel: String
        get() = prefs.getString("ttsModel", "FunAudioLLM/CosyVoice2-0.5B") ?: "FunAudioLLM/CosyVoice2-0.5B"
        set(value) = prefs.edit().putString("ttsModel", value.trim()).apply()

    var cloudVoice: String
        get() = prefs.getString("ttsVoice", "FunAudioLLM/CosyVoice2-0.5B:claire")
            ?: "FunAudioLLM/CosyVoice2-0.5B:claire"
        set(value) = prefs.edit().putString("ttsVoice", value.trim()).apply()

    /** 云端语音单独一套地址和 Key，不填就复用主接口 */
    var cloudBase: String
        get() = prefs.getString("ttsBase", "") ?: ""
        set(value) = prefs.edit().putString("ttsBase", value.trim()).apply()

    var cloudKey: String
        get() = prefs.getString("ttsKey", "") ?: ""
        set(value) = prefs.edit().putString("ttsKey", value.trim()).apply()

    init {
        tts = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) {
                runCatching {
                    tts?.language = Locale.SIMPLIFIED_CHINESE
                }
                ready = true
                tts?.let { engine -> onReady?.invoke(engine) }
            } else {
                ready = false
                onUnavailable?.invoke()
            }
        }
    }

    /** 念一句话：rate/pitch 由「腔调 + 声音面板」算好后传进来 */
    fun speak(text: String, rate: Float = 1f, pitch: Float = 1f) {
        val clean = text.replace(Regex("\\[[^\\]]{1,8}\\]"), "").trim()
        if (clean.isEmpty()) return
        when (mode) {
            Mode.CLOUD -> if (!speakCloud(clean)) speakSystem(clean, rate, pitch) { ding() }
            Mode.SYSTEM -> speakSystem(clean, rate, pitch) { ding() }
            Mode.TONE -> ding()
        }
    }

    fun say(text: String, rate: Float, pitch: Float) = speak(text, rate, pitch)

    private fun speakSystem(text: String, rate: Float, pitch: Float, fallback: () -> Unit) {
        val engine = tts
        if (!ready || engine == null) {
            fallback()
            return
        }
        runCatching {
            engine.stop()
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "s" + System.currentTimeMillis())
        }.onFailure { fallback() }
    }

    /** 云端语音合成：成功返回 true，失败返回 false（交给上层兜底） */
    fun speakCloud(text: String): Boolean {
        val base = (cloudBase.ifBlank { llm.baseUrl }).trim().trimEnd('/')
        val key = cloudKey.ifBlank { llm.apiKey }.trim()
        if (base.isEmpty() || key.isEmpty()) return false
        val body = buildString {
            append("{\"model\":\"").append(esc(cloudModel)).append("\",")
            append("\"input\":\"").append(esc(text.take(600))).append("\",")
            append("\"voice\":\"").append(esc(cloudVoice)).append("\",")
            append("\"response_format\":\"mp3\"}")
        }
        val cache = File(app.cacheDir, "tts.mp3")
        thread(name = "cloud-tts") {
            var ok = false
            try {
                val conn = (URL("$base/audio/speech").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 20_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $key")
                }
                conn.outputStream.use { it.write(body.toByteArray()) }
                val code = conn.responseCode
                if (code in 200..299) {
                    conn.inputStream.use { input ->
                        FileOutputStream(cache).use { out -> input.copyTo(out) }
                    }
                    ok = true
                } else {
                    Log.d("EvilShao", "cloud tts failed: HTTP $code")
                }
                conn.disconnect()
            } catch (e: Exception) {
                Log.d("EvilShao", "cloud tts error: ${e.message}")
            }
            if (ok) {
                ui.post { playFile(cache) ?: ding() }
            } else {
                ui.post { speakSystem(text, 1f, 1f) { ding() } }
            }
        }
        return true
    }

    private fun esc(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")

    private fun playFile(file: File): Boolean? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { it.release() }
                prepare()
                start()
            }
            true
        }.getOrNull()
    }

    /** 兜底提示音：短促两声，不吵 */
    fun ding() {
        // 先放自带的 chime（不依赖任何引擎），失败再退 ToneGenerator
        if (playChime()) return
        runCatching {
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 120)
        }
    }

    /** 播放内置提示音，返回是否真的开始播 */
    fun playChime(): Boolean {
        val id = app.resources.getIdentifier("chime", "raw", app.packageName)
        if (id == 0) return false
        return runCatching {
            player?.release()
            val af = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            player = MediaPlayer.create(app, id) ?: return false
            player?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player?.setVolume(1f, 1f)
            player?.setOnCompletionListener { it.release() }
            player?.start()
            Log.d("EvilShao", "chime played, vol=" + af.getStreamVolume(AudioManager.STREAM_MUSIC) +
                "/" + af.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            true
        }.getOrDefault(false)
    }

    /** 把媒体音量至少抬到 60%，避免“静音导致没声音” */
    fun ensureAudibleVolume(): Int {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = maxOf(now, (max * 0.6f).toInt())
        if (target > now) runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
        return am.getStreamVolume(AudioManager.STREAM_MUSIC)
    }

    /** 声音自检：把每层状态拼成一段文字，面板里直接显示 */
    fun selfTest(): String {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val ringer = am.ringerMode
        val enginePkg = runCatching { tts?.defaultEngine }.getOrNull() ?: "(无)"
        val voiceCount = runCatching { tts?.voices?.count { it.locale?.language == "zh" } ?: 0 }.getOrDefault(0)
        val langOk = runCatching {
            val r = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
            r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }.getOrDefault(false)
        val lines = mutableListOf<String>()
        lines += "媒体音量：$vol / $max" + if (vol == 0) "（静音！已尝试调高）" else ""
        lines += "铃声模式：" + when (ringer) {
            AudioManager.RINGER_MODE_SILENT -> "静音"
            AudioManager.RINGER_MODE_VIBRATE -> "振动"
            else -> "正常"
        }
        lines += "TTS 引擎：$enginePkg"
        lines += "TTS 就绪：" + if (ready) "是" else "否"
        lines += "中文音色数：$voiceCount" + if (voiceCount == 0) "（这层没法用中文）" else ""
        lines += "中文可设：" + if (langOk) "是" else "否"
        lines += "当前方式：" + when (mode) {
            Mode.CLOUD -> "云端（需要接口支持 /audio/speech）"
            Mode.SYSTEM -> "系统语音"
            Mode.TONE -> "仅提示音"
        }
        lines += "朗读开关：" + if (prefs.getBoolean("voice", false)) "开" else "关（菜单→朗读）"
        ensureAudibleVolume()
        val chimeOk = playChime()
        lines += "提示音播放：" + if (chimeOk) "已播放" else "失败"
        return lines.joinToString("\n")
    }
}