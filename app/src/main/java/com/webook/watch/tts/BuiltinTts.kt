package com.webook.watch.tts

import android.content.Context
import android.util.Log
import com.webook.watch.BuildConfig
import com.reecedunn.espeak.SpeechSynthesis
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 内置朗读引擎（eSpeak NG 精简版）。
 *
 * 为什么要有这个：很多手表（尤其是国内品牌的 Wear OS / 类 Wear 系统）出厂**根本没装
 * 任何 TTS 引擎**，系统 TextToSpeech 初始化直接失败。这种机器上「朗读」按钮永远是灰的。
 * 这里把 eSpeak NG 的引擎 so + 中文/英文数据打包进 APK，完全不依赖系统 TTS。
 *
 * 体积账（为什么不是 10MB）：
 *   - 官方 APK 9.96MB 里 res/t8.zip 占 8.79MB，装了 **401 个**语言数据文件，
 *     其中 ru_dict 一个就 8.5MB；
 *   - 这里只留普通话 cmn_dict（1.53MB）和英文 en_dict（168KB），
 *     加上 phondata/phonindex/phontab/intonations 与 voices/lang 定义，压缩后 **1.0MB**；
 *   - so 只留手表真正会用的 ABI。
 *
 * 数据落地：assets/espeak-ng-data.zip 首次启动解到
 *   filesDir/espeak-engine/espeak-ng-data/
 * 之后每次直接复用（用版本文件判断要不要重解）。
 */
object BuiltinTts {

    private const val TAG = "WearBookBuiltinTts"
    private const val ASSET_ZIP = "espeak-ng-data.zip"
    private const val DATA_VERSION = "1"
    private const val ENGINE_DIR = "espeak-engine"
    private const val DATA_DIR = "espeak-ng-data"

    @Volatile private var extracted = false
    @Volatile private var zipReady = false

    /** 引擎数据父目录（里面是 espeak-ng-data/），没准备好返回 null。 */
    fun ensureData(context: Context): File? {
        // lite 版根本没打包引擎 so 和语言数据，连碰都别碰
        if (!BuildConfig.BUILTIN_TTS) return null
        val engineDir = File(context.filesDir, ENGINE_DIR)
        val dataDir = File(engineDir, DATA_DIR)
        val stamp = File(engineDir, "version")

        if (extracted || (stamp.exists() && stamp.readText().trim() == DATA_VERSION
                    && File(dataDir, "phondata").exists())) {
            extracted = true
            return engineDir
        }

        synchronized(this) {
            if (extracted) return engineDir
            try {
                if (dataDir.exists()) dataDir.deleteRecursively()
                dataDir.mkdirs()
                context.assets.open(ASSET_ZIP).use { input ->
                    ZipInputStream(input.buffered()).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            if (!entry.isDirectory && !name.contains("..")) {
                                val out = File(dataDir, name)
                                out.parentFile?.mkdirs()
                                out.outputStream().use { zip.copyTo(it, 16 * 1024) }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
                stamp.writeText(DATA_VERSION)
                extracted = true
                Log.i(TAG, "espeak data extracted to " + dataDir.absolutePath)
            } catch (e: Exception) {
                Log.e(TAG, "extract espeak data failed", e)
                return null
            }
        }
        return engineDir
    }

    /**
     * 建一个引擎实例。失败返回 null（调用方应退回系统 TTS）。
     *
     * @param onDone 一句念完的回调（主线程）
     */
    fun create(context: Context, onDone: () -> Unit): SpeechSynthesis? {
        if (!BuildConfig.BUILTIN_TTS) return null
        if (!zipReady) {
            if (ensureData(context) == null) return null
            zipReady = true
        }
        val engineDir = File(context.filesDir, ENGINE_DIR)
        if (!File(engineDir, DATA_DIR).isDirectory) return null
        return try {
            val engine = SpeechSynthesis(engineDir.absolutePath) { onDone() }
            if (!engine.isReady) {
                Log.e(TAG, "engine not ready")
                null
            } else engine
        } catch (t: Throwable) {
            Log.e(TAG, "engine create failed", t)
            null
        }
    }

    /** 只有中文和英文两套数据，按文本内容挑发音人。 */
    fun voiceFor(text: String): String {
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF) return "cmn"
        }
        return "en"
    }
}
