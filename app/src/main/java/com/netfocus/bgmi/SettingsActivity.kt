package com.netfocus.bgmi

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

class SettingsActivity : AppCompatActivity() {

    private lateinit var pingServerGroup: RadioGroup
    private lateinit var customHostRow: LinearLayout
    private lateinit var inputCustomHost: EditText
    private lateinit var inputCustomPort: EditText
    private lateinit var switchSafeCore: SwitchCompat
    private lateinit var switchTcpFastReject: SwitchCompat
    private lateinit var usageAccessStatusText: TextView
    private lateinit var dndAccessStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<ImageButton>(R.id.btnBackSettings).setOnClickListener { finish() }

        pingServerGroup = findViewById(R.id.pingServerGroup)
        customHostRow = findViewById(R.id.customHostRow)
        inputCustomHost = findViewById(R.id.inputCustomHost)
        inputCustomPort = findViewById(R.id.inputCustomPort)
        switchSafeCore = findViewById(R.id.switchSafeCore)
        switchTcpFastReject = findViewById(R.id.switchTcpFastReject)
        usageAccessStatusText = findViewById(R.id.usageAccessStatusText)
        dndAccessStatusText = findViewById(R.id.dndAccessStatusText)

        initPingServerUi()
        initEngineToggles()

        findViewById<TextView>(R.id.btnSavePingServer).setOnClickListener {
            savePingServer()
        }
        findViewById<LinearLayout>(R.id.rowSettingsUsageAccess).setOnClickListener {
            BgmiFocusVpnService.openUsageAccessSettings(this)
        }
        findViewById<LinearLayout>(R.id.rowSettingsDndAccess).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } catch (_: Exception) {
            }
        }
        findViewById<LinearLayout>(R.id.rowSettingsDevOptions).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Enable Developer Options by tapping Build Number 7 times in About Phone.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionRows()
    }

    private fun initPingServerUi() {
        inputCustomHost.setText(FocusPrefs.getCustomPingHost(this))
        inputCustomPort.setText(FocusPrefs.getCustomPingPort(this).toString())

        val id = FocusPrefs.getPingServerId(this)
        val radioId = when (id) {
            "aws_mumbai" -> R.id.rbAwsMumbai
            "google" -> R.id.rbGoogle
            "quad9" -> R.id.rbQuad9
            "custom" -> R.id.rbCustom
            else -> R.id.rbCloudflare
        }
        findViewById<RadioButton>(radioId).isChecked = true
        customHostRow.visibility = if (id == "custom") View.VISIBLE else View.GONE

        pingServerGroup.setOnCheckedChangeListener { _, checkedId ->
            customHostRow.visibility = if (checkedId == R.id.rbCustom) View.VISIBLE else View.GONE
        }
    }

    private fun savePingServer() {
        when (pingServerGroup.checkedRadioButtonId) {
            R.id.rbAwsMumbai -> FocusPrefs.setPingServerId(this, "aws_mumbai")
            R.id.rbGoogle -> FocusPrefs.setPingServerId(this, "google")
            R.id.rbQuad9 -> FocusPrefs.setPingServerId(this, "quad9")
            R.id.rbCustom -> {
                val host = inputCustomHost.text?.toString()?.trim() ?: ""
                val portStr = inputCustomPort.text?.toString()?.trim() ?: "443"
                val port = portStr.toIntOrNull()
                if (host.isBlank() || host.contains(" ")) {
                    Toast.makeText(this, "Enter a valid IP or hostname.", Toast.LENGTH_SHORT).show()
                    return
                }
                if (port == null || port !in 1..65535) {
                    Toast.makeText(this, "Enter a valid port (1–65535).", Toast.LENGTH_SHORT).show()
                    return
                }
                FocusPrefs.setCustomPingEndpoint(this, host, port)
            }
            else -> FocusPrefs.setPingServerId(this, "cloudflare")
        }

        FocusState.clearPingStats()
        BgmiFocusVpnService.reapply(this)
        Toast.makeText(this, "Ping target updated: ${FocusPrefs.getPingEndpoint(this).label}", Toast.LENGTH_SHORT).show()
    }

    private fun initEngineToggles() {
        switchSafeCore.isChecked = FocusPrefs.isSafeCoreEnabled(this)
        switchSafeCore.setOnCheckedChangeListener { _, checked ->
            FocusPrefs.setSafeCoreEnabled(this, checked)
            BgmiFocusVpnService.reapply(this)
            Toast.makeText(
                this,
                if (checked) "Safe Core enabled (calls & login protected)." else "Ultra Strict mode: Play Services blocked.",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchTcpFastReject.isChecked = FocusPrefs.isTcpFastRejectEnabled(this)
        switchTcpFastReject.setOnCheckedChangeListener { _, checked ->
            FocusPrefs.setTcpFastRejectEnabled(this, checked)
            BgmiFocusVpnService.reapply(this)
        }
    }

    private fun refreshPermissionRows() {
        val usageOk = BgmiFocusVpnService.hasUsageStatsPermission(this)
        usageAccessStatusText.text = if (usageOk) {
            "Usage Access (Auto-Stop) • GRANTED"
        } else {
            "Usage Access (Auto-Stop) • Tap to enable"
        }
        usageAccessStatusText.setTextColor(
            ContextCompat.getColor(this, if (usageOk) R.color.accent_emerald else R.color.text_primary)
        )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndOk = nm.isNotificationPolicyAccessGranted
        dndAccessStatusText.text = if (dndOk) {
            "Do Not Disturb Permission • GRANTED"
        } else {
            "Do Not Disturb Permission • Tap to enable"
        }
        dndAccessStatusText.setTextColor(
            ContextCompat.getColor(this, if (dndOk) R.color.accent_emerald else R.color.text_primary)
        )
    }
}
