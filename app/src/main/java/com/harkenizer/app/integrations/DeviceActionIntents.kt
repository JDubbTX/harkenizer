package com.harkenizer.app.integrations

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract

/**
 * Zero-setup action shortcuts that launch the user's preferred Calendar or Email app pre-filled.
 */
object DeviceActionIntents {

    fun openAddToCalendar(
        context: Context,
        title: String,
        description: String = ""
    ): Boolean {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title.trim())
            if (description.isNotBlank()) {
                putExtra(CalendarContract.Events.DESCRIPTION, description.trim())
            }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun openDraftEmail(
        context: Context,
        subject: String,
        body: String,
        recipient: String? = null
    ): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:${recipient.orEmpty()}")
            putExtra(Intent.EXTRA_SUBJECT, subject.trim())
            putExtra(Intent.EXTRA_TEXT, body.trim())
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
