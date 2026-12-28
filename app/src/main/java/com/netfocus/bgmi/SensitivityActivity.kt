package com.netfocus.bgmi

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt

/**
 * Generates balanced manual Camera, ADS, and Gyroscope sensitivity presets
 * for users to enter inside BGMI's official Settings menu.
 */
class SensitivityActivity : AppCompatActivity() {

    private lateinit var groupClaw: RadioGroup
    private lateinit var groupGyro: RadioGroup
    private lateinit var groupFeel: RadioGroup
    private lateinit var outputTableText: TextView

    private var lastSummary = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sensitivity)

        findViewById<ImageButton>(R.id.btnBackSens).setOnClickListener { finish() }

        groupClaw = findViewById(R.id.groupClaw)
        groupGyro = findViewById(R.id.groupGyro)
        groupFeel = findViewById(R.id.groupFeel)
        outputTableText = findViewById(R.id.outputSensTable)

        val listener = RadioGroup.OnCheckedChangeListener { _, _ -> recalculate() }
        groupClaw.setOnCheckedChangeListener(listener)
        groupGyro.setOnCheckedChangeListener(listener)
        groupFeel.setOnCheckedChangeListener(listener)

        findViewById<Button>(R.id.btnCopySens).setOnClickListener {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("BGMI Sensitivity Preset", lastSummary))
                Toast.makeText(this, "Copied! Paste notes or enter manually in BGMI Settings.", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
            }
        }

        recalculate()
    }

    private fun recalculate() {
        val clawFactor = when (groupClaw.checkedRadioButtonId) {
            R.id.rbClaw2 -> 0.96f
            R.id.rbClaw3 -> 1.00f
            R.id.rbClaw5 -> 1.06f
            else -> 1.03f // 4-finger default
        }

        val feelFactor = when (groupFeel.checkedRadioButtonId) {
            R.id.rbFeelFast -> 1.12f
            R.id.rbFeelLaser -> 0.88f
            else -> 1.00f // Balanced
        }

        val gyroMode = when (groupGyro.checkedRadioButtonId) {
            R.id.rbGyroOff -> 0
            R.id.rbGyroScope -> 1
            else -> 2 // Always ON
        }

        val mult = clawFactor * feelFactor

        fun c(base: Int): Int = (base * mult).roundToInt().coerceIn(5, 300)
        fun g(base: Int): Int = (base * feelFactor).roundToInt().coerceIn(20, 400)

        // Slight reduction on touch ADS when Always-ON Gyro is used for recoil control
        val adsMult = if (gyroMode == 2) 0.85f else 1.0f
        fun a(base: Int): Int = (base * mult * adsMult).roundToInt().coerceIn(5, 300)

        val sb = StringBuilder()
        sb.append("CAMERA SENSITIVITY\n")
        sb.append("  TPP No Scope    : ${c(110)}%\n")
        sb.append("  Red Dot / Holo  : ${c(55)}%\n")
        sb.append("  2x Scope        : ${c(38)}%\n")
        sb.append("  3x Scope        : ${c(26)}%\n")
        sb.append("  4x Scope        : ${c(20)}%\n")
        sb.append("  6x Scope        : ${c(14)}%\n")
        sb.append("  8x Scope        : ${c(11)}%\n")

        sb.append("\nADS SENSITIVITY (Recoil Control)\n")
        sb.append("  TPP No Scope    : ${a(115)}%\n")
        sb.append("  Red Dot / Holo  : ${a(60)}%\n")
        sb.append("  2x Scope        : ${a(40)}%\n")
        sb.append("  3x Scope        : ${a(28)}%\n")
        sb.append("  4x Scope        : ${a(22)}%\n")
        sb.append("  6x Scope        : ${a(15)}%\n")
        sb.append("  8x Scope        : ${a(12)}%\n")

        if (gyroMode > 0) {
            sb.append("\nGYROSCOPE (${if (gyroMode == 2) "Always ON" else "Scope ON"})\n")
            sb.append("  TPP No Scope    : ${if (gyroMode == 2) "${g(320)}%" else "N/A"}\n")
            sb.append("  Red Dot / Holo  : ${g(300)}%\n")
            sb.append("  2x Scope        : ${g(260)}%\n")
            sb.append("  3x Scope        : ${g(210)}%\n")
            sb.append("  4x Scope        : ${g(180)}%\n")
            sb.append("  6x Scope        : ${g(110)}%\n")
            sb.append("  8x Scope        : ${g(85)}%\n")
        } else {
            sb.append("\nGYROSCOPE: OFF (using touch ADS)\n")
        }

        lastSummary = sb.toString().trim()
        outputTableText.text = lastSummary
    }
}
