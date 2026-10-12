package com.radiostream.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.radiostream.R
import com.radiostream.data.Alarm

class AlarmAdapter(
    private val onToggle: (Alarm, Boolean) -> Unit,
    private val onEdit: (Alarm) -> Unit,
    private val onDelete: (Alarm) -> Unit
) : ListAdapter<Alarm, AlarmAdapter.VH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_alarm, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvTime: TextView = itemView.findViewById(R.id.tvTime)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvSubtitle)
        private val swEnabled: Switch = itemView.findViewById(R.id.swEnabled)
        private val rowContent: View = itemView.findViewById(R.id.rowContent)
        private val btnDelete: ImageButton = itemView.findViewById(R.id.btnDelete)

        fun bind(alarm: Alarm) {
            tvTime.text = formatTime(alarm.hour, alarm.minute)
            tvSubtitle.text = "${daysSummary(alarm.daysMask)} · ${alarm.stationName}"

            swEnabled.setOnCheckedChangeListener(null)
            swEnabled.isChecked = alarm.enabled
            swEnabled.setOnCheckedChangeListener { _, checked -> onToggle(alarm, checked) }

            rowContent.setOnClickListener { onEdit(alarm) }
            btnDelete.setOnClickListener { onDelete(alarm) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Alarm>() {
            override fun areItemsTheSame(a: Alarm, b: Alarm) = a.id == b.id
            override fun areContentsTheSame(a: Alarm, b: Alarm) = a == b
        }

        fun formatTime(hour: Int, minute: Int): String {
            val h12 = if (hour % 12 == 0) 12 else hour % 12
            val ampm = if (hour < 12) "AM" else "PM"
            return String.format("%d:%02d %s", h12, minute, ampm)
        }

        fun daysSummary(mask: Int): String {
            if (mask == 0) return "Once"
            val names = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
            val on = (0..6).filter { mask and (1 shl it) != 0 }
            return when {
                on.size == 7 -> "Every day"
                on == listOf(1, 2, 3, 4, 5) -> "Mon–Fri"
                on == listOf(0, 6) -> "Weekends"
                else -> on.joinToString(" ") { names[it] }
            }
        }
    }
}
