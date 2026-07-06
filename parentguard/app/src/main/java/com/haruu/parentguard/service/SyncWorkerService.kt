package com.haruu.parentguard.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.network.EventReporter
import com.haruu.parentguard.policy.PolicyStore
import com.haruu.parentguard.network.ParentCareApiClient
import com.haruu.parentguard.usage.ScreenTimeCollector
import com.haruu.parentguard.util.BatteryHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

class SyncWorkerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: PrefsManager
    private lateinit var reporter: EventReporter
    private lateinit var api: ParentCareApiClient
    private lateinit var policyStore: PolicyStore

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager.from(this)
        reporter = EventReporter(prefs)
        api = ParentCareApiClient(prefs)
        policyStore = PolicyStore.from(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        scope.launch {
            syncRulesOnce()
            while (isActive) {
                val battery = BatteryHelper.level(this@SyncWorkerService)
                reporter.heartbeat(battery)

                if (prefs.screenTimeEnabled) {
                    val entries = ScreenTimeCollector(this@SyncWorkerService).collectToday()
                    api.sendScreenTime(LocalDate.now().toString(), entries)
                }
                syncRulesOnce()
                delay(SYNC_INTERVAL_MS)
            }
        }
        return START_STICKY
    }

    private suspend fun syncRulesOnce() {
        api.fetchRules().onSuccess { json ->
            policyStore.saveRulesJson(json)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val SYNC_INTERVAL_MS = 5 * 60 * 1000L

        fun start(context: Context) {
            context.startService(Intent(context, SyncWorkerService::class.java))
        }
    }
}
