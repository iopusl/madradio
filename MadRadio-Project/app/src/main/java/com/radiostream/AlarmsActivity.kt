package com.radiostream

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TimePicker
import android.widget.ToggleButton
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.radiostream.adapter.AlarmAdapter
import com.radiostream.alarm.AlarmScheduler
import com.radiostream.data.Alarm
import com.radiostream.data.RadioDatabase
import com.radiostream.data.Station
import com.radiostream.databinding.ActivityAlarmsBinding
import kotlinx.coroutines.launch
import java.util.Calendar

class AlarmsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAlarmsBinding
    private lateinit var adapter: AlarmAdapter
    private val dao by lazy { RadioDatabase.getDatabase(this).alarmDao() }

    // (name, mediaId) for the station picker; loaded once.
    private var stationOptions: List<Pair<String, String>> = listOf(Station.WEQX.name to Station.WEQX_ID)

    private val rampLabels = listOf("Off", "15 sec", "30 sec", "1 min", "2 min")
    private val rampSeconds = listOf(0, 15, 30, 60, 120)
    private val snoozeOptions = listOf(5, 9, 10, 15, 20)

    private val notifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* full-screen alarm still launches without it; heads-up needs it */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAlarmsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "Alarms"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        adapter = AlarmAdapter(
            onToggle = { alarm, checked -> setEnabled(alarm, checked) },
            onEdit = { alarm -> showEditor(alarm) },
            onDelete = { alarm -> confirmDelete(alarm) }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter

        lifecycleScope.launch {
            stationOptions = loadStationOptions()
            dao.getAll().collect { alarms ->
                adapter.submitList(alarms)
                binding.tvEmpty.visibility = if (alarms.isEmpty()) View.VISIBLE else View.GONE
            }
        }

        binding.btnAddAlarm.setOnClickListener { showEditor(null) }
        requestNotifPermissionIfNeeded()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish(); return true
    }

    private suspend fun loadStationOptions(): List<Pair<String, String>> {
        val list = mutableListOf(Station.WEQX.name to Station.WEQX_ID)
        RadioDatabase.getDatabase(this).radioStationDao().getAllStationsOnce().forEach {
            list.add(it.name to "${Station.DB_ID_PREFIX}${it.id}")
        }
        return list
    }

    private fun setEnabled(alarm: Alarm, checked: Boolean) {
        lifecycleScope.launch {
            dao.setEnabled(alarm.id, checked)
            AlarmScheduler.schedule(this@AlarmsActivity, alarm.copy(enabled = checked))
        }
    }

    private fun confirmDelete(alarm: Alarm) {
        AlertDialog.Builder(this)
            .setTitle("Delete alarm")
            .setMessage("Delete the ${AlarmAdapter.formatTime(alarm.hour, alarm.minute)} alarm?")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    dao.delete(alarm)
                    AlarmScheduler.cancel(this@AlarmsActivity, alarm.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditor(existing: Alarm?) {
        val view = layoutInflater.inflate(R.layout.dialog_edit_alarm, null)
        val timePicker = view.findViewById<TimePicker>(R.id.timePicker)
        val dayRow = view.findViewById<LinearLayout>(R.id.dayRow)
        val spStation = view.findViewById<Spinner>(R.id.spStation)
        val spRamp = view.findViewById<Spinner>(R.id.spRamp)
        val spSnooze = view.findViewById<Spinner>(R.id.spSnooze)
        val etLabel = view.findViewById<EditText>(R.id.etLabel)

        // Time
        val now = Calendar.getInstance()
        timePicker.hour = existing?.hour ?: now.get(Calendar.HOUR_OF_DAY)
        timePicker.minute = existing?.minute ?: 0

        // Day toggles (Sun..Sat)
        val dayLetters = listOf("S", "M", "T", "W", "T", "F", "S")
        val toggles = (0..6).map { i ->
            ToggleButton(this).apply {
                textOn = dayLetters[i]; textOff = dayLetters[i]; text = dayLetters[i]
                isChecked = existing != null && (existing.daysMask and (1 shl i)) != 0
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }.also { dayRow.addView(it) }
        }

        // Station
        spStation.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            stationOptions.map { it.first })
        spStation.setSelection(
            stationOptions.indexOfFirst { it.second == existing?.stationMediaId }.coerceAtLeast(0)
        )

        // Ramp
        spRamp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, rampLabels)
        spRamp.setSelection(rampSeconds.indexOf(existing?.rampSeconds ?: 30).coerceAtLeast(0))

        // Snooze
        spSnooze.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            snoozeOptions.map { "$it min" })
        spSnooze.setSelection(snoozeOptions.indexOf(existing?.snoozeMinutes ?: 9).coerceAtLeast(0))

        etLabel.setText(existing?.label ?: "")

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New alarm" else "Edit alarm")
            .setView(view)
            .setPositiveButton("Save") { _, _ ->
                var mask = 0
                toggles.forEachIndexed { i, t -> if (t.isChecked) mask = mask or (1 shl i) }
                val stationIdx = spStation.selectedItemPosition.coerceIn(0, stationOptions.lastIndex)
                val alarm = Alarm(
                    id = existing?.id ?: 0,
                    hour = timePicker.hour,
                    minute = timePicker.minute,
                    enabled = true,
                    daysMask = mask,
                    stationMediaId = stationOptions[stationIdx].second,
                    stationName = stationOptions[stationIdx].first,
                    label = etLabel.text.toString().trim(),
                    rampSeconds = rampSeconds[spRamp.selectedItemPosition],
                    snoozeMinutes = snoozeOptions[spSnooze.selectedItemPosition]
                )
                lifecycleScope.launch {
                    val id = dao.upsert(alarm)
                    AlarmScheduler.schedule(this@AlarmsActivity, alarm.copy(id = id))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
