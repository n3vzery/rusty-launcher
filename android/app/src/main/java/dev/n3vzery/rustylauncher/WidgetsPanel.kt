package dev.n3vzery.rustylauncher

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Real app widgets in a swipe panel, hosted through AppWidgetHost.
 * One column of full-width widgets with adjustable heights: a
 * deliberate phase 2 slice that hosts correctly instead of a grid
 * that binds badly. Widget ids, providers and heights persist in
 * the Rust state model; this class owns only the platform host,
 * picker, bind and configure flows.
 */
class WidgetsPanel(
    private val activity: Activity,
    private val container: LinearLayout,
    private val store: StateStore,
) {

    private val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    private val host: AppWidgetHost = AppWidgetHost(activity, HOST_ID)

    private var pendingWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingInfo: AppWidgetProviderInfo? = null

    fun startListening() {
        try {
            host.startListening()
        } catch (ignored: Exception) {
            // A host that fails to listen still renders static views.
        }
    }

    fun stopListening() {
        try {
            host.stopListening()
        } catch (ignored: Exception) {
        }
    }

    /** Rebuild hosted views from persisted widget records. */
    fun rebuild() {
        container.removeAllViews()
        if (store.widgets.isEmpty()) {
            container.addView(TextView(activity).apply {
                text = activity.getString(R.string.widgets_empty)
                textSize = 15f
                setTextColor(Color.argb(200, 255, 255, 255))
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(32), dp(16), dp(32))
            })
            return
        }
        for (record in store.widgets) {
            val info = manager.getAppWidgetInfo(record.id)
            if (info == null) {
                // Provider uninstalled or id revoked by the system.
                store.op("remove_widget", record.id.toString())
                continue
            }
            container.addView(buildCard(record, info))
        }
    }

    private fun buildCard(record: WidgetRecord, info: AppWidgetProviderInfo): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.search_background)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        val hostView = host.createView(activity, record.id, info)
        hostView.setAppWidget(record.id, info)
        hostView.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(record.heightDp),
        )
        try {
            @Suppress("DEPRECATION")
            hostView.updateAppWidgetSize(
                Bundle(),
                200,
                record.heightDp,
                1200,
                record.heightDp,
            )
        } catch (ignored: Exception) {
            // Size hints are advisory; the layout height still applies.
        }
        card.addView(hostView)
        val label = info.loadLabel(activity.packageManager)
        card.contentDescription = activity.getString(R.string.widget_desc, label)
        card.setOnLongClickListener {
            showWidgetMenu(record, info)
            true
        }
        return card
    }

    private fun showWidgetMenu(record: WidgetRecord, info: AppWidgetProviderInfo) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        for (height in HEIGHTS) {
            if (height != record.heightDp) {
                actions.add(activity.getString(R.string.widget_height, height) to {
                    store.op("set_widget_height", record.id.toString(), height.toString())
                    rebuild()
                })
            }
        }
        if (info.configure != null) {
            actions.add(activity.getString(R.string.widget_configure) to {
                try {
                    host.startAppWidgetConfigureActivityForResult(
                        activity,
                        record.id,
                        0,
                        REQUEST_CONFIGURE_EXISTING,
                        null,
                    )
                } catch (error: Exception) {
                    toast(activity.getString(R.string.widget_configure_failed))
                }
            })
        }
        actions.add(activity.getString(R.string.widget_remove) to {
            try {
                host.deleteAppWidgetId(record.id)
            } catch (ignored: Exception) {
            }
            store.op("remove_widget", record.id.toString())
            rebuild()
        })
        AlertDialog.Builder(activity)
            .setTitle(info.loadLabel(activity.packageManager))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .show()
    }

    /** Widget picker: every installed provider, alphabetical. */
    fun pick() {
        val providers = try {
            manager.installedProviders
        } catch (error: Exception) {
            emptyList()
        }.sortedBy { it.loadLabel(activity.packageManager).lowercase() }
        if (providers.isEmpty()) {
            toast(activity.getString(R.string.widgets_none_found))
            return
        }
        val labels = providers.map { info ->
            val app = try {
                activity.packageManager.getApplicationLabel(
                    activity.packageManager.getApplicationInfo(info.provider.packageName, 0),
                ).toString()
            } catch (error: Exception) {
                info.provider.packageName
            }
            "${info.loadLabel(activity.packageManager)} · $app"
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.widgets_add)
            .setItems(labels.toTypedArray()) { _, which ->
                beginAdd(providers[which])
            }
            .show()
    }

    private fun beginAdd(info: AppWidgetProviderInfo) {
        val widgetId = try {
            host.allocateAppWidgetId()
        } catch (error: Exception) {
            toast(activity.getString(R.string.widget_create_failed))
            return
        }
        pendingWidgetId = widgetId
        pendingInfo = info
        val bound = try {
            manager.bindAppWidgetIdIfAllowed(widgetId, info.provider)
        } catch (error: Exception) {
            false
        }
        if (bound) {
            configureOrFinish()
            return
        }
        // Ask the system for bind permission for this one widget.
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
        }
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_BIND)
        } catch (error: Exception) {
            cancelPending()
            toast(activity.getString(R.string.widget_bind_failed))
        }
    }

    private fun configureOrFinish() {
        val info = pendingInfo ?: return
        if (info.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(
                    activity,
                    pendingWidgetId,
                    0,
                    REQUEST_CONFIGURE,
                    null,
                )
                return
            } catch (error: Exception) {
                // A broken configure activity should not lose the
                // widget; place it with provider defaults.
            }
        }
        finishAdd()
    }

    private fun finishAdd() {
        val info = pendingInfo
        val widgetId = pendingWidgetId
        pendingInfo = null
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        if (info == null || widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val provider: ComponentName = info.provider
        val height = (info.minHeight.takeIf { it > 0 } ?: 160).coerceIn(80, 400)
        store.op(
            "add_widget",
            widgetId.toString(),
            "${provider.packageName}/${provider.className}\n$height",
        )
        rebuild()
    }

    private fun cancelPending() {
        if (pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            try {
                host.deleteAppWidgetId(pendingWidgetId)
            } catch (ignored: Exception) {
            }
        }
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        pendingInfo = null
    }

    /** Returns true when the result belonged to the widget flow. */
    fun handleActivityResult(requestCode: Int, resultCode: Int): Boolean {
        return when (requestCode) {
            REQUEST_BIND -> {
                if (resultCode == Activity.RESULT_OK) {
                    configureOrFinish()
                } else {
                    cancelPending()
                    toast(activity.getString(R.string.widget_not_added))
                }
                true
            }
            REQUEST_CONFIGURE -> {
                if (resultCode == Activity.RESULT_OK) {
                    finishAdd()
                } else {
                    cancelPending()
                    toast(activity.getString(R.string.widget_not_added))
                }
                true
            }
            REQUEST_CONFIGURE_EXISTING -> {
                rebuild()
                true
            }
            else -> false
        }
    }

    private fun toast(text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        const val HOST_ID = 1024
        const val REQUEST_BIND = 51
        const val REQUEST_CONFIGURE = 52
        const val REQUEST_CONFIGURE_EXISTING = 53
        val HEIGHTS = listOf(100, 140, 180, 240, 320, 420)
    }
}

/** Persisted widget record mirrored from the Rust state model. */
data class WidgetRecord(
    val id: Int,
    val provider: String,
    val heightDp: Int,
)
