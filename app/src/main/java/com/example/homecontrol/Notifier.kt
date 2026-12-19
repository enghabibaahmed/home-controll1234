package com.example.homecontrol

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

// Phone notifications for alarms. They work while the app process is alive
// (screen on, or app in the background and still connected to the HC-05).
object Notifier {
    private const val CHANNEL_ID = "alerts"

    // Plays a few short beeps on the phone (alarm volume).
    fun beep(times: Int = 3) {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            val handler = Handler(Looper.getMainLooper())
            for (i in 0 until times) {
                handler.postDelayed({ tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300) }, i * 600L)
            }
            handler.postDelayed({ tone.release() }, times * 600L + 500L)
        } catch (e: RuntimeException) {
            // ToneGenerator can fail on some devices; the notification still shows
        }
    }

    @SuppressLint("MissingPermission") // areNotificationsEnabled() is checked first
    fun alert(context: Context, id: Int, title: String, text: String) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return   // user denied POST_NOTIFICATIONS

        val channel = NotificationChannel(CHANNEL_ID, "Home alerts", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)

        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    }
}
