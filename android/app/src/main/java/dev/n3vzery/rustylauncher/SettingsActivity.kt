package dev.n3vzery.rustylauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Settings screen, built in code with framework Views. Every value
 * goes through the Rust-owned state model; this activity only renders
 * controls and fires the wallpaper picker intent.
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var store: StateStore
    private lateinit var root: LinearLayout

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(StateStore.PREFS, Context.MODE_PRIVATE)
        store = StateStore(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(56), dp(20), dp(32))
        }
        val scroll = ScrollView(this).apply { addView(root) }
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            val bottom = insets.systemWindowInsetBottom
            @Suppress("DEPRECATION")
            val top = insets.systemWindowInsetTop
            root.setPadding(dp(20), maxOf(dp(56), top + dp(16)), dp(20), dp(32) + bottom)
            insets
        }
        setContentView(scroll)
        build()
    }

    private fun build() {
        root.removeAllViews()
        title(getString(R.string.settings_title))

        section(getString(R.string.section_home))
        languageRow()
        switchRow(getString(R.string.setting_dock), "dock_enabled")
        switchRow(getString(R.string.setting_clock_seconds), "clock_seconds")
        seekRow(getString(R.string.setting_favorites_rows), "favorites_rows", 1, 2)
        seekRow(getString(R.string.setting_scrim), "scrim", 0, 80)
        button(getString(R.string.wallpaper_pick)) { pickWallpaper() }
        button(getString(R.string.wallpaper_remove)) {
            prefs.edit().remove(StateStore.KEY_WALLPAPER_URI).apply()
            toast(getString(R.string.wallpaper_removed))
        }

        section(getString(R.string.section_grid_icons))
        seekRow(getString(R.string.setting_columns), "columns", 3, 6)
        seekRow(getString(R.string.setting_icon_size), "icon_size", 40, 72)
        switchRow(getString(R.string.setting_show_labels), "show_labels")
        val currentPack = store.setting("icon_pack")
        note(
            if (currentPack.isEmpty()) {
                getString(R.string.icon_pack_system_note)
            } else {
                getString(R.string.icon_pack_note, currentPack)
            },
        )
        button(getString(R.string.icon_pack_pick)) { pickIconPack() }

        section(getString(R.string.section_widgets_badges))
        note(getString(R.string.widgets_note))
        switchRow(getString(R.string.setting_badges), "badges_enabled")
        note(getString(R.string.badges_note))
        button(getString(R.string.notification_access)) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (error: Exception) {
                toast(getString(R.string.error_notification_access))
            }
        }

        section(getString(R.string.section_tags))
        if (store.tags.isEmpty()) {
            note(getString(R.string.tags_empty_note))
        }
        for ((tag, count) in store.tags) {
            row("$tag ($count)") {
                buttonInRow(getString(R.string.menu_rename)) { renameTag(tag) }
                buttonInRow(getString(R.string.menu_delete)) {
                    confirm(getString(R.string.tag_delete_confirm, tag)) {
                        store.op("delete_tag", tag)
                        build()
                    }
                }
            }
        }

        section(getString(R.string.section_hidden))
        val hiddenApps = loadAppsByKey().filterKeys { it in store.hidden }
        if (hiddenApps.isEmpty()) {
            note(getString(R.string.hidden_empty_note))
        }
        for ((key, label) in hiddenApps.entries.sortedBy { it.value.lowercase() }) {
            row(label) {
                buttonInRow(getString(R.string.menu_show)) {
                    store.op("toggle_hidden", key)
                    build()
                }
            }
        }

        section(getString(R.string.section_resets))
        button(getString(R.string.reset_favorites_dock)) {
            confirm(getString(R.string.reset_favorites_dock_confirm)) {
                store.op("reset_favorites")
                build()
            }
        }
        button(getString(R.string.reset_tags)) {
            confirm(getString(R.string.reset_tags_confirm)) {
                store.op("reset_tags")
                build()
            }
        }
        button(getString(R.string.reset_usage)) {
            confirm(getString(R.string.reset_usage_confirm)) {
                val editor = prefs.edit()
                for (key in prefs.all.keys) {
                    if (key.startsWith("count:") || key.startsWith("last:")) {
                        editor.remove(key)
                    }
                }
                editor.apply()
                toast(getString(R.string.usage_reset_done))
            }
        }
        button(getString(R.string.reset_all)) {
            confirm(getString(R.string.reset_all_confirm)) {
                store.op("reset_all")
                prefs.edit().putString(LocaleHelper.PREF_LANGUAGE, "en").apply()
                recreate()
            }
        }

        section(getString(R.string.section_about))
        val core = NativeCore.version() ?: getString(R.string.core_unavailable)
        note(getString(R.string.about_text, "0.4.0", core))
    }

    private fun languageRow() {
        val values = listOf("system", "en", "ru")
        val labels = listOf(
            getString(R.string.language_system),
            getString(R.string.language_english),
            getString(R.string.language_russian),
        )
        val current = store.setting("language").ifEmpty { "en" }
        row(getString(R.string.setting_language)) {
            buttonInRow(labels[values.indexOf(current).coerceAtLeast(0)]) {
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.setting_language)
                    .setItems(labels.toTypedArray()) { _, which ->
                        val value = values[which]
                        store.op("set_setting", "language", value)
                        prefs.edit()
                            .putString(LocaleHelper.PREF_LANGUAGE, value)
                            .apply()
                        recreate()
                    }
                    .show()
            }
        }
    }

    // -- Controls ---------------------------------------------------------

    private fun title(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 24f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        })
    }

    private fun section(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.rgb(255, 184, 107))
            setPadding(0, dp(24), 0, dp(8))
        })
    }

    private fun note(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.argb(200, 255, 255, 255))
            setPadding(0, dp(4), 0, dp(4))
        })
    }

    private fun row(label: String, actions: LinearLayout.() -> Unit) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        line.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        line.actions()
        root.addView(line)
    }

    private fun LinearLayout.buttonInRow(label: String, onClick: () -> Unit) {
        addView(Button(this@SettingsActivity).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setOnClickListener { onClick() }
        })
    }

    private fun button(label: String, onClick: () -> Unit) {
        root.addView(Button(this).apply {
            text = label
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
            setOnClickListener { onClick() }
        })
    }

    private fun switchRow(label: String, key: String) {
        row(label) {
            addView(Switch(this@SettingsActivity).apply {
                isChecked = store.settingBool(key)
                setOnCheckedChangeListener { _, checked ->
                    store.op("set_setting", key, if (checked) "1" else "0")
                }
            })
        }
    }

    private fun seekRow(label: String, key: String, min: Int, max: Int) {
        val valueLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.argb(200, 255, 255, 255))
        }
        fun show(value: Int) {
            valueLabel.text = "$label: $value"
        }
        show(store.settingInt(key).coerceIn(min, max))
        root.addView(valueLabel)
        root.addView(SeekBar(this).apply {
            this.max = max - min
            progress = store.settingInt(key).coerceIn(min, max) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    show(min + progress)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    store.op("set_setting", key, (min + (bar?.progress ?: 0)).toString())
                }
            })
        })
    }

    private fun confirm(message: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(R.string.yes) { _, _ -> onYes() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun renameTag(tag: String) {
        val input = EditText(this).apply {
            setText(tag)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.tag_rename_title)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                store.op("rename_tag", tag, input.text.toString())
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun loadAppsByKey(): Map<String, String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = packageManager.queryIntentActivities(intent, 0)
        return resolved.associate { info ->
            val key = "0|${info.activityInfo.packageName}|${info.activityInfo.name}"
            key to info.loadLabel(packageManager).toString()
        }
    }

    private fun pickIconPack() {
        val packs = IconPacks.discover(this)
        val labels = listOf(getString(R.string.icon_pack_system)) + packs.map { it.label }
        AlertDialog.Builder(this)
            .setTitle(R.string.icon_pack_pick)
            .setItems(labels.toTypedArray()) { _, which ->
                val pack = if (which == 0) "" else packs[which - 1].packageName
                store.op("set_setting", "icon_pack", pack)
                toast(
                    if (pack.isEmpty()) {
                        getString(R.string.icon_pack_system)
                    } else {
                        getString(R.string.icon_pack_note, packs[which - 1].label)
                    },
                )
                build()
            }
            .show()
    }

    // -- Wallpaper ----------------------------------------------------------

    private fun pickWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("image/gif", "image/webp", "image/png", "image/jpeg"),
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_WALLPAPER)
    }

    @Deprecated("Framework activity result, no androidx in this shell")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_WALLPAPER || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (error: SecurityException) {
            // One-shot grant on some devices; wallpaper shows now and
            // may not survive a reboot there.
        }
        prefs.edit().putString(StateStore.KEY_WALLPAPER_URI, uri.toString()).apply()
        toast(getString(R.string.wallpaper_set))
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQUEST_WALLPAPER = 42
    }
}
