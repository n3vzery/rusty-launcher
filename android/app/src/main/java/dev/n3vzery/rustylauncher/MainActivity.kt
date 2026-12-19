package dev.n3vzery.rustylauncher

import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/**
 * The home screen: animated wallpaper behind a search field and the app
 * grid. All ranking logic lives in the Rust core; this activity only
 * loads apps from PackageManager, renders native Views, and launches
 * intents, the same split Discord Phoenix uses on Android.
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var homeBanner: View
    private lateinit var searchField: EditText
    private lateinit var statusLine: TextView
    private lateinit var wallpaperView: ImageView
    private lateinit var adapter: AppAdapter

    private var apps: List<AppInfo> = emptyList()
    private var labels: Array<String> = emptyArray()
    private var packages: Array<String> = emptyArray()
    private var aliases: Array<String> = emptyArray()
    private var animatedWallpaper: AnimatedImageDrawable? = null

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            loadApps()
            applyFilter(searchField.text.toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        homeBanner = findViewById(R.id.home_banner)
        searchField = findViewById(R.id.search)
        statusLine = findViewById(R.id.status)
        wallpaperView = findViewById(R.id.wallpaper)
        adapter = AppAdapter(this)

        val grid = findViewById<GridView>(R.id.apps)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            launchApp(adapter.getItem(position))
        }
        grid.setOnItemLongClickListener { _, _, position, _ ->
            openAppInfo(adapter.getItem(position))
            true
        }

        findViewById<Button>(R.id.home_button).setOnClickListener {
            requestDefaultHome()
        }

        findViewById<Button>(R.id.wallpaper_button).setOnClickListener {
            pickWallpaper()
        }

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString().orEmpty())
            }
        })

        restoreWallpaper()
        loadApps()
        applyFilter("")
        registerPackageReceiver()
        updateHomeBanner()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Pressing Home lands here when this app is the default home
        // app: reset to the clean screen, no stale search, no keyboard.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            searchField.text.clear()
            searchField.clearFocus()
            hideKeyboard()
        }
    }

    override fun onResume() {
        super.onResume()
        // The role may have changed in Settings while we were away.
        updateHomeBanner()
        // AnimatedImageDrawable exists on API 28+ only; the SDK guard
        // keeps API 26-27 from ever resolving the class.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.start()
        }
    }

    override fun onPause() {
        // Animated wallpaper only runs while the home screen is visible.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Home screen: Back clears the search, it never leaves.
        if (searchField.text.isNotEmpty()) {
            searchField.text.clear()
        }
    }

    // -- Default home app ------------------------------------------------

    private fun updateHomeBanner() {
        homeBanner.visibility = if (isDefaultHome()) View.GONE else View.VISIBLE
    }

    /**
     * True when Android sends the Home button here. RoleManager is the
     * source of truth on API 29+; on API 26-28 the resolved HOME intent
     * package is compared instead.
     */
    private fun isDefaultHome(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager != null) {
                return roleManager.isRoleHeld(RoleManager.ROLE_HOME)
            }
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        val resolved = packageManager.resolveActivity(
            intent,
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )
        return resolved?.activityInfo?.packageName == packageName
    }

    /**
     * Ask for the home role. API 29+ shows the system role dialog;
     * older versions, and any failure there, fall back to the home
     * settings screen, then to plain Settings.
     */
    private fun requestDefaultHome() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val roleManager = getSystemService(RoleManager::class.java)
                if (roleManager != null &&
                    roleManager.isRoleAvailable(RoleManager.ROLE_HOME) &&
                    !roleManager.isRoleHeld(RoleManager.ROLE_HOME)
                ) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME),
                        REQUEST_HOME_ROLE,
                    )
                    return
                }
            } catch (error: Exception) {
                // Fall through to Settings below.
            }
        }
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (error: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (ignored: Exception) {
                Toast.makeText(this, "Cannot open home settings", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun hideKeyboard() {
        val input = getSystemService(InputMethodManager::class.java)
        input?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    // -- App list ------------------------------------------------------

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = packageManager.queryIntentActivities(intent, 0)
        val seen = HashSet<String>()
        apps = resolved
            .asSequence()
            .map { info ->
                AppInfo(
                    label = info.loadLabel(packageManager).toString(),
                    packageName = info.activityInfo.packageName,
                    activityName = info.activityInfo.name,
                    icon = info.loadIcon(packageManager),
                )
            }
            // The launcher itself stays out of its own grid.
            .filter { it.packageName != packageName }
            .filter { seen.add(it.key) }
            .sortedBy { it.label.lowercase() }
            .toList()

        labels = apps.map { it.label }.toTypedArray()
        packages = apps.map { it.packageName }.toTypedArray()
        aliases = Array(apps.size) { "" }
    }

    private fun registerPackageReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(packageReceiver, filter)
        }
    }

    private fun launchApp(app: AppInfo) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(app.packageName, app.activityName)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        try {
            startActivity(intent)
            recordLaunch(app)
        } catch (error: Exception) {
            Toast.makeText(this, "Cannot open ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAppInfo(app: AppInfo) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", app.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            startActivity(intent)
        } catch (error: Exception) {
            Toast.makeText(this, "Cannot open app info", Toast.LENGTH_SHORT).show()
        }
    }

    private fun recordLaunch(app: AppInfo) {
        val countKey = "count:${app.packageName}"
        prefs.edit()
            .putInt(countKey, prefs.getInt(countKey, 0) + 1)
            .putLong("last:${app.packageName}", System.currentTimeMillis() / 1000)
            .apply()
    }

    // -- Search --------------------------------------------------------

    private fun applyFilter(query: String) {
        val counts = IntArray(apps.size) { prefs.getInt("count:${apps[it].packageName}", 0) }
        val launched = LongArray(apps.size) { prefs.getLong("last:${apps[it].packageName}", 0L) }

        val native = NativeCore.search(query, labels, packages, aliases, counts, launched)
        val indices = native?.toList() ?: fallbackSearch(query, counts)
        adapter.submit(indices.mapNotNull { apps.getOrNull(it) })

        val core = NativeCore.version()
        statusLine.text = if (core != null) {
            "$core, ${apps.size} apps"
        } else {
            "Rust core unavailable, Kotlin fallback search, ${apps.size} apps"
        }
    }

    /**
     * Plain Kotlin search used only when the Rust library did not load:
     * prefix beats substring beats subsequence, usage breaks ties.
     */
    private fun fallbackSearch(query: String, counts: IntArray): List<Int> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) {
            return apps.indices.sortedByDescending { counts[it] }
        }
        return apps.indices
            .mapNotNull { i ->
                val label = apps[i].label.lowercase()
                val score = when {
                    label.startsWith(needle) -> 300
                    label.contains(needle) -> 200
                    isSubsequence(needle, label) -> 100
                    else -> return@mapNotNull null
                }
                i to score + counts[i]
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var pos = 0
        for (char in haystack) {
            if (pos < needle.length && char == needle[pos]) pos++
        }
        return pos == needle.length
    }

    // -- Animated wallpaper ---------------------------------------------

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
        if (requestCode == REQUEST_HOME_ROLE) {
            // Granted or not, the banner reflects the new state; onResume
            // refreshes it again when the dialog fully closes.
            updateHomeBanner()
            return
        }
        if (requestCode != REQUEST_WALLPAPER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (error: SecurityException) {
            // The picker grant may be one-shot on some devices; the
            // wallpaper still shows now and simply will not survive a
            // reboot there.
        }
        prefs.edit().putString(KEY_WALLPAPER_URI, uri.toString()).apply()
        showWallpaper(uri)
    }

    private fun restoreWallpaper() {
        val saved = prefs.getString(KEY_WALLPAPER_URI, null) ?: return
        showWallpaper(Uri.parse(saved))
    }

    private fun showWallpaper(uri: Uri) {
        val drawable = decodeWallpaper(uri)
        if (drawable == null) {
            prefs.edit().remove(KEY_WALLPAPER_URI).apply()
            Toast.makeText(this, "Cannot load that wallpaper", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.stop()
        }
        wallpaperView.setImageDrawable(drawable)
        animatedWallpaper = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            drawable as? AnimatedImageDrawable
        } else {
            null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.start()
        }
    }

    /**
     * GIF and animated WebP decode to [AnimatedImageDrawable] through
     * ImageDecoder on API 28+. On API 26-27, and as a fallback for any
     * decode failure, the first frame shows as a static bitmap.
     */
    private fun decodeWallpaper(uri: Uri): Drawable? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(contentResolver, uri)
                return ImageDecoder.decodeDrawable(source)
            } catch (error: Exception) {
                // Fall through to the static bitmap path.
            }
        }
        return try {
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)?.let { bitmap ->
                    android.graphics.drawable.BitmapDrawable(resources, bitmap)
                }
            }
        } catch (error: Exception) {
            null
        }
    }

    private companion object {
        const val PREFS = "rusty_launcher"
        const val KEY_WALLPAPER_URI = "wallpaper_uri"
        const val REQUEST_WALLPAPER = 42
        const val REQUEST_HOME_ROLE = 43
    }
}
