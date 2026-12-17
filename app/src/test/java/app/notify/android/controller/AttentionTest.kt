package app.notify.android.controller

import app.notify.android.notifications.Attention
import app.notify.android.notifications.AttentionEvent
import app.notify.android.notifications.NotificationState
import app.notify.android.notifications.Persona
import app.notify.android.remote.RemoteStatus
import org.junit.Assert.*
import org.junit.Test

class AttentionTest {
    private val now = 1_800_000_000_000L
    private val event = mapOf("type" to "attention", "version" to "1",
        "eventID" to "12345678-1234-1234-1234-123456789012", "issuedAt" to now.toString())
    @Test fun enabledRequiresConsentPermissionChannelAndConfirmedRegistration() {
        assertTrue(NotificationState(true, true, true, true).enabled)
        assertFalse(NotificationState(false, true, true, true).enabled)
        assertFalse(NotificationState(true, false, true, true).enabled)
        assertFalse(NotificationState(true, true, false, true).enabled)
        assertFalse(NotificationState(true, true, true, false).enabled)
    }
    @Test fun setupIsOfferedOnlyAfterMatchingAccountAndApprovedEncryptedConnection() {
        val account = Account("issuer", "owner")
        val paired = ControllerState(account = account,
            relationship = Relationship(account, "mac", "pin", "phone", "public", "Phone", true),
            foreground = true, status = RemoteStatus("connected", "Encrypted channel connected."))
        assertTrue(paired.shouldOfferNotificationSetup())
        assertFalse(paired.copy(status = RemoteStatus("pending", "Awaiting Mac")).shouldOfferNotificationSetup())
        assertFalse(paired.copy(foreground = false).shouldOfferNotificationSetup())
        assertFalse(paired.copy(account = Account("issuer", "different")).shouldOfferNotificationSetup())
        assertFalse(paired.copy(relationship = paired.relationship!!.copy(enrolled = false)).shouldOfferNotificationSetup())
        assertFalse(paired.copy(notifications = NotificationState(cleanupPending = true)).shouldOfferNotificationSetup())
    }

    @Test fun previouslyOfferedSetupDoesNotNagAfterRelaunchOrPermissionDenial() {
        val account = Account("issuer", "owner")
        val base = ControllerState(account = account,
            relationship = Relationship(account, "mac", "pin", "phone", "public", "Phone", true),
            foreground = true, status = RemoteStatus("connected", "Connected"))
        val restoredPreferences = NotificationState(permission = false, setupOffered = true)
        assertFalse(base.copy(notifications = restoredPreferences).shouldOfferNotificationSetup())
        assertFalse(base.copy(notifications = NotificationState(true, true, true, true)).shouldOfferNotificationSetup())
        assertTrue(base.copy(notifications = NotificationState(true, true, true, false)).shouldOfferNotificationSetup())
        assertFalse(restoredPreferences.enabled)
    }
    @Test fun onlyFreshGenericEventsCanDisplayAndDuplicateEventsAreIgnored() {
        assertEquals(event["eventID"], Attention.accept(event, now, emptySet())?.id)
        assertNull(Attention.accept(event, now, setOf(event.getValue("eventID"))))
        assertNull(Attention.accept(event + ("request" to "secret"), now, emptySet()))
        assertNull(Attention.accept(event + ("type" to "approve"), now, emptySet()))
        assertNull(Attention.accept(event + ("version" to "2"), now, emptySet()))
        assertNull(Attention.accept(event, now + 120000, emptySet()))
        assertNull(Attention.accept(event, now - 5001, emptySet()))
        assertNull(Attention.accept(event + ("issuedAt" to "NaN"), now, emptySet()))
        assertNull(Attention.accept(event + ("eventID" to "not-a-uuid"), now, emptySet()))
    }

    @Test fun acceptCarriesOnlyKnownCategoryAndPersonaWords() {
        val plain = Attention.accept(event, now, emptySet())!!
        assertEquals("12345678-1234-1234-1234-123456789012", plain.id)
        assertNull(plain.category); assertNull(plain.persona)
        val dv = Attention.accept(event + mapOf("category" to "urgent", "persona" to "digital-vinav"), now, emptySet())!!
        assertEquals("urgent", dv.category); assertEquals("digital-vinav", dv.persona)
        assertNull(Attention.accept(event + mapOf("category" to "panic"), now, emptySet()))
        assertNull(Attention.accept(event + mapOf("persona" to "Digital Vinav"), now, emptySet()))
        assertNull(Attention.accept(event + mapOf("title" to "Digital Vinav"), now, emptySet()))
        assertNull(Attention.accept(event, now, setOf("12345678-1234-1234-1234-123456789012")))
    }

    @Test fun displayNameCapitalisesEachSlugWord() {
        assertEquals("Digital Vinav", Persona.displayName("digital-vinav"))
        assertEquals("Ops Bot", Persona.displayName("ops-bot"))
        assertEquals("Helper", Persona.displayName("helper"))
    }

    @Test fun titleNamesThePersonaAndTheKindOfAsk() {
        val id = "12345678-1234-1234-1234-123456789012"
        assertEquals("Digital Vinav needs a decision", Attention.title(AttentionEvent(id, "approval", "digital-vinav")))
        assertEquals("Digital Vinav: something urgent", Attention.title(AttentionEvent(id, "urgent", "digital-vinav")))
        assertEquals("Ops Bot: your digest is ready", Attention.title(AttentionEvent(id, "digest", "ops-bot")))
        assertEquals("Ops Bot has an update", Attention.title(AttentionEvent(id, "info", "ops-bot")))
        assertEquals("Ops Bot has an update", Attention.title(AttentionEvent(id, null, "ops-bot")))
        assertEquals("Your Mac needs attention", Attention.title(AttentionEvent(id, null, null)))
        assertEquals("Your Mac needs attention", Attention.title(AttentionEvent(id, "approval", null)))
    }
}
