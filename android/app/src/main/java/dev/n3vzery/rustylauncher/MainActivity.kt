package dev.n3vzery.rustylauncher

import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

/**
 * The home screen. All logic that can live in Rust does: search and
 * ranking, calculator, unit conversion, quick-action detection, and
 * the favorites/tags/hidden/settings state model. This activity owns
 * only Android platform calls and Views: PackageManager, intents,
 * drawable loading, and rendering.
 */
class MainActivity : Activity() {

    private lateinit var rootContent: View
    private lateinit var prefs: SharedPreferences
    private lateinit var store: StateStore
    private lateinit var homeBanner: View
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var searchField: EditText
    private lateinit var chipsScroll: View
    private lateinit var chipsRow: LinearLayout
    private lateinit var computedBox: LinearLayout
    private lateinit var homeSection: View
    private lateinit var favoritesGrid: GridView
    private lateinit var appsGrid: GridView
    private lateinit var dockRow: LinearLayout
    private lateinit var wallpaperView: ImageView
    private lateinit var scrimView: View
    private lateinit var favoritesAdapter: AppAdapter
    private lateinit var appsAdapter: AppAdapter
    private lateinit var widgetsSection: View
    private lateinit var widgetsPanel: WidgetsPanel

    private var apps: List<AppInfo> = emptyList()
    private var shortcuts: List<ShortcutEntry> = emptyList()
    private var loadedIconPack: String? = null
    private var searchMode = false
    private var widgetsMode = false
    private var filter = FILTER_ALL
    private var animatedWallpaper: AnimatedImageDrawable? = null
    private var shownWallpaperUri: String? = null
    private val usageCounts = HashMap<String, Int>()
    private val usageLast = HashMap<String, Long>()
    private val background = Executors.newFixedThreadPool(2)
    private val clockHandler = Handler(Looper.getMainLooper())
    private var touchDownY = 0f
    private var touchDownX = 0f
    private var drawerAtTopAtDown = false
    private var surfaceGeneration = 0
    private var appliedLanguage = "en"

    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            val now = System.currentTimeMillis()
            val period = if (store.settingBool("clock_seconds")) 1_000L else 60_000L
            clockHandler.postDelayed(this, period - (now % period) + 30L)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            loadApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        rootContent = findViewById(R.id.root_content)
        applyWindowInsets()
        prefs = getSharedPreferences(StateStore.PREFS, Context.MODE_PRIVATE)
        appliedLanguage = LocaleHelper.effectiveLanguage(this)
        store = StateStore(this)

        homeBanner = findViewById(R.id.home_banner)
        clockView = findViewById(R.id.clock)
        dateView = findViewById(R.id.date)
        searchField = findViewById(R.id.search)
        chipsScroll = findViewById(R.id.chips_scroll)
        chipsRow = findViewById(R.id.chips)
        computedBox = findViewById(R.id.computed)
        homeSection = findViewById(R.id.home_section)
        favoritesGrid = findViewById(R.id.favorites)
        appsGrid = findViewById(R.id.apps)
        dockRow = findViewById(R.id.dock)
        wallpaperView = findViewById(R.id.wallpaper)
        scrimView = findViewById(R.id.scrim)
        favoritesAdapter = AppAdapter(this)
        appsAdapter = AppAdapter(this)
        favoritesGrid.adapter = favoritesAdapter
        appsGrid.adapter = appsAdapter
        widgetsSection = findViewById(R.id.widgets_section)
        widgetsPanel = WidgetsPanel(
            this,
            findViewById(R.id.widgets_container),
            store,
        )
        findViewById<Button>(R.id.widgets_add).setOnClickListener {
            widgetsPanel.pick()
        }
        BadgeListenerService.listener = { counts ->
            runOnUiThread { applyBadges(counts) }
        }

        val itemClick = { adapter: AppAdapter, position: Int ->
            adapter.current().getOrNull(position)?.let { launchApp(it) }
        }
        favoritesGrid.setOnItemClickListener { _, _, position, _ ->
            itemClick(favoritesAdapter, position)
        }
        appsGrid.setOnItemClickListener { _, _, position, _ ->
            itemClick(appsAdapter, position)
        }
        // Long-press on home favorites lifts and drags, no menu: the
        // context menu lives in the drawer, where order is fixed.
        favoritesGrid.setOnItemLongClickListener { _, view, position, _ ->
            val app = favoritesAdapter.current().getOrNull(position)
            if (app != null) startIconDrag(view, app)
            true
        }
        appsGrid.setOnItemLongClickListener { _, view, position, _ ->
            val app = appsAdapter.current().getOrNull(position)
            if (app != null) {
                liftIcon(view)
                view.postDelayed({ showAppMenu(app) }, 140)
            }
            true
        }
        favoritesGrid.setOnDragListener { _, event -> onIconDrag(event, favoritesGrid) }
        dockRow.setOnDragListener { _, event -> onIconDrag(event, dockRow) }

        findViewById<Button>(R.id.home_button).setOnClickListener { requestDefaultHome() }
        clockView.setOnClickListener { openClockApp() }
        dateView.setOnClickListener { openCalendarApp() }
        installEmptyHomeLongPress(findViewById(R.id.home_spacer))

