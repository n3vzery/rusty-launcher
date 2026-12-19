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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(StateStore.PREFS, Context.MODE_PRIVATE)
        store = StateStore(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(56), dp(20), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(root) })
        build()
    }

    private fun build() {
        root.removeAllViews()
        title("Настройки Rusty Launcher")

        section("Домашний экран")
        switchRow("Док", "dock_enabled")
        seekRow("Строк избранного", "favorites_rows", 1, 2)
        seekRow("Затемнение поверх обоев, %", "scrim", 0, 80)
        button("Выбрать анимированные обои") { pickWallpaper() }
        button("Убрать обои") {
            prefs.edit().remove(StateStore.KEY_WALLPAPER_URI).apply()
            toast("Обои убраны")
        }

        section("Сетка и иконки")
        seekRow("Колонок", "columns", 3, 6)
        seekRow("Размер иконок, dp", "icon_size", 40, 72)
        switchRow("Подписи под иконками", "show_labels")
        val currentPack = store.setting("icon_pack")
        note(
            if (currentPack.isEmpty()) {
                "Пакет иконок: системные иконки."
            } else {
                "Пакет иконок: $currentPack"
            },
        )
        button("Выбрать пакет иконок") { pickIconPack() }

        section("Виджеты и бейджи")
        note("Виджеты: свайп влево на домашнем экране открывает панель, " +
            "свайп вправо или Назад закрывает. Долгое нажатие на виджет: " +
            "высота, настройки, убрать.")
        switchRow("Бейджи уведомлений на иконках", "badges_enabled")
        note("Бейджи считают только количество уведомлений по приложениям. " +
            "Содержимое не читается, не хранится и никуда не отправляется. " +
            "Нужен доступ к уведомлениям в системных настройках.")
        button("Доступ к уведомлениям") {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (error: Exception) {
                toast("Не удалось открыть настройки доступа")
            }
        }

        section("Теги")
        if (store.tags.isEmpty()) {
            note("Тегов пока нет. Долгое нажатие на приложение, пункт «Теги».")
        }
        for ((tag, count) in store.tags) {
            row("$tag ($count)") {
                buttonInRow("Переименовать") { renameTag(tag) }
                buttonInRow("Удалить") {
                    confirm("Удалить тег «$tag»?") {
                        store.op("delete_tag", tag)
                        build()
                    }
                }
            }
        }

        section("Скрытые приложения")
        val hiddenApps = loadAppsByKey().filterKeys { it in store.hidden }
        if (hiddenApps.isEmpty()) {
            note("Скрытых приложений нет.")
        }
        for ((key, label) in hiddenApps.entries.sortedBy { it.value.lowercase() }) {
            row(label) {
                buttonInRow("Показать") {
                    store.op("toggle_hidden", key)
                    build()
                }
            }
        }

        section("Сбросы")
        button("Сбросить избранное и док") {
            confirm("Избранное и док будут очищены.") {
                store.op("reset_favorites")
                build()
            }
        }
        button("Сбросить теги") {
            confirm("Все теги и назначения будут удалены.") {
                store.op("reset_tags")
                build()
            }
        }
        button("Сбросить статистику запусков") {
            confirm("Частота и свежесть запусков будут забыты.") {
                val editor = prefs.edit()
                for (key in prefs.all.keys) {
                    if (key.startsWith("count:") || key.startsWith("last:")) {
                        editor.remove(key)
                    }
                }
                editor.apply()
                toast("Статистика сброшена")
            }
        }
        button("Полный сброс") {
            confirm("Все настройки, избранное, теги и скрытые вернутся к исходным.") {
                store.op("reset_all")
                build()
            }
        }

        section("О программе")
        val core = NativeCore.version() ?: "Rust-ядро недоступно, работает Kotlin-фолбэк"
        note(
            "Rusty Launcher 0.3.0\n$core\n\n" +
                "Поиск, калькулятор, конвертер, теги и избранное считает Rust-ядро, " +
                "оболочка на нативных Android Views. Анимированные обои и русский " +
                "поиск с транслитерацией и неправильной раскладкой.\n\n" +
                "Вдохновлено лучшими лаунчерами класса Lawnchair, Kvaesitso и " +
                "Niagara, реализовано clean-room методом по описанию поведения, " +
                "без чужого кода. Лицензия MIT.",
        )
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
            .setPositiveButton("Да") { _, _ -> onYes() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun renameTag(tag: String) {
        val input = EditText(this).apply {
            setText(tag)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Переименовать тег")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                store.op("rename_tag", tag, input.text.toString())
                build()
            }
            .setNegativeButton("Отмена", null)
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
        val labels = listOf("Системные иконки") + packs.map { it.label }
        AlertDialog.Builder(this)
            .setTitle("Пакет иконок")
            .setItems(labels.toTypedArray()) { _, which ->
                val pack = if (which == 0) "" else packs[which - 1].packageName
                store.op("set_setting", "icon_pack", pack)
                toast(
                    if (pack.isEmpty()) {
                        "Системные иконки"
                    } else {
                        "Пакет иконок: ${packs[which - 1].label}"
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
        toast("Обои установлены")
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
