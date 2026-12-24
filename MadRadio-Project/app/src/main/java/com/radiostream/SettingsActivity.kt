package com.radiostream

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.radiostream.data.Prefs
import com.radiostream.databinding.ActivitySettingsBinding
import com.radiostream.service.LastfmAuth
import kotlinx.coroutines.launch

/**
 * Settings for the Last.fm credentials (stored on-device in [Prefs]) and the scrobble
 * toggle. "Connect account" runs the desktop-style auth flow (token -> browser -> session).
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "Settings"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.etApiKey.setText(Prefs.lastfmApiKey(this))
        binding.etApiSecret.setText(Prefs.lastfmApiSecret(this))
        binding.etUsername.setText(Prefs.lastfmUsername(this))
        binding.swScrobble.isChecked = Prefs.scrobbleEnabled(this)
        updateConnectStatus()

        binding.btnConnect.setOnClickListener { connectLastfm() }
        binding.btnSave.setOnClickListener { save() }
        binding.btnDebug.setOnClickListener {
            startActivity(Intent(this, DebugActivity::class.java))
        }
    }

    private fun save() {
        Prefs.of(this).edit()
            .putString(Prefs.LASTFM_API_KEY, binding.etApiKey.text.toString().trim())
            .putString(Prefs.LASTFM_API_SECRET, binding.etApiSecret.text.toString().trim())
            .putString(Prefs.LASTFM_USERNAME, binding.etUsername.text.toString().trim())
            .putBoolean(Prefs.SCROBBLE_ENABLED, binding.swScrobble.isChecked)
            .apply()
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun updateConnectStatus() {
        binding.tvConnectStatus.text =
            if (Prefs.lastfmSessionKey(this).isNotBlank()) "Account connected ✓" else "Not connected"
    }

    private fun connectLastfm() {
        val key = binding.etApiKey.text.toString().trim()
        val secret = binding.etApiSecret.text.toString().trim()
        if (key.isBlank() || secret.isBlank()) {
            Toast.makeText(this, "Enter your API key and secret first.", Toast.LENGTH_SHORT).show()
            return
        }
        // Persist key/secret so the session exchange has them.
        Prefs.of(this).edit()
            .putString(Prefs.LASTFM_API_KEY, key)
            .putString(Prefs.LASTFM_API_SECRET, secret)
            .apply()

        lifecycleScope.launch {
            val token = LastfmAuth.getToken(key)
            if (token.isNullOrBlank()) {
                Toast.makeText(this@SettingsActivity, "Couldn't start sign-in (check API key).",
                    Toast.LENGTH_SHORT).show()
                return@launch
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LastfmAuth.authUrl(key, token))))
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle("Connect Last.fm")
                .setMessage("Authorize MadRadio in the browser that just opened, then tap Done.")
                .setPositiveButton("Done") { _, _ -> finishConnect(key, secret, token) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun finishConnect(key: String, secret: String, token: String) {
        lifecycleScope.launch {
            val (sessionKey, name) = LastfmAuth.getSession(key, secret, token)
            if (sessionKey.isNotBlank()) {
                Prefs.of(this@SettingsActivity).edit()
                    .putString(Prefs.LASTFM_SESSION_KEY, sessionKey)
                    .putBoolean(Prefs.SCROBBLE_ENABLED, true)
                    .apply()
                if (name.isNotBlank() && Prefs.lastfmUsername(this@SettingsActivity).isBlank()) {
                    Prefs.of(this@SettingsActivity).edit()
                        .putString(Prefs.LASTFM_USERNAME, name).apply()
                    binding.etUsername.setText(name)
                }
                binding.swScrobble.isChecked = true
                updateConnectStatus()
                Toast.makeText(this@SettingsActivity, "Connected as $name ✓", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@SettingsActivity, "Authorization didn't complete — try again.",
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}
