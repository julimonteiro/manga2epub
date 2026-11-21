package app.olauncher.ui

import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import android.widget.Filter
import android.widget.Filterable
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.AdapterAppDrawerBinding
import app.olauncher.databinding.AdapterPrivateSpaceHeaderBinding
import app.olauncher.helper.AppIcons
import app.olauncher.helper.appLabelMatches
import app.olauncher.helper.isPrivateSpaceProfile

class AppDrawerAdapter(
    private var flag: Int,
    private val appLabelGravity: Int,
    private val appClickListener: (AppModel) -> Unit,
    private val appInfoListener: (AppModel) -> Unit,
    private val appDeleteListener: (AppModel) -> Unit,
    private val appHideListener: (AppModel, Int) -> Unit,
    private val appRenameListener: (AppModel, String) -> Unit,
    private val privateSpaceToggleListener: () -> Unit = {},
    private val privateSpaceSettingsListener: () -> Unit = {},
) : ListAdapter<AppModel, RecyclerView.ViewHolder>(DIFF_CALLBACK), Filterable {

    companion object {
        const val VIEW_TYPE_APP = 0
        const val VIEW_TYPE_PRIVATE_HEADER = 1

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AppModel>() {
            override fun areItemsTheSame(oldItem: AppModel, newItem: AppModel): Boolean = when {
                oldItem is AppModel.App && newItem is AppModel.App ->
                    oldItem.appPackage == newItem.appPackage && oldItem.user == newItem.user

                oldItem is AppModel.PinnedShortcut && newItem is AppModel.PinnedShortcut ->
                    oldItem.identity == newItem.identity

                oldItem is AppModel.PrivateSpaceHeader && newItem is AppModel.PrivateSpaceHeader -> true

                else -> false
            }

            override fun areContentsTheSame(oldItem: AppModel, newItem: AppModel): Boolean =
                oldItem == newItem
        }
    }

    private var autoLaunch = true
    private var isBangSearch = false
    private var autoLaunchedQuery: String? = null
    var allowAutoLaunch = true
    var onListChanged: (() -> Unit)? = null
    private val appFilter = createAppFilter()
    private val myUserHandle = android.os.Process.myUserHandle()

    // "package<TAB>user" of the apps opened last, newest first; shown on the empty search screen
    var recentKeys: List<String> = emptyList()

    // apps not opened for a long time fade in the plain drawer (not while searching)
    var isStale: (String) -> Boolean = { false }

    // 0 = all apps, 1 = personal profile, 2 = work profile
    var profileFilter = 0
    var lastQuery: CharSequence? = null
    private val privateProfiles = HashMap<UserHandle, Boolean>()

    private fun isWorkApp(app: AppModel, context: Context? = null): Boolean {
        if (app.appPackage.isEmpty() || app.user == myUserHandle) return false
        val ctx = context ?: return true
        return !privateProfiles.getOrPut(app.user) { isPrivateSpaceProfile(ctx, app.user) }
    }

    fun hasWorkApps(): Boolean = appsList.any { it.appPackage.isNotEmpty() && it.user != myUserHandle && it !is AppModel.PrivateSpaceHeader }

    var appsList: MutableList<AppModel> = mutableListOf()
    var appFilteredList: MutableList<AppModel> = mutableListOf()

    override fun getItemViewType(position: Int): Int {
        return when (appFilteredList.getOrNull(position)) {
            is AppModel.PrivateSpaceHeader -> VIEW_TYPE_PRIVATE_HEADER
            else -> VIEW_TYPE_APP
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            VIEW_TYPE_PRIVATE_HEADER -> PrivateSpaceHeaderViewHolder(
                AdapterPrivateSpaceHeaderBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )

            else -> ViewHolder(
                AdapterAppDrawerBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        try {
            if (appFilteredList.isEmpty() || position == RecyclerView.NO_POSITION) return
            val appModel = appFilteredList[holder.bindingAdapterPosition]
            when (holder) {
                is PrivateSpaceHeaderViewHolder -> {
                    holder.bind(
                        appLabelGravity,
                        privateSpaceToggleListener,
                        privateSpaceSettingsListener,
                    )
                }

                is ViewHolder -> holder.bind(
                    flag,
                    appLabelGravity,
                    myUserHandle,
                    appModel,
                    appClickListener,
                    appDeleteListener,
                    appInfoListener,
                    appHideListener,
                    appRenameListener
                )
            }
            if (holder is ViewHolder) {
                val stale = flag == Constants.FLAG_LAUNCH_APP && lastQuery.isNullOrBlank() &&
                        appModel.appPackage.isNotEmpty() && isStale(appModel.appPackage)
                holder.itemView.alpha = if (stale) 0.45f else 1f
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun getFilter(): Filter = this.appFilter

    private fun createAppFilter(): Filter {
        return object : Filter() {
            override fun performFiltering(charSearch: CharSequence?): FilterResults {
                isBangSearch = charSearch?.startsWith("!") ?: false
                autoLaunch = allowAutoLaunch && (charSearch?.startsWith(" ")?.not() ?: true)

                lastQuery = charSearch
                if (flag == Constants.FLAG_SEARCH && charSearch.isNullOrBlank()) {
                    // the search screen starts with the apps you opened last; the rest appears as you type
                    val recents = recentKeys.mapNotNull { entry ->
                        val parts = entry.split("\t")
                        appsList.firstOrNull { it is AppModel.App && it.appPackage == parts[0] && it.user.toString() == parts.getOrNull(1) }
                    }.toMutableList()
                    return FilterResults().apply { values = recents }
                }
                val byProfile = when (profileFilter) {
                    1 -> appsList.filter { it.appPackage.isEmpty() || it.user == myUserHandle }
                    2 -> appsList.filter { it !is AppModel.PrivateSpaceHeader && (it.appPackage.isEmpty() || it.user != myUserHandle) }
                    else -> appsList
                }
                val appFilteredList = (if (charSearch.isNullOrBlank()) byProfile
                else byProfile.filter { app ->
                    app !is AppModel.PrivateSpaceHeader && appLabelMatches(app.appLabel, charSearch)
                }).toMutableList()

                val filterResults = FilterResults()
                filterResults.values = appFilteredList
                return filterResults
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                results?.values?.let {
                    val items = it as MutableList<AppModel>
                    appFilteredList = items
                    submitList(appFilteredList) {
                        autoLaunch(constraint?.toString())
                        onListChanged?.invoke()
                    }
                }
            }
        }
    }

    private fun autoLaunch(query: String?) {
        // App list refreshes re-run the current query, so launch only once until it changes
        if (query == autoLaunchedQuery) return
        autoLaunchedQuery = null
        try {
            if (itemCount == 1
                && autoLaunch
                && isBangSearch.not()
                && flag == Constants.FLAG_LAUNCH_APP
                && appFilteredList.isNotEmpty()
                && appFilteredList[0] !is AppModel.PrivateSpaceHeader
                // Skip the empty bottom-padding item, left alone when the app list is empty
                && appFilteredList[0].appPackage.isNotEmpty()
            ) {
                autoLaunchedQuery = query
                appClickListener(appFilteredList[0])
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun setAppList(appsList: MutableList<AppModel>) {
        // Add empty app for bottom padding in recyclerview and assign to list
        appsList.add(
            AppModel.App(
                appLabel = "",
                key = null,
                appPackage = "",
                activityClassName = "",
                isNew = false,
                user = android.os.Process.myUserHandle()
            )
        )
        this.appsList = appsList
        this.appFilteredList = appsList
        submitList(appsList)
    }

    fun launchFirstInList() {
        val first = appFilteredList.firstOrNull { it !is AppModel.PrivateSpaceHeader && it.appPackage.isNotEmpty() }
        if (first != null) appClickListener(first)
    }

    class PrivateSpaceHeaderViewHolder(private val binding: AdapterPrivateSpaceHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(
            appLabelGravity: Int,
            toggleListener: () -> Unit,
            settingsListener: () -> Unit,
        ) = with(binding) {
            privateSpaceTitle.gravity = appLabelGravity
            privateSpaceTitle.setOnClickListener { toggleListener() }
            privateSpaceTitle.setOnLongClickListener {
                settingsListener()
                true
            }
        }
    }

    class ViewHolder(private val binding: AdapterAppDrawerBinding) :
        RecyclerView.ViewHolder(binding.root) {
        private val defaultTextColors = binding.appTitle.textColors

        fun bind(
            flag: Int,
            appLabelGravity: Int,
            myUserHandle: UserHandle,
            appModel: AppModel,
            clickListener: (AppModel) -> Unit,
            appDeleteListener: (AppModel) -> Unit,
            appInfoListener: (AppModel) -> Unit,
            appHideListener: (AppModel, Int) -> Unit,
            appRenameListener: (AppModel, String) -> Unit,
        ) = with(binding) {
            val ctx = root.context
            val empty = appModel.appPackage.isEmpty()
            val density = ctx.resources.displayMetrics.density

            // the trailing empty item is only bottom padding for the grid
            root.minimumHeight = if (empty) (96 * density).toInt() else 0
            appIcon.isVisible = !empty
            appTitle.isVisible = !empty
            root.isClickable = !empty
            root.isLongClickable = !empty
            if (empty) return@with

            appTitle.text = buildString {
                append(appModel.appLabel)
                if (appModel.isNew) append(" ✦")
            }
            AppIcons.loadInto(appIcon, appModel.appPackage, appModel.user)

            // apps of another profile (work, private) get an accent label next to the system badge on the icon
            val otherProfile = appModel.user != myUserHandle
            if (otherProfile) appTitle.setTextColor(ctx.getColor(R.color.colorAccent))
            else appTitle.setTextColor(defaultTextColors)

            // in the on-call picker, marked apps stay bright and the others fade
            val picked = flag != Constants.FLAG_SET_ON_CALL_APPS ||
                    Prefs(ctx).isOnCallApp(appModel.appPackage, appModel.user.toString())
            appIcon.alpha = if (picked) 1f else 0.35f
            appTitle.alpha = if (picked) 1f else 0.5f

            root.setOnClickListener { clickListener(appModel) }
            root.setOnLongClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                showMenu(it, flag, appModel, appDeleteListener, appInfoListener, appHideListener, appRenameListener)
                true
            }
        }

        // One UI style popup: the app's own shortcuts first (selfie, new chat...), then the launcher actions
        private fun showMenu(
            anchor: View,
            flag: Int,
            appModel: AppModel,
            appDeleteListener: (AppModel) -> Unit,
            appInfoListener: (AppModel) -> Unit,
            appHideListener: (AppModel, Int) -> Unit,
            appRenameListener: (AppModel, String) -> Unit,
        ) {
            val ctx = anchor.context
            val density = ctx.resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()

            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(ctx.getColor(R.color.surfaceHigh))
                    cornerRadius = dp(24).toFloat()
                }
                setPadding(0, dp(8), 0, dp(8))
            }
            val popup = PopupWindow(box, dp(240), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                isOutsideTouchable = true
                elevation = dp(16).toFloat()
            }

            fun row(label: CharSequence, color: Int = ctx.getColor(R.color.white), action: () -> Unit) {
                box.addView(TextView(ctx).apply {
                    text = label
                    textSize = 16f
                    setTextColor(color)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(22), dp(13), dp(22), dp(13))
                    val outValue = android.util.TypedValue()
                    ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                    setBackgroundResource(outValue.resourceId)
                    setOnClickListener {
                        popup.dismiss()
                        action()
                    }
                })
            }

            fun divider() {
                box.addView(View(ctx).apply { setBackgroundColor(ctx.getColor(R.color.surface)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(6)
                        bottomMargin = dp(6)
                        marginStart = dp(16)
                        marginEnd = dp(16)
                    })
            }

            // shortcuts published by the app itself (only readable because this is the home app)
            val shortcuts = try {
                val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                val query = LauncherApps.ShortcutQuery().apply {
                    setPackage(appModel.appPackage)
                    setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
                }
                launcherApps.getShortcuts(query, appModel.user).orEmpty().filter { it.isEnabled }.take(4).map { launcherApps to it }
            } catch (e: Exception) {
                emptyList()
            }
            shortcuts.forEach { (launcherApps, info) ->
                row(info.shortLabel ?: info.id, ctx.getColor(R.color.colorAccent)) {
                    try {
                        launcherApps.startShortcut(info, null, null)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            if (shortcuts.isNotEmpty()) divider()

            val isShortcut = appModel is AppModel.PinnedShortcut
            if (flag != Constants.FLAG_HIDDEN_APPS)
                row(ctx.getString(R.string.rename)) { askRename(ctx, appModel, appRenameListener) }
            if (!isShortcut)
                row(ctx.getString(if (flag == Constants.FLAG_HIDDEN_APPS) R.string.adapter_show else R.string.adapter_hide)) {
                    appHideListener(appModel, bindingAdapterPosition)
                }
            row(ctx.getString(R.string.info)) { appInfoListener(appModel) }
            row(ctx.getString(if (isShortcut) R.string.remove else R.string.delete)) { appDeleteListener(appModel) }

            popup.showAsDropDown(anchor, (anchor.width - dp(240)) / 2, -anchor.height / 3)
        }

        private fun askRename(ctx: Context, appModel: AppModel, appRenameListener: (AppModel, String) -> Unit) {
            val input = EditText(ctx).apply {
                setText(appModel.appLabel)
                setSelectAllOnFocus(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                filters = arrayOf(InputFilter.LengthFilter(30))
                setSingleLine()
            }
            AlertDialog.Builder(ctx, R.style.OlAlertDialog)
                .setTitle(R.string.rename)
                .setView(input)
                .setPositiveButton(R.string.rename) { _, _ ->
                    val label = input.text.toString().trim()
                    appRenameListener(
                        appModel,
                        if (label.isNotBlank()) label else getAppName(ctx, appModel.appPackage, appModel.user)
                    )
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }

        private fun getAppName(context: Context, appPackage: String, user: UserHandle): String {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            return try {
                val activityList = launcherApps.getActivityList(appPackage, user)
                if (activityList.isNotEmpty()) {
                    activityList.first().label.toString()
                } else {
                    val packageManager = context.packageManager
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(appPackage, 0)
                    ).toString()
                }
            } catch (_: Exception) {
                ""
            }
        }
    }
}
