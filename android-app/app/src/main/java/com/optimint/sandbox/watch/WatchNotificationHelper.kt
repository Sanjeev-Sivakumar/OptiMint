package com.optimint.sandbox.watch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.optimint.sandbox.MainActivity
import com.optimint.sandbox.R
import com.optimint.sandbox.data.DueBillEntity
import com.optimint.sandbox.ui.toUiSentenceCase

object WatchNotificationHelper {

    const val CHANNEL_ID = "optimint_watch_bills"
    const val ACTION_PAY_WATCH_BILL = "com.optimint.sandbox.ACTION_PAY_WATCH_BILL"
    const val EXTRA_ITEM_ID = "extra_item_id"
    const val EXTRA_HOLDER_ID = "extra_holder_id"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_AMOUNT_INR = "extra_amount_inr"
    const val KEY_VOICE_CONFIRM = "key_voice_confirm"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Optimint due bills".toUiSentenceCase(),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Due bill reminders and quick watch payment actions".toUiSentenceCase()
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun postDueBillNotifications(context: Context, bills: List<DueBillEntity>): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return 0
        }
        ensureChannel(context)
        val nm = NotificationManagerCompat.from(context)
        val sender = Person.Builder().setName("Optimint".toUiSentenceCase()).build()
        var posted = 0

        for (bill in bills.filter { it.status.equals("Due", ignoreCase = true) }) {
            val notifId = bill.itemId.hashCode()
            val payIntent = Intent(context, WatchActionReceiver::class.java).apply {
                action = ACTION_PAY_WATCH_BILL
                putExtra(EXTRA_ITEM_ID, bill.itemId)
                putExtra(EXTRA_HOLDER_ID, bill.holderId)
                putExtra(EXTRA_TITLE, bill.title)
                putExtra(EXTRA_AMOUNT_INR, bill.amountInr)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val payPending = PendingIntent.getBroadcast(
                context,
                notifId,
                payIntent,
                pendingFlags
            )

            val remoteInput = RemoteInput.Builder(KEY_VOICE_CONFIRM)
                .setLabel("Confirm pay via optimint".toUiSentenceCase())
                .build()

            val watchAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                context.getString(R.string.watch_action_pay).toUiSentenceCase(),
                payPending
            )
                .addRemoteInput(remoteInput)
                .build()

            val openIntent = PendingIntent.getActivity(
                context,
                notifId + 1,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val style = NotificationCompat.MessagingStyle(sender)
                .setConversationTitle("Due bill reminder".toUiSentenceCase())
                .addMessage(
                    "${bill.title}: ₹${bill.amountInr} due ${bill.dueDate}".toUiSentenceCase(),
                    System.currentTimeMillis(),
                    sender
                )

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("${bill.title} - ₹${bill.amountInr}".toUiSentenceCase())
                .setContentText("Due ${bill.dueDate}".toUiSentenceCase())
                .setStyle(style)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openIntent)
                .addAction(watchAction)
                .extend(NotificationCompat.WearableExtender().addAction(watchAction))
                .setAutoCancel(true)
                .build()

            nm.notify(notifId, notif)
            posted++
        }
        return posted
    }
}
