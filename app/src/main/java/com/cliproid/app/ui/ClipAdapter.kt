package com.cliproid.app.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.cliproid.app.R
import com.cliproid.app.data.ClipClassifier
import com.cliproid.app.data.ClipItem
import com.cliproid.app.databinding.ItemClipBinding

class ClipAdapter(
    private val onCopy: (ClipItem) -> Unit,
    private val onOpenDetail: (ClipItem) -> Unit,
    private val onOpenLink: (String) -> Unit,
    private val onTogglePin: (ClipItem) -> Unit,
    private val onDelete: (ClipItem) -> Unit
) : ListAdapter<ClipItem, ClipAdapter.ClipViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ClipViewHolder {
        val binding = ItemClipBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ClipViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ClipViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ClipViewHolder(private val binding: ItemClipBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private val pillDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
        }

        fun bind(item: ClipItem) {
            val ctx = binding.root.context

            // Category badge
            pillDrawable.setColor(item.category.badgeBgColor)
            binding.tvCategory.background = pillDrawable
            binding.tvCategory.text = item.category.label
            binding.tvCategory.setTextColor(item.category.badgeTextColor)

            // Relative time
            val relTime = DateUtils.getRelativeTimeSpanString(
                item.updatedAt,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            )
            binding.tvTime.text = relTime

            // Content
            binding.tvContent.text = item.content

            // Pin tint
            val pinColor = if (item.pinned) {
                ContextCompat.getColor(ctx, R.color.pin_active)
            } else {
                ContextCompat.getColor(ctx, R.color.text_muted)
            }
            binding.btnPin.imageTintList = ColorStateList.valueOf(pinColor)

            // Open link button if URL exists
            val url = ClipClassifier.extractFirstUrl(item.content)
            if (url != null) {
                binding.btnOpenLink.visibility = View.VISIBLE
                binding.btnOpenLink.setOnClickListener { onOpenLink(url) }
            } else {
                binding.btnOpenLink.visibility = View.GONE
                binding.btnOpenLink.setOnClickListener(null)
            }

            binding.root.setOnClickListener { onCopy(item) }
            binding.root.setOnLongClickListener {
                onOpenDetail(item)
                true
            }
            binding.btnCopy.setOnClickListener { onCopy(item) }
            binding.btnPin.setOnClickListener { onTogglePin(item) }
            binding.btnDelete.setOnClickListener { onDelete(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ClipItem>() {
            override fun areItemsTheSame(oldItem: ClipItem, newItem: ClipItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: ClipItem, newItem: ClipItem): Boolean =
                oldItem == newItem
        }
    }
}
