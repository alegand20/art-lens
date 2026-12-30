package it.artlens.mobile

import android.content.Intent
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry

/** Some phones freeze or close a test without a visible activity, or when the screen goes off. */
fun keepAppInForeground() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = instrumentation.startActivitySync(intent)
    instrumentation.runOnMainSync { activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}
