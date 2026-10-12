package com.radiostream

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.radiostream.adapter.RadioStationAdapter
import com.radiostream.data.Prefs
import com.radiostream.data.RadioDatabase
import com.radiostream.data.RadioStation
import com.radiostream.data.Station
import com.radiostream.databinding.ActivityStationsBinding
import com.radiostream.service.RadioPlaybackService
import kotlinx.coroutines.launch

/**
 * Full-screen station browser. Tapping a station plays it (via the service's
 * ACTION_PLAY_STATION intent — no MediaController needed here) and returns to the
 * now-playing screen. Also handles add/delete.
 */
class StationsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityStationsBinding
    private lateinit var database: RadioDatabase
    private lateinit var adapter: RadioStationAdapter

    private var allStations: List<RadioStation> = emptyList()
    private var searchQuery: String = ""

    // Built-in WEQX, pinned at the top (non-deletable).
    private val weqxRow = RadioStation(
        id = WEQX_SENTINEL_ID,
        name = Station.WEQX.name,
        streamUrl = Station.WEQX.streamUrl,
        tagline = Station.WEQX.tagline,
        resolveUrl = true,
        metadataSource = "ICY",
        artSource = "LOOKUP"
    )

    companion object {
        private const val WEQX_SENTINEL_ID = -1L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStationsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.title = "Stations"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        database = RadioDatabase.getDatabase(this)

        adapter = RadioStationAdapter(
            onPlayClick = { station -> playStation(station) },
            onDeleteClick = { station -> deleteStation(station) },
            onSupportClick = { station -> supportStation(station) }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
        touchHelper.attachToRecyclerView(binding.recyclerView)

        lifecycleScope.launch {
            database.radioStationDao().getAllStations().collect { stations ->
                allStations = listOf(weqxRow) + stations
                applyFilter()
            }
        }

        binding.btnAddStation.setOnClickListener { showAddStationDialog() }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val search = SearchView(this).apply {
            queryHint = "Search stations"
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?) = false
                override fun onQueryTextChange(newText: String?): Boolean {
                    searchQuery = newText.orEmpty()
                    applyFilter()
                    return true
                }
            })
        }
        menu.add("Search").apply {
            actionView = search
            setShowAsAction(
                MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW
            )
        }
        menu.add("Sort").apply {
            setIcon(android.R.drawable.ic_menu_sort_by_size)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            setOnMenuItemClickListener { showSortDialog(); true }
        }
        return true
    }

    private fun showSortDialog() {
        val labels = arrayOf("Default (as added)", "Most played", "Custom order")
        val modes = arrayOf("default", "most_played", "custom")
        val current = modes.indexOf(Prefs.sortMode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Sort stations")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                val mode = modes[which]
                if (mode == "custom" && Prefs.customOrder(this).isEmpty()) {
                    // Seed the custom order from whatever order is on screen now.
                    Prefs.setCustomOrder(this, sortedStations(allStations).map { mediaIdOf(it) })
                }
                Prefs.setSortMode(this, mode)
                applyFilter()
                updateDragEnabled()
                dialog.dismiss()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // Drag-to-reorder, active only in Custom mode (and not while searching).
    private val dragCallback = object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
    ) {
        override fun isLongPressDragEnabled() =
            Prefs.sortMode(this@StationsActivity) == "custom" && searchQuery.isBlank()

        override fun onMove(
            rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
        ): Boolean {
            val from = vh.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
            val list = adapter.currentList.toMutableList()
            list.add(to, list.removeAt(from))
            adapter.submitList(list)
            return true
        }

        override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            if (Prefs.sortMode(this@StationsActivity) == "custom") {
                Prefs.setCustomOrder(this@StationsActivity, adapter.currentList.map { mediaIdOf(it) })
            }
        }
    }
    private val touchHelper = ItemTouchHelper(dragCallback)

    private fun updateDragEnabled() {
        if (Prefs.sortMode(this) == "custom") {
            Toast.makeText(this, "Long-press a station to drag it into order", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mediaIdOf(s: RadioStation): String =
        if (s.id == WEQX_SENTINEL_ID) Station.WEQX_ID else "${Station.DB_ID_PREFIX}${s.id}"

    private fun sortedStations(list: List<RadioStation>): List<RadioStation> =
        when (Prefs.sortMode(this)) {
            "most_played" -> {
                val counts = Prefs.playCounts(this)
                list.sortedByDescending { counts[mediaIdOf(it)] ?: 0 }
            }
            "custom" -> {
                val order = Prefs.customOrder(this)
                val idx = order.withIndex().associate { (i, id) -> id to i }
                list.sortedBy { idx[mediaIdOf(it)] ?: Int.MAX_VALUE }
            }
            else -> list
        }

    private fun applyFilter() {
        val ordered = sortedStations(allStations)
        val q = searchQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) ordered else ordered.filter {
            it.name.lowercase().contains(q) || it.tagline.lowercase().contains(q)
        }
        adapter.submitList(filtered)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun playStation(station: RadioStation) {
        val mediaId = if (station.id == WEQX_SENTINEL_ID) {
            Station.WEQX_ID
        } else {
            "${Station.DB_ID_PREFIX}${station.id}"
        }
        val intent = Intent(this, RadioPlaybackService::class.java).apply {
            action = RadioPlaybackService.ACTION_PLAY_STATION
            putExtra(RadioPlaybackService.EXTRA_STATION_MEDIA_ID, mediaId)
        }
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "Playing ${station.name}", Toast.LENGTH_SHORT).show()
        finish() // back to now-playing
    }

    private fun supportStation(station: RadioStation) {
        val support = com.radiostream.data.StationSupport.supportFor(station.streamUrl) ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(support.url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteStation(station: RadioStation) {
        if (station.id == WEQX_SENTINEL_ID) {
            Toast.makeText(this, "WEQX is built in and can't be deleted", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Delete Station")
            .setMessage("Delete ${station.name}?")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    database.radioStationDao().deleteStation(station)
                    Toast.makeText(this@StationsActivity, "Deleted", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddStationDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_add_station, null)
        val nameInput = dialogView.findViewById<EditText>(R.id.etStationName)
        val urlInput = dialogView.findViewById<EditText>(R.id.etStationUrl)

        AlertDialog.Builder(this)
            .setTitle("Add Radio Station")
            .setView(dialogView)
            .setPositiveButton("Add") { _, _ ->
                val name = nameInput.text.toString()
                val url = urlInput.text.toString()
                if (name.isNotEmpty() && url.isNotEmpty()) {
                    addStation(name, url)
                } else {
                    Toast.makeText(this, "Please fill all fields", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addStation(name: String, url: String) {
        lifecycleScope.launch {
            database.radioStationDao().insertStation(RadioStation(name = name, streamUrl = url))
            Toast.makeText(this@StationsActivity, "Station added", Toast.LENGTH_SHORT).show()
        }
    }
}
