package com.pocketpc.emu.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pocketpc.emu.R
import com.pocketpc.emu.core.DeviceProfiler
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.model.GamePlatform

class GameAdapter(
    private val onPlay: (GameEntry) -> Unit,
    private val onPickExe: (GameEntry) -> Unit,
    private val onDelete: (GameEntry) -> Unit
) : RecyclerView.Adapter<GameAdapter.VH>() {

    private var items: List<GameEntry> = emptyList()

    fun submit(list: List<GameEntry>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_game, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val g = items[position]
        val ctx = holder.itemView.context
        holder.title.text = g.title
        holder.badge.text = g.platform.label

        when (g.platform) {
            GamePlatform.DOS, GamePlatform.JSDOS -> {
                holder.badge.setBackgroundResource(R.drawable.bg_badge_ready)
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.badge_ready_fg))
                holder.btnPlay.text = "Play DOS"
                holder.hint.text = "Runs offline with pre-installed DOS engine"
            }
            GamePlatform.WINDOWS_PE32, GamePlatform.WINDOWS_PE64 -> {
                holder.badge.setBackgroundResource(R.drawable.bg_badge_win)
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.badge_win_fg))
                holder.btnPlay.text = "Launch / Winlator"
                holder.hint.text = "${g.dxHint.ifBlank { "Win32" }} · Extracted & ready (Mali: DXVK 1.10.3 / WineD3D)"
            }
            GamePlatform.UNKNOWN -> {
                holder.badge.setBackgroundResource(R.drawable.bg_badge_warn)
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.badge_warn_fg))
                holder.btnPlay.text = "Inspect"
                holder.hint.text = "No EXE detected yet"
            }
        }

        val exeLabel = g.entryExe.ifBlank { "none" }
        holder.meta.text = "Entry: $exeLabel · ${DeviceProfiler.formatBytes(g.sizeBytes)}"
        holder.btnPickExe.visibility = if (g.candidateExes.size > 1) View.VISIBLE else View.GONE

        holder.btnPlay.setOnClickListener { onPlay(g) }
        holder.btnPickExe.setOnClickListener { onPickExe(g) }
        holder.btnDelete.setOnClickListener { onDelete(g) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.tvGameTitle)
        val badge: TextView = v.findViewById(R.id.tvPlatformBadge)
        val meta: TextView = v.findViewById(R.id.tvGameMeta)
        val hint: TextView = v.findViewById(R.id.tvGameHint)
        val btnPlay: TextView = v.findViewById(R.id.btnPlay)
        val btnPickExe: TextView = v.findViewById(R.id.btnPickExe)
        val btnDelete: TextView = v.findViewById(R.id.btnDelete)
    }
}
