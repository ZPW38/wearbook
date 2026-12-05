/*
 * WearBook 内置朗读引擎：eSpeak NG 的最小 JNI 封装。
 *
 * 本文件改自 espeak-ng android 工程中的 SpeechSynthesis.java
 *   https://github.com/espeak-ng/espeak-ng
 * 原文件版权：Copyright (C) 2012-2015 Reece H. Dunn, Copyright (C) 2011 Google Inc.
 * 原始许可：Apache License, Version 2.0
 *
 * 改动内容（2026）：
 *   - 去掉 Voice / VoiceVariant / Locale 映射等本工程用不到的部分；
 *   - 合成数据不再走 Android TTS Service，而是用 AudioTrack 直接播放 PCM；
 *   - 增加 abort 机制：stop() 能真正打断正在合成的这一句（旧实现只能等它念完）。
 *   - 修复连续 speak 串音：每个 speak 任务带独立 token，被新 speak 顶替的旧任务
 *     其数据一律不再写 AudioTrack、也不再触发 onDone（2026）。
 *
 * 注意：JNI 符号由 native 库按 `Java_com_reecedunn_espeak_SpeechSynthesis_<名字>`
 * 静态绑定，所以**包名、类名、native 方法名都不能改**，
 * 否则加载 libttsespeak.so 时会 UnsatisfiedLinkError。
 */