        searchField.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && !searchMode) setSearchMode(true, focusKeyboard = true)
        }
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                appsAdapter.current().firstOrNull()?.let { launchApp(it) }
                true
            } else {
                false
            }
        }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                if (query.isNotEmpty() && !searchMode) {
                    setSearchMode(true, focusKeyboard = true)
                }
                if (searchMode) applyFilter(query)
            }
        })

        updateClock()
        applySettings()
        buildChips()
        refreshHome()
        restoreWallpaper()
        registerPackageReceiver()
        updateHomeBanner()
        // Home renders first; the app list loads in the background and
        // fills favorites, dock and drawer when ready.
        loadApps()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            resetToHome()
        }
    }

    override fun onStart() {
        super.onStart()
        widgetsPanel.startListening()
    }

    override fun onStop() {
        widgetsPanel.stopListening()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (LocaleHelper.effectiveLanguage(this) != appliedLanguage) {
            recreate()
            return
        }
        store.reload()
        applySettings()
        buildChips()
        refreshHome()
        if (searchMode) applyFilter(searchField.text.toString())
        restoreWallpaper()
        updateHomeBanner()
        applyBadges(BadgeListenerService.counts)
        loadIconPackIfNeeded()
        if (widgetsMode) widgetsPanel.rebuild()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.start()
        }
    }

    override fun onPause() {
        clockHandler.removeCallbacks(clockTick)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            animatedWallpaper?.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(packageReceiver)
        } catch (ignored: Exception) {
        }
        BadgeListenerService.listener = null
        background.shutdown()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            widgetsMode -> setWidgetsMode(false)
            searchField.text.isNotEmpty() -> searchField.text.clear()
            searchMode -> setSearchMode(false, focusKeyboard = false)
            else -> Unit
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownY = event.y
                touchDownX = event.x
                drawerAtTopAtDown = searchMode && isDrawerAtTop()
            }
            MotionEvent.ACTION_MOVE -> {
                // Finger-following close: pulling down from the top of
                // the drawer drags the surface with the finger.
                if (searchMode && drawerAtTopAtDown && !widgetsMode) {
                    val dy = event.y - touchDownY
                    val dx = event.x - touchDownX
                    if (dy > 0 && dy > kotlin.math.abs(dx)) {
                        val shift = (dy * 0.55f).coerceAtMost(dp(220).toFloat())
                        appsGrid.translationY = shift
                        chipsScroll.translationY = shift
                        computedBox.translationY = shift
                        val fade = 1f - (shift / dp(360).toFloat()).coerceIn(0f, 0.6f)
                        appsGrid.alpha = fade
                        chipsScroll.alpha = fade
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dy = event.y - touchDownY
                val dx = event.x - touchDownX
                val vertical = kotlin.math.abs(dy) > dp(90) &&
                    kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.5f
                val horizontal = kotlin.math.abs(dx) > dp(90) &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                when {
                    // Drawer: the same swipe that opened it, reversed,
                    // closes it when the grid is at the top.
                    searchMode && vertical && dy > 0 && drawerAtTopAtDown ->
                        setSearchMode(false, focusKeyboard = false)
                    searchMode -> resetDrawerTransform()
                    horizontal && dx < 0 && !widgetsMode && !searchMode -> setWidgetsMode(true)
                    horizontal && dx > 0 && widgetsMode -> setWidgetsMode(false)
                    // Home: swipe up opens the drawer. Swipe down does
                    // nothing, search opens from its field.
                    vertical && !widgetsMode && dy < 0 ->
                        setSearchMode(true, focusKeyboard = false)
                }
                if (searchMode && event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    resetDrawerTransform()
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun isDrawerAtTop(): Boolean {
        if (appsGrid.firstVisiblePosition != 0) return false
        val first = appsGrid.getChildAt(0) ?: return true
        return first.top >= appsGrid.paddingTop - dp(4)
    }

    private fun resetDrawerTransform() {
        for (view in listOf(appsGrid, chipsScroll, computedBox)) {
            view.animate().translationY(0f).alpha(1f).setDuration(160).start()
        }
    }

    private fun animateIn(view: View, fromX: Float, fromY: Float) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = fromX
        view.translationY = fromY
        view.animate().alpha(1f).translationX(0f).translationY(0f)
            .setDuration(210).start()
    }

    private fun animateOut(view: View, toX: Float, toY: Float, generation: Int) {
        view.animate().cancel()
        view.animate().alpha(0f).translationX(toX).translationY(toY)
            .setDuration(180)
            .withEndAction {
                if (generation == surfaceGeneration) {
                    view.visibility = View.GONE
                    view.alpha = 1f
                    view.translationX = 0f
                    view.translationY = 0f
                }
            }
            .start()
    }

    private fun animateHomeIn() {
        for ((index, view) in listOf(clockView, dateView, homeSection, dockRow)
            .withIndex()) {
            if (view.visibility != View.VISIBLE) continue
            view.animate().cancel()
            view.alpha = 0f
            view.translationY = dp(14).toFloat()
            view.scaleX = 0.985f
            view.scaleY = 0.985f
            view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(index * 25L).setDuration(210).start()
        }
    }

    private fun liftIcon(view: View) {
        view.animate().cancel()
        view.elevation = dp(10).toFloat()
        view.animate().scaleX(1.14f).scaleY(1.14f).setDuration(130)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(150)
                    .withEndAction { view.elevation = 0f }
                    .start()
            }
            .start()
    }

    /** Drag shadow scaled up a little, like the icon was picked up. */
    private class LiftShadow(view: View) : View.DragShadowBuilder(view) {
        override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
            val width = (view.width * 1.15f).toInt().coerceAtLeast(1)
            val height = (view.height * 1.15f).toInt().coerceAtLeast(1)
            outShadowSize.set(width, height)
            outShadowTouchPoint.set(width / 2, height / 2)
        }

        override fun onDrawShadow(canvas: Canvas) {
            canvas.scale(1.15f, 1.15f)
            view.draw(canvas)
        }
    }

    private fun startIconDrag(view: View, app: AppInfo) {
        liftIcon(view)
        val clip = ClipData.newPlainText("app-key", app.key)
        view.startDragAndDrop(clip, LiftShadow(view), app.key, 0)
    }

    /**
     * Drop handling for favorites and Dock. The Rust state model owns
     * reorder and move semantics; here we only turn drop coordinates
     * into a target index or slot.
     */
    private fun onIconDrag(event: DragEvent, target: View): Boolean {
        val key = event.localState as? String ?: return false
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> true
            DragEvent.ACTION_DROP -> {
                if (target === dockRow) {
                    val slot = dockSlotAt(event.x)
                    store.op("drop_dock", key, slot.toString())
                } else {
                    store.op("drop_fav", key, favoriteIndexAt(event.x, event.y).toString())
                }
                afterStateChange()
                true
            }
            DragEvent.ACTION_DRAG_ENDED -> true
            else -> true
        }
    }

    private fun dockSlotAt(x: Float): Int {
        val width = dockRow.width.coerceAtLeast(1)
        return (x / width * StateStore.DOCK_SLOTS).toInt()
            .coerceIn(0, StateStore.DOCK_SLOTS - 1)
    }

    private fun favoriteIndexAt(x: Float, y: Float): Int {
        val columns = store.settingInt("columns").coerceIn(3, 6)
        val cellWidth = (favoritesGrid.width.coerceAtLeast(1) / columns).coerceAtLeast(1)
        val cellHeight = dp(favoritesAdapter.cellHeightDp()) + dp(12)
        val column = (x / cellWidth).toInt().coerceIn(0, columns - 1)
        val row = (y / cellHeight.coerceAtLeast(1)).toInt().coerceAtLeast(0)
        return row * columns + column
    }

    private fun setWidgetsMode(open: Boolean) {
        widgetsMode = open
        val generation = ++surfaceGeneration
        val homeViews = listOf(clockView, dateView, searchField, homeSection)
        if (open) {
            widgetsSection.visibility = View.VISIBLE
            animateIn(widgetsSection, dp(72).toFloat(), 0f)
            for (view in homeViews) animateOut(view, -dp(48).toFloat(), 0f, generation)
            dockRow.visibility = View.GONE
            hideKeyboard()
            widgetsPanel.rebuild()
        } else {
            animateOut(widgetsSection, dp(72).toFloat(), 0f, generation)
            for (view in homeViews) {
                view.visibility = View.VISIBLE
                view.alpha = 1f
                view.translationX = 0f
            }
            dockRow.visibility = if (store.settingBool("dock_enabled")) {
                View.VISIBLE
            } else {
                View.GONE
            }
            refreshHome()
            animateHomeIn()
        }
    }

    private fun resetToHome() {
        searchField.text.clear()
        if (widgetsMode) {
            widgetsMode = false
            widgetsSection.animate().cancel()
            widgetsSection.visibility = View.GONE
            widgetsSection.alpha = 1f
            widgetsSection.translationX = 0f
            for (view in listOf(clockView, dateView, searchField, homeSection)) {
                view.animate().cancel()
                view.visibility = View.VISIBLE
                view.alpha = 1f
                view.translationX = 0f
            }
            dockRow.visibility = if (store.settingBool("dock_enabled")) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        setSearchMode(false, focusKeyboard = false)
        refreshHome()
    }

    private fun setSearchMode(open: Boolean, focusKeyboard: Boolean) {
        if (open && widgetsMode) {
            widgetsMode = false
            widgetsSection.animate().cancel()
            widgetsSection.visibility = View.GONE
            widgetsSection.alpha = 1f
            widgetsSection.translationX = 0f
            for (view in listOf(clockView, dateView, searchField, homeSection)) {
                view.animate().cancel()
                view.visibility = View.VISIBLE
                view.alpha = 1f
                view.translationX = 0f
            }
        }
        val wasOpen = searchMode
        searchMode = open
        val generation = ++surfaceGeneration
        searchField.visibility = View.VISIBLE
        if (open) {
            for (view in listOf(clockView, dateView, homeSection)) {
                animateOut(view, 0f, -dp(36).toFloat(), generation)
            }
            dockRow.visibility = View.GONE
            chipsScroll.visibility = View.VISIBLE
            appsGrid.visibility = View.VISIBLE
            computedBox.translationY = 0f
            computedBox.alpha = 1f
            if (!wasOpen) {
                animateIn(chipsScroll, 0f, dp(64).toFloat())
                animateIn(appsGrid, 0f, dp(88).toFloat())
            }
            applyFilter(searchField.text.toString())
            if (focusKeyboard) {
                searchField.requestFocus()
                val input = getSystemService(InputMethodManager::class.java)
                input?.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT)
            }
        } else {
            computedBox.visibility = View.GONE
            animateOut(chipsScroll, 0f, dp(56).toFloat(), generation)
            animateOut(appsGrid, 0f, dp(80).toFloat(), generation)
            for (view in listOf(clockView, dateView, homeSection)) {
                view.visibility = View.VISIBLE
                view.alpha = 1f
                view.translationY = 0f
            }
            dockRow.visibility = if (store.settingBool("dock_enabled")) {
                View.VISIBLE
            } else {
                View.GONE
            }
            filter = FILTER_ALL
            buildChips()
            searchField.clearFocus()
            hideKeyboard()
            if (wasOpen) animateHomeIn()
        }
    }

    // -- Default home app ------------------------------------------------

    private fun updateHomeBanner() {
        homeBanner.visibility = if (isDefaultHome()) View.GONE else View.VISIBLE
    }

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
                Toast.makeText(this, R.string.error_open_settings, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Deprecated("Framework activity result, no androidx in this shell")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (widgetsPanel.handleActivityResult(requestCode, resultCode)) {
            return
        }
        if (requestCode == REQUEST_HOME_ROLE) {
            updateHomeBanner()
        }
    }

    private fun hideKeyboard() {
        val input = getSystemService(InputMethodManager::class.java)
        input?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    // -- Clock -----------------------------------------------------------

    private fun updateClock() {
        val now = Date()
        val locale = LocaleHelper.locale(this)
        clockView.text = if (store.settingBool("clock_seconds")) {
            val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm:ss" else "h:mm:ss a"
            SimpleDateFormat(pattern, locale).format(now)
        } else {
            DateFormat.getTimeFormat(this).format(now)
        }
        dateView.text = java.text.DateFormat
            .getDateInstance(java.text.DateFormat.LONG, locale)
            .format(now)
    }

    /** Keep the dock above the system navigation bar on every device. */
    private fun applyWindowInsets() {
        rootContent.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            val top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val bottom = insets.systemWindowInsetBottom
            @Suppress("DEPRECATION")
            val left = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            val right = insets.systemWindowInsetRight
            view.setPadding(
                dp(16) + left,
                maxOf(dp(48), top + dp(12)),
                dp(16) + right,
                dp(16) + bottom,
            )
            insets
        }
        rootContent.requestApplyInsets()
    }

    /**
     * Long-press on empty home space opens settings after about
     * 800 ms, longer than the system default so swipes and icon
     * drags never trigger it. Movement cancels the timer.
     */
    private fun installEmptyHomeLongPress(spacer: View) {
        val openSettings = Runnable {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        var downX = 0f
        var downY = 0f
        spacer.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    view.postDelayed(openSettings, 800)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - downX) > dp(14) ||
                        kotlin.math.abs(event.y - downY) > dp(14)
                    ) {
                        view.removeCallbacks(openSettings)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.removeCallbacks(openSettings)
            }
            false
        }
    }

    private fun openClockApp() {
        try {
            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        } catch (error: Exception) {
            Toast.makeText(this, R.string.error_clock_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openCalendarApp() {
        try {
            val uri = android.provider.CalendarContract.CONTENT_URI.buildUpon()
                .appendPath("time")
                .appendPath(System.currentTimeMillis().toString())
                .build()
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (error: Exception) {
            Toast.makeText(this, R.string.error_calendar_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    // -- App list --------------------------------------------------------

    /**
     * Scan launchable apps off the main thread. Labels only; icons
     * load lazily per cell through IconLoader.
     */
    private fun loadApps() {
        background.execute {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val resolved = packageManager.queryIntentActivities(intent, 0)
            val seen = HashSet<String>()
            val loaded = resolved
                .asSequence()
                .map { info ->
                    AppInfo(
                        label = info.loadLabel(packageManager).toString(),
                        packageName = info.activityInfo.packageName,
                        activityName = info.activityInfo.name,
                    )
                }
                .filter { it.packageName != packageName }
                .filter { seen.add(it.key) }
                .sortedBy { it.label.lowercase() }
                .toList()
            runOnUiThread {
                apps = loaded
                loadUsage()
                store.op("prune", apps.joinToString("\n") { it.key })
                seedDockIfNeeded()
                applyDisplayNames()
                buildChips()
                refreshHome()
                if (searchMode) applyFilter(searchField.text.toString())
            }
            loadShortcuts(loaded)
        }
        loadIconPackIfNeeded()
    }

    /** Shortcut enumeration off the main thread, cached for search. */
    private fun loadShortcuts(loadedApps: List<AppInfo>) {
        val entries = Shortcuts.load(this, loadedApps)
        runOnUiThread {
            shortcuts = entries
            if (searchMode) buildComputedRows(searchField.text.toString().trim())
        }
    }

    /**
     * Apply the configured icon pack when it changed. Mapping IO and
     * parsing run in the background; parsing itself is Rust.
     */
    private fun loadIconPackIfNeeded() {
        val pack = store.setting("icon_pack")
        if (pack == loadedIconPack) return
        loadedIconPack = pack
        background.execute {
            val mapping = IconPacks.loadMapping(this, pack)
            val changed = IconLoader.configure(this, pack, mapping)
            if (changed) {
                runOnUiThread {
                    favoritesAdapter.notifyDataSetChanged()
                    appsAdapter.notifyDataSetChanged()
                    refreshHome()
                }
            }
        }
    }

    private fun applyBadges(counts: Map<String, Int>) {
        val effective = if (store.settingBool("badges_enabled")) counts else emptyMap()
        favoritesAdapter.badgeCounts = effective
        appsAdapter.badgeCounts = effective
        favoritesAdapter.notifyDataSetChanged()
        appsAdapter.notifyDataSetChanged()
        if (!widgetsMode) refreshHome()
    }

    private fun loadUsage() {
        usageCounts.clear()
        usageLast.clear()
        for ((key, value) in prefs.all) {
            when {
                key.startsWith("count:") && value is Int ->
                    usageCounts[key.removePrefix("count:")] = value
                key.startsWith("last:") && value is Long ->
                    usageLast[key.removePrefix("last:")] = value
            }
        }
    }

    private fun applyDisplayNames() {
        for (app in apps) {
            app.displayLabel = store.customNames[app.key] ?: app.label
        }
    }

    private fun seedDockIfNeeded() {
        if (prefs.getBoolean(KEY_DOCK_SEEDED, false)) return
        prefs.edit().putBoolean(KEY_DOCK_SEEDED, true).apply()
        if (store.dock.any { it.isNotEmpty() }) return
        val patterns = listOf(
            listOf("dialer", "phone"),
            listOf("messaging", "mms", "messages"),
            listOf("camera"),
            listOf("chrome", "browser", "firefox"),
        )
        val used = HashSet<String>()
        patterns.forEachIndexed { slot, needles ->
            val match = apps.firstOrNull { app ->
                app.key !in used && needles.any { app.packageName.contains(it) }
            }
            if (match != null) {
                used.add(match.key)
                store.op("set_dock", slot.toString(), match.key)
            }
        }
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
            resetToHome()
        } catch (error: Exception) {
            Toast.makeText(this, getString(R.string.error_open_app, app.displayLabel), Toast.LENGTH_SHORT).show()
        }
    }

    private fun recordLaunch(app: AppInfo) {
        val count = (usageCounts[app.packageName] ?: 0) + 1
        val now = System.currentTimeMillis() / 1000
        usageCounts[app.packageName] = count
        usageLast[app.packageName] = now
        prefs.edit()
            .putInt("count:${app.packageName}", count)
            .putLong("last:${app.packageName}", now)
            .apply()
    }

    // -- Settings applied to views ----------------------------------------

    private fun applySettings() {
        val columns = store.settingInt("columns").coerceIn(3, 6)
        val iconSize = store.settingInt("icon_size").coerceIn(40, 72)
        val showLabels = store.settingBool("show_labels")
        favoritesGrid.numColumns = columns
        appsGrid.numColumns = columns
        for (adapter in listOf(favoritesAdapter, appsAdapter)) {
            adapter.iconSizeDp = iconSize
            adapter.showLabels = showLabels
            adapter.notifyDataSetChanged()
        }
        scrimView.alpha = store.settingInt("scrim").coerceIn(0, 80) / 100f
        dockRow.visibility = if (!searchMode && !widgetsMode &&
            store.settingBool("dock_enabled")) {
            View.VISIBLE
        } else {
            View.GONE
        }
        val rows = store.settingInt("favorites_rows").coerceIn(1, 2)
        val cellHeight = favoritesAdapter.cellHeightDp()
        favoritesGrid.layoutParams = favoritesGrid.layoutParams.apply {
            height = dp(rows * cellHeight + (rows - 1) * 12)
        }
        updateClock()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)
    }

    // -- Home: favorites and dock ------------------------------------------

    private fun refreshHome() {
        applyDisplayNames()
        val byKey = apps.associateBy { it.key }
        val favorites = store.favorites.mapNotNull { byKey[it] }
            .filter { it.key !in store.hidden }
        val columns = store.settingInt("columns").coerceIn(3, 6)
        val rows = store.settingInt("favorites_rows").coerceIn(1, 2)
        val capacity = columns * rows
        val shown = if (favorites.size >= capacity) {
            favorites.take(capacity)
        } else {
            val favoriteKeys = favorites.map { it.key }.toSet()
            val frequent = rankApps(visibleApps(), "")
                .filter { it.key !in favoriteKeys }
                .take(capacity - favorites.size)
            favorites + frequent
        }
        favoritesGrid.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        favoritesAdapter.submit(shown)
        buildDock(byKey)
    }

    private fun buildDock(byKey: Map<String, AppInfo>) {
        dockRow.removeAllViews()
        for (slot in 0 until StateStore.DOCK_SLOTS) {
            val app = byKey[store.dock.getOrElse(slot) { "" }]
            val iconSize = store.settingInt("icon_size").coerceIn(40, 72)
            val showLabels = store.settingBool("show_labels")
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                // Fixed Dock cell height, same for one-line and
                // two-line names, so the Dock never changes rhythm.
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(iconSize + 16 + if (showLabels) 20 else 0),
                    1f,
                )
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN ->
                            view.animate().scaleX(0.94f).scaleY(0.94f)
                                .setDuration(90).start()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(120).start()
                    }
                    false
                }
            }
            val icon = ImageView(this).apply {
                val size = dp(store.settingInt("icon_size").coerceIn(40, 72))
                layoutParams = android.widget.FrameLayout.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val badge = TextView(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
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
            val iconFrame = android.widget.FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                addView(icon)
                addView(badge)
            }
            val label = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(16),
                ).apply { topMargin = dp(4) }
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
                textSize = 11f
                setTextColor(Color.WHITE)
                setShadowLayer(4f, 0f, 1f, Color.BLACK)
                visibility = if (store.settingBool("show_labels")) View.VISIBLE else View.GONE
            }
            if (app != null) {
                IconLoader.load(this, app, icon)
                val badgeCount = if (store.settingBool("badges_enabled")) {
                    BadgeListenerService.counts[app.packageName] ?: 0
                } else {
                    0
                }
                if (badgeCount > 0) {
                    badge.text = if (badgeCount > 99) "99+" else badgeCount.toString()
                    badge.visibility = View.VISIBLE
                }
                label.text = app.displayLabel
                cell.contentDescription = app.displayLabel
                cell.setOnClickListener { launchApp(app) }
            } else {
                label.text = getString(R.string.dock_add)
                cell.contentDescription = getString(R.string.dock_empty_slot)
                cell.setOnClickListener { pickDockApp(slot) }
            }
            cell.setOnLongClickListener {
                // Long-press lifts and drags, like Favorites. The
                // menu remains for empty slots and in the drawer.
                if (app != null) {
                    startIconDrag(cell, app)
                } else {
                    showDockMenu(slot, null)
                }
                true
            }
            cell.addView(iconFrame)
            cell.addView(label)
            dockRow.addView(cell)
        }
    }

    private fun pickDockApp(slot: Int) {
        val candidates = visibleApps().sortedBy { it.displayLabel.lowercase() }
        AlertDialog.Builder(this)
            .setTitle(R.string.dock_pick_title)
            .setItems(candidates.map { it.displayLabel }.toTypedArray()) { _, which ->
                store.op("set_dock", slot.toString(), candidates[which].key)
                refreshHome()
            }
            .show()
    }

    private fun showDockMenu(slot: Int, app: AppInfo?) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add(getString(R.string.dock_replace) to { pickDockApp(slot) })
        if (app != null) {
            actions.add(getString(R.string.dock_remove) to {
                store.op("set_dock", slot.toString(), "")
                refreshHome()
            })
            actions.add(getString(R.string.dock_app_menu) to { showAppMenu(app) })
        }
        AlertDialog.Builder(this)
            .setTitle(app?.displayLabel ?: getString(R.string.dock_title))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .show()
    }

    // -- Search surface -----------------------------------------------------

    private fun visibleApps(): List<AppInfo> = apps.filter { it.key !in store.hidden }

    private fun candidates(): List<AppInfo> = when {
        filter == FILTER_FAVORITES ->
            visibleApps().filter { it.key in store.favorites }
        filter == FILTER_HIDDEN ->
            apps.filter { it.key in store.hidden }
        filter.startsWith(FILTER_TAG_PREFIX) -> {
            val tag = filter.removePrefix(FILTER_TAG_PREFIX)
            visibleApps().filter { store.assignments[it.key]?.contains(tag) == true }
        }
        else -> visibleApps()
    }

    /**
     * Rank [candidates] for [query] through the Rust core, with the
     * Kotlin fallback when the library is unavailable. Aliases carry
     * the original label and tags, so custom names and tag names are
     * searchable through the same index.
     */
    private fun rankApps(candidates: List<AppInfo>, query: String): List<AppInfo> {
        if (candidates.isEmpty()) return emptyList()
        val labels = candidates.map { it.displayLabel }.toTypedArray()
        val packages = candidates.map { it.packageName }.toTypedArray()
        val aliases = candidates.map { app ->
            val terms = mutableListOf<String>()
            if (app.displayLabel != app.label) terms.add(app.label)
            store.assignments[app.key]?.let { terms.addAll(it) }
            terms.joinToString("\n")
        }.toTypedArray()
        val counts = IntArray(candidates.size) { usageCounts[candidates[it].packageName] ?: 0 }
        val launched = LongArray(candidates.size) { usageLast[candidates[it].packageName] ?: 0L }
        val native = NativeCore.search(query, labels, packages, aliases, counts, launched)
        if (native != null) {
            return native.toList().mapNotNull { candidates.getOrNull(it) }
        }
        return fallbackSearch(candidates, query)
    }

    private fun fallbackSearch(candidates: List<AppInfo>, query: String): List<AppInfo> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) {
            return candidates.sortedByDescending { usageCounts[it.packageName] ?: 0 }
        }
        return candidates.mapNotNull { app ->
            val haystacks = listOf(app.displayLabel, app.label) +
                (store.assignments[app.key] ?: emptyList())
            val score = haystacks.maxOf { text ->
                val lower = text.lowercase()
                when {
                    lower.startsWith(needle) -> 300
                    lower.contains(needle) -> 200
                    isSubsequence(needle, lower) -> 100
                    else -> 0
                }
            }
            if (score == 0) null else app to score + (usageCounts[app.packageName] ?: 0)
        }.sortedByDescending { it.second }.map { it.first }
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var pos = 0
        for (char in haystack) {
            if (pos < needle.length && char == needle[pos]) pos++
        }
        return pos == needle.length
    }

    private fun applyFilter(query: String) {
        val trimmed = query.trim()
        val results = if (trimmed.isEmpty() && filter == FILTER_ALL) {
            // Drawer state: favorites first, then the alphabetical grid.
            val byKey = apps.associateBy { it.key }
            val favorites = store.favorites.mapNotNull { byKey[it] }
                .filter { it.key !in store.hidden }
            val favoriteKeys = favorites.map { it.key }.toSet()
            favorites + visibleApps()
                .filter { it.key !in favoriteKeys }
                .sortedBy { it.displayLabel.lowercase() }
        } else {
            rankApps(candidates(), trimmed)
        }
        appsAdapter.submit(results)
        buildComputedRows(trimmed)
    }

    private fun buildChips() {
        chipsRow.removeAllViews()
        val chips = mutableListOf(
            FILTER_ALL to getString(R.string.chip_all),
            FILTER_FAVORITES to getString(R.string.chip_favorites),
        )
        for ((tag, _) in store.tags) {
            chips.add((FILTER_TAG_PREFIX + tag) to "#$tag")
        }
        chips.add(FILTER_HIDDEN to getString(R.string.chip_hidden))
        for ((value, label) in chips) {
            val chip = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.search_background)
                alpha = if (filter == value) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(38),
                ).apply { marginEnd = dp(8) }
                setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener {
                    filter = value
                    buildChips()
                    applyFilter(searchField.text.toString())
                }
            }
            chipsRow.addView(chip)
        }
    }

    private data class ComputedRow(
        val kind: String,
        val title: String,
        val subtitle: String,
        val payload: String,
    )

    private fun buildComputedRows(query: String) {
        computedBox.removeAllViews()
        if (query.isEmpty() || filter != FILTER_ALL) {
            computedBox.visibility = View.GONE
            return
        }
        val computedText = NativeCore.compute(query, LocaleHelper.effectiveLanguage(this))
        val computedRows = computedText?.split("\n")?.filter { it.isNotEmpty() }
            ?.mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size == 4) {
                    ComputedRow(parts[0], parts[1], parts[2], parts[3])
                } else {
                    null
                }
            } ?: emptyList()
        val rows = computedRows + shortcutRows(query)
        if (rows.isEmpty()) {
            computedBox.visibility = View.GONE
            return
        }
        computedBox.visibility = View.VISIBLE
        for (row in rows.take(6)) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.search_background)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
                setOnClickListener { runComputedRow(row) }
            }
            cell.addView(TextView(this).apply {
                text = row.title
                textSize = 16f
                setTextColor(Color.WHITE)
            })
            cell.addView(TextView(this).apply {
                text = row.subtitle
                textSize = 12f
                setTextColor(Color.argb(170, 255, 255, 255))
            })
            computedBox.addView(cell)
        }
    }

    /**
     * Shortcut results for the query, ranked by the Rust core over
     * the cached shortcut block. Kotlin fallback is a plain contains
     * check, used only when the native library is unavailable.
     */
    private fun shortcutRows(query: String): List<ComputedRow> {
        if (query.isEmpty() || shortcuts.isEmpty()) return emptyList()
        val byKey = shortcuts.associateBy { it.key }
        val rankedKeys = NativeCore.shortcutSearch(query, Shortcuts.toBlock(shortcuts))
            ?.split("\n")?.filter { it.isNotEmpty() }
            ?: shortcuts
                .filter {
                    it.label.contains(query, ignoreCase = true) ||
                        it.appLabel.contains(query, ignoreCase = true)
                }
                .sortedBy { it.rank }
                .map { it.key }
        return rankedKeys.mapNotNull { byKey[it] }.take(5).map { entry ->
            ComputedRow(
                kind = "shortcut",
                title = entry.label,
                subtitle = entry.appLabel,
                payload = entry.key,
            )
        }
    }

    private fun runComputedRow(row: ComputedRow) {
        try {
            when (row.kind) {
                "shortcut" -> {
                    val entry = shortcuts.firstOrNull { it.key == row.payload }
                    if (entry == null || !Shortcuts.start(this, entry)) {
                        Toast.makeText(
                            this,
                            getString(R.string.error_open_shortcut),
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        apps.firstOrNull { it.packageName == entry.packageName }
                            ?.let { recordLaunch(it) }
                        resetToHome()
                    }
                }
                "calc", "conv" -> {
                    val clipboard = getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("result", row.payload))
                    Toast.makeText(this, getString(R.string.copied, row.payload), Toast.LENGTH_SHORT).show()
                }
                "call" -> startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${row.payload}")))
                "sms" -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${row.payload}")))
                "email" -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${row.payload}")))
                "url" -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(row.payload)))
                "web" -> startActivity(
                    Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, row.payload),
                )
                "alarm" -> {
                    val parts = row.payload.split(":")
                    startActivity(
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, parts[0].toInt())
                            .putExtra(AlarmClock.EXTRA_MINUTES, parts[1].toInt())
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, false),
                    )
                }
                "timer" -> startActivity(
                    Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, row.payload.toInt())
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false),
                )
            }
        } catch (error: Exception) {
            Toast.makeText(this, R.string.error_action_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // -- Long-press menu -----------------------------------------------------

    private fun showAppMenu(app: AppInfo) {
        val isFavorite = app.key in store.favorites
        val isHidden = app.key in store.hidden
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        for (entry in shortcuts.filter { it.packageName == app.packageName }
            .sortedBy { it.rank }.take(5)) {
            actions.add(entry.label to {
                if (Shortcuts.start(this, entry)) {
                    recordLaunch(app)
                    resetToHome()
                } else {
                    Toast.makeText(this, getString(R.string.error_open_shortcut), Toast.LENGTH_SHORT)
                        .show()
                }
            })
        }
        actions.add(
            (if (isFavorite) getString(R.string.menu_remove_favorite) else getString(R.string.menu_add_favorite)) to {
                store.op("toggle_fav", app.key)
                afterStateChange()
            },
        )
        if (isFavorite) {
            actions.add(getString(R.string.menu_favorite_left) to {
                store.op("move_fav", app.key, "-1")
                afterStateChange()
            })
            actions.add(getString(R.string.menu_favorite_right) to {
                store.op("move_fav", app.key, "1")
                afterStateChange()
            })
        }
        actions.add(getString(R.string.menu_tags) to { showTagEditor(app) })
        actions.add(getString(R.string.menu_rename) to { showRename(app) })
        actions.add(getString(R.string.menu_add_to_dock) to { pickDockSlotFor(app) })
        actions.add(
            (if (isHidden) getString(R.string.menu_show) else getString(R.string.menu_hide)) to {
                store.op("toggle_hidden", app.key)
                afterStateChange()
            },
        )
        actions.add(getString(R.string.menu_app_info) to { openAppInfo(app) })
        actions.add(getString(R.string.menu_uninstall) to { uninstallApp(app) })
        AlertDialog.Builder(this)
            .setTitle(app.displayLabel)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .show()
    }

    private fun afterStateChange() {
        applyDisplayNames()
        buildChips()
        refreshHome()
        if (searchMode) applyFilter(searchField.text.toString())
    }

    private fun showTagEditor(app: AppInfo) {
        val tagNames = store.tags.map { it.first }
        if (tagNames.isEmpty()) {
            showCreateTag(app)
            return
        }
        val assigned = store.assignments[app.key]?.toSet() ?: emptySet()
        val checked = tagNames.map { it in assigned }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.tags_title, app.displayLabel))
            .setMultiChoiceItems(tagNames.toTypedArray(), checked) { _, which, _ ->
                store.op("toggle_tag", app.key, tagNames[which])
                afterStateChange()
            }
            .setNeutralButton(R.string.tag_new) { _, _ -> showCreateTag(app) }
            .setPositiveButton(R.string.done, null)
            .show()
    }

    private fun showCreateTag(app: AppInfo) {
        val input = EditText(this).apply { hint = getString(R.string.tag_name_hint) }
        AlertDialog.Builder(this)
            .setTitle(R.string.tag_new)
            .setView(input)
            .setPositiveButton(R.string.create) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    store.op("toggle_tag", app.key, name)
                    afterStateChange()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showRename(app: AppInfo) {
        val input = EditText(this).apply {
            hint = app.label
            setText(store.customNames[app.key] ?: "")
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.rename_title)
            .setMessage(R.string.rename_message)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                store.op("rename", app.key, input.text.toString())
                afterStateChange()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickDockSlotFor(app: AppInfo) {
        val labels = (0 until StateStore.DOCK_SLOTS).map { slot ->
            val current = apps.firstOrNull { it.key == store.dock.getOrElse(slot) { "" } }
            getString(
                R.string.dock_slot_label,
                slot + 1,
                current?.displayLabel ?: getString(R.string.dock_slot_empty),
            )
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dock_add_title, app.displayLabel))
            .setItems(labels.toTypedArray()) { _, which ->
                store.op("set_dock", which.toString(), app.key)
                afterStateChange()
            }
            .show()
    }

    private fun openAppInfo(app: AppInfo) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", app.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            startActivity(intent)
        } catch (error: Exception) {
            Toast.makeText(this, R.string.error_open_info, Toast.LENGTH_SHORT).show()
        }
    }

    private fun uninstallApp(app: AppInfo) {
        try {
            startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null)),
            )
        } catch (error: Exception) {
            Toast.makeText(this, R.string.error_uninstall, Toast.LENGTH_SHORT).show()
        }
    }

    // -- Animated wallpaper ----------------------------------------------------

    private fun restoreWallpaper() {
        val saved = prefs.getString(StateStore.KEY_WALLPAPER_URI, null)
        if (saved == shownWallpaperUri) return
        shownWallpaperUri = saved
        if (saved == null) {
            wallpaperView.setImageDrawable(null)
            return
        }
        val uri = Uri.parse(saved)
        background.execute {
            val drawable = decodeWallpaper(uri)
            runOnUiThread {
                if (drawable == null) {
                    prefs.edit().remove(StateStore.KEY_WALLPAPER_URI).apply()
                    shownWallpaperUri = null
                    return@runOnUiThread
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
        }
    }

    /**
     * Decode off the main thread, downscaled to the screen size so a
     * huge GIF does not eat memory at full resolution. Animated GIF
     * and WebP go through ImageDecoder on API 28+; older versions and
     * failures fall back to a sampled static bitmap.
     */
    private fun decodeWallpaper(uri: Uri): Drawable? {
        val metrics = resources.displayMetrics
        val targetWidth = metrics.widthPixels.coerceAtLeast(1)
        val targetHeight = metrics.heightPixels.coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(contentResolver, uri)
                return ImageDecoder.decodeDrawable(source) { decoder, _, _ ->
                    decoder.setTargetSize(targetWidth, targetHeight)
                }
            } catch (error: Exception) {
                // Fall through to the static bitmap path.
            }
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetWidth &&
                bounds.outHeight / (sample * 2) >= targetHeight
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)?.let { bitmap ->
                    android.graphics.drawable.BitmapDrawable(resources, bitmap)
                }
            }
        } catch (error: Exception) {
            null
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQUEST_HOME_ROLE = 43
        const val KEY_DOCK_SEEDED = "dock_seeded_v2"
        const val FILTER_ALL = "all"
        const val FILTER_FAVORITES = "favorites"
        const val FILTER_HIDDEN = "hidden"
        const val FILTER_TAG_PREFIX = "tag:"
    }
}
