package com.haruu.parentguard.ui

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.haruu.parentguard.R
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.databinding.ActivityAppLockBinding
import com.haruu.parentguard.lock.AppLockManager
import com.haruu.parentguard.lock.UnlockCodeStore
import com.haruu.parentguard.network.EventReporter
import kotlinx.coroutines.launch

class AppLockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppLockBinding
    private lateinit var prefs: PrefsManager
    private lateinit var lockManager: AppLockManager
    private lateinit var codeStore: UnlockCodeStore
    private lateinit var reporter: EventReporter

    private var targetPackage: String = ""
    private var appName: String = ""
    private var codeSent = false
    private var resendTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        binding = ActivityAppLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager.from(this)
        lockManager = AppLockManager.from(this)
        codeStore = UnlockCodeStore.from(this)
        reporter = EventReporter(prefs)

        targetPackage = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        if (targetPackage.isBlank() || !lockManager.isLocked(targetPackage)) {
            finish()
            return
        }

        appName = resolveAppName(targetPackage)
        binding.lockAppName.text = appName
        binding.lockSubtitle.text = getString(R.string.lock_subtitle, appName)

        binding.btnUnlock.setOnClickListener { verifyCode() }
        binding.btnResendCode.setOnClickListener { sendUnlockCode(force = true) }
        binding.btnCancel.setOnClickListener { goHome() }

        if (!codeSent) {
            sendUnlockCode(force = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        if (pkg.isNotBlank()) {
            targetPackage = pkg
            appName = resolveAppName(targetPackage)
            binding.lockAppName.text = appName
            if (!codeSent) sendUnlockCode(force = false)
        }
    }

    override fun onBackPressed() {
        goHome()
    }

    private fun verifyCode() {
        val input = binding.inputUnlockCode.text?.toString().orEmpty()
        if (input.length < 6) {
            binding.inputUnlockCode.error = getString(R.string.lock_code_short)
            return
        }

        if (!codeStore.validate(targetPackage, input)) {
            binding.inputUnlockCode.error = getString(R.string.lock_code_wrong)
            Toast.makeText(this, R.string.lock_code_wrong, Toast.LENGTH_SHORT).show()
            return
        }

        lockManager.grantTemporaryUnlock(targetPackage)
        val launch = packageManager.getLaunchIntentForPackage(targetPackage)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        }
        finish()
    }

    private fun sendUnlockCode(force: Boolean) {
        if (codeSent && !force) return
        if (force && !codeStore.canResend(targetPackage)) {
            Toast.makeText(
                this,
                getString(R.string.lock_resend_wait, codeStore.resendCooldownRemaining(targetPackage)),
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        binding.btnResendCode.isEnabled = false
        val code = codeStore.generateCode(targetPackage)
        codeSent = true

        lifecycleScope.launch {
            val result = runCatching {
                reporter.reportUnlockCode(appName, targetPackage, code)
            }
            if (result.isSuccess) {
                Toast.makeText(this@AppLockActivity, R.string.lock_code_sent, Toast.LENGTH_LONG).show()
                startResendCooldown()
            } else {
                binding.btnResendCode.isEnabled = true
                Toast.makeText(
                    this@AppLockActivity,
                    getString(R.string.lock_code_send_failed, result.exceptionOrNull()?.message),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun startResendCooldown() {
        resendTimer?.cancel()
        val seconds = (UnlockCodeStore.RESEND_COOLDOWN_MS / 1000).toInt()
        resendTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                binding.btnResendCode.text = getString(
                    R.string.lock_resend_wait,
                    (millisUntilFinished / 1000).toInt()
                )
            }

            override fun onFinish() {
                binding.btnResendCode.isEnabled = true
                binding.btnResendCode.text = getString(R.string.lock_resend)
            }
        }.start()
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
        finish()
    }

    private fun resolveAppName(packageName: String): String = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)

    override fun onDestroy() {
        resendTimer?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PACKAGE = "extra_locked_package"
    }
}
