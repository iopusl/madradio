package com.radiostream.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.radiostream.R
import com.radiostream.data.RadioStation
import com.radiostream.data.StationLogos
import com.radiostream.data.StationSupport

class RadioStationAdapter(
    private val onPlayClick: (RadioStation) -> Unit,
    private val onDeleteClick: (RadioStation) -> Unit,
    private val onSupportClick: (RadioStation) -> Unit = {}
) : ListAdapter<RadioStation, RadioStationAdapter.StationViewHolder>(StationDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StationViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_radio_station, parent, false)
        return StationViewHolder(view)
    }

    override fun onBindViewHolder(holder: StationViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class StationViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivLogo: ImageView = itemView.findViewById(R.id.ivStationLogo)
        private val tvName: TextView = itemView.findViewById(R.id.tvStationName)
        private val tvUrl: TextView = itemView.findViewById(R.id.tvStationUrl)
        private val btnPlay: ImageButton = itemView.findViewById(R.id.btnPlay)
        private val btnDelete: ImageButton = itemView.findViewById(R.id.btnDelete)
        private val btnSupport: ImageButton = itemView.findViewById(R.id.btnSupport)

        fun bind(station: RadioStation) {
            tvName.text = station.name
            tvUrl.text = station.streamUrl

            ivLogo.load(StationLogos.logoUrlFor(station.streamUrl)) {
                placeholder(R.drawable.ic_radio)
                error(R.drawable.ic_radio)
            }

            // Support link only for known stations.
            btnSupport.visibility =
                if (StationSupport.supportFor(station.streamUrl) != null) View.VISIBLE else View.GONE
            btnSupport.setOnClickListener { onSupportClick(station) }

            btnPlay.setOnClickListener {
                onPlayClick(station)
            }

            btnDelete.setOnClickListener {
                onDeleteClick(station)
            }
        }
    }

    private class StationDiffCallback : DiffUtil.ItemCallback<RadioStation>() {
        override fun areItemsTheSame(oldItem: RadioStation, newItem: RadioStation): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: RadioStation, newItem: RadioStation): Boolean {
            return oldItem == newItem
        }
    }
}
