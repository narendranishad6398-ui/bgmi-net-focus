package com.netfocus.bgmi

import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class AimTrainerActivity : AppCompatActivity() {

    private lateinit var trainerView: AimTrainerView
    private lateinit var statScore: TextView
    private lateinit var statHeadPct: TextView
    private lateinit var statReaction: TextView
    private lateinit var statTimer: TextView
    private lateinit var bestScoreText: TextView
    private lateinit var btnStartDrill: Button

    private lateinit var chipStatic: TextView
    private lateinit var chipStrafe: TextView
    private lateinit var chipHeadLevel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_aim_trainer)

        findViewById<ImageButton>(R.id.btnBackTrainer).setOnClickListener { finish() }

        trainerView = findViewById(R.id.aimTrainerView)
        statScore = findViewById(R.id.statScore)
        statHeadPct = findViewById(R.id.statHeadPct)
        statReaction = findViewById(R.id.statReaction)
        statTimer = findViewById(R.id.statTimer)
        bestScoreText = findViewById(R.id.bestScoreText)
        btnStartDrill = findViewById(R.id.btnStartDrill)

        chipStatic = findViewById(R.id.modeStatic)
        chipStrafe = findViewById(R.id.modeStrafe)
        chipHeadLevel = findViewById(R.id.modeHeadLevel)

        refreshBestScore()

        chipStatic.setOnClickListener { selectMode(AimTrainerView.DrillMode.STATIC_FLICK) }
        chipStrafe.setOnClickListener { selectMode(AimTrainerView.DrillMode.STRAFE_TRACK) }
        chipHeadLevel.setOnClickListener { selectMode(AimTrainerView.DrillMode.HEAD_LEVEL) }

        btnStartDrill.setOnClickListener {
            btnStartDrill.text = "RESTART 30s DRILL"
            trainerView.startDrill()
        }

        trainerView.onStatsUpdated = { s ->
            renderStats(s)
        }
        trainerView.onDrillFinished = { s ->
            FocusPrefs.setAimBestScore(this, s.score)
            refreshBestScore()
            renderStats(s)
            btnStartDrill.text = "START 30s DRILL"
        }
    }

    override fun onPause() {
        trainerView.stopDrill()
        super.onPause()
    }

    private fun selectMode(mode: AimTrainerView.DrillMode) {
        trainerView.setMode(mode)
        updateChip(chipStatic, mode == AimTrainerView.DrillMode.STATIC_FLICK)
        updateChip(chipStrafe, mode == AimTrainerView.DrillMode.STRAFE_TRACK)
        updateChip(chipHeadLevel, mode == AimTrainerView.DrillMode.HEAD_LEVEL)
    }

    private fun updateChip(chip: TextView, selected: Boolean) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_chip_selected)
            chip.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip)
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun renderStats(s: AimTrainerView.Stats) {
        statScore.text = s.score.toString()
        val headPct = if (s.hits > 0) (s.headHits * 100) / s.hits else 0
        statHeadPct.text = "$headPct%"
        statReaction.text = if (s.avgReactionMs > 0) "${s.avgReactionMs}ms" else "--"
        statTimer.text = "${s.remainingSec}s"
    }

    private fun refreshBestScore() {
        bestScoreText.text = "Best: ${FocusPrefs.getAimBestScore(this)} pts"
    }
}
