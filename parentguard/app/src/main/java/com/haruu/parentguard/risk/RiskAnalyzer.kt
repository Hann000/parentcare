package com.haruu.parentguard.risk

data class RiskResult(
    val level: String = "normal",
    val category: String? = null,
)

class RiskAnalyzer {

    private val patterns: Map<String, List<String>> = mapOf(
        "bullying" to listOf("bodoh", "goblok", "memalukan", "bully", "ledekan"),
        "violence" to listOf("bunuh", "pukul", "ancam", "sakitkan"),
        "stranger_meet" to listOf("ketemu", "jumpa", "alamat rumah", "kirim lokasi"),
        "sexual" to listOf("telanjang", "bugil", "seks", "nude"),
        "gambling" to listOf("judi", "slot", "togel", "casino"),
        "loan" to listOf("pinjol", "pinjaman online", "hutang"),
        "drugs" to listOf("narkoba", "ganja", "sabu"),
        "profanity" to listOf("anjing", "bangsat", "bajingan"),
    )

    fun analyze(vararg parts: String?): RiskResult {
        val text = parts.filterNotNull().joinToString(" ").lowercase()
        if (text.isBlank()) return RiskResult()

        for ((category, keywords) in patterns) {
            for (kw in keywords) {
                if (text.contains(kw)) {
                    val level = if (category in HIGH_RISK) "high" else "medium"
                    return RiskResult(level, category)
                }
            }
        }
        return RiskResult()
    }

    companion object {
        private val HIGH_RISK = setOf("sexual", "drugs", "stranger_meet", "violence")
    }
}
