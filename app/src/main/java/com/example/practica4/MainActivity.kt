package com.example.practica4

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.util.Formatter
import java.util.Locale

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var tvFileName: TextView
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvDuration: TextView
    private lateinit var timeBar: DefaultTimeBar
    private lateinit var btnPlayPause: ImageButton
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<FrameLayout>
    private val playlistItems = mutableListOf<MediaItem>()
    private val handler = Handler(Looper.getMainLooper())
    private val sharedPrefs by lazy { getSharedPreferences("playlist_prefs", Context.MODE_PRIVATE) }

    private val filePickerLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            try {
                contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {}
            val name = getFileNameFromUri(it)
            saveUriToPlaylist(it, name)
            addMediaItem(it, name)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        setContentView(R.layout.activity_main)

        playerView = findViewById(R.id.player_view)
        tvFileName = findViewById(R.id.tv_file_name)
        tvCurrentTime = findViewById(R.id.tv_current_time)
        tvDuration = findViewById(R.id.tv_duration)
        timeBar = findViewById(R.id.exo_progress)
        btnPlayPause = findViewById(R.id.btn_play_pause)

        tvFileName.isSelected = true // Activar Marquee inicial

        val bottomSheet: FrameLayout = findViewById(R.id.queue_bottom_sheet)
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        findViewById<RecyclerView>(R.id.rv_playlist).layoutManager = LinearLayoutManager(this)

        initializePlayer()
        setupTimeBar()
        loadSavedPlaylist()

        findViewById<ImageButton>(R.id.btn_add_media).setOnClickListener { filePickerLauncher.launch("*/*") }
        findViewById<ImageButton>(R.id.btn_show_queue).setOnClickListener {
            bottomSheetBehavior.state = if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED)
                BottomSheetBehavior.STATE_HIDDEN else BottomSheetBehavior.STATE_EXPANDED
        }
        btnPlayPause.setOnClickListener { player?.let { if (it.isPlaying) it.pause() else it.play() } }
        findViewById<ImageButton>(R.id.btn_next).setOnClickListener { player?.seekToNextMediaItem() }
        findViewById<ImageButton>(R.id.btn_prev).setOnClickListener { player?.seekToPreviousMediaItem() }
        findViewById<ImageButton>(R.id.btn_clear_all).setOnClickListener { clearPlaylist() }
    }

    private fun initializePlayer() {
        player = ExoPlayer.Builder(this).build()
        playerView.player = player
        player?.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                // onEvents detecta cambios en metadatos, duración y timeline
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    updateProgress()
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                tvFileName.text = mediaItem?.mediaMetadata?.title ?: "Sin título"
                tvFileName.isSelected = true
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause.setImageResource(if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
                if (isPlaying) startProgressUpdate() else stopProgressUpdate()
            }
        })
    }

    private fun setupTimeBar() {
        timeBar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) { stopProgressUpdate() }
            override fun onScrubMove(timeBar: TimeBar, position: Long) { tvCurrentTime.text = stringForTime(position) }
            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                player?.seekTo(position)
                updateProgress()
                startProgressUpdate()
            }
        })
    }

    private val updateProgressAction = object : Runnable {
        override fun run() { updateProgress(); handler.postDelayed(this, 1000) }
    }
    private fun startProgressUpdate() = handler.post(updateProgressAction)
    private fun stopProgressUpdate() = handler.removeCallbacks(updateProgressAction)

    private fun updateProgress() {
        val p = player ?: return
        val duration = p.duration
        val position = p.currentPosition
        val safeDuration = if (duration > 0) duration else 0L

        timeBar.setDuration(safeDuration)
        timeBar.setPosition(position)
        tvCurrentTime.text = stringForTime(position)
        tvDuration.text = if (safeDuration > 0) stringForTime(safeDuration) else "00:00"
    }

    private fun stringForTime(timeMs: Long): String {
        val totalSeconds = (timeMs / 1000).toInt()
        val seconds = totalSeconds % 60
        val minutes = (totalSeconds / 60) % 60
        val hours = totalSeconds / 3600
        return if (hours > 0) String.format("%d:%02d:%02d", hours, minutes, seconds)
        else String.format("%02d:%02d", minutes, seconds)
    }

    private fun addMediaItem(uri: Uri, name: String) {
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(name).build())
            .build()
        player?.addMediaItem(mediaItem)
        playlistItems.add(mediaItem)
        updateQueueUI()
        player?.prepare()
        player?.play()
    }

    private fun getFileNameFromUri(uri: Uri): String {
        var name = "Archivo"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index != -1 && cursor.moveToFirst()) name = cursor.getString(index)
        }
        return name
    }

    private fun saveUriToPlaylist(uri: Uri, name: String) {
        val set = sharedPrefs.getStringSet("uris", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
        set.add("$uri|$name")
        sharedPrefs.edit().putStringSet("uris", set).apply()
    }

    private fun loadSavedPlaylist() {
        val set = sharedPrefs.getStringSet("uris", null) ?: return
        set.forEach { entry ->
            val parts = entry.split("|")
            val mediaItem = MediaItem.Builder().setUri(Uri.parse(parts[0]))
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(parts[1]).build()).build()
            player?.addMediaItem(mediaItem)
            playlistItems.add(mediaItem)
        }
        updateQueueUI()
        player?.prepare()
    }

    private fun clearPlaylist() {
        sharedPrefs.edit().remove("uris").apply()
        player?.stop(); player?.clearMediaItems(); playlistItems.clear()
        updateQueueUI(); tvFileName.text = "Selecciona un archivo"
        tvCurrentTime.text = "00:00"; tvDuration.text = "00:00"; timeBar.setPosition(0)
    }

    private fun updateQueueUI() {
        findViewById<RecyclerView>(R.id.rv_playlist).adapter = PlaylistAdapter(playlistItems) { index ->
            player?.seekTo(index, 0L); player?.prepare(); player?.play()
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
    }

    override fun onDestroy() { super.onDestroy(); stopProgressUpdate(); player?.release(); player = null }

    inner class PlaylistAdapter(private val items: List<MediaItem>, private val onClick: (Int) -> Unit) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {
        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) { val t: TextView = v.findViewById(android.R.id.text1) }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = ViewHolder(LayoutInflater.from(p.context).inflate(android.R.layout.simple_list_item_1, p, false))
        override fun onBindViewHolder(h: ViewHolder, p: Int) {
            h.t.text = items[p].mediaMetadata.title
            h.t.setTextColor(android.graphics.Color.WHITE)
            h.itemView.setOnClickListener { onClick(p) }
        }
        override fun getItemCount() = items.size
    }
}