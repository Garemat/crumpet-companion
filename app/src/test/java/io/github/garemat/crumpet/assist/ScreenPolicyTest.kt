package io.github.garemat.crumpet.assist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPolicyTest {
    @Test fun blocksMoneyPasswordsAndHealth() {
        for (app in listOf(
            "co.uk.getmondo.monzo", "com.starlingbank.android", "com.revolut.revolut", "com.barclays.android.barclaysmobilebanking",
            "uk.co.hsbc.hsbcukmobilebanking", "com.x8bit.bitwarden", "com.agilebits.onepassword", "proton.android.pass",
            "com.google.android.apps.walletnfcrel", "com.beemdevelopment.aegis", "com.nhs.online.nhsonline",
            "www.halifax-online.co.uk", "online.tsb.co.uk", "vault.bitwarden.com", "com.kunzisoft.keepass.libre",
        )) assertTrue(app, ScreenPolicy.isBlocked(app))
    }

    @Test fun allowsOrdinaryApps() {
        for (app in listOf(
            "com.google.android.youtube", "org.thoughtcrime.securesms", "com.whatsapp", "com.android.chrome",
            "app.vanadium.browser", "bbc.co.uk", "com.google.android.apps.nexuslauncher", "otherwise.com", "ch.protonmail.android",
        )) assertFalse(app, ScreenPolicy.isBlocked(app))
    }

    @Test fun nothingToShareWhenLockedOrClosed() = runBlocking {
        ScreenShare.begin(locked = true)
        assertEquals(ScreenShare.NONE, ScreenShare.status())
        assertNull(ScreenShare.jpeg())
    }

    @Test fun blockedAppInSplitScreenBlocksTheWholeScreen() = runBlocking {
        ScreenShare.begin(locked = false)
        ScreenShare.onApp(0, 2, listOf("com.whatsapp"))
        ScreenShare.onApp(1, 2, listOf("co.uk.getmondo.monzo"))
        assertEquals(ScreenShare.BLOCKED, ScreenShare.status())
        ScreenShare.clear()
    }

    @Test fun saysWhichThingWentWrong() = runBlocking {
        ScreenShare.begin(locked = false)
        ScreenShare.onSwitchedOff()
        assertEquals(ScreenShare.SWITCHED_OFF, ScreenShare.status())
        ScreenShare.begin(locked = false)
        ScreenShare.onApp(0, 1, listOf("com.instagram.android"))
        ScreenShare.onScreenshot(null)
        assertEquals(ScreenShare.NO_PICTURE, ScreenShare.status())
        ScreenShare.clear()
    }

    @Test fun unknownAppIsRefused() = runBlocking {
        ScreenShare.begin(locked = false)
        ScreenShare.onApp(0, 1, emptyList())
        assertEquals(ScreenShare.UNKNOWN, ScreenShare.status())
        assertNull(ScreenShare.jpeg())
        ScreenShare.clear()
    }
}
