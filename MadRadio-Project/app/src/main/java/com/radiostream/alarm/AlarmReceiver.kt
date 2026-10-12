package com.radiostream.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.radiostream.data.RadioDatabase
import com.radiostream.service.FileLogger
import com.radiostream.service.RadioPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fires at alarm time: re-arms repeats (or disables one-shots) and tells the service to play. */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        if (alarmId < 0) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val dao = RadioDatabase.getDatabase(context).alarmDao()
                val alarm = dao.getById(alarmId) ?: return@launch
                if (!alarm.enabled) return@launch

                if (alarm.repeats) {
                    AlarmScheduler.schedule(context, alarm)   // next occurrence
                } else {
                    dao.setEnabled(alarmId, false)            // one-shot: don't refire
                }

                FileLogger.log("AlarmReceiver: firing alarm $alarmId -> ${alarm.stationName}")
                val svc = Intent(context, RadioPlaybackService::class.java).apply {
                    action = RadioPlaybackService.ACTION_PLAY_ALARM
                    putExtra(RadioPlaybackService.EXTRA_STATION_MEDIA_ID, alarm.stationMediaId)
                    putExtra(RadioPlaybackService.EXTRA_STATION_NAME, alarm.stationName)
                    putExtra(RadioPlaybackService.EXTRA_ALARM_ID, alarmId)
                    putExtra(RadioPlaybackService.EXTRA_RAMP_SECONDS, alarm.rampSeconds)
                    putExtra(RadioPlaybackService.EXTRA_SNOOZE_MINUTES, alarm.snoozeMinutes)
                    putExtra(RadioPlaybackService.EXTRA_ALARM_LABEL, alarm.label)
                }
                ContextCompat.startForegroundService(context, svc)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.radiostream.alarm.FIRE"
        const val EXTRA_ALARM_ID = "alarm_id"
    }
}
