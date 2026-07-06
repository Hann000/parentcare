package com.haruu.parentguard.lock

import android.content.Context
import android.content.SharedPreferences
import kotlin.random.Random

class UnlockCodeStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun generateCode(packageName: String): String {
        val code = (100000 + Random.nextInt(900000)).toString()
        val now = System.currentTimeMillis()
        prefs.edit()
            .putString(keyCode(packageName), code)
            .putLong(keyExpires(packageName), now + CODE_VALIDITY_MS)
            .putLong(keyLastSent(packageName), now)
            .apply()
        return code
    }

    fun validate(packageName: String, input: String): Boolean {
        val stored = prefs.getString(keyCode(packageName), null) ?: return false
        val expires = prefs.getLong(keyExpires(packageName), 0)
        if (System.currentTimeMillis() > expires) return false
        return stored == input.trim()
    }

    fun canResend(packageName: String): Boolean {
        val lastSent = prefs.getLong(keyLastSent(packageName), 0)
        return System.currentTimeMillis() - lastSent >= RESEND_COOLDOWN_MS
    }

    fun resendCooldownRemaining(packageName: String): Int {
        val lastSent = prefs.getLong(keyLastSent(packageName), 0)
        val remaining = RESEND_COOLDOWN_MS - (System.currentTimeMillis() - lastSent)
        return if (remaining <= 0) 0 else (remaining / 1000).toInt()
    }

    fun clear(packageName: String) {
        prefs.edit()
            .remove(keyCode(packageName))
            .remove(keyExpires(packageName))
            .apply()
    }

    private fun keyCode(pkg: String) = "unlock_code_$pkg"
    private fun keyExpires(pkg: String) = "unlock_expires_$pkg"
    private fun keyLastSent(pkg: String) = "unlock_sent_$pkg"

    companion object {
        private const val PREFS_NAME = "parentguard_unlock"
        const val CODE_VALIDITY_MS = 10 * 60 * 1000L
        const val RESEND_COOLDOWN_MS = 60 * 1000L

        fun from(context: Context) = UnlockCodeStore(context.applicationContext)
    }
}
