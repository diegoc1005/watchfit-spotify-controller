package com.watchfit.spotifycontroller.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.watchfit.spotifycontroller.R
import com.watchfit.spotifycontroller.spotify.SpotifyPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class PlaylistAdapter(
    private val scope: CoroutineScope,
    private val loadImage: suspend (String) -> Bitmap?,
    private val onClick: (SpotifyPlaylist) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.PlaylistViewHolder>() {

    private var allItems: List<SpotifyPlaylist> = emptyList()
    private var visibleItems: List<SpotifyPlaylist> = emptyList()
    private var currentQuery: String = ""

    fun submitList(items: List<SpotifyPlaylist>) {
        allItems = items
        applyFilter(currentQuery)
    }

    fun filter(query: String) {
        currentQuery = query.trim()
        applyFilter(currentQuery)
    }

    private fun applyFilter(query: String) {
        visibleItems = if (query.isBlank()) {
            allItems
        } else {
            allItems.filter { it.name.contains(query, ignoreCase = true) }
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_playlist, parent, false)
        return PlaylistViewHolder(view)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        val item = visibleItems[position]
        holder.tvName.text = item.name
        holder.tvMeta.text = "${item.trackCount} canciones"
        holder.ivCover.setImageResource(R.drawable.ic_music_note)
        holder.ivCover.tag = item.imageUrl

        val url = item.imageUrl
        if (url != null) {
            scope.launch {
                val bmp = loadImage(url)
                if (bmp != null && holder.ivCover.tag == url) {
                    holder.ivCover.setImageBitmap(bmp)
                }
            }
        }

        holder.itemView.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = visibleItems.size

    class PlaylistViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val ivCover: ImageView = view.findViewById(R.id.ivPlaylistCover)
        val tvName: TextView = view.findViewById(R.id.tvPlaylistName)
        val tvMeta: TextView = view.findViewById(R.id.tvPlaylistMeta)
    }
}
