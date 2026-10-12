package com.radiostream.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.radiostream.data.Alarm
import com.radiostream.data.RadioDatabase
import com.radiostream.service.FileLogger
import java.util.Calendar

/**
 * Schedules wake-to-radio alarms with [AlarmManager.setAlarmClock] — exact, wakes the
 * device, shows the status-bar alarm icon, and is exempt from Doze/battery limits.
 */
object AlarmScheduler {

    private fun alarmManager(context: Context) =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** Next time this alarm should fire, in epoch millis. */
    fun nextTriggerMillis(alarm: Alarm, now: Calendar = Calendar.getInstance()): Long {
        val base = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, alarm.hour)
            set(Calendar.MINUTE, alarm.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!alarm.repeats) {
            if (base.timeInMillis <= now.timeInMillis) base.add(Calendar.DAY_OF_YEAR, 1)
            return base.timeInMillis
        }
        for (i in 0..7) {
            val c = (base.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, i) }
            if (c.timeInMillis > now.timeInMillis && alarm.isOnDay(c.get(Calendar.DAY_OF_WEEK))) {
                return c.timeInMillis
            }
        }
        return base.timeInMillis
    }

    fun schedule(context: Context, alarm: Alarm) {
        if (!alarm.enabled) {
            cancel(context, alarm.id)
            return
        }
        val triggerAt = nextTriggerMillis(alarm)
        scheduleAt(context, alarm.id, triggerAt)
        FileLogger.log("AlarmScheduler: scheduled alarm ${alarm.id} for ${java.util.Date(triggerAt)}")
    }

    fun scheduleSnooze(context: Context, alarmId: Long, minutes: Int) {
        scheduleAt(context, alarmId, System.currentTimeMillis() + minutes * 60_000L)
        FileLogger.log("AlarmScheduler: snooze alarm $alarmId for ${minutes}m")
    }

    fun cancel(context: Context, alarmId: Long) {
        alarmManager(context).cancel(firePendingIntent(context, alarmId))
    }

    /** Re-arm every enabled alarm — call on boot and after edits. */
    suspend fun rescheduleAll(context: Context) {
        val alarms = RadioDatabase.getDatabase(context).alarmDao().getAllOnce()
        alarms.forEach { schedule(context, it) }
    }

    private fun scheduleAt(context: Context, alarmId: Long, triggerAt: Long) {
        val showPi = PendingIntent.getActivity(
            context, 0,
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager(context).setAlarmClock(
            AlarmManager.AlarmClockInfo(triggerAt, showPi),
            firePendingIntent(context, alarmId)
        )
    }

    private fun firePendingIntent(context: Context, alarmId: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            data = Uri.parse("madradio://alarm/$alarmId")
        }
        return PendingIntent.getBroadcast(
            context, alarmId.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
