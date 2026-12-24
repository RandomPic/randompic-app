package com.randompic.diagnostics

/**
 * The relay that receives the bug reports (`tools/report-worker`), as given to the app when it is
 * built. Neither value is in the repository. An app built without them has no relay: it offers no
 * way to report a bug (decision D4, until the relay is deployed).
 */
class ReportRelay private constructor(
    val url: String,
    /** Sent in [APP_KEY_HEADER]. */
    val key: String
) {
    companion object {
        private val hostName = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")

        /** Null unless [host] is a bare host name, reached over https only, and [key] is not blank. */
        fun of(host: String?, key: String?): ReportRelay? {
            val name = host.orEmpty().trim()
            val secret = key.orEmpty().trim()
            if (!hostName.matches(name) || secret.isEmpty()) return null
            return ReportRelay("https://$name/report", secret)
        }
    }
}
