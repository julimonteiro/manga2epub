package app.olauncher.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.text.Spannable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Recycler
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentAppDrawerBinding
import app.olauncher.helper.AppIcons
import app.olauncher.helper.Browsers
import app.olauncher.helper.Calc
import app.olauncher.helper.deletePinnedShortcut
import app.olauncher.helper.hideKeyboard
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import app.olauncher.helper.isSystemApp
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.showKeyboard
import app.olauncher.helper.showToast
import app.olauncher.helper.uninstall

class AppDrawerFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var adapter: AppDrawerAdapter
    private lateinit var linearLayoutManager: LinearLayoutManager
    private var searchTextView: TextView? = null
    private var cachedIsCjkKeyboard: Boolean? = null

    private var flag = Constants.FLAG_LAUNCH_APP
    private var canRename = false
    private var currentAppList: List<AppModel>? = null
    private var currentPrivateSpaceApps: List<AppModel>? = null
    private var currentPrivateSpaceLocked: Boolean = true
    private var currentPrivateSpaceAvailable: Boolean = false

    private val viewModel: MainViewModel by activityViewModels()
    private var _binding: FragmentAppDrawerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAppDrawerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        arguments?.let {
            flag = it.getInt(Constants.Key.FLAG, Constants.FLAG_LAUNCH_APP)
            canRename = it.getBoolean(Constants.Key.RENAME, false)
        }

        initViews()
        initSearch()
        initAdapter()
        initObservers()
        initClickListeners()
    }

    private fun initViews() {
        if (flag == Constants.FLAG_SEARCH)
            binding.search.queryHint = getString(R.string.search_hint)
        else if (flag == Constants.FLAG_HIDDEN_APPS)
            binding.search.queryHint = getString(R.string.hidden_apps)
        else if (flag == Constants.FLAG_SET_ON_CALL_APPS)
            binding.search.queryHint = getString(R.string.on_call_pick_hint)
        else if (flag in Constants.FLAG_SET_HOME_APP_1..Constants.FLAG_SET_CALENDAR_APP || flag == Constants.FLAG_SET_WEATHER_APP)
            binding.search.queryHint = getString(R.string.select_an_app)
        try {
            // SearchView paints an underline on its plate; the pill background replaces it
            binding.search.findViewById<View>(androidx.appcompat.R.id.search_plate)?.background = null
            binding.search.findViewById<View>(androidx.appcompat.R.id.search_edit_frame)?.background = null
            binding.search.findViewById<View>(androidx.appcompat.R.id.submit_area)?.background = null
            searchTextView = binding.search.findViewById(R.id.search_src_text)
            searchTextView?.gravity = prefs.appLabelAlignment
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun initSearch() {
        binding.search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                if (flag == Constants.FLAG_SEARCH && adapter.itemCount == 0) onWebRow(query.orEmpty())
                else adapter.launchFirstInList()
                return true
            }

            override fun onQueryTextChange(newText: String): Boolean {
                try {
                    adapter.allowAutoLaunch = !isSearchComposing()
                    adapter.filter.filter(newText)
                    updateWebRow(newText)
                    binding.appRename.visibility =
                        if (canRename && newText.isNotBlank()) View.VISIBLE else View.GONE
                    return true
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                return false
            }
        })
    }

    private fun updateWebRow(query: String) {
        if (flag != Constants.FLAG_SEARCH) return
        binding.webSearchRow.visibility = if (query.isBlank()) View.GONE else View.VISIBLE
        val calc = Calc.format(query)
        binding.playSearchRow.visibility = if (query.isBlank() || calc != null || query.trim().startsWith("!")) View.GONE else View.VISIBLE
        binding.playSearchRow.text = getString(R.string.play_search_for, query.trim())
        binding.webSearchRow.text = when {
            calc != null -> "= $calc"
            Browsers.isMangaShortcut(query) -> getString(R.string.shortcut_manga)
            else -> getString(R.string.web_search_for, query.trim())
        }
    }

    // the row under the search box: copies a calculator result, opens the manga app, or searches the web
    private fun onWebRow(query: String) {
        val ctx = requireContext()
        val calc = Calc.format(query)
        when {
            calc != null -> {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("result", calc))
                ctx.showToast(getString(R.string.copied_result))
            }
            Browsers.isPlayShortcut(query) -> {
                if (Browsers.searchPlayStore(ctx, prefs, query)) findNavController().popBackStack(R.id.mainFragment, false)
            }
            Browsers.isMangaShortcut(query) -> {
                Browsers.openManga(ctx, prefs)
                findNavController().popBackStack(R.id.mainFragment, false)
            }
            else -> searchWeb(query)
        }
    }

    private fun searchWeb(query: String) {
        Browsers.search(requireContext(), prefs, query) {
            if (_binding != null) findNavController().popBackStack(R.id.mainFragment, false)
        }
    }

    private fun isSearchComposing(): Boolean {
        val text = searchTextView?.text
        if (text !is Spannable) return false
        val start = BaseInputConnection.getComposingSpanStart(text)
        val end = BaseInputConnection.getComposingSpanEnd(text)
        if (start !in 0 until end) return false
        return isCjkKeyboard()
    }

    private fun isCjkKeyboard(): Boolean {
        cachedIsCjkKeyboard?.let { return it }
        val result = try {
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val subtype = imm.currentInputMethodSubtype
            val language = when {
                subtype == null -> ""
                subtype.languageTag.isNotEmpty() -> subtype.languageTag // e.g. "zh-CN", "ja-JP", "en-US"
                else -> subtype.locale // deprecated fallback, e.g. "zh_CN"
            }
            language.startsWith("zh") || language.startsWith("ja") || language.startsWith("ko")
        } catch (e: Exception) {
            false
        }
        cachedIsCjkKeyboard = result
        return result
    }

    private fun initAdapter() {
        adapter = AppDrawerAdapter(
            flag,
            prefs.appLabelAlignment,
            appClickListener = { appModel ->
                if (flag == Constants.FLAG_SET_ON_CALL_APPS) {
                    // picker: tapping marks or unmarks an app and the grid stays open
                    if (appModel is AppModel.App) {
                        prefs.toggleOnCallApp(appModel.appLabel, appModel.appPackage, appModel.activityClassName, appModel.user.toString())
                        adapter.notifyDataSetChanged()
                    }
                } else {
                    viewModel.selectedApp(appModel, flag)
                    if (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_HIDDEN_APPS || flag == Constants.FLAG_SEARCH)
                        findNavController().popBackStack(R.id.mainFragment, false)
                    else
                        closeDrawer()
                }
            },
            appInfoListener = {
                openAppInfo(
                    requireContext(),
                    it.user,
                    it.appPackage
                )
                findNavController().popBackStack(R.id.mainFragment, false)
            },
            appDeleteListener = { appModel ->
                when (appModel) {
                    is AppModel.PrivateSpaceHeader -> {}
                    is AppModel.PinnedShortcut ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                            requireContext().deletePinnedShortcut(
                                packageName = appModel.appPackage,
                                shortcutIdToDelete = appModel.shortcutId,
                                user = appModel.user,
                            )
                        }

                    is AppModel.App -> {
                        if (appModel.user != Process.myUserHandle()) {
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else if (requireContext().isSystemApp(appModel.appPackage, appModel.user)) {
                            requireContext().showToast(getString(R.string.system_app_cannot_delete))
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else {
                            requireContext().uninstall(appModel.appPackage)
                        }
                    }
                }
                viewModel.getAppList()
            },
            appHideListener = { appModel, position ->
                if (appModel is AppModel.PinnedShortcut) {
                    requireContext().showToast("Hiding pinned shortcuts is not supported")
                    return@AppDrawerAdapter
                }
                adapter.appFilteredList.removeAt(position)
                adapter.notifyItemRemoved(position)
                adapter.appsList.remove(appModel)

                val newSet = mutableSetOf<String>()
                newSet.addAll(prefs.hiddenApps)
                if (flag == Constants.FLAG_HIDDEN_APPS)
                    newSet.remove(appModel.appPackage + "|" + appModel.user.toString())
                else
                    newSet.add(appModel.appPackage + "|" + appModel.user.toString())

                prefs.hiddenApps = newSet
                if (newSet.isEmpty())
                    closeDrawer()
                if (prefs.firstHide) {
                    binding.search.hideKeyboard()
                    prefs.firstHide = false
                    viewModel.showDialog.postValue(Constants.Dialog.HIDDEN)
                    findNavController().navigate(R.id.action_appListFragment_to_settingsFragment2)
                }
                viewModel.getAppList()
                viewModel.getHiddenApps()
            },
            appRenameListener = { appModel, renameLabel ->
                val identifier = when (appModel) {
                    is AppModel.PinnedShortcut -> appModel.identity
                    is AppModel.App -> appModel.appPackage
                    else -> return@AppDrawerAdapter
                }
                prefs.setAppRenameLabel(identifier, renameLabel)
                viewModel.getAppList()
            },
            privateSpaceToggleListener = {
                viewModel.togglePrivateSpaceLock()
            },
            privateSpaceSettingsListener = {
                viewModel.openPrivateSpaceSettings()
                findNavController().popBackStack(R.id.mainFragment, false)
            }
        )
        adapter.recentKeys = prefs.recentApps
        adapter.isStale = { prefs.isStale(it) }

        val spans = if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) 8 else 4
        adapter.onListChanged = { refreshIndex() }
        linearLayoutManager = object : GridLayoutManager(requireContext(), spans) {
            override fun scrollVerticallyBy(
                dx: Int,
                recycler: Recycler,
                state: RecyclerView.State,
            ): Int {
                val scrollRange = super.scrollVerticallyBy(dx, recycler, state)
                val overScroll = dx - scrollRange
                if (overScroll < -10 && binding.recyclerView.scrollState == RecyclerView.SCROLL_STATE_DRAGGING)
                    checkMessageAndExit()
                return scrollRange
            }
        }

        (linearLayoutManager as GridLayoutManager).spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val item = adapter.currentList.getOrNull(position)
                return if (item == null || item is AppModel.PrivateSpaceHeader || item.appPackage.isEmpty()) spans else 1
            }
        }
        binding.recyclerView.layoutManager = linearLayoutManager
        binding.recyclerView.adapter = adapter
        binding.recyclerView.addOnScrollListener(getRecyclerViewOnScrollListener())
        binding.recyclerView.itemAnimator = null
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.setItemViewCacheSize(24)
        binding.recyclerView.recycledViewPool.setMaxRecycledViews(0, 40)
        if (requireContext().isEinkDisplay())
            binding.recyclerView.overScrollMode = View.OVER_SCROLL_NEVER
        else if (requireContext().isSystemAnimationsDisabled().not())
            binding.recyclerView.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_anim_from_bottom)
    }

    private fun initObservers() {
        viewModel.firstOpen.observe(viewLifecycleOwner) {
        }
        if (flag == Constants.FLAG_HIDDEN_APPS) {
            viewModel.hiddenApps.observe(viewLifecycleOwner) {
                it?.let {
                    adapter.setAppList(it.toMutableList())
                }
            }
        } else {
            viewModel.appList.observe(viewLifecycleOwner) {
                currentAppList = it
                updateCombinedAppList()
            }
            if (flag == Constants.FLAG_LAUNCH_APP) {
                viewModel.privateSpaceAvailable.observe(viewLifecycleOwner) {
                    currentPrivateSpaceAvailable = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceLocked.observe(viewLifecycleOwner) {
                    currentPrivateSpaceLocked = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceApps.observe(viewLifecycleOwner) {
                    currentPrivateSpaceApps = it
                    updateCombinedAppList()
                }
            }
        }
    }

    private fun updateCombinedAppList() {
        val apps = currentAppList ?: return
        val combined = apps.toMutableList()

        if (flag == Constants.FLAG_LAUNCH_APP && currentPrivateSpaceAvailable) {
            combined.add(AppModel.PrivateSpaceHeader(isLocked = currentPrivateSpaceLocked))
            if (!currentPrivateSpaceLocked) {
                currentPrivateSpaceApps?.let { combined.addAll(it) }
            }
        }

        AppIcons.prefetch(requireContext(), combined.filter { it.appPackage.isNotEmpty() }.map { it.appPackage to it.user })
        adapter.setAppList(combined)
        updateProfileTabs()
        adapter.filter.filter(binding.search.query)
    }

    private var indexPositions: Map<Char, Int> = emptyMap()

    private fun initialOf(label: String): Char {
        val c = java.text.Normalizer.normalize(label.trim(), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
        return if (c != null && c in 'A'..'Z') c else '#'
    }

    // The A-Z strip only makes sense for the full, unfiltered grid
    private fun refreshIndex() {
        if (_binding == null) return
        val list = adapter.appFilteredList
        val show = binding.search.query.isNullOrBlank() &&
                (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_SET_ON_CALL_APPS) && list.size > 24
        if (!show) {
            binding.alphabetIndex.visibility = View.GONE
            return
        }
        val positions = LinkedHashMap<Char, Int>()
        list.forEachIndexed { i, app -> if (app.appPackage.isNotEmpty()) positions.getOrPut(initialOf(app.appLabel)) { i } }
        indexPositions = positions
        binding.alphabetIndex.letters = positions.keys.toList()
        binding.alphabetIndex.visibility = View.VISIBLE
        binding.alphabetIndex.onLetter = { c ->
            indexPositions[c]?.let { linearLayoutManager.scrollToPositionWithOffset(it, 0) }
            binding.letterBubble.text = c.toString()
            binding.letterBubble.visibility = View.VISIBLE
            binding.search.hideKeyboard()
        }
        binding.alphabetIndex.onRelease = { binding.letterBubble.visibility = View.GONE }
    }

    private fun updateProfileTabs() {
        // the landscape layout has no tab row, so every view here is optional
        val tabsRow = binding.profileTabs ?: return
        val show = (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_SET_ON_CALL_APPS) && adapter.hasWorkApps()
        tabsRow.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) adapter.profileFilter = 0
        val tabs = listOfNotNull(binding.tabAll, binding.tabPersonal, binding.tabWork)
        tabs.forEachIndexed { i, tab ->
            val on = i == adapter.profileFilter
            tab.setBackgroundResource(if (on) R.drawable.bg_tab_on else R.drawable.bg_tab_off)
            tab.setTextColor(resources.getColor(if (on) R.color.tagText else R.color.white, null))
            tab.setOnClickListener {
                adapter.profileFilter = i
                updateProfileTabs()
                adapter.filter.filter(binding.search.query)
            }
        }
    }

    private fun initClickListeners() {
        binding.webSearchRow.setOnClickListener { onWebRow(binding.search.query.toString()) }
        binding.playSearchRow.setOnClickListener {
            if (Browsers.searchPlayStore(requireContext(), prefs, binding.search.query.toString()))
                findNavController().popBackStack(R.id.mainFragment, false)
        }
        binding.appRename.setOnClickListener {
            val name = binding.search.query.toString().trim()
            if (name.isEmpty()) {
                requireContext().showToast(getString(R.string.type_a_new_app_name_first))
                binding.search.showKeyboard()
                return@setOnClickListener
            }

            when (flag) {
                Constants.FLAG_SET_HOME_APP_1 -> prefs.appName1 = name
                Constants.FLAG_SET_HOME_APP_2 -> prefs.appName2 = name
                Constants.FLAG_SET_HOME_APP_3 -> prefs.appName3 = name
                Constants.FLAG_SET_HOME_APP_4 -> prefs.appName4 = name
                Constants.FLAG_SET_HOME_APP_5 -> prefs.appName5 = name
                Constants.FLAG_SET_HOME_APP_6 -> prefs.appName6 = name
                Constants.FLAG_SET_HOME_APP_7 -> prefs.appName7 = name
                Constants.FLAG_SET_HOME_APP_8 -> prefs.appName8 = name
            }
            closeDrawer()
        }
    }

    private fun getRecyclerViewOnScrollListener(): RecyclerView.OnScrollListener {
        return object : RecyclerView.OnScrollListener() {

            var onTop = false

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                when (newState) {

                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        onTop = !recyclerView.canScrollVertically(-1)
                        if (onTop)
                            binding.search.hideKeyboard()
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (!recyclerView.canScrollVertically(1))
                            binding.search.hideKeyboard()
                        else if (!recyclerView.canScrollVertically(-1))
                            if (!onTop && isRemoving.not())
                                binding.search.showKeyboard(prefs.autoShowKeyboard)
                    }
                }
            }
        }
    }

    private fun checkMessageAndExit() {
        if (!closeDrawer()) return
        if (flag == Constants.FLAG_LAUNCH_APP)
            viewModel.checkForMessages.call()
    }

    // Pops only the drawer. A plain popBackStack() from a late overscroll frame could pop the
    // home screen too, leaving a drawer that auto-launch and back can't close (#766)
    private fun closeDrawer() = findNavController().popBackStack(R.id.appListFragment, true)

    override fun onStart() {
        super.onStart()
        cachedIsCjkKeyboard = null
        binding.search.showKeyboard(prefs.autoShowKeyboard || flag == Constants.FLAG_SEARCH)
    }

    override fun onStop() {
        binding.search.hideKeyboard()
        super.onStop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchTextView = null
        _binding = null
    }
}
