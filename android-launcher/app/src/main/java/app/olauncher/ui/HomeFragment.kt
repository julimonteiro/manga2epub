package app.olauncher.ui

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentHomeBinding
import app.olauncher.helper.WeatherClient
import app.olauncher.helper.AgoraClient
import app.olauncher.helper.isAccessServiceEnabled
import app.olauncher.helper.dpToPx
import app.olauncher.helper.expandNotificationDrawer
import app.olauncher.helper.getChangedAppTheme
import app.olauncher.helper.getUserHandleFromString
import app.olauncher.helper.isPackageInstalled
import app.olauncher.helper.openAlarmApp
import app.olauncher.helper.openCalendar
import app.olauncher.helper.openCameraApp
import app.olauncher.helper.openDialerApp
import app.olauncher.helper.setPlainWallpaperByTheme
import app.olauncher.helper.showToast
import app.olauncher.listener.OnSwipeTouchListener
import app.olauncher.listener.ViewSwipeTouchListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeFragment : BaseFragment(), View.OnClickListener, View.OnLongClickListener {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel
    private lateinit var deviceManager: DevicePolicyManager

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = activity?.run {
            ViewModelProvider(this)[MainViewModel::class.java]
        } ?: throw Exception("Invalid Activity")

        deviceManager = context?.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

        initObservers()
        setHomeAlignment(prefs.homeAlignment)
        initSwipeTouchListener()
        initClickListeners()
    }

    override fun onResume() {
        super.onResume()
        populateHomeScreen(false)
        viewModel.isOlauncherDefault()
        if (prefs.showStatusBar) showStatusBar()
        else hideStatusBar()
    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.lock -> {}
            // Home button for recents feature disabled
            // R.id.recents -> {}
            R.id.clock -> openClockApp()
            R.id.date -> openCalendarApp()
            R.id.setDefaultLauncher -> viewModel.resetLauncherLiveData.call()

            else -> {
                try { // Launch app
                    val appLocation = view.tag.toString().toInt()
                    homeAppClicked(appLocation)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun openClockApp() {
        if (prefs.clockAppPackage.isBlank())
            openAlarmApp(requireContext())
        else
            launchApp(
                "Clock",
                prefs.clockAppPackage,
                prefs.clockAppClassName,
                prefs.clockAppUser
            )
    }

    private fun openCalendarApp() {
        if (prefs.calendarAppPackage.isBlank())
            openCalendar(requireContext())
        else
            launchApp(
                "Calendar",
                prefs.calendarAppPackage,
                prefs.calendarAppClassName,
                prefs.calendarAppUser
            )
    }

    override fun onLongClick(view: View): Boolean {
        when (view.id) {
            R.id.homeApp1 -> showAppList(Constants.FLAG_SET_HOME_APP_1, prefs.appName1.isNotEmpty(), true)
            R.id.homeApp2 -> showAppList(Constants.FLAG_SET_HOME_APP_2, prefs.appName2.isNotEmpty(), true)
            R.id.homeApp3 -> showAppList(Constants.FLAG_SET_HOME_APP_3, prefs.appName3.isNotEmpty(), true)
            R.id.homeApp4 -> showAppList(Constants.FLAG_SET_HOME_APP_4, prefs.appName4.isNotEmpty(), true)
            R.id.homeApp5 -> showAppList(Constants.FLAG_SET_HOME_APP_5, prefs.appName5.isNotEmpty(), true)
            R.id.homeApp6 -> showAppList(Constants.FLAG_SET_HOME_APP_6, prefs.appName6.isNotEmpty(), true)
            R.id.homeApp7 -> showAppList(Constants.FLAG_SET_HOME_APP_7, prefs.appName7.isNotEmpty(), true)
            R.id.homeApp8 -> showAppList(Constants.FLAG_SET_HOME_APP_8, prefs.appName8.isNotEmpty(), true)
            R.id.clock -> {
                showAppList(Constants.FLAG_SET_CLOCK_APP)
                prefs.clockAppPackage = ""
                prefs.clockAppClassName = ""
                prefs.clockAppUser = ""
            }

            R.id.date -> {
                showAppList(Constants.FLAG_SET_CALENDAR_APP)
                prefs.calendarAppPackage = ""
                prefs.calendarAppClassName = ""
                prefs.calendarAppUser = ""
            }

            R.id.setDefaultLauncher -> {
                prefs.hideSetDefaultLauncher = true
                binding.setDefaultLauncher.visibility = View.GONE
                if (viewModel.isOlauncherDefault.value != true) {
                    requireContext().showToast(R.string.set_as_default_launcher)
                    findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                }
            }
        }
        return true
    }

    private fun initObservers() {
        if (prefs.firstSettingsOpen) {
            binding.firstRunTips.visibility = View.VISIBLE
            binding.setDefaultLauncher.visibility = View.GONE
        } else binding.firstRunTips.visibility = View.GONE

        viewModel.refreshHome.observe(viewLifecycleOwner) {
            populateHomeScreen(it)
        }
        viewModel.isOlauncherDefault.observe(viewLifecycleOwner, Observer {
            if (it != true) {
                prefs.homeBottomAlignment = false
                setHomeAlignment()
            }
            if (binding.firstRunTips.isVisible) return@Observer
            binding.setDefaultLauncher.isVisible = it.not() && prefs.hideSetDefaultLauncher.not()
        })
        viewModel.homeAppAlignment.observe(viewLifecycleOwner) {
            setHomeAlignment(it)
        }
        viewModel.toggleDateTime.observe(viewLifecycleOwner) {
            populateDateTime()
        }
        // Home button for recents feature disabled
        // viewModel.showRecentApps.observe(viewLifecycleOwner) {
        //     binding.recents.performClick()
        // }
    }

    private fun initSwipeTouchListener() {
        val context = requireContext()
        binding.mainLayout.setOnTouchListener(getSwipeGestureListener(context))
        binding.homeApp1.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp1))
        binding.homeApp2.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp2))
        binding.homeApp3.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp3))
        binding.homeApp4.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp4))
        binding.homeApp5.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp5))
        binding.homeApp6.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp6))
        binding.homeApp7.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp7))
        binding.homeApp8.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp8))
    }

    private fun initClickListeners() {
        binding.lock.setOnClickListener(this)
        // Home button for recents feature disabled
        // binding.recents.setOnClickListener(this)
        binding.clock.setOnClickListener(this)
        binding.date.setOnClickListener(this)
        binding.weather.setOnClickListener { openWeatherApp() }
        binding.binaryClock.setOnClickListener { openClockApp() }
        binding.binaryClock.setOnLongClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            prefs.clockBinary = false
            populateHomeScreen(false)
            true
        }
        binding.weather.setOnLongClickListener {
            showAppList(Constants.FLAG_SET_WEATHER_APP)
            true
        }
        binding.clock.setOnLongClickListener(this)
        binding.date.setOnLongClickListener(this)
        binding.setDefaultLauncher.setOnClickListener(this)
        binding.setDefaultLauncher.setOnLongClickListener(this)
        binding.agoraCard.setOnClickListener { openMangasApp() }
        binding.onCallToggle.setOnClickListener {
            it.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) android.view.HapticFeedbackConstants.CONFIRM
                else android.view.HapticFeedbackConstants.VIRTUAL_KEY
            )
            prefs.onCallOn = !prefs.onCallOn
            populateHomeScreen(false)
        }
        binding.onCallToggle.setOnLongClickListener {
            showAppList(Constants.FLAG_SET_ON_CALL_APPS, false, false)
            true
        }

        // These fire only on d-pad/keyboard events; touch is consumed by ViewSwipeTouchListener
        binding.homeApp1.setOnClickListener(this)
        binding.homeApp2.setOnClickListener(this)
        binding.homeApp3.setOnClickListener(this)
        binding.homeApp4.setOnClickListener(this)
        binding.homeApp5.setOnClickListener(this)
        binding.homeApp6.setOnClickListener(this)
        binding.homeApp7.setOnClickListener(this)
        binding.homeApp8.setOnClickListener(this)
        binding.homeApp1.setOnLongClickListener(this)
        binding.homeApp2.setOnLongClickListener(this)
        binding.homeApp3.setOnLongClickListener(this)
        binding.homeApp4.setOnLongClickListener(this)
        binding.homeApp5.setOnLongClickListener(this)
        binding.homeApp6.setOnLongClickListener(this)
        binding.homeApp7.setOnLongClickListener(this)
        binding.homeApp8.setOnLongClickListener(this)
    }

    private fun setHomeAlignment(horizontalGravity: Int = prefs.homeAlignment) {
        val verticalGravity = if (prefs.homeBottomAlignment) Gravity.BOTTOM else Gravity.CENTER_VERTICAL
        binding.homeAppsLayout.gravity = horizontalGravity or verticalGravity
        binding.dateTimeLayout.gravity = horizontalGravity
        binding.homeApp1.gravity = horizontalGravity
        binding.homeApp2.gravity = horizontalGravity
        binding.homeApp3.gravity = horizontalGravity
        binding.homeApp4.gravity = horizontalGravity
        binding.homeApp5.gravity = horizontalGravity
        binding.homeApp6.gravity = horizontalGravity
        binding.homeApp7.gravity = horizontalGravity
        binding.homeApp8.gravity = horizontalGravity
    }

    private fun populateDateTime() {
        binding.dateTimeLayout.isVisible = prefs.dateTimeVisibility != Constants.DateTime.OFF
        binding.clock.isVisible = Constants.DateTime.isTimeVisible(prefs.dateTimeVisibility)
        binding.date.isVisible = Constants.DateTime.isDateVisible(prefs.dateTimeVisibility)

//        var dateText = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date())
        val dateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        var dateText = dateFormat.format(Date())

        if (!prefs.showStatusBar) {
            val battery = (requireContext().getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (battery > 0)
                dateText = getString(R.string.day_battery, dateText, battery)
        }
        binding.date.text = dateText.replace(".,", ",")
        populateClockStyle()
        populateWeather()
    }

    private fun populateClockStyle() {
        val binary = prefs.clockBinary && Constants.DateTime.isTimeVisible(prefs.dateTimeVisibility)
        binding.binaryClock.isVisible = binary
        // the small digital time under the dots is optional
        binding.clock.isVisible = Constants.DateTime.isTimeVisible(prefs.dateTimeVisibility) && (!binary || prefs.binaryShowDigital)
        binding.binaryClock.invalidate()
        // with the dots on top, the digital time becomes a small caption like on a watch face
        binding.clock.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_PX,
            if (binary) 22 * resources.displayMetrics.scaledDensity else resources.getDimension(R.dimen.time_size)
        )
    }

    private val locationPermission =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && _binding != null) populateWeather()
        }

    private fun showTemperature(temp: String) {
        binding.weather.text = " · $temp°"
        binding.weather.isVisible = true
    }

    private fun populateWeather() {
        val ctx = requireContext()
        WeatherClient.cached(ctx)?.let { showTemperature(it) }
        if (!WeatherClient.hasPermission(ctx)) {
            // ask once; a refusal is respected and the temperature simply stays hidden
            val asked = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
            if (!asked.getBoolean("asked", false)) {
                asked.edit().putBoolean("asked", true).apply()
                locationPermission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            return
        }
        WeatherClient.refresh(ctx) { temp ->
            if (_binding != null && temp != null) showTemperature(temp)
        }
    }

    // The first tap asks which weather app to use; after that it opens it. Long press to choose another one.
    private fun openWeatherApp() {
        if (prefs.weatherAppPackage.isBlank()) {
            showAppList(Constants.FLAG_SET_WEATHER_APP)
            return
        }
        launchApp("Weather", prefs.weatherAppPackage, prefs.weatherAppClassName, prefs.weatherAppUser)
    }

    private fun populateHomeScreen(appCountUpdated: Boolean) {
        populateHomeApps(appCountUpdated)
        applyWorkContext()
        populateOnCall()
        populateAgora()
        applyQuietHours()
        populateNextEvent()
    }

    private fun isQuietHours(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (prefs.quietHours) {
            1 -> hour >= 22 || hour < 7
            2 -> hour >= 23 || hour < 6
            else -> false
        }
    }

    // At night the clock, date and apps soften; nothing else changes.
    private fun applyQuietHours() {
        val a = if (isQuietHours()) 0.5f else 1f
        listOf(binding.binaryClock, binding.clock, binding.dateRow, binding.nextEvent, binding.homeAppsLayout)
            .forEach { it.animate().alpha(a).setDuration(250).start() }
    }

    // The next event today from the calendar, only when you turned it on and allowed calendar access.
    private fun populateNextEvent() {
        val ctx = requireContext()
        val tv = binding.nextEvent
        val allowed = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CALENDAR) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!prefs.showNextEvent || !allowed) {
            tv.visibility = View.GONE
            return
        }
        kotlin.concurrent.thread(name = "next-event") {
            val text = try {
                val now = System.currentTimeMillis()
                val end = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59)
                }.timeInMillis
                val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .appendPath(now.toString()).appendPath(end.toString()).build()
                ctx.contentResolver.query(
                    uri,
                    arrayOf(
                        android.provider.CalendarContract.Instances.TITLE,
                        android.provider.CalendarContract.Instances.BEGIN,
                        android.provider.CalendarContract.Instances.ALL_DAY,
                    ),
                    null, null, android.provider.CalendarContract.Instances.BEGIN + " ASC"
                )?.use { c ->
                    var found: String? = null
                    while (found == null && c.moveToNext()) {
                        if (c.getInt(2) == 1) continue
                        val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(c.getLong(1)))
                        found = "$time  $title"
                    }
                    found
                }
            } catch (e: Exception) {
                null
            }
            activity?.runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.nextEvent.text = text
                binding.nextEvent.visibility = if (text == null) View.GONE else View.VISIBLE
            }
        }
    }

    private fun populateHomeApps(appCountUpdated: Boolean) {
        if (appCountUpdated) hideHomeApps()
        populateDateTime()

        val homeAppsNum = prefs.homeAppsNum
        if (homeAppsNum == 0) return

        binding.homeApp1.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp1, prefs.appName1, prefs.appPackage1, prefs.appUser1, prefs.isShortcut1, prefs.shortcutId1)) {
            prefs.appName1 = ""
            prefs.appPackage1 = ""
        }
        if (homeAppsNum == 1) return

        binding.homeApp2.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp2, prefs.appName2, prefs.appPackage2, prefs.appUser2, prefs.isShortcut2, prefs.shortcutId2)) {
            prefs.appName2 = ""
            prefs.appPackage2 = ""
        }
        if (homeAppsNum == 2) return

        binding.homeApp3.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp3, prefs.appName3, prefs.appPackage3, prefs.appUser3, prefs.isShortcut3, prefs.shortcutId3)) {
            prefs.appName3 = ""
            prefs.appPackage3 = ""
        }
        if (homeAppsNum == 3) return

        binding.homeApp4.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp4, prefs.appName4, prefs.appPackage4, prefs.appUser4, prefs.isShortcut4, prefs.shortcutId4)) {
            prefs.appName4 = ""
            prefs.appPackage4 = ""
        }
        if (homeAppsNum == 4) return

        binding.homeApp5.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp5, prefs.appName5, prefs.appPackage5, prefs.appUser5, prefs.isShortcut5, prefs.shortcutId5)) {
            prefs.appName5 = ""
            prefs.appPackage5 = ""
        }
        if (homeAppsNum == 5) return

        binding.homeApp6.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp6, prefs.appName6, prefs.appPackage6, prefs.appUser6, prefs.isShortcut6, prefs.shortcutId6)) {
            prefs.appName6 = ""
            prefs.appPackage6 = ""
        }
        if (homeAppsNum == 6) return

        binding.homeApp7.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp7, prefs.appName7, prefs.appPackage7, prefs.appUser7, prefs.isShortcut7, prefs.shortcutId7)) {
            prefs.appName7 = ""
            prefs.appPackage7 = ""
        }
        if (homeAppsNum == 7) return

        binding.homeApp8.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp8, prefs.appName8, prefs.appPackage8, prefs.appUser8, prefs.isShortcut8, prefs.shortcutId8)) {
            prefs.appName8 = ""
            prefs.appPackage8 = ""
        }
    }

    private fun setHomeAppText(
        textView: TextView,
        appName: String,
        packageName: String,
        userString: String,
        isShortcut: Boolean,
        shortcutId: String?,
    ): Boolean {
        // Get user handle for the app/shortcut
        val userHandle = getUserHandleFromString(requireContext(), userString)
        if (app.olauncher.helper.isProfileQuiet(requireContext(), userHandle)) {
            textView.text = ""
            return false
        }

        // If it's a shortcut, verify it still exists
        if (isShortcut) {
            val launcherApps = requireContext().getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

            // Query for the specific shortcut
            val query = LauncherApps.ShortcutQuery().apply {
                setPackage(packageName)
                setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            }

            try {
                val shortcuts = launcherApps.getShortcuts(query, userHandle)
                // Check if our shortcut still exists
                if (shortcuts?.any { it.id == shortcutId } == true) {
                    textView.text = homeLabel(appName, userHandle)
                    return true
                }
                textView.text = ""
                return false
            } catch (e: Exception) {
                e.printStackTrace()
                textView.text = ""
                return false
            }
        }

        // Regular app check
        if (isPackageInstalled(requireContext(), packageName, userString)) {
            textView.text = homeLabel(appName, userHandle)
            return true
        }
        textView.text = ""
        return false
    }

    private fun isWorkTime(): Boolean {
        val (start, end) = when (prefs.workHoursPreset) {
            1 -> 8 to 17
            2 -> 9 to 18
            3 -> 10 to 19
            else -> return false
        }
        val now = java.util.Calendar.getInstance()
        val day = now.get(java.util.Calendar.DAY_OF_WEEK)
        if (day == java.util.Calendar.SATURDAY || day == java.util.Calendar.SUNDAY) return false
        return now.get(java.util.Calendar.HOUR_OF_DAY) in start until end
    }

    // Only the view changes: during work hours the home lists the work profile apps, outside them the personal ones.
    // Nothing is paused or switched off, and the other apps stay one swipe away in the drawer.
    private fun applyWorkContext() {
        if (onCallActive() || prefs.workHoursPreset == 0) return
        val me = android.os.Process.myUserHandle()
        val slots = listOf(
            binding.homeApp1 to prefs.appUser1, binding.homeApp2 to prefs.appUser2,
            binding.homeApp3 to prefs.appUser3, binding.homeApp4 to prefs.appUser4,
            binding.homeApp5 to prefs.appUser5, binding.homeApp6 to prefs.appUser6,
            binding.homeApp7 to prefs.appUser7, binding.homeApp8 to prefs.appUser8,
        ).filter { it.first.isVisible && it.first.text.isNotEmpty() }
        val workTime = isWorkTime()
        val keep = slots.filter { (getUserHandleFromString(requireContext(), it.second) != me) == workTime }
        // never leave the home empty: if nothing matches, show everything
        if (keep.isEmpty()) return
        slots.filter { it !in keep }.forEach { it.first.visibility = View.GONE }
    }

    // The "Now" card: what to read next, from the user's own manga server. Hidden while on call or during work hours.
    private fun populateAgora() {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val show = !onCallActive() && !(prefs.workHoursPreset != 0 && isWorkTime()) && !isQuietHours() && prefs.mangaLikelyAt(hour)
        if (!show) {
            binding.agoraCard.visibility = View.GONE
            binding.homeAppsLayout.setPadding(binding.homeAppsLayout.paddingLeft, binding.homeAppsLayout.paddingTop, binding.homeAppsLayout.paddingRight, 48.dpToPx())
            return
        }
        val ctx = requireContext()
        AgoraClient.cached(ctx)?.let { paintAgora(it) }
        AgoraClient.refresh(ctx) { result ->
            if (_binding != null && result != null) paintAgora(result)
        }
    }

    private fun paintAgora(result: AgoraClient.Result) {
        val item = result.items.firstOrNull()
        if (item == null) {
            binding.agoraCard.visibility = View.GONE
            return
        }
        binding.agoraLabel.setText(if (result.mode == "continue") R.string.agora_continue else R.string.agora_next)
        binding.agoraTitle.text = item.title
        val where = if (item.total > 0) getString(R.string.agora_chapter_page, item.chapter, item.page, item.total)
        else getString(R.string.agora_chapter, item.chapter)
        binding.agoraSub.text = where + "  ·  " + getString(R.string.agora_unread, item.unread)
        binding.agoraProgress.progress = if (item.total > 0) item.page * 100 / item.total else 0
        binding.agoraProgress.visibility = if (item.total > 0) View.VISIBLE else View.GONE
        binding.agoraCard.visibility = View.VISIBLE
        // make room so the list of home apps never runs under the card
        binding.homeAppsLayout.setPadding(binding.homeAppsLayout.paddingLeft, binding.homeAppsLayout.paddingTop, binding.homeAppsLayout.paddingRight, 200.dpToPx())
    }

    private fun openMangasApp() = app.olauncher.helper.Browsers.openManga(requireContext(), prefs)

    // On call only makes sense while the work profile is running
    private fun onCallActive() = prefs.onCallOn && app.olauncher.helper.hasActiveWorkProfile(requireContext())

    private fun populateOnCall() {
        val available = app.olauncher.helper.hasActiveWorkProfile(requireContext())
        binding.onCallToggle.isVisible = available
        val on = prefs.onCallOn && available
        binding.onCallToggle.text = getString(if (on) R.string.on_call_active else R.string.on_call)
        binding.onCallToggle.alpha = if (on) 1f else 0.45f
        binding.onCallLayout.isVisible = on
        binding.homeAppsLayout.isVisible = !on
        if (!on) return

        val ctx = requireContext()
        binding.onCallLayout.removeAllViews()
        binding.onCallLayout.gravity = prefs.homeAlignment or Gravity.CENTER_VERTICAL
        val vertical = resources.getDimensionPixelSize(R.dimen.home_app_padding_vertical)
        val entries = prefs.onCallApps.map { it.split("\t") }.filter { it.size >= 4 }.sortedBy { it[0].lowercase() }
        if (entries.isEmpty()) {
            binding.onCallLayout.addView(TextView(ctx).apply {
                androidx.core.widget.TextViewCompat.setTextAppearance(this, R.style.TextSmall)
                setText(R.string.on_call_empty)
                gravity = prefs.homeAlignment
                setOnClickListener { showAppList(Constants.FLAG_SET_ON_CALL_APPS, false, false) }
            })
            return
        }
        for ((label, pkg, activity, user) in entries) {
            binding.onCallLayout.addView(TextView(ctx).apply {
                androidx.core.widget.TextViewCompat.setTextAppearance(this, R.style.TextLarge)
                text = homeLabel(label, getUserHandleFromString(ctx, user))
                gravity = prefs.homeAlignment
                setPadding(0, vertical, 0, vertical)
                setOnClickListener { launchApp(label, pkg, activity.ifEmpty { null }, user) }
            })
        }
    }

    // Home apps that live in another profile get a small accent "Work" suffix
    private fun homeLabel(appName: String, user: android.os.UserHandle): CharSequence {
        if (user == android.os.Process.myUserHandle()) return appName
        val tag = " " + getString(R.string.work_tag)
        return android.text.SpannableString(appName + tag).apply {
            val start = appName.length
            setSpan(android.text.style.RelativeSizeSpan(0.5f), start, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(resources.getColor(R.color.colorAccent, null)), start, length, 0)
        }
    }

    private fun hideHomeApps() {
        binding.homeApp1.visibility = View.GONE
        binding.homeApp2.visibility = View.GONE
        binding.homeApp3.visibility = View.GONE
        binding.homeApp4.visibility = View.GONE
        binding.homeApp5.visibility = View.GONE
        binding.homeApp6.visibility = View.GONE
        binding.homeApp7.visibility = View.GONE
        binding.homeApp8.visibility = View.GONE
    }

    private fun launchAppOrShortcut(
        appName: String,
        packageName: String,
        activityClassName: String?,
        shortcutId: String?,
        isShortcut: Boolean,
        userString: String,
        fallback: (() -> Unit)? = null,
    ) {
        if (appName.isEmpty()) {
            showLongPressToast()
            return
        }
        if (isShortcut && !shortcutId.isNullOrEmpty()) {
            launchShortcut(
                packageName = packageName,
                shortcutId = shortcutId,
                shortcutLabel = appName,
                userString = userString
            )
        } else if (packageName.isNotEmpty()) {
            launchApp(
                appName = appName,
                packageName = packageName,
                activityClassName = activityClassName,
                userString = userString
            )
        } else {
            fallback?.invoke()
        }
    }

    private fun launchShortcut(shortcutId: String, packageName: String, shortcutLabel: String, userString: String) {
        viewModel.selectedApp(
            AppModel.PinnedShortcut(
                shortcutId = shortcutId,
                appLabel = shortcutLabel,
                user = getUserHandleFromString(requireContext(), userString),
                key = null,
                appPackage = packageName,
                isNew = false,
            ),
            Constants.FLAG_LAUNCH_APP
        )
    }

    private fun launchApp(appName: String, packageName: String, activityClassName: String?, userString: String) {
        viewModel.selectedApp(
            AppModel.App(
                appLabel = appName,
                key = null,
                appPackage = packageName,
                activityClassName = activityClassName,
                isNew = false,
                user = getUserHandleFromString(requireContext(), userString)
            ),
            Constants.FLAG_LAUNCH_APP
        )
    }

    private fun homeAppClicked(location: Int) {
        launchAppOrShortcut(
            appName = prefs.getAppName(location),
            packageName = prefs.getAppPackage(location),
            activityClassName = prefs.getAppActivityClassName(location),
            shortcutId = prefs.getShortcutId(location),
            isShortcut = prefs.getIsShortcut(location),
            userString = prefs.getAppUser(location)
        )
    }

    private fun openSwipeRightApp() {
        if (!prefs.swipeRightEnabled) return
        launchAppOrShortcut(
            appName = prefs.appNameSwipeRight,
            packageName = prefs.appPackageSwipeRight,
            activityClassName = prefs.appActivityClassNameRight,
            shortcutId = prefs.shortcutIdSwipeRight,
            isShortcut = prefs.isShortcutSwipeRight,
            userString = prefs.appUserSwipeRight,
            fallback = { openDialerApp(requireContext()) }
        )
    }

    private fun showAppList(flag: Int, rename: Boolean = false, includeHiddenApps: Boolean = false) {
        viewModel.getAppList(includeHiddenApps)
        try {
            findNavController().navigate(
                R.id.action_mainFragment_to_appListFragment,
                bundleOf(
                    Constants.Key.FLAG to flag,
                    Constants.Key.RENAME to rename
                )
            )
        } catch (e: Exception) {
            findNavController().navigate(
                R.id.appListFragment,
                bundleOf(
                    Constants.Key.FLAG to flag,
                    Constants.Key.RENAME to rename
                )
            )
            e.printStackTrace()
        }
    }


    private fun showStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.show(WindowInsets.Type.statusBars())
        else
            @Suppress("DEPRECATION", "InlinedApi")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            }
    }

    private fun hideStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.hide(WindowInsets.Type.statusBars())
        else {
            @Suppress("DEPRECATION")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE or View.SYSTEM_UI_FLAG_FULLSCREEN
            }
        }
    }


    private fun showLongPressToast() = requireContext().showToast(getString(R.string.long_press_to_select_app))

    private fun textOnClick(view: View) = onClick(view)

    private fun textOnLongClick(view: View) = onLongClick(view)

    private fun getSwipeGestureListener(context: Context): View.OnTouchListener {
        return object : OnSwipeTouchListener(context) {
            override fun onSwipeLeft() {
                super.onSwipeLeft()
                showAppList(Constants.FLAG_LAUNCH_APP)
            }

            override fun onSwipeRight() {
                super.onSwipeRight()
                openSwipeRightApp()
            }

            override fun onSwipeUp() {
                super.onSwipeUp()
                showAppList(Constants.FLAG_SEARCH)
            }

            override fun onSwipeDown() {
                super.onSwipeDown()
                expandNotificationDrawer(requireContext())
            }

            override fun onLongClick() {
                super.onLongClick()
                try {
                    findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                    viewModel.firstOpen(false)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            override fun onDoubleClick() {
                super.onDoubleClick()
                if (!prefs.lockModeOn) return
                if (isAccessServiceEnabled(requireContext()))
                    binding.lock.performClick()
                else {
                    // the lock action runs through the accessibility service, which only the user can enable
                    requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }

            override fun onClick() {
                super.onClick()
                viewModel.checkForMessages.call()
            }
        }
    }

    private fun getViewSwipeTouchListener(context: Context, view: View): View.OnTouchListener {
        return object : ViewSwipeTouchListener(context, view) {
            override fun onSwipeLeft() {
                super.onSwipeLeft()
                showAppList(Constants.FLAG_LAUNCH_APP)
            }

            override fun onSwipeRight() {
                super.onSwipeRight()
                openSwipeRightApp()
            }

            override fun onSwipeUp() {
                super.onSwipeUp()
                showAppList(Constants.FLAG_SEARCH)
            }

            override fun onSwipeDown() {
                super.onSwipeDown()
                expandNotificationDrawer(requireContext())
            }

            override fun onLongClick(view: View) {
                super.onLongClick(view)
                textOnLongClick(view)
            }

            override fun onClick(view: View) {
                super.onClick(view)
                textOnClick(view)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}