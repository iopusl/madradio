package com.radiostream

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GestureDetectorCompat
import com.radiostream.databinding.ActivityAlarmBinding
import com.radiostream.service.RadioPlaybackService
import kotlin.math.abs

/**
 * Full-screen alarm screen shown over the lock screen when an alarm fires.
 *   • Tap   -> snooze
 *   • Swipe -> dismiss (alarm ends, the station keeps playing as normal radio)
 */
class AlarmActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAlarmBinding
    private lateinit var gestures: GestureDetectorCompat
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showWhenLockedAndTurnScreenOn()
        binding = ActivityAlarmBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvAlarmStation.text = intent.getStringExtra(RadioPlaybackService.EXTRA_STATION_NAME) ?: "Now playing…"
        intent.getStringExtra(RadioPlaybackService.EXTRA_ALARM_LABEL)?.takeIf { it.isNotBlank() }
            ?.let { binding.tvAlarmLabel.text = it }

        gestures = GestureDetectorCompat(this, object : GestureDetector.SimpleOnGestureListener() {
            // MUST return true so the gesture sequence keeps being delivered —
            // otherwise the later tap-up / fling events never arrive.
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                snooze()
                return true
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, vX: Float, vY: Float
            ): Boolean {
                if (abs(vX) > 600 || abs(vY) > 600) {
                    dismiss()
                    return true
                }
                return false
            }
        })
        binding.alarmRoot.isClickable = true
        binding.alarmRoot.setOnTouchListener { v, ev ->
            val consumed = gestures.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            consumed
        }
    }

    private fun snooze() {
        if (handled) return
        handled = true
        sendToService(RadioPlaybackService.ACTION_SNOOZE_ALARM)
        finish()
    }

    private fun dismiss() {
        if (handled) return
        handled = true
        sendToService(RadioPlaybackService.ACTION_DISMISS_ALARM)
        finish()
    }

    private fun sendToService(action: String) {
        ContextCompat.startForegroundService(
            this,
            Intent(this, RadioPlaybackService::class.java).setAction(action)
        )
    }

    private fun showWhenLockedAndTurnScreenOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }
}
