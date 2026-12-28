package com.netfocus.bgmi

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Standalone reflex & head-level crosshair practice canvas inside BGMI NetFocus.
 * Never interacts with or modifies BGMI.
 */
class AimTrainerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class DrillMode { STATIC_FLICK, STRAFE_TRACK, HEAD_LEVEL }

    data class Stats(
        val running: Boolean,
        val remainingSec: Int,
        val score: Int,
        val hits: Int,
        val headHits: Int,
        val misses: Int,
        val streak: Int,
        val bestStreak: Int,
        val avgReactionMs: Int
    )

    var onStatsUpdated: ((Stats) -> Unit)? = null
    var onDrillFinished: ((Stats) -> Unit)? = null

    private var drillMode: DrillMode = DrillMode.STATIC_FLICK
    private var running = false
    private var drillStartMs = 0L
    private val drillDurationMs = 30_000L

    private var targetX = 0f
    private var targetY = 0f
    private var baseTargetX = 0f
    private var targetSpawnMs = 0L
    private var strafePhase = 0f
    private var strafeSpeed = 2.4f
    private var strafeAmpPx = 0f

    private var score = 0
    private var hits = 0
    private var headHits = 0
    private var misses = 0
    private var streak = 0
    private var bestStreak = 0
    private var totalReactionMs = 0L
    private var lastRippleX = -1f
    private var lastRippleY = -1f
    private var lastRippleTimeMs = 0L
    private var lastRippleColor = 0

    private var lastUiPushMs = 0L

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1A8FA3BF
        strokeWidth = dp(1f)
    }

    private val headLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4400E676
        strokeWidth = dp(1.2f)
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(6f)), 0f)
    }

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF162538.toInt()
        style = Paint.Style.FILL
    }

    private val bodyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_cyan)
        strokeWidth = dp(2.2f)
        style = Paint.Style.STROKE
    }

    private val headFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4400E676
        style = Paint.Style.FILL
    }

    private val headStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_emerald)
        strokeWidth = dp(2.4f)
        style = Paint.Style.STROKE
    }

    private val bullseyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_emerald)
        style = Paint.Style.FILL
    }

    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private val hintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = dp(14f)
        textAlign = Paint.Align.CENTER
    }

    fun setMode(mode: DrillMode) {
        drillMode = mode
        if (running) {
            spawnTarget()
        }
        invalidate()
    }

    fun startDrill() {
        running = true
        score = 0
        hits = 0
        headHits = 0
        misses = 0
        streak = 0
        bestStreak = 0
        totalReactionMs = 0L
        lastRippleTimeMs = 0L
        drillStartMs = SystemClock.elapsedRealtime()
        lastUiPushMs = 0L
        spawnTarget()
        pushStats(finished = false)
        postInvalidateOnAnimation()
    }

    fun stopDrill() {
        running = false
        invalidate()
    }

    private fun bodyRadius(): Float = dp(34f)
    private fun headRadius(): Float = dp(16f)
    private fun headOffsetY(): Float = -dp(26f)

    private fun spawnTarget() {
        val w = width.toFloat().coerceAtLeast(dp(260f))
        val h = height.toFloat().coerceAtLeast(dp(260f))
        val marginX = dp(52f)
        val marginTop = dp(76f)
        val marginBottom = dp(58f)

        baseTargetX = marginX + Random.nextFloat() * (w - marginX * 2f).coerceAtLeast(10f)
        targetY = when (drillMode) {
            DrillMode.HEAD_LEVEL -> {
                val band = h * 0.42f
                band + (Random.nextFloat() - 0.5f) * dp(26f)
            }
            else -> {
                marginTop + Random.nextFloat() * (h - marginTop - marginBottom).coerceAtLeast(10f)
            }
        }
        targetX = baseTargetX
        strafePhase = Random.nextFloat() * 6.28f
        strafeSpeed = 2.4f + Random.nextFloat() * 1.4f
        strafeAmpPx = dp(34f + Random.nextFloat() * 28f)
        targetSpawnMs = SystemClock.elapsedRealtime()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Tactical grid lines
        val step = dp(44f)
        var gx = step
        while (gx < w) {
            canvas.drawLine(gx, 0f, gx, h, gridPaint)
            gx += step
        }
        var gy = step
        while (gy < h) {
            canvas.drawLine(0f, gy, w, gy, gridPaint)
            gy += step
        }

        // Subtle head-level crosshair guide line
        val guideY = h * 0.42f + headOffsetY()
        canvas.drawLine(dp(12f), guideY, w - dp(12f), guideY, headLinePaint)

        val now = SystemClock.elapsedRealtime()
        if (!running) {
            canvas.drawText("Tap START DRILL to practice flicks & head-level tracking", w / 2f, h / 2f, hintTextPaint)
            return
        }

        val elapsed = now - drillStartMs
        if (elapsed >= drillDurationMs) {
            running = false
            pushStats(finished = true)
            return
        }

        if (drillMode == DrillMode.STRAFE_TRACK) {
            val sec = elapsed / 1000f
            val clamped = (baseTargetX + sin((sec * strafeSpeed + strafePhase).toDouble()).toFloat() * strafeAmpPx)
                .coerceIn(dp(42f), (w - dp(42f)).coerceAtLeast(dp(42f)))
            targetX = clamped
        }

        // Draw target torso ring + head-zone bullseye
        val bRad = bodyRadius()
        val hRad = headRadius()
        val hy = targetY + headOffsetY()

        canvas.drawCircle(targetX, targetY, bRad, bodyPaint)
        canvas.drawCircle(targetX, targetY, bRad, bodyStrokePaint)

        canvas.drawCircle(targetX, hy, hRad, headFillPaint)
        canvas.drawCircle(targetX, hy, hRad, headStrokePaint)
        canvas.drawCircle(targetX, hy, dp(4.5f), bullseyePaint)

        // Tap feedback ripple
        val rippleAge = now - lastRippleTimeMs
        if (lastRippleTimeMs > 0L && rippleAge < 220L) {
            val t = rippleAge / 220f
            val alpha = ((1f - t) * 200f).toInt().coerceIn(0, 255)
            ripplePaint.color = (lastRippleColor and 0x00FFFFFF) or (alpha shl 24)
            canvas.drawCircle(lastRippleX, lastRippleY, dp(10f + t * 28f), ripplePaint)
        }

        if (now - lastUiPushMs >= 120L) {
            pushStats(finished = false)
            lastUiPushMs = now
        }

        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!running) return super.onTouchEvent(event)
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return true

        val tx = event.x
        val ty = event.y
        val now = SystemClock.elapsedRealtime()
        val distHead = hypot(tx - targetX, ty - (targetY + headOffsetY()))
        val distBody = hypot(tx - targetX, ty - targetY)

        lastRippleX = tx
        lastRippleY = ty
        lastRippleTimeMs = now

        when {
            distHead <= headRadius() * 1.18f -> {
                val reaction = (now - targetSpawnMs).coerceAtLeast(1L)
                totalReactionMs += reaction
                hits++
                headHits++
                streak++
                if (streak > bestStreak) bestStreak = streak
                score += 150 + (streak * 10).coerceAtMost(100)
                lastRippleColor = ContextCompat.getColor(context, R.color.accent_emerald)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                spawnTarget()
            }
            distBody <= bodyRadius() * 1.08f -> {
                val reaction = (now - targetSpawnMs).coerceAtLeast(1L)
                totalReactionMs += reaction
                hits++
                streak++
                if (streak > bestStreak) bestStreak = streak
                score += 75
                lastRippleColor = ContextCompat.getColor(context, R.color.accent_cyan)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                spawnTarget()
            }
            else -> {
                misses++
                streak = 0
                score = (score - 20).coerceAtLeast(0)
                lastRippleColor = ContextCompat.getColor(context, R.color.accent_crimson)
            }
        }

        pushStats(finished = false)
        invalidate()
        return true
    }

    private fun pushStats(finished: Boolean) {
        val elapsed = (SystemClock.elapsedRealtime() - drillStartMs).coerceAtLeast(0L)
        val remainingSec = (((drillDurationMs - elapsed).coerceAtLeast(0L)) / 1000L).toInt()
        val avgMs = if (hits > 0) (totalReactionMs / hits).toInt() else 0
        val stats = Stats(
            running = running,
            remainingSec = remainingSec,
            score = score,
            hits = hits,
            headHits = headHits,
            misses = misses,
            streak = streak,
            bestStreak = bestStreak,
            avgReactionMs = avgMs
        )
        if (finished) {
            onDrillFinished?.invoke(stats)
        } else {
            onStatsUpdated?.invoke(stats)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
