package com.edith.assistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reminders that fire even when the app is closed (AlarmManager) and are spoken + shown as a notification. */
object Reminders {
    private const val CHANNEL = "edith_reminders"

    private fun pending(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, id, Intent(ctx, ReminderReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun schedule(ctx: Context, r: Store.Rem) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(ctx, r.id)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi)
        }
    }

    fun add(ctx: Context, text: String, at: Long): Store.Rem {
        val r = Store.Rem(Store.nextId(), text, at)
        val l = Store.reminders()
        l.add(r)
        Store.saveReminders(l)
        schedule(ctx, r)
        return r
    }

    fun cancel(ctx: Context, id: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(ctx, id))
        Store.saveReminders(Store.reminders().filter { it.id != id })
    }

    fun clear(ctx: Context): Int {
        val l = Store.reminders()
        for (r in l) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pending(ctx, r.id))
        }
        Store.saveReminders(emptyList())
        return l.size
    }

    /** After a reboot all alarms are gone, so set them again. Past-due ones are dropped. */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val keep = Store.reminders().filter { it.at > now }
        Store.saveReminders(keep)
        for (r in keep) schedule(ctx, r)
    }

    fun whenText(at: Long): String {
        val now = System.currentTimeMillis()
        val day = if (at - now < 20L * 3600 * 1000 && SimpleDateFormat("d", Locale.ENGLISH).format(Date(at)) == SimpleDateFormat("d", Locale.ENGLISH).format(Date(now))) "" else "EEEE d MMMM, "
        return SimpleDateFormat(day + "h:mm a", Locale.ENGLISH).format(Date(at))
    }

    fun fire(ctx: Context, id: Int) {
        val l = Store.reminders()
        val r = l.firstOrNull { it.id == id } ?: return
        Store.saveReminders(l.filter { it.id != id })
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setContentTitle("Reminder")
            .setContentText(r.text)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(r.id, n)
        // the text-to-speech engine may still be starting when the app was asleep
        Handler(Looper.getMainLooper()).postDelayed({ Assistant.say("Reminder: " + r.text) }, 1500)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.fire(context, intent.getIntExtra("id", -1))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Reminders.rescheduleAll(context)
    }
}
