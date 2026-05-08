package com.hsrp.ocr.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.hsrp.ocr.R
import com.hsrp.ocr.data.PlateRecord
import com.hsrp.ocr.databinding.ItemPlateRecordBinding

/**
 * RecyclerView adapter for displaying scan history.
 * Shows plate number, timestamp, and edit/delete actions.
 */
class PlateHistoryAdapter(
    private val onEdit: ((PlateRecord) -> Unit)? = null,
    private val onDelete: ((PlateRecord) -> Unit)? = null
) : ListAdapter<PlateRecord, PlateHistoryAdapter.ViewHolder>(PlateRecordDiffCallback()) {

    class ViewHolder(
        private val binding: ItemPlateRecordBinding,
        private val onEdit: ((PlateRecord) -> Unit)?,
        private val onDelete: ((PlateRecord) -> Unit)?
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(record: PlateRecord) {
            binding.plateNumber.text = record.displayNumber()
            binding.timestamp.text = record.shortTime()

            // Always show green indicator (saved locally)
            val color = ContextCompat.getColor(binding.root.context, R.color.status_success)
            val drawable = binding.syncIndicator.background
            if (drawable is android.graphics.drawable.GradientDrawable) {
                drawable.setColor(color)
            } else {
                val gd = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                }
                binding.syncIndicator.background = gd
            }

            // Edit button
            binding.editButton.setOnClickListener {
                onEdit?.invoke(record)
            }

            // Delete button
            binding.deleteButton.setOnClickListener {
                onDelete?.invoke(record)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemPlateRecordBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding, onEdit, onDelete)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    private class PlateRecordDiffCallback : DiffUtil.ItemCallback<PlateRecord>() {
        override fun areItemsTheSame(oldItem: PlateRecord, newItem: PlateRecord) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: PlateRecord, newItem: PlateRecord) =
            oldItem == newItem
    }
}
