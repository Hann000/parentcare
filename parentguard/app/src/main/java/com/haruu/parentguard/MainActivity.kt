package com.haruu.parentguard



import android.Manifest

import android.content.Intent

import android.content.pm.PackageManager

import android.location.LocationManager

import android.net.Uri

import android.os.Build

import android.os.Bundle

import android.os.PowerManager

import android.provider.Settings

import android.view.View

import android.widget.Toast

import androidx.activity.result.contract.ActivityResultContracts

import androidx.appcompat.app.AppCompatActivity

import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope

import com.haruu.parentguard.data.PrefsManager

import com.haruu.parentguard.databinding.ActivityMainBinding

import com.haruu.parentguard.network.DiscordWebhookSender

import com.haruu.parentguard.network.EventReporter

import com.haruu.parentguard.network.ParentCareApiClient

import com.haruu.parentguard.service.AppLockAccessibilityService

import com.haruu.parentguard.service.LocationTrackerService

import com.haruu.parentguard.service.MonitorForegroundService

import com.haruu.parentguard.service.NotificationForwarderService

import com.haruu.parentguard.service.SyncWorkerService

import com.haruu.parentguard.ui.AppListActivity

import com.haruu.parentguard.util.BatteryHelper

import kotlinx.coroutines.launch



class MainActivity : AppCompatActivity() {



    private lateinit var binding: ActivityMainBinding

    private lateinit var prefs: PrefsManager

    private lateinit var webhookSender: DiscordWebhookSender

    private lateinit var apiClient: ParentCareApiClient

    private lateinit var reporter: EventReporter



    private val notificationPermissionLauncher = registerForActivityResult(

        ActivityResultContracts.RequestPermission()

    ) { refreshStatus() }



    private val fineLocationLauncher = registerForActivityResult(

        ActivityResultContracts.RequestPermission()

    ) { granted ->

        if (granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

            requestBackgroundLocationIfNeeded()

        }

        refreshStatus()

        syncGpsService()

    }



    private val backgroundLocationLauncher = registerForActivityResult(

        ActivityResultContracts.RequestPermission()

    ) {

        refreshStatus()

        syncGpsService()

    }



    override fun onCreate(savedInstanceState: Bundle?) {

        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)

        setContentView(binding.root)



        prefs = PrefsManager.from(this)

        webhookSender = DiscordWebhookSender(prefs)

        apiClient = ParentCareApiClient(prefs)

        reporter = EventReporter(prefs)



        loadSettings()

        setupListeners()

