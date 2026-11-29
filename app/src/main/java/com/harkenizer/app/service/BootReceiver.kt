package com.harkenizer.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harkenizer.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsRepository(context).getSettings()
                if (settings.autoStartOnBoot && settings.savedDeviceAddress.isNotBlank()) {
                    OmiForegroundService.start(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
