package dev.n3vzery.rustylauncher

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Grid adapter for the app drawer. Item views are built in code (icon
 * over a two-line label) so the shell needs no extra layout files, and
 * recycled through a holder like any framework adapter.
 */
class AppAdapter(private val context: Context) : BaseAdapter() {

    private var apps: List<AppInfo> = emptyList()

    fun submit(newApps: List<AppInfo>) {
        apps = newApps
        notifyDataSetChanged()
    }

    override fun getCount(): Int = apps.size

    override fun getItem(position: Int): AppInfo = apps[position]

    override fun getItemId(position: Int): Long = apps[position].key.hashCode().toLong()

    override fun hasStableIds(): Boolean = true

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder: Holder
        val view: LinearLayout
        if (convertView == null) {
            view = buildItemView()
            holder = Holder(
                view.getChildAt(0) as ImageView,
                view.getChildAt(1) as TextView,
            )
            view.tag = holder
        } else {
            view = convertView as LinearLayout
            holder = view.tag as Holder
        }

        val app = apps[position]
        holder.icon.setImageDrawable(app.icon)
        holder.label.text = app.label
        view.contentDescription = app.label
        return view
    }

    private fun buildItemView(): LinearLayout {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val label = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            textSize = 12f
            setTextColor(Color.WHITE)
            // Readable over any wallpaper, animated or not.
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            addView(icon)
            addView(label)
        }
    }

    private class Holder(val icon: ImageView, val label: TextView)
}
