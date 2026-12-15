package cz.openkviff.tv.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import coil3.load
import coil3.request.crossfade
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import cz.openkviff.tv.api.formatClock
import cz.openkviff.tv.api.formatDuration
import kotlinx.coroutines.launch

class DetailActivity : ComponentActivity() {
    private lateinit var tile: Tile
    private var ageRating: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        tile = Tile.from(intent)

        findViewById<TextView>(R.id.title).text = tile.title
        showDescription(tile.description)
        updateMeta()
        loadBackdrop(tile.backdrop ?: tile.image)

        findViewById<Button>(R.id.play).setOnClickListener { play(resume = true) }
        findViewById<Button>(R.id.restart).setOnClickListener { play(resume = false) }

        lifecycleScope.launch {
            val extra = runCatching { Tivio.videoExtra(tile.id) }.getOrNull() ?: return@launch
            ageRating = extra.ageRating
            updateMeta()
            if (tile.description.isNullOrBlank()) showDescription(extra.description)
            if (tile.backdrop == null && extra.backdrop != null) loadBackdrop(extra.backdrop)
        }
    }

    override fun onResume() {
        super.onResume()
        val pos = (application as App).watch.position(tile.id)
        val play = findViewById<Button>(R.id.play)
        val restart = findViewById<Button>(R.id.restart)
        if (pos > 0) {
            play.text = "Pokračovat od ${formatClock(pos)}"
            restart.visibility = View.VISIBLE
        } else {
            play.text = "Přehrát"
            restart.visibility = View.GONE
        }
        if (currentFocus == null || currentFocus?.visibility != View.VISIBLE) play.requestFocus()
    }

    private fun showDescription(text: String?) {
        findViewById<TextView>(R.id.description).text = text.orEmpty()
    }

    private fun updateMeta() {
        val parts = listOfNotNull(tile.subtitle, formatDuration(tile.durationMs), ageRating)
        findViewById<TextView>(R.id.meta).text = parts.joinToString("  ·  ")
    }

    private fun loadBackdrop(url: String?) {
        if (url == null) return
        val dm = resources.displayMetrics
        // Half the panel resolution: it sits under a dark scrim, so nobody sees the difference,
        // and it costs a quarter of the memory and decode time.
        findViewById<ImageView>(R.id.backdrop).load(url) {
            size(dm.widthPixels / 2, dm.heightPixels / 2)
            crossfade(false)
        }
    }

    private fun play(resume: Boolean) {
        val i = tile.putInto(Intent(this, PlayerActivity::class.java)).putExtra("resume", resume)
        startActivity(i)
    }
}
