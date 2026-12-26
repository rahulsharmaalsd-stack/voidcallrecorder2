package com.rahul.voidrecorder

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsAdapter(
    private val onPlay: (RecordingItem) -> Unit,
    private val onSaveDrive: (RecordingItem) -> Unit,
    private val onShare: (RecordingItem) -> Unit,
    private val onRename: (RecordingItem) -> Unit,
    private val onDelete: (RecordingItem) -> Unit
) : RecyclerView.Adapter<RecordingsAdapter.Holder>() {

    private val items = mutableListOf<RecordingItem>()
    private val dateFormat = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US)

    fun submitList(newItems: List<RecordingItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_recording, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context

        holder.tvTitle.text = item.displayName
        holder.tvBadge.text = item.category

        val badgeColor = when (item.category) {
            "WHATSAPP" -> ContextCompat.getColor(ctx, R.color.accent_green)
            "PHONE" -> ContextCompat.getColor(ctx, R.color.accent_blue)
            else -> ContextCompat.getColor(ctx, R.color.accent_amber)
        }
        holder.tvBadge.setTextColor(badgeColor)

        val dateStr = dateFormat.format(Date(item.timestampMs))
        val durStr = RecordingStorage.formatDuration(item.durationMs)
        val sizeStr = RecordingStorage.formatSize(item.sizeBytes)
        holder.tvMeta.text = "$dateStr  •  $durStr  •  $sizeStr"

        holder.btnPlay.setOnClickListener { onPlay(item) }
        holder.btnSaveDrive.setOnClickListener { onSaveDrive(item) }
        holder.btnShare.setOnClickListener { onShare(item) }
        holder.btnRename.setOnClickListener { onRename(item) }
        holder.btnDelete.setOnClickListener { onDelete(item) }
    }

    override fun getItemCount(): Int = items.size

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val tvTitle: TextView = v.findViewById(R.id.tvTitle)
        val tvBadge: TextView = v.findViewById(R.id.tvBadge)
        val tvMeta: TextView = v.findViewById(R.id.tvMeta)
        val btnPlay: TextView = v.findViewById(R.id.btnPlay)
        val btnSaveDrive: TextView = v.findViewById(R.id.btnSaveDrive)
        val btnShare: TextView = v.findViewById(R.id.btnShare)
        val btnRename: TextView = v.findViewById(R.id.btnRename)
        val btnDelete: TextView = v.findViewById(R.id.btnDelete)
    }
}
