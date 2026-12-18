package dev.appharbor

import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import java.text.DateFormat
import java.util.Date

class AppAdapter(
    private val onClick: (AppRecord) -> Unit,
    private val onLongClick: (AppRecord) -> Unit
) : RecyclerView.Adapter<AppAdapter.Holder>() {
    private var items: List<AppRecord> = emptyList()
    private var selectedPackages: Set<String> = emptySet()
    private var showUpdatedDate: Boolean = false

    // Main-thread only, like every adapter bind.
    private val dateFormat: DateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)

    init {
        // Identity comes from DiffUtil package comparison. A hashCode-based
        // stable ID can collide for different package names.
        setHasStableIds(false)
    }

    fun submit(
        nextItems: List<AppRecord>,
        selected: Set<String>,
        showUpdatedDate: Boolean = false
    ) {
        val oldItems = items
        val oldSelected = selectedPackages
        val oldShowUpdatedDate = this.showUpdatedDate
        val nextSelected = selected.toSet()
        val result = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = nextItems.size

            override fun areItemsTheSame(oldPosition: Int, newPosition: Int): Boolean =
                oldItems[oldPosition].packageName == nextItems[newPosition].packageName

            override fun areContentsTheSame(oldPosition: Int, newPosition: Int): Boolean {
                val old = oldItems[oldPosition]
                val next = nextItems[newPosition]
                return sameContent(old, next) &&
                    (old.packageName in oldSelected) == (next.packageName in nextSelected) &&
                    oldShowUpdatedDate == showUpdatedDate
            }

            override fun getChangePayload(oldPosition: Int, newPosition: Int): Any? {
                val old = oldItems[oldPosition]
                val next = nextItems[newPosition]
                // Selection-only changes rebind just the row state, keeping
                // icon and text untouched.
                return if (sameContent(old, next) && oldShowUpdatedDate == showUpdatedDate) {
                    PAYLOAD_SELECTION
                } else {
                    null
                }
            }
        })
        items = nextItems
        selectedPackages = nextSelected
        this.showUpdatedDate = showUpdatedDate
        result.dispatchUpdatesTo(this)
    }

    private fun sameContent(old: AppRecord, next: AppRecord): Boolean =
        old.label == next.label &&
            old.versionName == next.versionName &&
            old.system == next.system &&
            old.enabled == next.enabled &&
            old.lastUpdateTime == next.lastUpdateTime &&
            old.icon === next.icon

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = context.dp(64f)
            setPaddingRelative(context.dp(12f), context.dp(9f), context.dp(8f), context.dp(9f))
            isClickable = true
            isFocusable = true
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(context.dp(44f), context.dp(44f))
            // Decorative: the row description already names the app.
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val textBlock = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(context.dp(12f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val title = label(context, "", 16f, HarborPalette.text, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val packageName = label(context, "", 12f, HarborPalette.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textBlock.addView(title)
        textBlock.addView(packageName, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = context.dp(4f) })
        // Visible check mark so selection is not conveyed by colour alone.
        val checkBadge = label(context, "✓", 18f, HarborPalette.accent, bold = true,
            gravity = Gravity.CENTER).apply {
            minWidth = context.dp(32f)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        top.addView(icon)
        top.addView(textBlock)
        top.addView(checkBadge)
        val meta = label(context, "", 12f, HarborPalette.muted).apply {
            setPaddingRelative(context.dp(56f), context.dp(3f), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(top)
        root.addView(meta)

        // Resolve theme and build backgrounds once per holder instead of on
        // every bind. Drawables are per holder because a background drawable
        // can only be attached to one view at a time.
        val value = android.util.TypedValue()
        val normalBackground: Drawable? = if (context.theme.resolveAttribute(
                android.R.attr.selectableItemBackground, value, true
            ) && value.resourceId != 0
        ) {
            context.getDrawable(value.resourceId)
        } else {
            null
        }
        val selectedBackground = rounded(
            HarborPalette.surfaceRaised,
            context.dp(8f).toFloat()
        )
        val holder = Holder(root, icon, title, packageName, meta, checkBadge,
            normalBackground, selectedBackground)
        // Listeners are installed once and resolve the current position, so
        // recycled rows never act on a stale captured item.
        root.setOnClickListener {
            currentItem(holder)?.let(onClick)
        }
        root.setOnLongClickListener {
            val item = currentItem(holder)
            if (item != null) {
                onLongClick(item)
                true
            } else {
                false
            }
        }
        return holder
    }

    private fun currentItem(holder: Holder): AppRecord? {
        val position = holder.bindingAdapterPosition
        if (position == RecyclerView.NO_POSITION) return null
        return items.getOrNull(position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.icon.setImageDrawable(item.icon)
        holder.title.text = item.label
        holder.packageName.text = item.packageName
        val state = if (item.enabled) "Enabled" else "Disabled"
        val kind = if (item.system) "System" else "User"
        holder.meta.text = buildString {
            append(kind).append("  ·  ").append(state)
                .append("  ·  v").append(item.versionName)
            if (showUpdatedDate && item.lastUpdateTime > 0L) {
                append("  ·  Updated ")
                    .append(dateFormat.format(Date(item.lastUpdateTime)))
            }
        }
        applySelectionState(holder, item)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_SELECTION }) {
            applySelectionState(holder, items[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    private fun applySelectionState(holder: Holder, item: AppRecord) {
        val isSelected = item.packageName in selectedPackages
        holder.itemView.background =
            if (isSelected) holder.selectedBackground else holder.normalBackground
        holder.itemView.isSelected = isSelected
        holder.checkBadge.visibility = if (isSelected) View.VISIBLE else View.GONE
        val kind = if (item.system) "System app" else "User app"
        val state = if (item.enabled) "Enabled" else "Disabled"
        holder.itemView.contentDescription = buildString {
            append(item.label).append(", ").append(item.packageName)
            append(", ").append(kind).append(", ").append(state)
            append(", version ").append(item.versionName)
            if (showUpdatedDate && item.lastUpdateTime > 0L) {
                append(", updated ")
                    .append(dateFormat.format(Date(item.lastUpdateTime)))
            }
            append(if (isSelected) ", selected" else ", not selected")
            append(". Long press to select.")
        }
    }

    override fun getItemCount(): Int = items.size

    class Holder(
        itemView: View,
        val icon: ImageView,
        val title: TextView,
        val packageName: TextView,
        val meta: TextView,
        val checkBadge: TextView,
        val normalBackground: Drawable?,
        val selectedBackground: Drawable
    ) : RecyclerView.ViewHolder(itemView)

    private companion object {
        const val PAYLOAD_SELECTION = "selection"
    }
}
