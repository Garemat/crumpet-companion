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
            "co.uk.getmondo", "com.starlingbank.android", "com.revolut.revolut", "com.barclays.android.barclaysmobilebanking",
            "uk.co.hsbc.hsbcukmobilebanking", "com.x8bit.bitwarden", "com.agilebits.onepassword", "proton.android.pass",
            "com.google.android.apps.walletnfcrel", "com.beemdevelopment.aegis", "com.nhs.online.nhsonline",
            "www.halifax-online.co.uk", "online.tsb.co.uk", "vault.bitwarden.com", "com.kunzisoft.keepass.libre",
        )) assertTrue(app, ScreenPolicy.isBlocked(app))
    }

    /** Package names checked on the Play Store, 2026-12-24. Check any you add there too: an invented Monzo name hid a gap. */
    @Test fun blocksRealPackageNames() {
        for (app in listOf(
            "co.uk.getmondo", "com.grppl.android.shell.BOS", "com.grppl.android.shell.CMBlloydsTSB73",
            "com.grppl.android.shell.halifax", "com.lloydsbank.businessmobile", "com.virginmoney.uk.mobile.android",
            "com.virginmoney.cards", "com.imaginecurve.curve.prd", "com.twofasapp", "io.ente.auth", "com.chase.intl",
            "co.uk.Nationwide.Mobile", "com.transferwise.android", "uk.co.santander.santanderUK", "com.rbs.mobile.android.natwest",
            "com.firstdirect.bankingonthego", "uk.co.tsb.newmobilebank", "uk.co.metrobankonline.mobile.android.production",
            "com.americanexpress.android.acctsvcs.uk", "com.paypal.android.p2pmobile", "com.squareup.cash", "com.atombank.release",
            "com.nutmeg.app", "com.azure.authenticator", "com.google.android.apps.authenticator2", "com.authy.authy",
            "com.lastpass.lpandroid", "com.nordpass.android.app.password.manager", "com.kunzisoft.keepass.free",
            "com.callpod.android_apps.keeper", "io.enpass.app",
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
        ScreenShare.onApp(1, 2, listOf("co.uk.getmondo"))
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
