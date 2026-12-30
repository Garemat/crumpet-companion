package io.github.garemat.crumpet.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.github.garemat.crumpet.MainActivity
import io.github.garemat.crumpet.push.SpotifyWake

/** Back from Spotify's page in the browser: note the answer and show Settings, which deals with it. */
class SpotifyAnswerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { SpotifyWake.answer.value = it.toString() }
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "setup")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