        requestPostNotificationsIfNeeded()

    }



    override fun onResume() {

        super.onResume()

        refreshStatus()

        syncGpsService()

        if (prefs.isPaired) SyncWorkerService.start(this)

    }



    private fun loadSettings() {

        binding.inputServerUrl.setText(prefs.serverUrl)

        binding.inputWebhook.setText(prefs.webhookUrl)

        binding.inputDeviceLabel.setText(prefs.deviceLabel)

        binding.switchMonitoring.isChecked = prefs.monitoringEnabled

        binding.switchBigText.isChecked = prefs.includeBigText

        binding.switchRemoved.isChecked = prefs.forwardRemoved

        binding.switchAppLock.isChecked = prefs.appLockEnabled

        binding.switchGps.isChecked = prefs.gpsEnabled

        binding.switchScreenTime.isChecked = prefs.screenTimeEnabled

        binding.inputUnlockMinutes.setText(prefs.unlockSessionMinutes.toString())

        binding.inputGpsInterval.setText(prefs.gpsIntervalSeconds.toString())

    }



    private fun setupListeners() {

        binding.btnSave.setOnClickListener { saveSettings() }

        binding.btnTestWebhook.setOnClickListener { testWebhook() }

        binding.btnPair.setOnClickListener { pairDevice() }

        binding.btnSos.setOnClickListener { sendSos() }

        binding.btnNotificationAccess.setOnClickListener { openNotificationAccess() }

        binding.btnAccessibility.setOnClickListener { openAccessibilitySettings() }

        binding.btnLocationPermission.setOnClickListener { requestLocationPermissions() }

        binding.btnUsageStats.setOnClickListener { openUsageStatsSettings() }

        binding.btnBattery.setOnClickListener { requestBatteryExemption() }

        binding.btnManageApps.setOnClickListener {

            startActivity(Intent(this, AppListActivity::class.java))

        }

        binding.switchMonitoring.setOnCheckedChangeListener { _, checked ->

            prefs.monitoringEnabled = checked

            refreshStatus()

        }

        binding.switchBigText.setOnCheckedChangeListener { _, checked ->

            prefs.includeBigText = checked

        }

        binding.switchRemoved.setOnCheckedChangeListener { _, checked ->

            prefs.forwardRemoved = checked

        }

        binding.switchAppLock.setOnCheckedChangeListener { _, checked ->

            prefs.appLockEnabled = checked

            refreshStatus()

        }

        binding.switchGps.setOnCheckedChangeListener { _, checked ->

            prefs.gpsEnabled = checked

            syncGpsService()

            refreshStatus()

        }

        binding.switchScreenTime.setOnCheckedChangeListener { _, checked ->

            prefs.screenTimeEnabled = checked

        }

    }



    private fun saveSettings() {

        val webhook = binding.inputWebhook.text?.toString().orEmpty().trim()

        val label = binding.inputDeviceLabel.text?.toString().orEmpty().trim()

        val serverUrl = binding.inputServerUrl.text?.toString().orEmpty().trim()



        if (webhook.isNotBlank() &&

            !webhook.startsWith("https://discord.com/api/webhooks/") &&

            !webhook.startsWith("https://discordapp.com/api/webhooks/")

        ) {

            binding.inputWebhook.error = getString(R.string.error_webhook_invalid)

            return

        }



        val unlockMinutes = binding.inputUnlockMinutes.text?.toString()?.toIntOrNull() ?: 15

        val gpsInterval = binding.inputGpsInterval.text?.toString()?.toIntOrNull() ?: 60



        prefs.serverUrl = serverUrl

        prefs.webhookUrl = webhook

        prefs.deviceLabel = label.ifBlank { "HP Anak" }

        prefs.monitoringEnabled = binding.switchMonitoring.isChecked

        prefs.includeBigText = binding.switchBigText.isChecked

        prefs.forwardRemoved = binding.switchRemoved.isChecked

        prefs.appLockEnabled = binding.switchAppLock.isChecked

        prefs.gpsEnabled = binding.switchGps.isChecked

        prefs.screenTimeEnabled = binding.switchScreenTime.isChecked

        prefs.unlockSessionMinutes = unlockMinutes

        prefs.gpsIntervalSeconds = gpsInterval



        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()

        refreshStatus()

        syncServices()

    }



    private fun pairDevice() {

        val serverUrl = binding.inputServerUrl.text?.toString()?.trim().orEmpty()

        val code = binding.inputPairingCode.text?.toString()?.trim().orEmpty()

        val label = binding.inputDeviceLabel.text?.toString()?.trim().orEmpty().ifBlank { "HP Anak" }



        if (serverUrl.isBlank()) {

            binding.inputServerUrl.error = "URL server wajib"

            return

        }

        if (code.length < 6) {

            binding.inputPairingCode.error = "Kode 6 karakter"

            return

        }



        prefs.serverUrl = serverUrl

        prefs.deviceLabel = label

        binding.btnPair.isEnabled = false



        lifecycleScope.launch {

            val result = apiClient.pair(code, label)

            binding.btnPair.isEnabled = true

            if (result.isSuccess) {

                Toast.makeText(

                    this@MainActivity,

                    getString(R.string.pair_success, prefs.childName),

                    Toast.LENGTH_LONG

                ).show()

                SyncWorkerService.start(this@MainActivity)

                refreshStatus()

            } else {

                Toast.makeText(

                    this@MainActivity,

                    getString(R.string.pair_failed, result.exceptionOrNull()?.message),

                    Toast.LENGTH_LONG

                ).show()

            }

        }

    }



    private fun sendSos() {

        binding.btnSos.isEnabled = false

        lifecycleScope.launch {

            val lm = getSystemService(LOCATION_SERVICE) as LocationManager

            val loc = if (hasFineLocation()) {

                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)

                    ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)

            } else null

            val battery = BatteryHelper.level(this@MainActivity)

            val msg = "Saya butuh bantuan. Ini lokasi terakhir saya. (${prefs.deviceLabel})"

            val result = runCatching {

                reporter.reportSos(msg, loc?.latitude, loc?.longitude, battery)

            }

            binding.btnSos.isEnabled = true
            val text = if (result.isSuccess) {
                getString(R.string.sos_sent)
            } else {
                getString(R.string.sos_failed, result.exceptionOrNull()?.message)
            }
            Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show()

        }

    }



    private fun syncServices() {

        if (NotificationForwarderService.isEnabled(this)) {

            MonitorForegroundService.start(this)

        }

        syncGpsService()

        if (prefs.isPaired) SyncWorkerService.start(this)

    }



    private fun syncGpsService() {

        if (prefs.gpsEnabled && hasFineLocation()) {

            LocationTrackerService.start(this)

        } else {

            LocationTrackerService.stop(this)

        }

    }



    private fun testWebhook() {

        val webhook = binding.inputWebhook.text?.toString().orEmpty().trim()

        if (webhook.isBlank()) {

            binding.inputWebhook.error = getString(R.string.error_webhook_empty)

            return

        }

        prefs.webhookUrl = webhook

        prefs.deviceLabel = binding.inputDeviceLabel.text?.toString()?.trim().orEmpty()

            .ifBlank { "HP Anak" }



        binding.btnTestWebhook.isEnabled = false

        lifecycleScope.launch {

            val result = webhookSender.sendTest()

            binding.btnTestWebhook.isEnabled = true

            val message = if (result.isSuccess) R.string.test_success else R.string.test_failed

            Toast.makeText(

                this@MainActivity,

                getString(message, result.exceptionOrNull()?.message ?: ""),

                Toast.LENGTH_LONG

            ).show()

        }

    }



    private fun openNotificationAccess() {

        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    }



    private fun openAccessibilitySettings() {

        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    }



    private fun openUsageStatsSettings() {

        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

    }



    private fun requestLocationPermissions() {

        if (!hasFineLocation()) {

            fineLocationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)

            return

        }

        requestBackgroundLocationIfNeeded()

    }



    private fun requestBackgroundLocationIfNeeded() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocation()) {

            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

        }

    }



    private fun requestBatteryExemption() {

        val pm = getSystemService(POWER_SERVICE) as PowerManager

        if (pm.isIgnoringBatteryOptimizations(packageName)) {

            Toast.makeText(this, R.string.battery_already, Toast.LENGTH_SHORT).show()

            return

        }

        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {

            data = Uri.parse("package:$packageName")

        })

    }



    private fun requestPostNotificationsIfNeeded() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

        }

    }



    private fun hasFineLocation(): Boolean =

        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==

            PackageManager.PERMISSION_GRANTED



    private fun hasBackgroundLocation(): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasFineLocation()

        return ContextCompat.checkSelfPermission(

            this, Manifest.permission.ACCESS_BACKGROUND_LOCATION

        ) == PackageManager.PERMISSION_GRANTED

    }



    private fun refreshStatus() {

        val listenerEnabled = NotificationForwarderService.isEnabled(this)

        val accessibilityEnabled = AppLockAccessibilityService.isEnabled(this)

        val webhookSet = prefs.webhookUrl.isNotBlank()

        val paired = prefs.isPaired

        val monitoring = prefs.monitoringEnabled

        val locationOk = hasFineLocation() &&

            (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || hasBackgroundLocation())



        binding.statusPairing.text = if (paired) {

            getString(R.string.status_paired, prefs.childName.ifBlank { "Anak" }, prefs.deviceLabel)

        } else {

            getString(R.string.status_not_paired)

        }



        setStatus(binding.statusListener, listenerEnabled)

        setStatus(binding.statusWebhook, webhookSet || paired)

        setStatus(binding.statusAccessibility, accessibilityEnabled)

        setStatus(binding.statusLocation, locationOk)



        binding.statusAppLock.text = getString(R.string.status_app_lock_count, prefs.lockedPackages.size)

        binding.statusAppLock.setTextColor(

            ContextCompat.getColor(

                this,

                if (prefs.lockedPackages.isNotEmpty()) R.color.status_ok else R.color.status_warn

            )

        )



        val notifReady = !monitoring || listenerEnabled

        val outputReady = webhookSet || paired

        val lockReady = !prefs.appLockEnabled || (accessibilityEnabled && prefs.lockedPackages.isNotEmpty())

        val gpsReady = !prefs.gpsEnabled || locationOk

        val active = notifReady && outputReady && lockReady && gpsReady && (paired || webhookSet)



        binding.statusOverall.text = if (active) getString(R.string.status_active) else getString(R.string.status_inactive)

        binding.statusOverall.setTextColor(

            ContextCompat.getColor(this, if (active) R.color.status_ok else R.color.status_warn)

        )

        binding.indicatorActive.visibility = if (active) View.VISIBLE else View.GONE

    }



    private fun setStatus(view: android.widget.TextView, ok: Boolean) {

        view.text = if (ok) getString(R.string.status_ok) else getString(R.string.status_need_setup)

        view.setTextColor(ContextCompat.getColor(this, if (ok) R.color.status_ok else R.color.status_warn))

    }

}


