package io.github.garemat.crumpet.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {
    @Test fun loginCodesNeverLeaveThePhone() {
        for (t in listOf(
            "Your verification code is 482913", "G-482913 is your Google code", "Use 123-456 to sign in",
            "OTP: 9921", "Never share this PIN 4821 with anyone",
        )) assertTrue(t, NotificationPolicy.hasCode(t))
    }

    @Test fun ordinaryMessagesAreKept() {
        for (t in listOf(
            "Dinner on Friday at 7?", "Your check-up is on 30 December 2026 at 10:20", "can you check the door code?",
            "New sign-in on your account", "Code review before standup?",
        )) assertFalse(t, NotificationPolicy.hasCode(t))
    }

    @Test fun passwordAppsAndCrumpetAreNeverRead() {
        val own = "io.github.garemat.crumpet"
        for (p in listOf("com.x8bit.bitwarden", "com.google.android.apps.authenticator2", "proton.android.pass", own, "$own.test"))
            assertFalse(p, NotificationPolicy.canOffer(own, p))
        for (p in listOf("com.whatsapp", "com.google.android.gm", "co.uk.getmondo", "com.barclays.android", "com.facebook.orca"))
            assertTrue(p, NotificationPolicy.canOffer(own, p))
        for (label in listOf("Proton Pass", "2FAS Auth", "1Password")) assertTrue(label, NotificationPolicy.isSecret(label))
        for (label in listOf("Monzo", "Messenger", "Google Keep")) assertFalse(label, NotificationPolicy.isSecret(label))
    }

    @Test fun aCountIsNotPartOfAChatsName() {
        assertEquals("Banjo Club", NotificationPolicy.plainTitle("Banjo Club (3 messages)"))
        assertEquals("Nerd Herd (Rage!)", NotificationPolicy.plainTitle("Nerd Herd (Rage!) (1 new message)"))
        assertEquals("Nerd Herd (Rage!)", NotificationPolicy.plainTitle("Nerd Herd (Rage!)"))
    }

    @Test fun signalIsLeftOutToBeginWithUnderEitherName() {
        val both = setOf("org.thoughtcrime.securesms", "im.molly.app")
        assertEquals(both, NotificationPolicy.leftOut(null, checked = false))
        assertEquals(both + "a.b", NotificationPolicy.leftOut(setOf("org.thoughtcrime.securesms", "a.b"), checked = false))
        assertEquals("let in since", setOf("a.b"), NotificationPolicy.leftOut(setOf("a.b"), checked = true))
    }
}
