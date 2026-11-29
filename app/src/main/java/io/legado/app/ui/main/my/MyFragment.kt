package io.legado.app.ui.main.my

import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.content.res.XmlResourceParser
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.SearchView
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import io.legado.app.R
import io.legado.app.BuildConfig
import io.legado.app.base.BaseFragment
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.FragmentMyConfigBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.update.UpdateManager
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.prefs.EditTextPreference
import io.legado.app.lib.prefs.NameListPreference
import io.legado.app.lib.prefs.SwitchPreference
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.applyUiBodyTypeface
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.service.WebService
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.about.ReadRecordActivity
import io.legado.app.ui.book.bookmark.AllBookmarkActivity
import io.legado.app.ui.book.cache.CacheManageActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.book.toc.rule.TxtTocRuleActivity
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.config.NavigationBarManageActivity
import io.legado.app.ui.config.ThemeManageActivity
import io.legado.app.ui.dict.rule.DictRuleActivity
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.ui.rss.source.manage.RssSourceActivity
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyMainBottomBarPadding
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import org.xmlpull.v1.XmlPullParser

class MyFragment() : BaseFragment(R.layout.fragment_my_config), MainFragmentInterface {

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentMyConfigBinding::bind)
    private val settingsSearchView by lazy(LazyThreadSafetyMode.NONE) {
        binding.root.findViewById<SearchView>(R.id.search_view)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        setSupportToolbar(binding.titleBar.toolbar)
        val fragmentTag = "prefFragment"
        var preferenceFragment = childFragmentManager.findFragmentByTag(fragmentTag)
        if (preferenceFragment == null) preferenceFragment = MyPreferenceFragment()
        childFragmentManager.beginTransaction()
            .replace(R.id.pre_fragment, preferenceFragment, fragmentTag).commit()
        initSearchView()
        applySearchBarStyle()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu) {
        menuInflater.inflate(R.menu.main_my, menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_help -> showHelp("appHelp")
        }
    }

    private fun initSearchView() {
        settingsSearchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                applySearchQuery(query)
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                applySearchQuery(newText)
                return true
            }
        })
        settingsSearchView.setOnCloseListener {
            applySearchQuery("")
            false
        }
    }

    private fun applySearchQuery(query: String?) {
        (childFragmentManager.findFragmentByTag("prefFragment") as? MyPreferenceFragment)
            ?.filterMainPreferences(query)
    }

    private fun applySearchBarStyle() {
        settingsSearchView.applyUiBodyTypeface(requireContext())
        val isNight = io.legado.app.help.config.AppConfig.isNightTheme
        val searchSurfaceColor = UiCorner.surfaceColor(
            if (isNight) Color.rgb(52, 52, 56) else Color.rgb(120, 120, 128)
        )
        val strokeColor = ColorUtils.adjustAlpha(primaryTextColor, if (isNight) 0.10f else 0.08f)
        settingsSearchView.background = GradientDrawable().apply {
            cornerRadius = UiCorner.searchRadius(18f)
            setColor(searchSurfaceColor)
            setStroke(1.dpToPx(), strokeColor)
        }
    }

    /**
     * 配置
     */
    class MyPreferenceFragment : PreferenceFragment(),
        SharedPreferences.OnSharedPreferenceChangeListener {

        private data class SubSearchItem(
            val ownerKey: String,
            val title: String,
            val summary: String,
            val key: String,
            val ownerConfigTag: String? = null,
        ) {
            val searchText: String = listOf(title, summary, key).joinToString(" ").lowercase()
        }

        private data class SubSearchSource(
            val ownerKey: String,
            val xmlRes: Int,
            val ownerConfigTag: String
        )

        private val subSearchSources = listOf(
            SubSearchSource("theme_setting", R.xml.pref_config_theme, ConfigTag.THEME_CONFIG),
            SubSearchSource("theme_setting", R.xml.pref_config_welcome, ConfigTag.WELCOME_CONFIG),
            SubSearchSource(
                "theme_setting",
                R.xml.pref_config_discovery_subscription,
                ConfigTag.DISCOVERY_SUBSCRIPTION_CONFIG
            ),
            SubSearchSource("theme_setting", R.xml.pref_config_discovery, ConfigTag.DISCOVERY_CONFIG),
            SubSearchSource("theme_setting", R.xml.pref_config_subscription, ConfigTag.SUBSCRIPTION_CONFIG),
            SubSearchSource("web_dav_setting", R.xml.pref_config_backup, ConfigTag.BACKUP_CONFIG),
            SubSearchSource("coverConfig", R.xml.pref_config_cover, ConfigTag.COVER_CONFIG),
            SubSearchSource("ai_setting", R.xml.pref_config_ai, ConfigTag.AI_CONFIG),
            SubSearchSource("setting", R.xml.pref_config_other, ConfigTag.OTHER_CONFIG),
            SubSearchSource("setting", R.xml.pref_config_read, ConfigTag.READ_CONFIG),
            SubSearchSource("setting", R.xml.pref_config_aloud, ConfigTag.ALOUD_CONFIG),
            SubSearchSource("fallback_setting", R.xml.pref_config_fallback, ConfigTag.FALLBACK_CONFIG)
        )

        private val subSearchItems by lazy(LazyThreadSafetyMode.NONE) { buildSubSearchItems() }
        private val visibleSubSearchItems = hashMapOf<String, SubSearchItem>()
        private var activeSearchKeyword: String = ""
        private val originalSummaries = hashMapOf<String, CharSequence?>()
        private var subSearchGroups = emptyList<androidx.preference.PreferenceCategory>()
        private var subSearchResultPreferences = emptyList<Pair<PreferenceGroup, Preference>>()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            putPrefBoolean(PreferKey.webService, WebService.isRun)
            addPreferencesFromResource(R.xml.pref_main)
            findPreference<SwitchPreference>("webService")?.onLongClick {
                if (!WebService.isRun) {
                    return@onLongClick false
                }
                context?.selector(arrayListOf("复制地址", "浏览器打开")) { _, i ->
                    when (i) {
                        0 -> context?.sendToClip(it.summary.toString())
                        1 -> context?.openUrl(it.summary.toString())
                    }
                }
                true
            }
            observeEventSticky<String>(EventBus.WEB_SERVICE) {
                findPreference<SwitchPreference>(PreferKey.webService)?.let {
                    it.isChecked = WebService.isRun
                    it.summary = if (WebService.isRun) {
                        WebService.hostAddress
                    } else {
                        getString(R.string.web_service_desc)
                    }
                }
            }
            findPreference<NameListPreference>(PreferKey.themeMode)?.let {
                it.setOnPreferenceChangeListener { _, value ->
                    val mode = ThemeConfig.ThemeMode.fromPreference(value)
                        ?: return@setOnPreferenceChangeListener false
                    ThemeConfig.switchThemeMode(requireContext(), mode)
                    false
                }
            }
            findPreference<EditTextPreference>(PreferKey.updateAcceleratorCustom)?.isVisible =
                getPrefString(PreferKey.updateAccelerator) == "custom"
            if (BuildConfig.OWN_BUILD) {
                // 自用版启动检测更新被 AppConfig 强制关闭，开关无实际作用，这里直接隐藏。
                findPreference<Preference>(PreferKey.updateCheckOnStart)?.isVisible = false
            }
            updateSettingsEntryVisibility()
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            listView.clipToPadding = false
            listView.applyMainBottomBarPadding()
            listView.setEdgeEffectColor(primaryColor)
        }

        override fun onResume() {
            super.onResume()
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
            updateSettingsEntryVisibility()
        }

        override fun onPause() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
            super.onPause()
        }

        override fun onSharedPreferenceChanged(
            sharedPreferences: SharedPreferences?,
            key: String?
        ) {
            when (key) {
                PreferKey.webService -> {
                    if (requireContext().getPrefBoolean("webService")) {
                        WebService.start(requireContext())
                    } else {
                        WebService.stop(requireContext())
                    }
                }

                PreferKey.updateAccelerator -> {
                    findPreference<EditTextPreference>(PreferKey.updateAcceleratorCustom)
                        ?.isVisible = sharedPreferences?.getString(key, "none") == "custom"
                }

                PreferKey.updateCheckOnStart -> {
                    if (AppConfig.updateCheckOnStart) {
                        val ctx = requireContext()
                        Coroutine.async {
                            UpdateManager.checkUpdate(ctx, showUpToDate = true, showError = true)
                        }
                    }
                }

                PreferKey.showRssPageInSettings -> updateSettingsEntryVisibility()
            }
        }

        fun filterMainPreferences(query: String?) {
            val keyword = query?.trim().orEmpty().lowercase()
            activeSearchKeyword = keyword
            visibleSubSearchItems.clear()
            val root = preferenceScreen ?: return
            removeSubSearchGroup(root)
            if (keyword.isBlank()) {
                restoreMainSummaries(root)
                resetVisibility(root)
                return
            }
            filterMainGroup(root, keyword)
            showSubSearchResults(root, keyword)
        }

        private fun filterMainGroup(group: PreferenceGroup, keyword: String): Boolean {
            var anyVisible = false
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index)
                val visible = when (preference) {
                    is PreferenceGroup -> filterMainGroup(preference, keyword) || matchesMainPreference(preference, keyword)
                    else -> matchesMainPreference(preference, keyword)
                }
                val allowed = (preference.key != KEY_RSS_PAGE
                    || AppConfig.showRssPageInSettings)
                    && !isOwnHiddenKey(preference.key)
                preference.isVisible = visible && allowed
                anyVisible = anyVisible || preference.isVisible
            }
            group.isVisible = anyVisible || group == preferenceScreen
            return anyVisible
        }

        private fun resetVisibility(group: PreferenceGroup) {
            group.isVisible = true
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index)
                preference.isVisible = !isOwnHiddenKey(preference.key)
                    && (preference.key != KEY_RSS_PAGE
                        || AppConfig.showRssPageInSettings)
                if (preference is PreferenceGroup) {
                    resetVisibility(preference)
                }
            }
        }

        /** 自用版（OWN_BUILD）启动检测更新被强制关闭，对应开关一律隐藏，避免展示无效开关。 */
        private fun isOwnHiddenKey(key: String?): Boolean =
            BuildConfig.OWN_BUILD && key == PreferKey.updateCheckOnStart

        private fun updateSettingsEntryVisibility() {
            if (activeSearchKeyword.isBlank()) {
                findPreference<Preference>(KEY_RSS_PAGE)?.isVisible =
                    AppConfig.showRssPageInSettings
            } else {
                filterMainPreferences(activeSearchKeyword)
            }
        }

        private fun matchesMainPreference(preference: Preference, keyword: String): Boolean {
            val key = preference.key.orEmpty()
            val titleText = preference.title?.toString().orEmpty().lowercase()
            val summaryText = preference.summary?.toString().orEmpty().lowercase()
            val keyText = key.lowercase()
            updateSearchSummary(preference)
            return titleText.contains(keyword)
                || summaryText.contains(keyword)
                || keyText.contains(keyword)
        }

        private fun buildSubSearchItems(): List<SubSearchItem> {
            return subSearchSources.flatMap { (ownerKey, xmlRes, ownerConfigTag) ->
                buildPreferenceXmlSearchItems(ownerKey, xmlRes, ownerConfigTag)
            }
        }

        private fun buildPreferenceXmlSearchItems(
            ownerKey: String,
            xmlRes: Int,
            ownerConfigTag: String
        ): List<SubSearchItem> {
            val items = ArrayList<SubSearchItem>()
            val parser: XmlResourceParser = resources.getXml(xmlRes)
            try {
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        val title = collectPreferenceAttr(parser, "title").orEmpty()
                        val key = collectPreferenceAttr(parser, "key").orEmpty()
                        if (title.isNotBlank() && key.isNotBlank()) {
                            items.add(
                                SubSearchItem(
                                    ownerKey = ownerKey,
                                    title = title,
                                    summary = collectPreferenceAttr(parser, "summary").orEmpty(),
                                    key = key.removePrefix("search_jump_"),
                                    ownerConfigTag = ownerConfigTag
                                )
                            )
                        }
                    }
                    eventType = parser.next()
                }
            } finally {
                parser.close()
            }
            return items
        }

        private fun updateSearchSummary(preference: Preference) {
            val key = preference.key ?: return
            if (!originalSummaries.containsKey(key)) {
                originalSummaries[key] = preference.summary
            }
            preference.summary = originalSummaries[key]
        }

        private fun showSubSearchResults(root: PreferenceGroup, keyword: String) {
            val matchedItems = subSearchItems
                .filter { it.searchText.contains(keyword) }
                .distinctBy { "${it.ownerConfigTag}:${it.key}:${it.title}" }
            if (matchedItems.isEmpty()) {
                return
            }
            matchedItems.mapTo(hashSetOf()) { it.ownerKey }.forEach { ownerKey ->
                findPreference<Preference>(ownerKey)?.isVisible = false
            }
            val groups = ArrayList<androidx.preference.PreferenceCategory>()
            val resultPreferences = ArrayList<Pair<PreferenceGroup, Preference>>()
            var resultIndex = 0
            matchedItems
                .groupBy { it.ownerGroupTitle(root) }
                .forEach { (groupTitle, items) ->
                    val group = findRootGroupByTitle(root, groupTitle) ?: run {
                        io.legado.app.lib.prefs.PreferenceCategory(requireContext()).apply {
                            key = "$SUB_SEARCH_GROUP_KEY:${groups.size}"
                            title = groupTitle
                            order = Int.MIN_VALUE + groups.size
                            isIconSpaceReserved = false
                        }.also {
                            groups.add(it)
                            root.addPreference(it)
                        }
                    }
                    group.isVisible = true
                    items.forEach { item ->
                        val resultKey = "$SUB_SEARCH_ITEM_KEY_PREFIX$resultIndex"
                        visibleSubSearchItems[resultKey] = item
                        val resultPreference =
                            io.legado.app.lib.prefs.Preference(requireContext()).apply {
                                key = resultKey
                                title = item.ownerTitle()
                                summary = item.title
                                order = resultIndex
                                isIconSpaceReserved = false
                            }
                        group.addPreference(resultPreference)
                        resultPreferences.add(group to resultPreference)
                        resultIndex++
                    }
                }
            subSearchGroups = groups
            subSearchResultPreferences = resultPreferences
        }

        private fun removeSubSearchGroup(root: PreferenceGroup) {
            subSearchResultPreferences.forEach { (group, preference) ->
                group.removePreference(preference)
            }
            subSearchGroups.forEach { root.removePreference(it) }
            var index = 0
            while (true) {
                val group = root.findPreference<Preference>("$SUB_SEARCH_GROUP_KEY:$index")
                    ?: break
                root.removePreference(group)
                index++
            }
            subSearchGroups = emptyList()
            subSearchResultPreferences = emptyList()
        }

        private fun SubSearchItem.ownerTitle(): String {
            return findPreference<Preference>(ownerKey)?.title?.toString().orEmpty()
        }

        private fun SubSearchItem.ownerGroupTitle(root: PreferenceGroup): String {
            return findParentGroupTitle(root, ownerKey).orEmpty()
                .ifBlank { "二级搜索结果" }
        }

        private fun findParentGroupTitle(group: PreferenceGroup, targetKey: String): String? {
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index)
                if (preference.key == targetKey) {
                    return if (group == preferenceScreen) null else group.title?.toString()
                }
                if (preference is PreferenceGroup) {
                    val title = findParentGroupTitle(preference, targetKey)
                    if (title != null) return title
                }
            }
            return null
        }

        private fun findRootGroupByTitle(
            root: PreferenceGroup,
            title: String
        ): PreferenceGroup? {
            for (index in 0 until root.preferenceCount) {
                val preference = root.getPreference(index)
                if (preference is PreferenceGroup && preference.title?.toString() == title) {
                    return preference
                }
            }
            return null
        }

        private fun restoreMainSummaries(group: PreferenceGroup) {
            for (index in 0 until group.preferenceCount) {
                val preference = group.getPreference(index)
                preference.key?.let { key ->
                    if (originalSummaries.containsKey(key)) {
                        preference.summary = originalSummaries[key]
                    }
                }
                if (preference is PreferenceGroup) {
                    restoreMainSummaries(preference)
                }
            }
        }

        private fun collectPreferenceAttr(parser: XmlResourceParser, attrName: String): String? {
            val namespace = "http://schemas.android.com/apk/res/android"
            val attrValue = parser.getAttributeValue(namespace, attrName)?.trim().orEmpty()
            if (attrValue.isBlank()) return null
            val attrRes = parser.getAttributeResourceValue(namespace, attrName, 0)
            return if (attrRes != 0) {
                runCatching { getString(attrRes) }.getOrNull()?.trim().orEmpty().takeIf { it.isNotBlank() }
            } else {
                attrValue.removePrefix("@").takeIf { it.isNotBlank() }
            }
        }

        override fun onPreferenceTreeClick(preference: Preference): Boolean {
            visibleSubSearchItems[preference.key.orEmpty()]?.let { item ->
                item.ownerConfigTag?.let { configTag ->
                    startActivity<ConfigActivity> {
                        putExtra("configTag", configTag)
                        putExtra("targetKey", item.key)
                    }
                    return true
                }
            }
            when (preference.key) {
                "bookSourceManage" -> startActivity<BookSourceActivity>()
                "rssSourceManage" -> startActivity<RssSourceActivity>()
                KEY_RSS_PAGE -> {
                    (requireActivity() as MainActivity).openRssPageFromSettings()
                    return true
                }
                "replaceManage" -> startActivity<ReplaceRuleActivity>()
                "bgmSettingsEntry" -> startActivity<io.legado.app.ui.book.read.config.BgmSettingsActivity>()
                "dictRuleManage" -> startActivity<DictRuleActivity>()
                "txtTocRuleManage" -> startActivity<TxtTocRuleActivity>()
                "bookmark" -> startActivity<AllBookmarkActivity>()
                "setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.OTHER_CONFIG)
                }
                "fallback_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.FALLBACK_CONFIG)
                }

                "web_dav_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.BACKUP_CONFIG)
                }

                "cacheManage" -> startActivity<CacheManageActivity>()

                "theme_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.THEME_CONFIG)
                }

                "theme_manage" -> startActivity<ThemeManageActivity>()

                "navigation_bar_manage" -> startActivity<NavigationBarManageActivity>()

                "coverConfig" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.COVER_CONFIG)
                }

                "ai_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.AI_CONFIG)
                }

                "updateCheckNow" -> {
                    val ctx = requireContext()
                    Coroutine.async {
                        UpdateManager.checkUpdate(ctx, showUpToDate = true, showError = true)
                    }
                    return true
                }

                "fileManage" -> startActivity<FileManageActivity>()
                "readRecord" -> startActivity<ReadRecordActivity>()
                "about" -> startActivity<AboutActivity>()
                else -> Unit
            }
            return super.onPreferenceTreeClick(preference)
        }


    }

    companion object {
        private const val SUB_SEARCH_GROUP_KEY = "subSearchResults"
        private const val SUB_SEARCH_ITEM_KEY_PREFIX = "subSearchResult:"
        private const val KEY_RSS_PAGE = "rssPageManage"
    }
}
