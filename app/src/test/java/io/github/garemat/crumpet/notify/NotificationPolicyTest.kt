package io.github.garemat.crumpet.notify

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

    @Test fun privateAppsAndCrumpetCannotBePicked() {
        val own = "io.github.garemat.crumpet"
        for (p in listOf("com.monzo.android", "com.x8bit.bitwarden", "com.barclays.android", own, "$own.test"))
            assertFalse(p, NotificationPolicy.canOffer(own, p))
        for (p in listOf("com.whatsapp", "com.google.android.gm", "org.thoughtcrime.securesms"))
            assertTrue(p, NotificationPolicy.canOffer(own, p))
    }
}
