package dev.apkworkbench.core

/**
 * Hard-coded credential detection. Every rule starts with a literal marker, so the regex only
 * runs where that marker actually occurs. Only the kind is reported, never the value.
 */
object Secrets {
    private class Rule(val kind: String, val marker: String, val pattern: Regex, val wordStart: Boolean = true)

    private val rules = listOf(
        Rule("Google API Key", "AIza", Regex("AIza[0-9A-Za-z_-]{35}")),
        Rule("AWS Access Key", "AKIA", Regex("AKIA[0-9A-Z]{16}")),
        Rule("阿里云 AccessKey", "LTAI", Regex("LTAI[0-9A-Za-z]{12,26}(?![0-9A-Za-z+/=])")),
        Rule("腾讯云 SecretId", "AKID", Regex("AKID[0-9A-Za-z]{32}(?![0-9A-Za-z+/=])")),
        Rule("GitHub Token", "ghp_", Regex("ghp_[0-9A-Za-z]{36}")),
        Rule("Stripe 正式密钥", "sk_live_", Regex("sk_live_[0-9A-Za-z]{24,}")),
        Rule("内嵌私钥", "-----BEGIN ", Regex("-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"), false)
    )

    fun find(text: String, found: (String) -> Unit) {
        for (rule in rules) {
            var at = text.indexOf(rule.marker)
            while (at >= 0) {
                if ((!rule.wordStart || at == 0 || !text[at - 1].isLetterOrDigit()) && rule.pattern.matchAt(text, at) != null) {
                    found(rule.kind)
                    break
                }
                at = text.indexOf(rule.marker, at + 1)
            }
        }
    }
}
