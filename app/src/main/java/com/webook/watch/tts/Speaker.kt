package com.webook.watch.tts

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.reecedunn.espeak.SpeechSynthesis
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 朗读器。三种引擎可切换（设置里选）：
 *
 *   auto    —— 有内置就用内置（默认）。我们自带引擎，不依赖系统装没装 TTS。
 *   builtin —— 强制内置 eSpeak NG。
 *   system  —— 强制系统 / 第三方 TTS，可选指定包名（讯飞、Google 等）。
 *
 * 「关不掉」那个 bug 的根因：旧实现 stop() 只调了 TTS.stop()，
 * 系统 TTS 的音频早就排进 AudioTrack 了，stop 只是不再产生新内容，
 * 缓冲区里那几百毫秒到几秒的声音照样放完 —— 听起来就是「按了没用」。
 * 现在：内置引擎走 flush()，系统引擎调 stop() 后立刻 shutdown 掉当前实例并重建，
 * 同时用一个代际号把旧回调全部作废，上层不会再收到迟到的 onDone。
 */
class Speaker(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext

    @Volatile private var builtin: SpeechSynthesis? = null
    private var system: TextToSpeech? = null

    @Volatile private var builtinReady = false
    @Volatile private var systemReady = false
    private val initStarted = AtomicBoolean(false)

    /** 每次 stop/换引擎都 +1，迟到的回调凭它作废 */
    @Volatile private var generation = 0

    var onDone: (() -> Unit)? = null
    var rate: Float = 0.95f
        set(value) {
            field = value
            system?.setSpeechRate(value)
            builtin?.setRate((175 * builtinRate).toInt().coerceIn(80, 449))
        }

    /** 内置 eSpeak 的独立语速（0.5×～2.0×，默认 1.0× = 175 wpm）。 */
    var builtinRate: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.5f, 2.0f)
            builtin?.setRate((175 * field).toInt().coerceIn(80, 449))
        }

    /** 引擎偏好：auto / builtin / system */
    var engineMode: String = "auto"
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    /** 外接第三方 TTS 包名；空 = 系统默认 */
    var enginePackage: String = ""
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    val available: Boolean get() = when (engineMode) {
        "system" -> systemReady
        "builtin" -> builtinReady
        else -> builtinReady || systemReady
    }

    /** 当前真正在用的引擎，给设置页显示 */
    val engineName: String
        get() = when {
            engineMode == "system" && systemReady -> "系统 TTS"
            builtinReady -> "内置 eSpeak"
            systemReady -> "系统 TTS"
            else -> "不可用"
        }

    init { rebuild() }

    /** 按当前偏好（重新）建引擎。stop 掉旧的，旧回调凭 generation 作废。 */
    private fun rebuild() {
        generation++
        // 捕获“本代”代际号：后台线程完成时靠它判断自己是否已被新的 rebuild 取代。
        // 必须在 generation++ 之后取，否则拿到的是上一代的值，判断会永远误判为“已失效”。
        val gen = generation
        stopAll()
        builtinReady = false
        systemReady = false
        builtin = null
        system = null
        initStarted.set(false)

        val wantSystem = engineMode == "system"
        thread(name = "wearbook-tts-init") {
            if (!wantSystem) {
                val engine = try {
                    BuiltinTts.create(appContext) { onDone?.invoke() }
                } catch (t: Throwable) {
                    Log.e(TAG, "builtin init failed", t); null
                }
                // 关键：把引擎赋给字段之前先验代际。构造 Speaker 后 MainActivity 立刻设
                // engineMode / enginePackage，会连续触发多次 rebuild；晚完成的旧线程若直接
                // 赋值，就会用过期数据覆盖 builtin/builtinReady，导致 AudioTrack 泄漏和回调错乱。
                if (gen != generation) {
                    // 已被新一代取代：刚建好的引擎没人接管，必须自己 shutdown 掉再退出线程，
                    // 绝不能赋给字段。
                    engine?.shutdown()
                    Log.w(TAG, "stale builtin engine discarded (gen=$gen, now=$generation)")
                    return@thread
                }
                if (engine != null) {
                    engine.setRate((175 * builtinRate).toInt().coerceIn(80, 449))
                    builtin = engine
                    builtinReady = true
                    Log.i(TAG, "builtin engine ready")
                    // auto 模式下内置成功就不再去碰系统 TTS 了
                    return@thread
                }
                Log.w(TAG, "builtin unavailable, falling back to system TTS")
            }
            // 同样要确认本代仍然有效：过期的线程不要再去创建系统引擎。
            if (gen != generation) return@thread
            initSystem(gen)
        }
    }

    /**
     * 创建系统 TTS 引擎。gen 是调用方（rebuild/stop）捕获的代际号。
     * 用一个捕获了 gen 的独立 OnInitListener，而不是把 this 传进去 —— 这样每个引擎
     * 的回调都带着“自己那一代”的标记，才不会把过期引擎的回调误认成当前的。
     */
    private fun initSystem(gen: Int) {
        if (!initStarted.compareAndSet(false, true)) return
        val listener = TextToSpeech.OnInitListener { status -> onInit(status, gen) }
        try {
            val engine = if (enginePackage.isNotBlank()) {
                TextToSpeech(appContext, listener, enginePackage)
            } else {
                TextToSpeech(appContext, listener)
            }
            // 构造返回后才发现已被新一代取代：这个引擎没人接管，立刻 shutdown 掉，
            // 绝不赋给 system 字段（否则会覆盖新引擎、泄漏 AudioTrack）。
            if (gen != generation) {
                engine.shutdown()
                Log.w(TAG, "stale system engine discarded (gen=$gen, now=$generation)")
                return
            }
            system = engine
        } catch (e: Exception) {
            Log.e(TAG, "system TTS init threw", e)
            systemReady = false
        }
    }

    /** 兼容“直接把 Speaker 当 OnInitListener 用”的路径；内部统一走带代际的重载。 */
    override fun onInit(status: Int) {
        onInit(status, generation)
    }

    private fun onInit(status: Int, gen: Int) {
        // 回调可能迟到。只要 generation 被 stop/rebuild/shutdown 改过，
        // 这个回调就属于已废弃的引擎：既不能置 systemReady（否则 speak() 会把
        // 过期实例当成可用），也不能把它当成当前 system 使用。
        if (gen != generation) {
            Log.w(TAG, "stale system TTS init callback ignored (gen=$gen, now=$generation)")
            return
        }
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "system TTS init status=$status")
            systemReady = false; return
        }
        val t = system ?: return
        val r = t.setLanguage(Locale.SIMPLIFIED_CHINESE)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            t.setLanguage(Locale.getDefault())
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (gen == generation) onDone?.invoke()
            }
            @Deprecated("legacy") override fun onError(utteranceId: String?) {
                if (gen == generation) onDone?.invoke()
            }
        })
        systemReady = true
        Log.i(TAG, "system engine ready: " + t.defaultEngine)
    }

    fun speak(text: String) {
        val gen = generation
        val b = builtin
        if (builtinReady && b != null && engineMode != "system") {
            b.setVoice(BuiltinTts.voiceFor(text))
            b.setRate((175 * builtinRate).toInt().coerceIn(80, 449))
            b.speak(text)
            return
        }
        val t = system ?: return
        if (!systemReady) return
        t.setSpeechRate(rate)
        // QUEUE_FLUSH：新的一句进来先把没念完的丢掉，避免叠音
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wearbook-$gen")
    }

    /**
     * 立刻静音。
     *
     * 两路都停，并且**不用等回调**：内置引擎会在 nativeSynthCallback 里被 abort 标志挡住，
     * 同时 AudioTrack.flush() 把已缓冲的声音清空；系统 TTS 那边 stop() 之后
     * 再重建一个实例，确保 AudioTrack 被释放（有些 ROM 的 stop 是假的）。
     */
    fun stop() {
        generation++
        val gen = generation
        stopAll()
        // 系统引擎：stop 之后实例可能还在偷偷播，重建一个干净的
        if (system != null) {
            try { system?.shutdown() } catch (e: Exception) {}
            system = null
            systemReady = false
            val wasSystem = engineMode == "system" || !builtinReady
            if (wasSystem) initStarted.set(false)
            if (wasSystem) initSystem(gen)
        }
    }

    private fun stopAll() {
        try { builtin?.stop() } catch (e: Exception) {}
        try { system?.stop() } catch (e: Exception) {}
    }

    fun shutdown() {
        generation++
        stopAll()
        try { builtin?.shutdown() } catch (e: Exception) {}
        builtin = null
        builtinReady = false
        try { system?.shutdown() } catch (e: Exception) {}
        system = null
        systemReady = false
    }

    /**
     * 枚举机器上所有可用的 TTS 引擎（给设置页选「外接第三方」用）。
     * 返回 包名 -> 显示名。
     */
    fun availableEngines(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        try {
            val pm = appContext.packageManager
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            for (ri in pm.queryIntentServices(intent, 0)) {
                val pkg = ri.serviceInfo?.packageName ?: continue
                val label = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (e: Exception) { pkg }
                out[pkg] = label
            }
        } catch (e: Exception) {
            Log.e(TAG, "query TTS engines failed", e)
        }
        return out
    }

    private companion object { const val TAG = "WearBookSpeaker" }
}
