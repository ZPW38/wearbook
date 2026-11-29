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
        if (!isReady() || text == null || text.isEmpty()) {
            notifyDone();
            return;
        }
        mAbort = false;
        mWorker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (mTrack != null && mTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                        mTrack.play();
                    }
                    nativeSynthesize(text, false);
                } catch (Throwable t) {
                    Log.e(TAG, "synthesize failed", t);
                } finally {
                    // 被打断的那一句不能再回调 onSynthDone：上层会把它当成"念完了"而翻页
                    if (!mAbort) {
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

    /** 由 native 层回调：一段 PCM S16LE 单声道数据。 */
    private void nativeSynthCallback(byte[] audioData) {
        if (mAbort) return;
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
