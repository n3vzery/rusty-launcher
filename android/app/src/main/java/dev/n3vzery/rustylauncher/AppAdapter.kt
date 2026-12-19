package dev.n3vzery.rustylauncher

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Grid adapter for app cells: icon over a two-line label, built in
 * code so the shell needs no extra layout files. Icons load through
 * [IconLoader], off the main thread, with a bounded cache.
 */
class AppAdapter(private val context: Context) : BaseAdapter() {

    private var apps: List<AppInfo> = emptyList()

    var iconSizeDp: Int = 56
    var showLabels: Boolean = true

    /** Notification counts per package; empty hides all badges. */
    var badgeCounts: Map<String, Int> = emptyMap()

    fun submit(newApps: List<AppInfo>) {
        apps = newApps
        notifyDataSetChanged()
    }

    fun current(): List<AppInfo> = apps

    override fun getCount(): Int = apps.size

    override fun getItem(position: Int): AppInfo = apps[position]

    override fun getItemId(position: Int): Long = apps[position].key.hashCode().toLong()

    override fun hasStableIds(): Boolean = true

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder: Holder
        val view: LinearLayout
        if (convertView == null) {
            view = buildItemView()
            val iconFrame = view.getChildAt(0) as FrameLayout
            holder = Holder(
                iconFrame,
                iconFrame.getChildAt(0) as ImageView,
                iconFrame.getChildAt(1) as TextView,
                view.getChildAt(1) as TextView,
            )
            view.tag = holder
        } else {
            view = convertView as LinearLayout
            holder = view.tag as Holder
        }

        val app = apps[position]
        val density = context.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()
        val iconPx = dp(iconSizeDp)
        // Fixed cell geometry: every cell is exactly the same height
        // whether its label takes one line or two, so mixed rows keep
        // one rhythm and icons never sit at different heights.
        view.layoutParams = android.widget.AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(cellHeightDp()),
        )
        holder.iconFrame.layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
        holder.icon.layoutParams = FrameLayout.LayoutParams(iconPx, iconPx)
        holder.label.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (showLabels) dp(LABEL_HEIGHT_DP) else 0,
        ).apply { topMargin = if (showLabels) dp(4) else 0 }
        IconLoader.load(context, app, holder.icon)
        val badgeCount = badgeCounts[app.packageName] ?: 0
        if (badgeCount > 0) {
            holder.badge.text = if (badgeCount > 99) "99+" else badgeCount.toString()
            holder.badge.visibility = View.VISIBLE
        } else {
            holder.badge.visibility = View.GONE
        }
        holder.label.text = app.displayLabel
        holder.label.visibility = if (showLabels) View.VISIBLE else View.GONE
        view.contentDescription = app.displayLabel
        return view
    }

    private fun buildItemView(): LinearLayout {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val icon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val badge = TextView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            )
            setBackgroundResource(R.drawable.badge_background)
            setTextColor(Color.WHITE)
            textSize = 10f
            gravity = Gravity.CENTER
            minWidth = dp(18)
            setPadding(dp(4), dp(1), dp(4), dp(1))
            visibility = View.GONE
        }
        val iconFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(icon)
            addView(badge)
        }
        val label = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(LABEL_HEIGHT_DP),
            ).apply { topMargin = dp(4) }
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // No square pressed highlight: transparent background and
            // a subtle scale press instead of a rectangular selector.
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN ->
                        view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL ->
                        view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
                false
            }
            addView(iconFrame)
            addView(label)
        }
    }

    /** Fixed cell height in dp for the current icon size and labels. */
    fun cellHeightDp(): Int =
        iconSizeDp + CELL_PADDING_DP + if (showLabels) LABEL_HEIGHT_DP + 4 else 0

    private class Holder(
        val iconFrame: FrameLayout,
        val icon: ImageView,
        val badge: TextView,
        val label: TextView,
    )
}

private const val LABEL_HEIGHT_DP = 34
private const val CELL_PADDING_DP = 16
