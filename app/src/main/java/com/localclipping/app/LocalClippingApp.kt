package com.localclipping.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class LocalClippingApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val id = getString(R.string.export_notification_channel_id)
            val name = getString(R.string.export_notification_channel_name)
            val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW).apply {
                description = "Background progress for local clip exports and open-weight AI model downloads"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }
}
