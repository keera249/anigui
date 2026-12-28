package com.anigui.app.player

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.C

class NightAudioEffectController {
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var dynamicsProcessing: Any? = null
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    fun apply(audioSessionId: Int, enabled: Boolean) {
        if (!enabled || audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) {
            release()
            return
        }
        if (attachedSessionId == audioSessionId && hasActiveEffect()) {
            return
        }
        release()
        attachedSessionId = audioSessionId

        val attachedDp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            attachDynamicsProcessing(audioSessionId)
        } else {
            false
        }
        if (!attachedDp) {
            attachFallbackEffects(audioSessionId)
        }
    }

    private fun hasActiveEffect(): Boolean =
        dynamicsProcessing != null || equalizer != null || loudnessEnhancer != null

    @RequiresApi(Build.VERSION_CODES.P)
    private fun attachDynamicsProcessing(audioSessionId: Int): Boolean {
        return runCatching {
            val preEqBands = 5
            val mbcBands = 2
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true, preEqBands,
                true, mbcBands,
                false, 0,
                true
            ).build()

            val preEq = DynamicsProcessing.Eq(true, true, preEqBands).apply {
                setBand(0, DynamicsProcessing.EqBand(true, 180f, -2.5f))
                setBand(1, DynamicsProcessing.EqBand(true, 700f, 0.0f))
                setBand(2, DynamicsProcessing.EqBand(true, 2000f, 4.5f))
                setBand(3, DynamicsProcessing.EqBand(true, 4000f, 5.0f))
                setBand(4, DynamicsProcessing.EqBand(true, 16000f, -1.0f))
            }
            config.setPreEqAllChannelsTo(preEq)

            val mbc = DynamicsProcessing.Mbc(true, true, mbcBands).apply {
                setBand(
                    0,
                    DynamicsProcessing.MbcBand(
                        true,
                        800f,
                        8f,
                        180f,
                        3.2f,
                        -22f,
                        8f,
                        -80f,
                        4.0f,
                        2.5f,
                        1.0f
                    )
                )
                setBand(
                    1,
                    DynamicsProcessing.MbcBand(
                        true,
                        16000f,
                        8f,
                        180f,
                        3.2f,
                        -22f,
                        8f,
                        -80f,
                        4.0f,
                        2.5f,
                        1.0f
                    )
                )
            }
            config.setMbcAllChannelsTo(mbc)

            val limiter = DynamicsProcessing.Limiter(
                true,
                true,
                0,
                2f,
                80f,
                6.0f,
                -3.0f,
                0.0f
            )
            config.setLimiterAllChannelsTo(limiter)

            val dp = DynamicsProcessing(0, audioSessionId, config).apply {
                enabled = true
            }
            dynamicsProcessing = dp
            true
        }.onFailure { err ->
            Log.w("NightAudio", "DynamicsProcessing unavailable, falling back: ${err.message}")
            runCatching { (dynamicsProcessing as? DynamicsProcessing)?.release() }
            dynamicsProcessing = null
        }.getOrDefault(false)
    }

    private fun attachFallbackEffects(audioSessionId: Int) {
        runCatching {
            val eq = Equalizer(0, audioSessionId)
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            val count = eq.numberOfBands.toInt()
            for (b in 0 until count) {
                val band = b.toShort()
                val freqHz = eq.getCenterFreq(band) / 1000
                val targetMb = when {
                    freqHz in 1000..4500 -> 400
                    freqHz < 200 -> -200
                    else -> 0
                }
                eq.setBandLevel(band, targetMb.coerceIn(minLevel, maxLevel).toShort())
            }
            eq.enabled = true
            equalizer = eq
        }.onFailure { err ->
            Log.w("NightAudio", "Equalizer fallback unavailable: ${err.message}")
        }

        runCatching {
            val enhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(350)
                enabled = true
            }
            loudnessEnhancer = enhancer
        }.onFailure { err ->
            Log.w("NightAudio", "LoudnessEnhancer fallback unavailable: ${err.message}")
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                (dynamicsProcessing as? DynamicsProcessing)?.apply {
                    enabled = false
                    release()
                }
            }
        }
        dynamicsProcessing = null
        runCatching {
            equalizer?.apply {
                enabled = false
                release()
            }
        }
        equalizer = null
        runCatching {
            loudnessEnhancer?.apply {
                enabled = false
                release()
            }
        }
        loudnessEnhancer = null
        attachedSessionId = C.AUDIO_SESSION_ID_UNSET
    }
}
