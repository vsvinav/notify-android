package app.notify.android.notifications

import org.json.JSONObject

internal fun notificationAuthorityCurrent(raw: String?, operation: Long, blocked: Boolean, now: Long): Boolean {
    if (blocked) return false
    if (raw == null) return operation == 0L
    if (raw.length > 16384) return false
    return try {
        val saved = JSONObject(raw)
        saved.opt("version") == 1 && saved.getLong("operation") == operation &&
            (saved.isNull("committed") || saved.getJSONObject("committed").getLong("expiresAt") > now)
    } catch (_: Exception) { false }
}

data class NotificationState(
    val consent: Boolean = false, val permission: Boolean = false,
    val channel: Boolean = false, val registered: Boolean = false,
    val cleanupPending: Boolean = false, val setupOffered: Boolean = false,
    val longerVibration: Boolean = false,
) {
    val enabled get() = consent && permission && channel && registered
    val description get() = when {
        cleanupPending -> "Off on this phone. Sign in and finish removing its saved notification routing."
        !consent -> "Off. Choose whether Notify can alert you when your Mac needs attention."
        !permission -> "Blocked by Android. Allow notifications in system settings, then refresh here."
        !channel -> "This notification channel is off. You control sound and vibration in Android settings."
        !registered -> "Not connected for notifications. Sign in to your paired account, then refresh registration."
        else -> "On. Alerts contain no request or chat content. Open Notify to check the current Mac state."
    }
}

data class AttentionEvent(val id: String, val category: String?, val persona: String?)

object Persona {
    fun displayName(slug: String): String =
        slug.split('-').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
}

object Attention {
    private val required = setOf("type", "version", "eventID", "issuedAt")
    private val optional = setOf("category", "persona")
    private val categories = setOf("approval", "urgent", "digest", "info")
    private val persona = Regex("[a-z-]{1,32}")
    private val eventID = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    private val millis = Regex("[0-9]{13}")

    fun accept(data: Map<String, String>, now: Long, seen: Set<String>): AttentionEvent? {
        if (!data.keys.containsAll(required) || !(required + optional).containsAll(data.keys) ||
            data["type"] != "attention" || data["version"] != "1") return null
        val id = data["eventID"] ?: return null
        if (!eventID.matches(id) || id in seen) return null
        val issued = data["issuedAt"]?.takeIf { millis.matches(it) }?.toLongOrNull() ?: return null
        if (issued > now + 5000 || now - issued >= 120000) return null
        val category = data["category"]
        if (category != null && category !in categories) return null
        val who = data["persona"]
        if (who != null && !persona.matches(who)) return null
        return AttentionEvent(id, category, who)
    }

    // Fixed words only. The phone never sees request text over this channel.
    fun title(event: AttentionEvent): String {
        val name = event.persona?.let(Persona::displayName) ?: return "Your Mac needs attention"
        return when (event.category) {
            "approval" -> "$name needs a decision"
            "urgent" -> "$name: something urgent"
            "digest" -> "$name: your digest is ready"
            else -> "$name has an update"
        }
    }
}