package com.reecedunn.espeak;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public class SpeechSynthesis {
    private static final String TAG = "WearBookEspeak";

    static {
        System.loadLibrary("ttsespeak");
        nativeClassInit();
    }

    /** 合成结束回调（在主线程调用）。 */
    public interface SynthDoneCallback {
        void onSynthDone();
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor();

    private AudioTrack mTrack;
    private int mSampleRate = 0;
    private volatile boolean mAbort = false;
    private SynthDoneCallback mDone;

    // 每次 speak 分配一个递增 token；只有"当前 task"的回调才被接受。
    // 关键：旧实现只靠一个 mAbort 标志，speak() 开头 mAbort=false 会把 worker
    // 队列里排队的旧任务也一起"解锁"——旧句子可能在新句子期间继续写 AudioTrack
    // 并触发 onDone。用 token 后，新 speak 一进来就抬高 mSpeakToken，旧任务无论
    // 正在跑还是还在队列里排队，其 token 都已过期，回调会被一律丢弃。
    private final AtomicLong mSpeakToken = new AtomicLong();
    // nativeSynthCallback 在 native 线程被调用，记录它当前服务的 task token，
    // 供 nativeSynthesize 返回后判断本次是否真的播完（volatile 保证跨线程可见）。
    private volatile long mCallbackToken = -1L;

    /**
     * @param dataParentPath 包含 espeak-ng-data 子目录的那个目录。
     *                       库内部会拼成 "<path>/espeak-ng-data"。
     */
    public SpeechSynthesis(String dataParentPath, SynthDoneCallback done) {
        mDone = done;
        // 先初始化引擎（会读 phondata 等），再建 AudioTrack：采样率由引擎决定。
        mSampleRate = nativeCreate(dataParentPath);
        if (mSampleRate <= 0) {
            Log.e(TAG, "nativeCreate failed, sampleRate=" + mSampleRate);
            return;
        }
        Log.i(TAG, "espeak initialized, sampleRate=" + mSampleRate + ", version=" + nativeGetVersion());
        createTrack();
    }

    private void createTrack() {
        // 手表上 AudioTrack.getMinBufferSize 有时返回 ERROR(-2)/ERROR_BAD_VALUE(-1)，
        // 直接把负数传给 Builder 会抛 "Invalid audio buffer size."。
        // 所以：拿不到合法值就自己按 0.4 秒 PCM 算一个。
        int minBuf = AudioTrack.getMinBufferSize(
                mSampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        final int fallback = mSampleRate * 2 / 5;   // 16bit 单声道 ≈ 每秒 2*sampleRate 字节
        if (minBuf <= 0) minBuf = fallback;
        final int bufSize = Math.max(minBuf, fallback);

        try {
            mTrack = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(mSampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufSize)
                    .build();
        } catch (Exception e) {
            Log.w(TAG, "AudioTrack.Builder failed, retry with legacy ctor", e);
            try {
                mTrack = new AudioTrack(
                        AudioManager.STREAM_MUSIC,
                        mSampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize,
                        AudioTrack.MODE_STREAM);
            } catch (Exception e2) {
                Log.e(TAG, "AudioTrack creation failed", e2);
                mTrack = null;
            }
        }

        if (mTrack != null && mTrack.getState() != AudioTrack.STATE_INITIALIZED) {
            Log.e(TAG, "AudioTrack not initialized");
            try { mTrack.release(); } catch (Exception ignored) { }
            mTrack = null;
        }
    }

    public boolean isReady() {
        return mSampleRate > 0 && mTrack != null;
    }

    public int getSampleRate() {
        return mSampleRate;
    }

    /** 设置语速，单位 wpm（eSpeak 默认 175，范围 80~449）。 */
    public void setRate(int wpm) {
        nativeSetParameter(1, wpm);
    }

    /** 设置音高，0~100，默认 50。 */
    public void setPitch(int pitch) {
        nativeSetParameter(3, pitch);
    }

    /** 选择发音人，例如 "cmn"（普通话）、"en"（英语）。失败返回 false。 */
    public boolean setVoice(String name) {
        return nativeSetVoiceByName(name);
    }

    /** 异步合成并播放；结束后回调 onSynthDone（主线程）。 */
    public void speak(final String text) {
        // 先停掉上一句：native 侧取消合成 + AudioTrack 清掉已缓冲的 PCM。
        // 注意：stop() 置 mAbort=true，下面新任务开头会重新置 false，
        // 这样 stop() 对"上一句"生效、但对"这一句"不生效（语义不变）。
        stop();

        if (!isReady() || text == null || text.isEmpty()) {
            // 旧句已在上面被 stop() 打断（mAbort=true，其 finally 不会再回调 onDone）。
            // 保持原有语义：空文本也要回调一次 onDone，让上层继续往下走。
            notifyDone();
            return;
        }
        // 分配新 token 并复位 abort：此后所有旧 task 的 token 都过期，
        // 它们的回调（包括 nativeSynthCallback）会被一律丢弃。
        final long myToken = mSpeakToken.incrementAndGet();
        mAbort = false;
        mWorker.execute(new Runnable() {
            @Override
            public void run() {
                // 排队期间可能已被更新的 speak 顶替，直接放弃。
                if (myToken != mSpeakToken.get()) return;
                try {
                    mCallbackToken = myToken;
                    if (mTrack != null && mTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                        mTrack.play();
                    }
                    nativeSynthesize(text, false);
                } catch (Throwable t) {
                    Log.e(TAG, "synthesize failed", t);
                } finally {
                    mCallbackToken = -1L;
                    // 被打断的那一句不能再回调 onSynthDone：上层会把它当成"念完了"而翻页。
                    // 两个条件都要满足：①没被 stop() 打断；②仍是当前 task
                    // （若期间来了新 speak，旧 task 的 token 已过期，不能回调）。
                    if (!mAbort && myToken == mSpeakToken.get()) {
                        if (mTrack != null) {
                            try { mTrack.stop(); } catch (Exception ignored) { }
                        }
                        notifyDone();
                    }
                }
            }
        });
    }

    private void notifyDone() {
        final SynthDoneCallback cb = mDone;
        if (cb != null) mMain.post(new Runnable() {
            @Override
            public void run() { cb.onSynthDone(); }
        });
    }

    /**
     * 立刻停：既让 native 侧取消合成，又把 AudioTrack 里已缓冲的声音清掉。
     *
     * ⚠️ 这是「关不掉」那个 bug 的根因所在 —— 只调 espeak_Cancel 只是不再产生新数据，
     * AudioTrack 里还压着几百毫秒到几秒的 PCM，照样继续响。必须 flush。
     */
    public void stop() {
        mAbort = true;
        try { nativeStop(); } catch (Throwable ignored) { }
        if (mTrack != null) {
            try {
                mTrack.pause();
                mTrack.flush();
            } catch (Exception ignored) { }
        }
    }

    public void shutdown() {
        stop();
        mWorker.shutdownNow();
        if (mTrack != null) {
            try { mTrack.release(); } catch (Exception ignored) { }
            mTrack = null;
        }
    }

    /** 由 native 层回调：一段 PCM S16LE 单声道数据；null 表示合成结束。 */
    private void nativeSynthCallback(byte[] audioData) {
        // 只接受"当前 task"的回调：mAbort 或 token 过期（被新 speak 顶替）都丢弃。
        // 这样旧句子绝不会在新句子期间继续写 AudioTrack。
        // 注意回调线程和 speak() 可能不同，用 volatile 字段保证可见性。
        final long token = mCallbackToken;
        if (mAbort || token < 0 || token != mSpeakToken.get()) return;
        if (audioData == null) {
            if (mTrack != null) {
                try { mTrack.stop(); } catch (Exception ignored) { }
            }
            return;
        }
        if (mTrack == null) return;
        try {
            mTrack.write(audioData, 0, audioData.length);
        } catch (Exception e) {
            Log.e(TAG, "AudioTrack.write failed", e);
        }
    }

    private static native final boolean nativeClassInit();

    private native final int nativeCreate(String path);

    private native final static String nativeGetVersion();

    private native final boolean nativeSetVoiceByName(String name);

    private native final boolean nativeSetParameter(int parameter, int value);

    private native final boolean nativeSynthesize(String text, boolean isSsml);

    private native final boolean nativeStop();
}
