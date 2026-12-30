package com.example.core

import kotlin.math.roundToInt

/**
 * Smart Adaptive Bitrate (ABR) controller that prioritizes crisp Full HD clarity
 * (avoiding blurry downscaling as long as possible) by trimming FPS first under jitter,
 * then gently adjusting compression and resolution only during sustained congestion.
 */
class AdaptiveBitrateEngine(
    private val baseConfig: StreamQualityConfig = StreamQualityConfig.fromPreset(QualityPreset.AUTO_ABR)
) {
    private val rttSamples = ArrayDeque<Int>(16)
    private var lastAdjustmentMs = 0L
    private var currentConfig = baseConfig
    private var healthyStreak = 0
    private var congestionStreak = 0

    fun current(): StreamQualityConfig = currentConfig

    fun reset(newBase: StreamQualityConfig) {
        currentConfig = newBase
        rttSamples.clear()
        healthyStreak = 0
        congestionStreak = 0
        lastAdjustmentMs = System.currentTimeMillis()
    }

    fun onMetric(rttMs: Int, currentKbps: Int, droppedFrames: Int): StreamQualityConfig? {
        if (!baseConfig.adaptiveEnabled && !currentConfig.adaptiveEnabled) return null

        val now = System.currentTimeMillis()
        rttSamples.addLast(rttMs.coerceAtLeast(1))
        if (rttSamples.size > 12) rttSamples.removeFirst()

        if (now - lastAdjustmentMs < 1400L) return null

        val avgRtt = rttSamples.average()
        val jitter = if (rttSamples.size >= 3) {
            rttSamples.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average()
        } else 0.0

        val congested = avgRtt > 110 || jitter > 45 || droppedFrames >= 3
        val severe = avgRtt > 220 || jitter > 95 || droppedFrames >= 6
        val healthy = avgRtt < 45 && jitter < 18 && droppedFrames == 0

        if (severe) {
            congestionStreak += 2
            healthyStreak = 0
        } else if (congested) {
            congestionStreak += 1
            healthyStreak = 0
        } else if (healthy) {
            healthyStreak += 1
            congestionStreak = 0
        } else {
            return null
        }

        val updated = when {
            congestionStreak >= 2 -> {
                congestionStreak = 0
                // Preserve crispness first: trim FPS before shrinking resolution!
                val nextFps = when {
                    currentConfig.targetFps > 30 -> 30
                    currentConfig.targetFps > 20 -> 20
                    else -> 15
                }
                val nextEdge = when {
                    severe && currentConfig.maxLongEdge > 1280 -> 1280
                    severe && currentConfig.maxLongEdge > 854 -> 854
                    currentConfig.targetFps <= 20 && currentConfig.maxLongEdge > 1600 -> 1280
                    else -> currentConfig.maxLongEdge
                }
                val nextQuality = when {
                    severe -> (currentConfig.jpegQuality - 10).coerceAtLeast(58)
                    else -> (currentConfig.jpegQuality - 5).coerceAtLeast(70)
                }
                val nextMbps = (currentKbps / 1000f * 0.85f).coerceIn(1.5f, 18f)
                currentConfig.copy(
                    maxLongEdge = nextEdge,
                    targetFps = nextFps,
                    jpegQuality = nextQuality,
                    maxMbps = (nextMbps * 10).roundToInt() / 10f,
                    adaptiveEnabled = true
                )
            }

            healthyStreak >= 3 -> {
                healthyStreak = 0
                // Step back up smoothly toward razor-sharp Full HD / 1080p+
                val nextEdge = when {
                    currentConfig.maxLongEdge < 1280 -> 1280
                    currentConfig.maxLongEdge < 1920 -> 1920
                    else -> 1920
                }
                val nextQuality = (currentConfig.jpegQuality + 6).coerceAtMost(92)
                val nextFps = when {
                    currentConfig.maxLongEdge < 1920 -> currentConfig.targetFps
                    currentConfig.targetFps < 30 -> 30
                    currentConfig.targetFps < 45 -> 45
                    else -> 60
                }
                val nextMbps = (currentConfig.maxMbps + 2.5f).coerceAtMost(20f)
                currentConfig.copy(
                    maxLongEdge = nextEdge,
                    targetFps = nextFps,
                    jpegQuality = nextQuality,
                    maxMbps = (nextMbps * 10).roundToInt() / 10f,
                    sharpenHd = nextEdge >= 1920,
                    adaptiveEnabled = true
                )
            }

            else -> null
        }

        if (updated != null && updated != currentConfig) {
            currentConfig = updated
            lastAdjustmentMs = now
            return updated
        }
        return null
    }
}
