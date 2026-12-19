package dev.vibribbonee.camdump

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Where the home-screen icons point (see [LauncherIcon]). It only opens [MainActivity] and closes, so the app's
 * screen never runs under an icon entry's name: switching the icon then can't take the open screen with it.
 */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
