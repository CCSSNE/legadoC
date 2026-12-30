package io.legado.app.help.config

import android.content.SharedPreferences
import android.os.Build
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.LogModule
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.help.AppFreezeMonitor
import io.legado.app.help.DispatchersMonitor
import io.legado.app.plugin.AiBuiltinDefaults
import io.legado.app.utils.GSON
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.isNightMode
import io.legado.app.utils.LogUtils
import io.legado.app.utils.parseIpsFromString
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefLong
import io.legado.app.utils.putPrefString
import io.legado.app.utils.putPrefStringSet
import io.legado.app.utils.removePref
import io.legado.app.utils.sysConfiguration
import io.legado.app.utils.toastOnUi
import io.legado.app.ui.main.ai.AiChatSession
import io.legado.app.ui.main.ai.AiModelConfig
import io.legado.app.ui.main.ai.AiProviderConfig
import splitties.init.appCtx
import java.math.BigDecimal
import java.net.InetAddress
import java.net.URI

@Suppress("MemberVisibilityCanBePrivate", "ConstPropertyName")
object AppConfig : SharedPreferences.OnSharedPreferenceChangeListener {

    const val DEFAULT_BLUETOOTH_READ_ALOUD_SKIP_INTERVAL = 400

    /** 评论打开方式取值 */
    object ReviewOpenMode {
        const val NETWORK = "network"
        const val SNAPSHOT_FIRST = "snapshot_first"
        const val SNAPSHOT_ONLY = "snapshot_only"
    }
    const val EPUB_PARSE_MODE_NEW = 0
    const val EPUB_PARSE_MODE_CLASSIC = 1

    const val DEFAULT_AI_PROVIDER_NAME = "opencode-zen"
    const val DEFAULT_AI_PROVIDER_BASE_URL = "https://opencode.ai/zen/v1"
    const val DEFAULT_AI_PROVIDER_API_KEY = "public"
    const val DEFAULT_AI_MODEL_ID = "big-pickle"

    //出厂第二供应商：本机 local-core 落地后端，只管连线（地址/钥匙/多模态开关），
    //名下不挂默认模型（模型只当参数，用户在“添加模型”里自己加）；当前选择不动，仍是默认供应商。
    const val LOCAL_CORE_PROVIDER_ID = "builtin-llm-localcore"
    const val LOCAL_CORE_PROVIDER_NAME = "local-core"
    const val LOCAL_CORE_PROVIDER_BASE_URL = "http://127.0.0.1:11434/v1"
    const val LOCAL_CORE_PROVIDER_API_KEY = "test"

    val isCronet = appCtx.getPrefBoolean(PreferKey.cronet)
    var useAntiAlias = appCtx.getPrefBoolean(PreferKey.antiAlias)
    var useHighRefreshRate = appCtx.getPrefBoolean(PreferKey.highBrush, true)
    var userAgent: String = getPrefUserAgent()
    var customHosts = appCtx.getPrefString(PreferKey.customHosts)
    var editTheme = appCtx.getPrefInt(PreferKey.editTheme, 0)
    var editThemeDark = appCtx.getPrefInt(PreferKey.editThemeDark, 0)
    var editTemeAuto = appCtx.getPrefBoolean(PreferKey.editTemeAuto)
    var isEInkMode = appCtx.getPrefString(PreferKey.themeMode) == "3"
        private set
    var clickActionTL = appCtx.getPrefInt(PreferKey.clickActionTL, 2)
    var clickActionTC = appCtx.getPrefInt(PreferKey.clickActionTC, 14)
    var clickActionTR = appCtx.getPrefInt(PreferKey.clickActionTR, 1)
    var clickActionML = appCtx.getPrefInt(PreferKey.clickActionML, 2)
    var clickActionMC = appCtx.getPrefInt(PreferKey.clickActionMC, 0)
    var clickActionMR = appCtx.getPrefInt(PreferKey.clickActionMR, 1)
    var clickActionBL = appCtx.getPrefInt(PreferKey.clickActionBL, 2)
    var clickActionBC = appCtx.getPrefInt(PreferKey.clickActionBC, 0)
    var clickActionBR = appCtx.getPrefInt(PreferKey.clickActionBR, 1)
    var themeMode = appCtx.getPrefString(PreferKey.themeMode, "0")
        private set
    var useDefaultCover = appCtx.getPrefBoolean(PreferKey.useDefaultCover, false)
    var loadCoverHighQuality = appCtx.getPrefBoolean(PreferKey.loadCoverHighQuality, false)
    var optimizeRender = CanvasRecorderFactory.isSupport
            && appCtx.getPrefBoolean(PreferKey.optimizeRender, false)
    var logShownModules = readLogShownModules()
        private set

    /** 是否开启了任意调试模块：监控器、EventBus 日志等重型诊断以此为准 */
    val debugLogEnabled: Boolean
        get() = logShownModules.isNotEmpty()
    var editFontScale = appCtx.getPrefInt(PreferKey.editFontScale, 16)
    var editNonPrintable = appCtx.getPrefInt(PreferKey.editNonPrintable, 0)
    var editAutoWrap = appCtx.getPrefBoolean(PreferKey.editAutoWrap, true)
    var editAutoComplete = appCtx.getPrefBoolean(PreferKey.editAutoComplete, true)
    var showBoardLine = appCtx.getPrefInt(PreferKey.showBoardLine, 1)
    var adaptSpecialStyle = appCtx.getPrefBoolean(PreferKey.adaptSpecialStyle, true)

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            PreferKey.editFontScale -> editFontScale = appCtx.getPrefInt(PreferKey.editFontScale, 16)
            PreferKey.editNonPrintable -> editNonPrintable = appCtx.getPrefInt(PreferKey.editNonPrintable, 0)
            PreferKey.editAutoWrap -> editAutoWrap = appCtx.getPrefBoolean(PreferKey.editAutoWrap, true)
            PreferKey.editAutoComplete -> editAutoComplete = appCtx.getPrefBoolean(PreferKey.editAutoComplete, true)
            PreferKey.showBoardLine -> showBoardLine = appCtx.getPrefInt(PreferKey.showBoardLine, 1)
            PreferKey.adaptSpecialStyle -> adaptSpecialStyle = appCtx.getPrefBoolean(PreferKey.adaptSpecialStyle, true)

            PreferKey.themeMode -> {
                updateThemeModeCache(appCtx.getPrefString(PreferKey.themeMode, "0") ?: "0")
            }

            PreferKey.clickActionTL -> clickActionTL =
                appCtx.getPrefInt(PreferKey.clickActionTL, 2)

            PreferKey.clickActionTC -> clickActionTC =
                appCtx.getPrefInt(PreferKey.clickActionTC, 14)

            PreferKey.clickActionTR -> clickActionTR =
                appCtx.getPrefInt(PreferKey.clickActionTR, 1)

            PreferKey.clickActionML -> clickActionML =
                appCtx.getPrefInt(PreferKey.clickActionML, 2)

            PreferKey.clickActionMC -> clickActionMC =
                appCtx.getPrefInt(PreferKey.clickActionMC, 0)

            PreferKey.clickActionMR -> clickActionMR =
                appCtx.getPrefInt(PreferKey.clickActionMR, 1)

            PreferKey.clickActionBL -> clickActionBL =
                appCtx.getPrefInt(PreferKey.clickActionBL, 2)

            PreferKey.clickActionBC -> clickActionBC =
                appCtx.getPrefInt(PreferKey.clickActionBC, 0)

            PreferKey.clickActionBR -> clickActionBR =
                appCtx.getPrefInt(PreferKey.clickActionBR, 1)

            PreferKey.readBodyToLh -> ReadBookConfig.readBodyToLh =
                appCtx.getPrefBoolean(PreferKey.readBodyToLh, true)

            PreferKey.useZhLayout -> ReadBookConfig.useZhLayout =
                appCtx.getPrefBoolean(PreferKey.useZhLayout)

            PreferKey.userAgent -> userAgent = getPrefUserAgent()

            PreferKey.customHosts -> {
                customHosts = appCtx.getPrefString(PreferKey.customHosts)
                _hostMap = null
                _addressCache = null
            }

            PreferKey.editTheme -> editTheme = appCtx.getPrefInt(PreferKey.editTheme, 0)

            PreferKey.editThemeDark -> editThemeDark = appCtx.getPrefInt(PreferKey.editThemeDark, 0)

            PreferKey.editTemeAuto -> editTemeAuto = appCtx.getPrefBoolean(PreferKey.editTemeAuto)

            PreferKey.antiAlias -> useAntiAlias = appCtx.getPrefBoolean(PreferKey.antiAlias)

            PreferKey.highBrush -> {
                useHighRefreshRate = appCtx.getPrefBoolean(PreferKey.highBrush, true)
            }

            PreferKey.useDefaultCover -> useDefaultCover =
                appCtx.getPrefBoolean(PreferKey.useDefaultCover, false)

            PreferKey.loadCoverHighQuality -> loadCoverHighQuality =
                appCtx.getPrefBoolean(PreferKey.loadCoverHighQuality, false)

            PreferKey.optimizeRender -> optimizeRender = CanvasRecorderFactory.isSupport
                    && appCtx.getPrefBoolean(PreferKey.optimizeRender, false)

            PreferKey.logShownModules -> {
                logShownModules = readLogShownModules()
                LogUtils.upLevel()
                LogUtils.logDeviceInfo()
                AppFreezeMonitor.init(appCtx)
                DispatchersMonitor.init()
            }

        }
    }

    /**
     * 普通日志中要显示的模块名集合。
     * 勾选模块即是显示并详细记录该模块日志；全部模块均可勾选，
     * 未配置时默认全部关闭，普通日志为空，避免被开发向调试日志刷屏。
     */
    private fun readLogShownModules(): Set<String> {
        val stored = appCtx.getPrefStringSet(PreferKey.logShownModules) ?: return emptySet()
        return stored.filterTo(mutableSetOf()) { it in LogModule.selectableNames }
    }

    //dns配置
    private var _hostMap: Map<String, Any?>? = null
    val hostMap: Map<String, Any?>
        get() = _hostMap ?: run {
            val cache = GSON.fromJsonObject<Map<String, Any?>>(customHosts).getOrNull() ?: emptyMap()
            _hostMap = cache
            cache
        }
    private var _addressCache: Map<String, List<InetAddress>>? = null
    val addressCache: Map<String, List<InetAddress>>
        get() = _addressCache ?: run {
            val cache = hostMap.mapNotNull { (host, ipValue) ->
                val addresses = when (ipValue) {
                    is String -> ipValue.parseIpsFromString()
                    is List<*> -> ipValue.parseIpsFromList()
                    else -> null
                }
                addresses?.let { host to it }
            }.toMap()
            _addressCache = cache
            cache
        }
    private fun List<*>.parseIpsFromList(): List<InetAddress> =
        mapNotNull { element ->
            (element as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?.runCatching { InetAddress.getByName(this) }
                ?.getOrNull()
        }

    val isNightTheme: Boolean
        get() = when (themeMode) {
            "1" -> false
            "2" -> true
            "3" -> false
            else -> sysConfiguration.isNightMode
        }

    internal fun updateThemeModeCache(mode: String) {
        themeMode = mode
        isEInkMode = mode == "3"
    }
    var showBookname: Int
        get() = appCtx.getPrefInt(PreferKey.showBooknameLayout, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.showBooknameLayout, value)
        }
    var bookshelfMargin: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfMargin, 12)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfMargin, value)
        }

    var showUnread: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showUnread, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showUnread, value)
        }

    var showLastUpdateTime: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showLastUpdateTime, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showLastUpdateTime, value)
        }

    val showLocalBookIcon: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showLocalBookIcon, false)

    var showWaitUpCount: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showWaitUpCount, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showWaitUpCount, value)
        }

    var readBrightness: Int
        get() = if (isNightTheme) {
            appCtx.getPrefInt(PreferKey.nightBrightness, 100)
        } else {
            appCtx.getPrefInt(PreferKey.brightness, 100)
        }
        set(value) {
            if (isNightTheme) {
                appCtx.putPrefInt(PreferKey.nightBrightness, value)
            } else {
                appCtx.putPrefInt(PreferKey.brightness, value)
            }
        }

    val textSelectAble: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.textSelectAble, true)

    val isTransparentStatusBar: Boolean
        get() = true

    val isMainTransparentStatusBar: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mainTransparentStatusBar, false)

    val immNavigationBar: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.immNavigationBar, true)

    val screenOrientation: String?
        get() = appCtx.getPrefString(PreferKey.screenOrientation)

    var bookGroupStyle: Int
        get() = appCtx.getPrefInt(PreferKey.bookGroupStyle, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookGroupStyle, value)
        }

    var bookshelfLayout: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfLayout, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfLayout, value)
        }

    var saveTabPosition: Int
        get() = appCtx.getPrefInt(PreferKey.saveTabPosition, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.saveTabPosition, value)
        }

    var bookExportFileName: String?
        get() = appCtx.getPrefString(PreferKey.bookExportFileName)
        set(value) {
            appCtx.putPrefString(PreferKey.bookExportFileName, value)
        }

    // 保存 自定义导出章节模式 文件名js表达式
    var episodeExportFileName: String?
        get() = appCtx.getPrefString(PreferKey.episodeExportFileName, "")
        set(value) {
            appCtx.putPrefString(PreferKey.episodeExportFileName, value)
        }

    var bookImportFileName: String?
        get() = appCtx.getPrefString(PreferKey.bookImportFileName)
        set(value) {
            appCtx.putPrefString(PreferKey.bookImportFileName, value)
        }

    var backupPath: String?
        get() = appCtx.getPrefString(PreferKey.backupPath)
        set(value) {
            if (value.isNullOrEmpty()) {
                appCtx.removePref(PreferKey.backupPath)
            } else {
                appCtx.putPrefString(PreferKey.backupPath, value)
            }
        }

    // 书籍保存位置
    var defaultBookTreeUri: String?
        get() = appCtx.getPrefString(PreferKey.defaultBookTreeUri)
        set(value) {
            if (value.isNullOrEmpty()) {
                appCtx.removePref(PreferKey.defaultBookTreeUri)
            } else {
                appCtx.putPrefString(PreferKey.defaultBookTreeUri, value)
            }
        }

    // 由阅读打开的文件是否自动加入书架: yes 自动导入 / no 不导入直接读 / ask 每次询问
    var fileOpenAutoImport: String
        get() = appCtx.getPrefString(PreferKey.fileOpenAutoImport) ?: "yes"
        set(value) {
            appCtx.putPrefString(PreferKey.fileOpenAutoImport, value)
        }

    val showDiscovery: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showDiscovery, true)

    /** 聚合主页：默认关闭，需在界面设置中手动开启 */
    val showHomepage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showHomepage, false)

    /** 聚合主页中隐藏的集 URL 列表（GSON 序列化的 Set<String>） */
    var homepageSourceHidden: String
        get() = appCtx.getPrefString(PreferKey.homepageSourceHidden, "") ?: ""
        set(value) = appCtx.putPrefString(PreferKey.homepageSourceHidden, value)

    /** 聚合主页布局模式：0 = 混合列表（默认），1 = 分源Tab */
    var homepageLayoutMode: Int
        get() = appCtx.getPrefInt(PreferKey.homepageLayoutMode, 0)
        set(value) = appCtx.putPrefInt(PreferKey.homepageLayoutMode, value)

    /** 分源Tab 模式预加载：0 = 仅当前集（默认），1 = 当前集 + 相邻集 */
    var homepagePreload: Int
        get() = appCtx.getPrefInt(PreferKey.homepagePreload, 0)
        set(value) = appCtx.putPrefInt(PreferKey.homepagePreload, value)

    val modernDiscoveryPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.modernDiscoveryPage, true)

    val modernRssPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.modernRssPage, false)

    val mergeDiscoveryRss: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mergeDiscoveryRss, false)

    var mergedDiscoveryRssTarget: String
        get() = appCtx.getPrefString(PreferKey.mergedDiscoveryRssTarget, "explore") ?: "explore"
        set(value) = appCtx.putPrefString(PreferKey.mergedDiscoveryRssTarget, value)

    var modernDiscoverySourceUrl: String?
        get() = appCtx.getPrefString(PreferKey.modernDiscoverySourceUrl)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.modernDiscoverySourceUrl)
            } else {
                appCtx.putPrefString(PreferKey.modernDiscoverySourceUrl, value)
            }
        }

    var modernDiscoveryLayout: Int
        get() = appCtx.getPrefInt(PreferKey.modernDiscoveryLayout, 2).coerceIn(0, 2)
        set(value) = appCtx.putPrefInt(PreferKey.modernDiscoveryLayout, value.coerceIn(0, 2))

    var modernRssSourceUrl: String?
        get() = appCtx.getPrefString(PreferKey.modernRssSourceUrl)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.modernRssSourceUrl)
            } else {
                appCtx.putPrefString(PreferKey.modernRssSourceUrl, value)
            }
        }

    val showRSS: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showRss, false)

    val showRssPageInSettings: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showRssPageInSettings, true)

    val showReadRecord: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showReadRecord, true)

    var bookshelfHiddenTags: Map<Long, Set<String>>
        get() {
            val rawMap = GSON.fromJsonObject<Map<String, List<String>>>(
                appCtx.getPrefString(PreferKey.bookshelfHiddenTags)
            ).getOrDefault(emptyMap())
            return rawMap.mapNotNull { (key, value) ->
                key.toLongOrNull()?.let { groupId ->
                    groupId to value.map { it.trim() }
                        .filter { it.isNotBlank() }
                        .toSet()
                }
            }.toMap()
        }
        set(value) {
            val normalized = value
                .mapValues { (_, tags) -> tags.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
                .filterValues { it.isNotEmpty() }
                .mapKeys { it.key.toString() }
            if (normalized.isEmpty()) {
                appCtx.removePref(PreferKey.bookshelfHiddenTags)
            } else {
                appCtx.putPrefString(PreferKey.bookshelfHiddenTags, GSON.toJson(normalized))
            }
        }

    var bookshelfGroupTags: Map<Long, List<String>>
        get() {
            val rawMap = GSON.fromJsonObject<Map<String, List<String>>>(
                appCtx.getPrefString(PreferKey.bookshelfGroupTags)
            ).getOrDefault(emptyMap())
            return rawMap.mapNotNull { (key, value) ->
                key.toLongOrNull()?.let { groupId ->
                    groupId to value.map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                }
            }.filter { it.second.isNotEmpty() }.toMap()
        }
        set(value) {
            val normalized = value
                .mapValues { (_, tags) -> tags.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
                .filterValues { it.isNotEmpty() }
                .mapKeys { it.key.toString() }
            if (normalized.isEmpty()) {
                appCtx.removePref(PreferKey.bookshelfGroupTags)
            } else {
                appCtx.putPrefString(PreferKey.bookshelfGroupTags, GSON.toJson(normalized))
            }
        }

    var aiAssistantEnabled: Boolean
        get() = io.legado.app.help.agent.AgentConfig.enabled
        set(value) { io.legado.app.help.agent.AgentConfig.enabled = value }

    var aiProviderList: List<AiProviderConfig>
        get() {
            val providers = readAiProviders()
            syncAiState(providers, readAiModels(providers.map { it.id }.toSet()))
            return providers
        }
        set(value) {
            val providers = normalizeAiProviders(value)
            persistAiProviders(providers)
            val models = normalizeAiModels(
                readAiModelsRaw(),
                providers.map { it.id }.toSet()
            )
            persistAiModels(models)
            syncAiState(providers, models)
        }

    var aiCurrentProviderId: String?
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return appCtx.getPrefString(PreferKey.aiCurrentProviderId)
        }
        set(value) {
            val providers = readAiProviders()
            val providerId = providers.firstOrNull { it.id == value }?.id
            if (providerId.isNullOrBlank()) {
                appCtx.removePref(PreferKey.aiCurrentProviderId)
                appCtx.removePref(PreferKey.aiCurrentModelId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentProviderId, providerId)
            }
            syncAiState(providers, readAiModels(providers.map { it.id }.toSet()))
        }

    val aiCurrentProvider: AiProviderConfig?
        get() = aiProviderList.firstOrNull { it.id == aiCurrentProviderId }

    var aiModelConfigList: List<AiModelConfig>
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return models
        }
        set(value) {
            val providers = readAiProviders()
            val models = normalizeAiModels(value, providers.map { it.id }.toSet())
            persistAiModels(models)
            syncAiState(providers, models)
        }

    var aiCurrentModelId: String?
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return appCtx.getPrefString(PreferKey.aiCurrentModelId)
        }
        set(value) {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            val model = models.firstOrNull { it.id == value }
            if (model == null) {
                appCtx.removePref(PreferKey.aiCurrentModelId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentModelId, model.id)
                appCtx.putPrefString(PreferKey.aiCurrentProviderId, model.providerId)
            }
            syncAiState(providers, models)
        }

    val aiCurrentModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiCurrentModelId }

    var aiChatSessionList: List<AiChatSession>
        get() = io.legado.app.help.agent.AgentHistory.chat
        set(value) { io.legado.app.help.agent.AgentHistory.chat = value }

    var aiCurrentChatSessionId: String?
        get() = io.legado.app.help.agent.AgentHistory.currentChat
        set(value) { io.legado.app.help.agent.AgentHistory.currentChat = value }

    var aiShowToolSummary: Boolean
        get() = io.legado.app.help.agent.AgentConfig.value("ui").getBoolean("showToolSummary")
        set(value) { io.legado.app.help.agent.AgentStore.put("config", "ui", io.legado.app.help.agent.AgentConfig.value("ui").put("showToolSummary", value)) }

    var aiEnterToSend: Boolean
        get() = io.legado.app.help.agent.AgentConfig.value("ui").getBoolean("enterToSend")
        set(value) { io.legado.app.help.agent.AgentStore.put("config", "ui", io.legado.app.help.agent.AgentConfig.value("ui").put("enterToSend", value)) }

    var aiTavilyApiKey: String
        get() = io.legado.app.help.agent.AgentConfig.moduleSettings("web").getString("apiKey")
        set(value) { updateAgentWebSetting("apiKey", value) }

    var aiTavilyBaseUrl: String
        get() = io.legado.app.help.agent.AgentConfig.moduleSettings("web").getString("baseUrl")
        set(value) { updateAgentWebSetting("baseUrl", value) }

    var aiTavilySearchDepth: String
        get() = io.legado.app.help.agent.AgentConfig.moduleSettings("web").getString("searchDepth")
        set(value) { updateAgentWebSetting("searchDepth", value) }

    var aiTavilyTopic: String
        get() = io.legado.app.help.agent.AgentConfig.moduleSettings("web").getString("topic")
        set(value) { updateAgentWebSetting("topic", value) }

    var aiTavilyMaxResults: Int
        get() = io.legado.app.help.agent.AgentConfig.moduleSettings("web").getInt("maxResults")
        set(value) { updateAgentWebSetting("maxResults", value) }

    private fun updateAgentWebSetting(key: String, value: Any) {
        io.legado.app.help.agent.AgentStore.put("module.settings", "web",
            io.legado.app.help.agent.AgentConfig.moduleSettings("web").put(key, value))
    }

    private fun readAiProviders(): List<AiProviderConfig> {
        migrateLegacyAiConfigIfNeeded()
        ensureDefaultAiConfigIfNeeded()
        return normalizeAiProviders(
            GSON.fromJsonArray<AiProviderConfig>(appCtx.getPrefString(PreferKey.aiProviderList))
                .getOrDefault(emptyList())
        )
    }

    private fun readAiModels(validProviderIds: Set<String>): List<AiModelConfig> {
        migrateLegacyAiConfigIfNeeded()
        ensureDefaultAiConfigIfNeeded()
        return normalizeAiModels(readAiModelsRaw(), validProviderIds)
    }

    private fun readAiModelsRaw(): List<AiModelConfig> {
        return GSON.fromJsonArray<AiModelConfig>(appCtx.getPrefString(PreferKey.aiModelConfigList))
            .getOrDefault(emptyList())
    }

    private fun normalizeAiProviders(value: List<AiProviderConfig>): List<AiProviderConfig> {
        return value.mapNotNull { provider ->
            val name = provider.name.trim()
            val id = provider.id.trim()
            if (name.isEmpty() || id.isEmpty()) {
                null
            } else {
                val rawBaseUrl = provider.baseUrl.trim()
                val rawApiKey = provider.apiKey.trim()
                // 兼容 Magpie 网关导出的 key 文件：
                // 格式为 name=external / id=... / key=... / endpoint=https://.../v1 / created=...
                // 用户整份粘贴到 API Key/Base URL 时，取出真正字段，避免多行值导致 401/无法连接。
                val endpointInBase = extractKeyFileField(rawBaseUrl, "endpoint")
                val endpointInKey = extractKeyFileField(rawApiKey, "endpoint")
                val keyInApiKey = extractKeyFileField(rawApiKey, "key") ?: rawApiKey
                val baseUrl = when {
                    endpointInBase != null -> endpointInBase
                    isLoopbackUrl(rawBaseUrl) && endpointInKey != null -> endpointInKey
                    endpointInKey != null && rawBaseUrl.isBlank() -> endpointInKey
                    else -> rawBaseUrl
                }
                provider.copy(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    apiKey = keyInApiKey,
                    headers = provider.headers?.trim().orEmpty()
                )
            }
        }.distinctBy { it.id }
    }

    /** 从 Magpie key 文件整段文本里取指定字段。 */
    private fun extractKeyFileField(raw: String, field: String): String? {
        if (raw.isBlank()) return null
        val prefix = "$field="
        return raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            ?.substringAfter("=")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun isLoopbackUrl(raw: String): Boolean {
        return runCatching {
            val host = java.net.URI(
                if (raw.contains("://")) raw else "http://$raw"
            ).host?.lowercase().orEmpty()
            host == "127.0.0.1" || host == "localhost" || host == "0.0.0.0"
        }.getOrDefault(false)
    }

    private fun normalizeAiModels(
        value: List<AiModelConfig>,
        validProviderIds: Set<String>
    ): List<AiModelConfig> {
        return value.mapNotNull { model ->
            val id = model.id.trim()
            val providerId = model.providerId.trim()
            val modelId = model.modelId.trim()
            if (id.isEmpty() || providerId !in validProviderIds || modelId.isEmpty()) {
                null
            } else {
                model.copy(id = id, providerId = providerId, modelId = modelId)
            }
        }.distinctBy { "${it.providerId}|${it.modelId}" }
    }

    private fun persistAiProviders(providers: List<AiProviderConfig>) {
        if (providers.isEmpty()) {
            appCtx.removePref(PreferKey.aiProviderList)
        } else {
            appCtx.putPrefString(PreferKey.aiProviderList, GSON.toJson(providers))
        }
    }

    private fun persistAiModels(models: List<AiModelConfig>) {
        if (models.isEmpty()) {
            appCtx.removePref(PreferKey.aiModelConfigList)
        } else {
            appCtx.putPrefString(PreferKey.aiModelConfigList, GSON.toJson(models))
        }
    }

    private fun syncAiState(
        providers: List<AiProviderConfig>,
        models: List<AiModelConfig>
    ) {
        val providerId = providers.firstOrNull {
            it.id == appCtx.getPrefString(PreferKey.aiCurrentProviderId)
        }?.id ?: providers.firstOrNull()?.id

        if (providerId.isNullOrBlank()) {
            appCtx.removePref(PreferKey.aiCurrentProviderId)
            appCtx.removePref(PreferKey.aiCurrentModelId)
            return
        }

        if (providerId != appCtx.getPrefString(PreferKey.aiCurrentProviderId)) {
            appCtx.putPrefString(PreferKey.aiCurrentProviderId, providerId)
        }

        val providerModels = models.filter { it.providerId == providerId }
        val currentModelId = providerModels.firstOrNull {
            it.id == appCtx.getPrefString(PreferKey.aiCurrentModelId)
        }?.id ?: providerModels.firstOrNull()?.id

        if (currentModelId.isNullOrBlank()) {
            appCtx.removePref(PreferKey.aiCurrentModelId)
        } else if (currentModelId != appCtx.getPrefString(PreferKey.aiCurrentModelId)) {
            appCtx.putPrefString(PreferKey.aiCurrentModelId, currentModelId)
        }
    }

    private fun migrateLegacyAiConfigIfNeeded() {
        if (!appCtx.getPrefString(PreferKey.aiProviderList).isNullOrBlank()
            || !appCtx.getPrefString(PreferKey.aiModelConfigList).isNullOrBlank()
        ) {
            return
        }
        val legacyBaseUrl = appCtx.getPrefString(PreferKey.aiBaseUrl, "")?.trim().orEmpty()
        val legacyApiKey = appCtx.getPrefString(PreferKey.aiApiKey, "")?.trim().orEmpty()
        val legacyModels = GSON.fromJsonArray<String>(appCtx.getPrefString(PreferKey.aiModelList))
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (legacyBaseUrl.isBlank() && legacyApiKey.isBlank() && legacyModels.isEmpty()) {
            return
        }
        val provider = AiProviderConfig(
            name = resolveAiProviderName(legacyBaseUrl),
            baseUrl = legacyBaseUrl,
            apiKey = legacyApiKey
        )
        val models = legacyModels.map { modelId ->
            AiModelConfig(providerId = provider.id, modelId = modelId)
        }
        persistAiProviders(listOf(provider))
        if (models.isNotEmpty()) {
            persistAiModels(models)
        }
        appCtx.putPrefString(PreferKey.aiCurrentProviderId, provider.id)
        val legacyCurrentModel = appCtx.getPrefString(PreferKey.aiCurrentModel)?.trim().orEmpty()
        val currentModel = models.firstOrNull { it.modelId == legacyCurrentModel } ?: models.firstOrNull()
        if (currentModel == null) {
            appCtx.removePref(PreferKey.aiCurrentModelId)
        } else {
            appCtx.putPrefString(PreferKey.aiCurrentModelId, currentModel.id)
        }
    }

    private fun ensureDefaultAiConfigIfNeeded() {
        if (appCtx.getPrefBoolean(PreferKey.aiDefaultConfigSeeded, false)) {
            fillDefaultAiHeadersIfNeeded()
            ensureLocalCoreProviderIfMissing()
            return
        }
        if (appCtx.getPrefString(PreferKey.aiProviderList).isNullOrBlank()) {
            val provider = AiProviderConfig(
                name = DEFAULT_AI_PROVIDER_NAME,
                baseUrl = DEFAULT_AI_PROVIDER_BASE_URL,
                apiKey = DEFAULT_AI_PROVIDER_API_KEY,
                headers = AiBuiltinDefaults.llmHeaders(),
                //opencode-zen 不支持多模态：有图进来转文字占位，不拼图数组
                supportVision = false
            )
            val model = AiModelConfig(providerId = provider.id, modelId = DEFAULT_AI_MODEL_ID)
            persistAiProviders(listOf(provider, defaultLocalCoreProvider()))
            persistAiModels(listOf(model))
            appCtx.putPrefString(PreferKey.aiCurrentProviderId, provider.id)
            appCtx.putPrefString(PreferKey.aiCurrentModelId, model.id)
        }
        appCtx.putPrefBoolean(PreferKey.aiDefaultConfigSeeded, true)
        appCtx.putPrefBoolean(PreferKey.aiLlmBuiltinHeadersFilled, true)
    }

    private fun defaultLocalCoreProvider(): AiProviderConfig = AiProviderConfig(
        id = LOCAL_CORE_PROVIDER_ID,
        name = LOCAL_CORE_PROVIDER_NAME,
        baseUrl = LOCAL_CORE_PROVIDER_BASE_URL,
        apiKey = LOCAL_CORE_PROVIDER_API_KEY,
        supportVision = true
    )

    /**
     * 存量补齐：已有出厂标记的老机器缺 local-core 时追加一个，模型与当前选择一律不动。
     * 按 id/名/地址三者任一命中即视为已存在（用户自建的同名同址项不重复加，也不动用户改过的钥匙）。
     * 列表为空是用户清空了全部供应商，保持清空，不复活。
     */
    private fun ensureLocalCoreProviderIfMissing() {
        val providers = GSON.fromJsonArray<AiProviderConfig>(
            appCtx.getPrefString(PreferKey.aiProviderList)
        ).getOrDefault(emptyList())
        if (providers.isEmpty()) return
        val factoryBaseUrl = LOCAL_CORE_PROVIDER_BASE_URL.trim().trimEnd('/')
        val exists = providers.any { provider ->
            provider.id == LOCAL_CORE_PROVIDER_ID ||
                provider.name.equals(LOCAL_CORE_PROVIDER_NAME, ignoreCase = true) ||
                provider.baseUrl.trim().trimEnd('/') == factoryBaseUrl
        }
        if (exists) return
        persistAiProviders(normalizeAiProviders(providers + defaultLocalCoreProvider()))
    }

    /**
     * 升级补齐：老安装已种入的默认 LLM 供应商请求头为空时，按注册表出厂值补一次。
     * 只补与出厂默认供应商同名且请求头为空的项；注册表无出厂值（开源构建）时为无操作。
     * 标志打过后不再改写，用户之后清空请求头保持清空。
     */
    private fun fillDefaultAiHeadersIfNeeded() {
        if (appCtx.getPrefBoolean(PreferKey.aiLlmBuiltinHeadersFilled)) return
        appCtx.putPrefBoolean(PreferKey.aiLlmBuiltinHeadersFilled, true)
        val headers = AiBuiltinDefaults.llmHeaders()
        if (headers.isBlank()) return
        val providers = GSON.fromJsonArray<AiProviderConfig>(
            appCtx.getPrefString(PreferKey.aiProviderList)
        ).getOrDefault(emptyList())
        val target = providers.firstOrNull {
            it.name == DEFAULT_AI_PROVIDER_NAME && it.headers.isNullOrBlank()
        } ?: return
        persistAiProviders(
            providers.map { if (it.id == target.id) it.copy(headers = headers) else it }
        )
    }

    private fun resolveAiProviderName(baseUrl: String): String {
        if (baseUrl.isBlank()) return "Provider 1"
        return runCatching {
            URI(baseUrl).host?.removePrefix("www.")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Provider 1"
    }

    val autoRefreshBook: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoRefresh)

    val onlyUpdateRead: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.onlyUpdateRead)

    /** 缓存评论时抓取评论页快照 */
    var syncCacheReview: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.syncCacheReview, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.syncCacheReview, value)
        }

    /**
     * 缓存评论快照时保存楼中楼/回复内容。
     * 关闭后所有评论快照（段评、章评、书评）都不包含回复层；
     * 章评按章、书评整本各只缓存一份，不受此开关影响。
     */
    var cacheReviewReplies: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cacheReviewReplies, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.cacheReviewReplies, value)
        }

    /** 阅读或书架刷新时，按正文预下载窗口自动执行正文→评论下载任务。 */
    var autoDownloadReview: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoDownloadReview, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.autoDownloadReview, value)
        }

    /** 缓存评论快照时保存评论者头像到资源库。 */
    var cacheReviewAvatars: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cacheReviewAvatars, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.cacheReviewAvatars, value)
        }

    /** 缓存评论快照时保存非头像的评论图片到资源库。 */
    var cacheReviewImages: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cacheReviewImages, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.cacheReviewImages, value)
        }

    /** 超过阈值时压缩评论者头像。 */
    var compressReviewAvatars: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.compressReviewAvatars, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.compressReviewAvatars, value)
        }

    /** 超过阈值时压缩评论内图片。 */
    var compressReviewImages: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.compressReviewImages, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.compressReviewImages, value)
        }

    /** 评论头像压缩后的最大大小，单位 KiB。 */
    var reviewAvatarCompressionMaxKb: Int
        get() = appCtx.getPrefInt(PreferKey.reviewAvatarCompressionMaxKb, 2)
        set(value) {
            appCtx.putPrefInt(PreferKey.reviewAvatarCompressionMaxKb, value)
        }

    /** 评论内图片压缩后的最大大小，单位 KiB。 */
    var reviewImageCompressionMaxKb: Int
        get() = appCtx.getPrefInt(PreferKey.reviewImageCompressionMaxKb, 50)
        set(value) {
            appCtx.putPrefInt(PreferKey.reviewImageCompressionMaxKb, value)
        }

    val reviewAvatarCompressionMaxBytes: Long
        get() = reviewAvatarCompressionMaxKb.toLong() * 1024L

    val reviewImageCompressionMaxBytes: Long
        get() = reviewImageCompressionMaxKb.toLong() * 1024L

    /** 评论打开方式：network / snapshot_first / snapshot_only */
    val reviewOpenMode: String
        get() = appCtx.getPrefString(PreferKey.reviewOpenMode, ReviewOpenMode.NETWORK)
            ?: ReviewOpenMode.NETWORK

    /**
     * 离线评论模式：只控制发送策略，不代表真实网络状态。
     * 开启后，评论弹窗内的发表动作一律拦截记录为离线评论，不立即发送（无论有无网络）；
     * 关闭后不拦截，走书源原有发送流程，真实无网时由原流程自行失败。
     */
    var offlineReviewMode: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.offlineReviewMode, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.offlineReviewMode, value)
        }

    /** TXT-ZIP 导出时附带评论页快照 */
    var exportReviews: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportReviews, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportReviews, value)
        }

    var threadCount: Int
        get() = appCtx.getPrefInt(PreferKey.threadCount, 16)
        set(value) {
            appCtx.putPrefInt(PreferKey.threadCount, value)
        }

    /** Minimum spacing between starts of Coordinator-owned primary chapter downloads. */
    var downloadChapterIntervalMillis: Long
        get() = appCtx.getPrefLong(PreferKey.downloadChapterIntervalMillis, 0L).also {
            require(it >= 0L) { "download chapter interval must not be negative: $it" }
        }
        set(value) {
            require(value >= 0L) { "download chapter interval must not be negative: $value" }
            appCtx.putPrefLong(PreferKey.downloadChapterIntervalMillis, value)
        }

    /** Extra attempts after a primary chapter download failure. */
    var downloadChapterRetryCount: Int
        get() = appCtx.getPrefInt(PreferKey.downloadChapterRetryCount, 2).also {
            require(it >= 0) { "download chapter retry count must not be negative: $it" }
        }
        set(value) {
            require(value >= 0) { "download chapter retry count must not be negative: $value" }
            appCtx.putPrefInt(PreferKey.downloadChapterRetryCount, value)
        }

    fun downloadChapterIntervalSecondsText(): String =
        BigDecimal.valueOf(downloadChapterIntervalMillis)
            .movePointLeft(3)
            .stripTrailingZeros()
            .toPlainString()

    fun downloadChapterIntervalMillisFromSeconds(seconds: Double): Long? {
        if (!seconds.isFinite() || seconds < 0.0) return null
        return runCatching {
            BigDecimal.valueOf(seconds)
                .movePointRight(3)
                .longValueExact()
        }.getOrNull()
    }

    var remoteServerId: Long
        get() = appCtx.getPrefLong(PreferKey.remoteServerId)
        set(value) {
            appCtx.putPrefLong(PreferKey.remoteServerId, value)
        }

    // 添加本地选择的目录
    var importBookPath: String?
        get() = appCtx.getPrefString("importBookPath")
        set(value) {
            if (value == null) {
                appCtx.removePref("importBookPath")
            } else {
                appCtx.putPrefString("importBookPath", value)
            }
        }

    var ttsFlowSys: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.ttsFollowSys, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.ttsFollowSys, value)
        }

    val noAnimScrollPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.noAnimScrollPage, false)

    const val defaultSpeechRate = 30

    var ttsSpeechRate: Int
        get() = appCtx.getPrefInt(PreferKey.ttsSpeechRate, defaultSpeechRate)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsSpeechRate, value)
        }

    var ttsTimer: Int
        get() = appCtx.getPrefInt(PreferKey.ttsTimer, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsTimer, value)
        }

    val speechRatePlay: Int get() = if (ttsFlowSys) defaultSpeechRate else ttsSpeechRate

    var chineseConverterType: Int
        get() = appCtx.getPrefInt(PreferKey.chineseConverterType)
        set(value) {
            appCtx.putPrefInt(PreferKey.chineseConverterType, value)
        }

    var systemTypefaces: Int
        get() = appCtx.getPrefInt(PreferKey.systemTypefaces)
        set(value) {
            appCtx.putPrefInt(PreferKey.systemTypefaces, value)
        }

    var uiFontPath: String
        get() = appCtx.getPrefString(PreferKey.uiFontPath).orEmpty()
        set(value) {
            appCtx.putPrefString(PreferKey.uiFontPath, value)
        }

    var titleFontPath: String
        get() = appCtx.getPrefString(PreferKey.titleFontPath).orEmpty()
        set(value) {
            appCtx.putPrefString(PreferKey.titleFontPath, value)
        }

    var epubParseMode: Int
        get() {
            val value = when (val raw = appCtx.defaultSharedPreferences.all[PreferKey.epubParseMode]) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull()
                else -> null
            } ?: EPUB_PARSE_MODE_NEW
            return value.coerceIn(EPUB_PARSE_MODE_NEW, EPUB_PARSE_MODE_CLASSIC)
        }
        set(value) {
            appCtx.putPrefString(
                PreferKey.epubParseMode,
                value.coerceIn(EPUB_PARSE_MODE_NEW, EPUB_PARSE_MODE_CLASSIC).toString()
            )
        }

    var elevation: Int
        get() = if (isEInkMode) 0 else appCtx.getPrefInt(
            PreferKey.barElevation,
            AppConst.sysElevation
        )
        set(value) {
            appCtx.putPrefInt(PreferKey.barElevation, value)
        }

    var frostedGlassLevel: Int
        get() = appCtx.getPrefInt(PreferKey.frostedGlassLevel, 70).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.frostedGlassLevel, value.coerceIn(0, 100))
        }

    var uiCornerScale: Float
        get() = appCtx.getPrefString(PreferKey.uiCornerScale, "1")
            ?.toFloatOrNull()
            ?.coerceIn(0f, 3f)
            ?: 1f
        set(value) {
            appCtx.putPrefString(PreferKey.uiCornerScale, value.coerceIn(0f, 3f).toPlainScale())
        }

    var uiLayoutAlpha: Int
        get() = appCtx.getPrefInt(
            PreferKey.uiLayoutAlpha,
            appCtx.getPrefInt(PreferKey.uiCornerEffectLevel, 50)
        ).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.uiLayoutAlpha, value.coerceIn(0, 100))
        }

    var bookshelfCoverAlpha: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfCoverAlpha, 20).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfCoverAlpha, value.coerceIn(0, 100))
        }

    var dialogAlpha: Int
        get() = appCtx.getPrefInt(PreferKey.dialogAlpha, 50).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.dialogAlpha, value.coerceIn(0, 100))
        }

    var dialogBlur: Int
        get() = appCtx.getPrefInt(PreferKey.dialogBlur, 100).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.dialogBlur, value.coerceIn(0, 100))
        }

    var blurExcludeText: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.blurExcludeText, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.blurExcludeText, value)
        }

    @Deprecated("Use uiLayoutAlpha")
    var uiCornerEffectMode: String
        get() = "solid"
        set(value) {
            appCtx.putPrefString(PreferKey.uiCornerEffectMode, value)
        }

    @Deprecated("Use uiLayoutAlpha")
    var uiCornerEffectLevel: Int
        get() = uiLayoutAlpha
        set(value) {
            uiLayoutAlpha = value
        }

    val uiCornerSearchFollow: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.uiCornerSearchFollow, false)

    val uiCornerReplyFollow: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.uiCornerReplyFollow, false)

    var liquidGlassLevel: Int
        get() = appCtx.getPrefInt(PreferKey.liquidGlassLevel, 68).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.liquidGlassLevel, value.coerceIn(0, 100))
        }

    var bottomBarEffectMode: String
        get() = appCtx.getPrefString(PreferKey.bottomBarEffectMode, "glass")
            ?.takeIf { it in setOf("glass", "frosted", "solid") }
            ?: "glass"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarEffectMode,
                value.takeIf { it in setOf("glass", "frosted", "solid") } ?: "glass"
            )
        }

    var bottomBarLayoutMode: String
        get() = appCtx.getPrefString(PreferKey.bottomBarLayoutMode, "floating")
            ?.takeIf { it in setOf("floating", "sidebar") }
            ?: "floating"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarLayoutMode,
                value.takeIf { it in setOf("floating", "sidebar") } ?: "floating"
            )
        }

    var bottomBarSidebarGravity: String
        get() = appCtx.getPrefString(PreferKey.bottomBarSidebarGravity, "start")
            ?.takeIf { it in setOf("start", "end") }
            ?: "start"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarSidebarGravity,
                value.takeIf { it in setOf("start", "end") } ?: "start"
            )
        }

    val moveSearchToBookshelf: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.moveSearchToBookshelf, false)

    var readUrlInBrowser: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readUrlOpenInBrowser)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readUrlOpenInBrowser, value)
        }

    private fun Float.toPlainScale(): String {
        return if (this % 1f == 0f) {
            this.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", this).trimEnd('0').trimEnd('.')
        }
    }

    var exportCharset: String
        get() {
            val c = appCtx.getPrefString(PreferKey.exportCharset)
            if (c.isNullOrBlank()) {
                return "UTF-8"
            }
            return c
        }
        set(value) {
            appCtx.putPrefString(PreferKey.exportCharset, value)
        }

    var exportUseReplace: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportUseReplace, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportUseReplace, value)
        }

    var exportToWebDav: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportToWebDav)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportToWebDav, value)
        }
    var exportNoChapterName: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportNoChapterName)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportNoChapterName, value)
        }

    // 是否启用自定义导出 default->false
    var enableCustomExport: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.enableCustomExport, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableCustomExport, value)
        }

    var exportType: Int
        get() = appCtx.getPrefInt(PreferKey.exportType)
        set(value) {
            appCtx.putPrefInt(PreferKey.exportType, value)
        }
    var exportPictureFile: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportPictureFile, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportPictureFile, value)
        }

    var exportBookmarks: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportBookmarks, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportBookmarks, value)
        }

    // TXT-ZIP 导出附带 TTS 音频缓存（体积大且可重新合成，默认不勾选）
    var exportTtsCache: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportTtsCache, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportTtsCache, value)
        }

    var epubExportTitleColor: String?
        get() = appCtx.getPrefString(PreferKey.epubExportTitleColor)
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportTitleColor, value)
        }

    var epubExportTextColor: String?
        get() = appCtx.getPrefString(PreferKey.epubExportTextColor)
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportTextColor, value)
        }

    var epubExportFontPath: String?
        get() = appCtx.getPrefString(PreferKey.epubExportFontPath)
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportFontPath, value)
        }

    var epubExportEmbedFont: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.epubExportEmbedFont, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.epubExportEmbedFont, value)
        }

    var epubExportTextSize: Int
        get() = appCtx.getPrefInt(PreferKey.epubExportTextSize, ReadBookConfig.textSize)
        set(value) {
            appCtx.putPrefInt(PreferKey.epubExportTextSize, value)
        }

    var epubExportLineHeight: Int
        get() = appCtx.getPrefInt(PreferKey.epubExportLineHeight, ReadBookConfig.lineSpacingExtra)
        set(value) {
            appCtx.putPrefInt(PreferKey.epubExportLineHeight, value)
        }

    var epubExportParagraphSpacing: Int
        get() = appCtx.getPrefInt(PreferKey.epubExportParagraphSpacing, ReadBookConfig.paragraphSpacing)
        set(value) {
            appCtx.putPrefInt(PreferKey.epubExportParagraphSpacing, value)
        }

    var epubExportParagraphIndent: String
        get() = appCtx.getPrefString(
            PreferKey.epubExportParagraphIndent,
            ReadBookConfig.paragraphIndent.length.coerceAtLeast(0).toString()
        ) ?: "2"
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportParagraphIndent, value)
        }

    var epubExportBackgroundColor: String?
        get() = appCtx.getPrefString(PreferKey.epubExportBackgroundColor)
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportBackgroundColor, value)
        }

    var epubExportBackgroundImagePath: String?
        get() = appCtx.getPrefString(PreferKey.epubExportBackgroundImagePath)
        set(value) {
            appCtx.putPrefString(PreferKey.epubExportBackgroundImagePath, value)
        }

    var epubExportUseBackgroundImage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.epubExportUseBackgroundImage, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.epubExportUseBackgroundImage, value)
        }

    var parallelExportBook: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.parallelExportBook, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.parallelExportBook, value)
        }

    var changeSourceCheckAuthor: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceCheckAuthor)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceCheckAuthor, value)
        }

    var ttsEngine: String?
        get() = appCtx.getPrefString(PreferKey.ttsEngine)
        set(value) {
            appCtx.putPrefString(PreferKey.ttsEngine, value)
        }

    // 对齐 legado_NG：AI 选角全局兜底绑定（引擎, 音色），选角门控沿用本项目 AiMultiVoiceConfig.enabled
    var multiRoleTtsEngineId: String?
        get() = appCtx.getPrefString(PreferKey.multiRoleTtsEngineId)
        set(value) {
            appCtx.putPrefString(PreferKey.multiRoleTtsEngineId, value)
        }

    var defaultNarratorTtsEngineId: String?
        get() = appCtx.getPrefString(PreferKey.defaultNarratorTtsEngineId)
        set(value) {
            appCtx.putPrefString(PreferKey.defaultNarratorTtsEngineId, value)
        }

    var defaultNarratorTtsVoiceId: String?
        get() = appCtx.getPrefString(PreferKey.defaultNarratorTtsVoiceId)
        set(value) {
            appCtx.putPrefString(PreferKey.defaultNarratorTtsVoiceId, value)
        }

    var defaultDialogueMaleTtsVoiceId: String?
        get() = appCtx.getPrefString(PreferKey.defaultDialogueMaleTtsVoiceId)
        set(value) {
            appCtx.putPrefString(PreferKey.defaultDialogueMaleTtsVoiceId, value)
        }

    var defaultDialogueFemaleTtsVoiceId: String?
        get() = appCtx.getPrefString(PreferKey.defaultDialogueFemaleTtsVoiceId)
        set(value) {
            appCtx.putPrefString(PreferKey.defaultDialogueFemaleTtsVoiceId, value)
        }

    var webPort: Int
        get() = appCtx.getPrefInt(PreferKey.webPort, 1122)
        set(value) {
            appCtx.putPrefInt(PreferKey.webPort, value)
        }

    var tocUiUseReplace: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.tocUiUseReplace)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.tocUiUseReplace, value)
        }

    var tocCountWords: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.tocCountWords, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.tocCountWords, value)
        }

    var enableReadRecord: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.enableReadRecord, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableReadRecord, value)
        }

    /**
     * 不记录阅读记录/阅读时长的书（bookUrl 集合，换行分隔）。
     * 由书籍详情页逐本关闭；视频书一律不记录，不体现在此集合里。
     */
    var readRecordExcludeBooks: Set<String>
        get() = appCtx.getPrefString(PreferKey.readRecordExcludeBooks)
            ?.splitToSequence('\n')
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
        set(value) {
            appCtx.putPrefString(PreferKey.readRecordExcludeBooks, value.joinToString("\n"))
        }

    fun isReadRecordExcluded(bookUrl: String?): Boolean {
        return !bookUrl.isNullOrBlank() && bookUrl in readRecordExcludeBooks
    }

    fun setReadRecordExcluded(bookUrl: String?, excluded: Boolean) {
        if (bookUrl.isNullOrBlank()) return
        val current = readRecordExcludeBooks
        val next = if (excluded) current + bookUrl else current - bookUrl
        if (next != current) {
            readRecordExcludeBooks = next
        }
    }

    val autoChangeSource: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoChangeSource, true)

    var changeSourceLoadInfo: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadInfo)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadInfo, value)
        }

    var changeSourceLoadToc: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadToc)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadToc, value)
        }

    var changeSourceLoadWordCount: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadWordCount)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadWordCount, value)
        }

    var openBookInfoByClickTitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.openBookInfoByClickTitle, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.openBookInfoByClickTitle, value)
        }

    var showBookshelfFastScroller: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showBookshelfFastScroller, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showBookshelfFastScroller, value)
        }

    var batchChangeSourceDelay: Int
        get() = appCtx.getPrefInt(PreferKey.batchChangeSourceDelay)
        set(value) {
            appCtx.putPrefInt(PreferKey.batchChangeSourceDelay, value)
        }

    val importKeepName get() = appCtx.getPrefBoolean(PreferKey.importKeepName)
    val importKeepGroup get() = appCtx.getPrefBoolean(PreferKey.importKeepGroup)
    var importKeepEnable: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.importKeepEnable, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.importKeepEnable, value)
        }
    var importShowComment: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.importShowComment, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.importShowComment, value)
        }

    val clickImgWay: String?
        get() = appCtx.getPrefString(PreferKey.clickImgWay)

    val bottomWebViewDialogHeight: Float?
        get() = appCtx.getPrefString(PreferKey.bottomWebViewDialogHeight, "default")
            ?.toFloatOrNull()
            ?.takeIf { it in 0f..1f }

    var preDownloadNum
        get() = appCtx.getPrefInt(PreferKey.preDownloadNum, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.preDownloadNum, value)
        }

    val syncBookProgress get() = appCtx.getPrefBoolean(PreferKey.syncBookProgress, true)

    val syncBookProgressPlus get() = appCtx.getPrefBoolean(PreferKey.syncBookProgressPlus, false)

    val mediaButtonOnExit get() = appCtx.getPrefBoolean("mediaButtonOnExit", true)

    val readAloudByMediaButton
        get() = appCtx.getPrefBoolean(PreferKey.readAloudByMediaButton, false)

    val readAloudCoverRotation
        get() = appCtx.getPrefBoolean(PreferKey.readAloudCoverRotation, true)

    // 听书播放页（AudioPlayActivity）顶部标题显示，文字书 TTS 与书源音频共用，默认章节名
    const val AUDIO_PLAY_TOP_TITLE_BOOK = 0
    const val AUDIO_PLAY_TOP_TITLE_CHAPTER = 1

    var audioPlayTopTitleMode: Int
        get() = appCtx.getPrefInt(
            PreferKey.audioPlayTopTitleMode,
            AUDIO_PLAY_TOP_TITLE_CHAPTER
        ).let { if (it == AUDIO_PLAY_TOP_TITLE_CHAPTER) it else AUDIO_PLAY_TOP_TITLE_BOOK }
        set(value) = appCtx.putPrefInt(
            PreferKey.audioPlayTopTitleMode,
            if (value == AUDIO_PLAY_TOP_TITLE_CHAPTER) value else AUDIO_PLAY_TOP_TITLE_BOOK
        )

    // 听书播放页下方章节名是否显示，默认关闭，隐藏后正文区域向下扩展
    var audioPlayShowChapterTitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.audioPlayShowChapterTitle, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.audioPlayShowChapterTitle, value)

    // 听书播放页评论气泡是否反色绘制：段评按钮图常为固定灰色系（#666666）描边与文字，
    // 在深色沉浸背景上几乎同色、视觉消失；反色后保持高对比，默认开启
    var audioPlayReviewInvertColors: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.audioPlayReviewInvertColors, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.audioPlayReviewInvertColors, value)

    // 听书播放页文字字号（px），默认 50，与历史正文行号一致
    var audioPlayTextSize: Int
        get() = appCtx.getPrefInt(
            PreferKey.audioPlayTextSize,
            DEFAULT_AUDIO_PLAY_TEXT_SIZE
        ).coerceIn(MIN_AUDIO_PLAY_TEXT_SIZE, MAX_AUDIO_PLAY_TEXT_SIZE)
        set(value) = appCtx.putPrefInt(PreferKey.audioPlayTextSize, value)

    // 听书播放页当前朗读行放大倍率（%），默认 120（60/50）
    var audioPlayTextZoom: Int
        get() = appCtx.getPrefInt(
            PreferKey.audioPlayTextZoom,
            DEFAULT_AUDIO_PLAY_TEXT_ZOOM
        ).coerceIn(MIN_AUDIO_PLAY_TEXT_ZOOM, MAX_AUDIO_PLAY_TEXT_ZOOM)
        set(value) = appCtx.putPrefInt(PreferKey.audioPlayTextZoom, value)

    const val DEFAULT_AUDIO_PLAY_TEXT_SIZE = 50
    const val MIN_AUDIO_PLAY_TEXT_SIZE = 32
    const val MAX_AUDIO_PLAY_TEXT_SIZE = 90
    const val DEFAULT_AUDIO_PLAY_TEXT_ZOOM = 120
    const val MIN_AUDIO_PLAY_TEXT_ZOOM = 100
    const val MAX_AUDIO_PLAY_TEXT_ZOOM = 180

    const val DEFAULT_READ_ALOUD_COVER_ROTATION_DURATION = 10000
    const val MIN_READ_ALOUD_COVER_ROTATION_DURATION = 100
    const val MAX_READ_ALOUD_COVER_ROTATION_DURATION = 60000

    var readAloudCoverRotationDuration: Int
        get() {
            val duration = appCtx.getPrefInt(
                PreferKey.readAloudCoverRotationDuration,
                DEFAULT_READ_ALOUD_COVER_ROTATION_DURATION
            )
            check(duration in MIN_READ_ALOUD_COVER_ROTATION_DURATION..MAX_READ_ALOUD_COVER_ROTATION_DURATION) {
                "Invalid read-aloud cover rotation duration: $duration"
            }
            return duration
        }
        set(value) {
            require(value in MIN_READ_ALOUD_COVER_ROTATION_DURATION..MAX_READ_ALOUD_COVER_ROTATION_DURATION) {
                "Read-aloud cover rotation duration is out of range: $value"
            }
            appCtx.putPrefInt(PreferKey.readAloudCoverRotationDuration, value)
        }

    val readAloudFloatOnDesktop
        get() = appCtx.getPrefBoolean(PreferKey.readAloudFloatOnDesktop, false)

    val readAloudHideFloatingWindow
        get() = appCtx.getPrefBoolean(PreferKey.readAloudHideFloatingWindow, true)

    // 无字幕音频书直接进入沉浸式听书页（AudioPlayActivity），默认开启
    val audioBookDirectAudioPlayNoSubtitle
        get() = appCtx.getPrefBoolean(PreferKey.audioBookDirectAudioPlayNoSubtitle, true)

    // 所有音频书直接进入沉浸式听书页，默认关闭，优先级高于无字幕规则
    val audioBookDirectAudioPlayAll
        get() = appCtx.getPrefBoolean(PreferKey.audioBookDirectAudioPlayAll, false)

    // 经以上规则进入听书页后自动开始播放，默认关闭
    val audioBookDirectAudioPlayAutoPlay
        get() = appCtx.getPrefBoolean(PreferKey.audioBookDirectAudioPlayAutoPlay, false)

    // 朗读悬浮窗在阅读界面外（应用内其他界面）显示，默认开启
    val readAloudFloatingOutsideReader
        get() = appCtx.getPrefBoolean(PreferKey.readAloudFloatingOutsideReader, true)

    // AI 创作悬浮窗在阅读界面外显示，默认开启
    val aiCreationFloatingOutsideReader
        get() = appCtx.getPrefBoolean(PreferKey.aiCreationFloatingOutsideReader, true)

    const val DEFAULT_AI_CREATION_FLOATING_AUTO_CLOSE_SECONDS = 30

    // AI 创作悬浮窗任务完成后自动关闭秒数；值为空/非数字/非正数=不自动关闭
    val aiCreationFloatingAutoCloseSeconds: Int?
        get() = appCtx.getPrefString(
            PreferKey.aiCreationFloatingAutoCloseSeconds,
            DEFAULT_AI_CREATION_FLOATING_AUTO_CLOSE_SECONDS.toString()
        )?.trim()?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it > 0 }

    val readAloudHidePlaybackPanel
        get() = appCtx.getPrefBoolean(PreferKey.readAloudHidePlaybackPanel, false)

    const val DEFAULT_READ_ALOUD_PLAYBACK_PANEL_DURATION = 10
    const val MIN_READ_ALOUD_PLAYBACK_PANEL_DURATION = 1
    const val MAX_READ_ALOUD_PLAYBACK_PANEL_DURATION = 300

    var readAloudPlaybackPanelDuration: Int
        get() {
            val duration = appCtx.getPrefInt(
                PreferKey.readAloudPlaybackPanelDuration,
                DEFAULT_READ_ALOUD_PLAYBACK_PANEL_DURATION
            )
            check(duration in MIN_READ_ALOUD_PLAYBACK_PANEL_DURATION..MAX_READ_ALOUD_PLAYBACK_PANEL_DURATION) {
                "Invalid read-aloud playback panel duration: $duration"
            }
            return duration
        }
        set(value) {
            require(value in MIN_READ_ALOUD_PLAYBACK_PANEL_DURATION..MAX_READ_ALOUD_PLAYBACK_PANEL_DURATION) {
                "Read-aloud playback panel duration is out of range: $value"
            }
            appCtx.putPrefInt(PreferKey.readAloudPlaybackPanelDuration, value)
        }

    val readAloudHidePagePanel
        get() = appCtx.getPrefBoolean(PreferKey.readAloudHidePagePanel, false)

    val readAloudPanelOnPageFooter
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPanelOnPageFooter, true)

    // ---- AI 朗读音效与背景音乐 ----

    /** 朗读时播放背景音乐；默认关闭，由用户在朗读设置里开启并选曲。 */
    var aloudBgmEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aloudBgmEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aloudBgmEnabled, value)

    /** 背景音乐音量百分比（0..100），实际再乘曲目自身音量。 */
    var aloudBgmVolume: Int
        get() = appCtx.getPrefInt(PreferKey.aloudBgmVolume, 45).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(PreferKey.aloudBgmVolume, value.coerceIn(0, 100))

    /**
     * 单首配乐最少播放时长（毫秒）：没播够这么久不切下一首，
     * 避免 AI 分段编排过密或曲目太短导致配乐一直在换。
     */
    var aloudBgmMinSegmentMs: Int
        get() = appCtx.getPrefInt(PreferKey.aloudBgmMinSegmentMs, 60000).coerceIn(0, 600000)
        set(value) = appCtx.putPrefInt(PreferKey.aloudBgmMinSegmentMs, value.coerceIn(0, 600000))

    /**
     * 网络代理开关与地址。
     *
     * 开启后，书源、更新检查、AI 请求等所有走 OkHttp 的流量都从代理发出；
     * 地址格式：http://127.0.0.1:7890、socks5://127.0.0.1:1080，
     * 需要认证时写成 http://user@pass@host:port（沿用 getProxyClient 的解析规则）。
     */
    var proxyEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.proxyEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.proxyEnabled, value)

    var proxyUrl: String
        get() = appCtx.getPrefString(PreferKey.proxyUrl).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.proxyUrl, value.trim())

    /**
     * 代理白名单：一行一条，默认（空）表示**所有请求都直连**。
     * 支持域名（example.com 含子域）或 URL 前缀（https://a.com/path）。
     */
    /** 内建 mihomo 内核开关：开启后由 App 自己拉起内核，代理地址指向 127.0.0.1:7890 */
    var mihomoEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mihomoEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.mihomoEnabled, value)

    /** 内建内核使用的订阅地址 */
    var mihomoSubscription: String
        get() = appCtx.getPrefString(PreferKey.mihomoSubscription).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.mihomoSubscription, value.trim())

    var proxyWhitelist: String
        get() = appCtx.getPrefString(PreferKey.proxyWhitelist).orEmpty()
        set(value) = appCtx.putPrefString(PreferKey.proxyWhitelist, value)

    /**
     * 音效替换档位：关闭 / 普通音效 / 全部音效。
     * 替代原先的单开关，按 Z 阅读的三档语义区分「只跑普通规则」与「普通+衔接规则」。
     */
    /**
     * 音效偏移字数：正值让音效延后这么多字触发（避免句子刚起就炸响），负值为提前。
     * 与 Z 阅读的「音效偏移字数」同义。
     */
    var aloudSoundCueOffsetChars: Int
        get() = appCtx.getPrefInt(PreferKey.aloudSoundCueOffsetChars, 0).coerceIn(-200, 200)
        set(value) = appCtx.putPrefInt(PreferKey.aloudSoundCueOffsetChars, value.coerceIn(-200, 200))

    var aloudSoundRuleMode: String
        get() = appCtx.getPrefString(PreferKey.aloudSoundRuleMode).orEmpty()
            .ifBlank { io.legado.app.help.sound.SoundRuleMode.OFF.key }
        set(value) = appCtx.putPrefString(PreferKey.aloudSoundRuleMode, value)

    /** 朗读时按规则触发音效；默认关闭（由 [aloudSoundRuleMode] 决定档位）。 */
    /** 音效总音量百分比（0..100），实际再乘规则自身音量。 */
    var aloudSoundEffectVolume: Int
        get() = appCtx.getPrefInt(PreferKey.aloudSoundEffectVolume, 100).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(PreferKey.aloudSoundEffectVolume, value.coerceIn(0, 100))

    /**
     * 朗读时用 AI 匹配音效与配乐：按章分析文本，决定第几段第几个字放哪个音效。
     * 关闭后只走本书手动规则的关键词匹配。
     */
    var aloudSoundAiMatch: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aloudSoundAiMatch, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aloudSoundAiMatch, value)

    /**
     * AI 音效与配乐的单批分析字数：决定一次请求塞多少正文。
     * 同时影响 BGM 选曲与音效匹配的分析批次，默认 480 字。
     */
    var aloudSoundAnalysisChars: Int
        get() = appCtx.getPrefInt(PreferKey.aloudSoundAnalysisChars, 480).coerceIn(120, 2000)
        set(value) = appCtx.putPrefInt(PreferKey.aloudSoundAnalysisChars, value.coerceIn(120, 2000))

    /**
     * 思考模式：推理型模型（DeepSeek-R1、QwQ、Xing4.0 等）会先思考再回答，慢且费 token。
     * 默认关闭（直接出结果），BGM 选曲与音效分析同时生效。
     */
    var aloudSoundThinking: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aloudSoundThinking, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aloudSoundThinking, value)

    /**
     * 音效与音乐的存储根目录。留空表示用公共下载目录 Download/yuedu/aloudSound，
     * 这样重装应用不会丢已下载的素材。
     */
    var aloudSoundRootDir: String
        get() = appCtx.getPrefString(PreferKey.aloudSoundRootDir).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.aloudSoundRootDir, value.trim())

    /**
     * 用户通过系统文件夹选择器选定的目录（SAF tree uri）。
     * 优先按它解析出的真实路径读写；解析不出来时回退到其他候选目录。
     */
    var aloudSoundTreeUri: String
        get() = appCtx.getPrefString(PreferKey.aloudSoundTreeUri).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.aloudSoundTreeUri, value.trim())

    /** 背景音乐单独选的目录（SAF tree uri）；音效与音乐可以放在完全不同的位置。 */
    var aloudBgmTreeUri: String
        get() = appCtx.getPrefString(PreferKey.aloudBgmTreeUri).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.aloudBgmTreeUri, value.trim())

    /** 音乐目录解析出的真实路径，仅用于显示与兜底。 */
    var aloudBgmDirPath: String
        get() = appCtx.getPrefString(PreferKey.aloudBgmDirPath).orEmpty().trim()
        set(value) = appCtx.putPrefString(PreferKey.aloudBgmDirPath, value.trim())

    val replaceEnableDefault get() = appCtx.getPrefBoolean(PreferKey.replaceEnableDefault, true)

    val webDavDir get() = appCtx.getPrefString(PreferKey.webDavDir, "legado")

    val webDavDeviceName get() = appCtx.getPrefString(PreferKey.webDavDeviceName, Build.MODEL)

    var syncThemePackages
        get() = appCtx.getPrefBoolean(PreferKey.syncThemePackages, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.syncThemePackages, value)

    val recordHeapDump get() = appCtx.getPrefBoolean(PreferKey.recordHeapDump, false)

    val disableSourceToast
        get() = appCtx.getPrefBoolean(PreferKey.disableSourceToast, false)

    val disableAllToast
        get() = appCtx.getPrefBoolean(PreferKey.disableAllToast, false)

    val loadCoverOnlyWifi get() = appCtx.getPrefBoolean(PreferKey.loadCoverOnlyWifi, false)

    val showAddToShelfAlert get() = appCtx.getPrefBoolean(PreferKey.showAddToShelfAlert, true)

    val ignoreAudioFocus get() = appCtx.getPrefBoolean(PreferKey.ignoreAudioFocus, false)

    var pauseReadAloudWhilePhoneCalls
        get() = appCtx.getPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, value)

    val onlyLatestBackup get() = appCtx.getPrefBoolean(PreferKey.onlyLatestBackup, true)

    val autoCheckNewBackup get() = appCtx.getPrefBoolean(PreferKey.autoCheckNewBackup, true)

    /**
     * 每次启动检测更新的默认值跟着版本通道走：
     * 公开版为开，自用版（c 通道）为关，见 update_check_on_start_default 的各通道覆盖。
     */
    val updateCheckOnStartDefault: Boolean
        get() = appCtx.resources.getBoolean(R.bool.update_check_on_start_default)

    /**
     * 自用版（OWN_BUILD）强制关闭并无视已存储的开关值：早期自用版默认值曾是"开"，
     * 存进 SharedPreferences 的记录会一直压过通道默认值，升级后疑似"没关"。
     * 自用版只能本机安装新包，GitHub Release 也只发公开版 APK，启动检测更新统一强制关闭。
     */
    val updateCheckOnStart
        get() = !BuildConfig.OWN_BUILD
            && appCtx.getPrefBoolean(PreferKey.updateCheckOnStart, updateCheckOnStartDefault)

    val defaultHomePage get() = appCtx.getPrefString(PreferKey.defaultHomePage, "bookshelf")

    val streamReadAloudAudio get() = appCtx.getPrefBoolean(PreferKey.streamReadAloudAudio, false)

    val doublePageHorizontal: String?
        get() = appCtx.getPrefString(PreferKey.doublePageHorizontal)

    val progressBarBehavior: String?
        get() = appCtx.getPrefString(PreferKey.progressBarBehavior, "page")

    val keyPageOnLongPress
        get() = appCtx.getPrefBoolean(PreferKey.keyPageOnLongPress, false)

    val illustrationAudioVolumeKey
        get() = appCtx.getPrefBoolean(PreferKey.illustrationAudioVolumeKey, true)

    val mouseWheelPage
        get() = appCtx.getPrefBoolean(PreferKey.mouseWheelPage, true)

    val paddingDisplayCutouts
        get() = appCtx.getPrefBoolean(PreferKey.paddingDisplayCutouts, false)

    var searchScope: String
        get() = appCtx.getPrefString("searchScope") ?: ""
        set(value) {
            appCtx.putPrefString("searchScope", value)
        }

    var searchGroup: String
        get() = appCtx.getPrefString("searchGroup") ?: ""
        set(value) {
            appCtx.putPrefString("searchGroup", value)
        }

    var pageTouchSlop: Int
        get() = appCtx.getPrefInt(PreferKey.pageTouchSlop, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageTouchSlop, value)
        }

    var pageTouchClick: Int
        get() = appCtx.getPrefInt(PreferKey.pageTouchClick, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageTouchClick, value)
        }

    var readAloudDoubleTapTimeout: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudDoubleTapTimeout, 200).coerceIn(120, 600)
        set(value) {
            appCtx.putPrefInt(PreferKey.readAloudDoubleTapTimeout, value.coerceIn(120, 600))
        }

    /**
     * 页间分段：true 表示跨页的段从页边界裂成真正的两个朗读单元
     * （边界绝对准，朗读到段间会有停顿）；false 表示整段朗读，
     * 翻页时机由朗读位置过界自然触发。
     */
    val pageSplit
        get() = appCtx.getPrefBoolean(PreferKey.pageSplit, false)

    /**
     * 强制追页：true 表示翻到哪页就相当于双击该页最上面的那一段开始朗读，
     * 视角永远在朗读页；false 表示翻页不联动朗读，
     * 显示与朗读的脱节由派生条件现算并呈现“回原进度”入口。
     */
    val forcePageFollow
        get() = appCtx.getPrefBoolean(PreferKey.forcePageFollow, false)

    /**
     * TTS-Wav 模式：true 表示系统 TTS 引擎先合成到本地 wav 文件、由应用自行播放，
     * 每句音频时长精确可知，跨页翻页按真实音频进度精确发布；
     * false 表示传统 speak() 直播模式（引擎自己发声，句长靠滚动校准估算）。
     */
    val ttsWavMode
        get() = appCtx.getPrefBoolean(PreferKey.ttsWavMode, false)

    /**
     * TTS 实时缓存：true 表示播放当前段时预合成其后若干段并写入 TTS 缓存。
     * 依赖 TTS-Wav 模式（合成产物前置）；朗读中切换会重启朗读会话。
     */
    val ttsRealtimeCache
        get() = appCtx.getPrefBoolean(PreferKey.ttsRealtimeCache, false)

    /** 实时缓存任务列表向后预取的段数（当前段之后预合成的可读单元数）。 */
    var ttsCachePrefetchCount: Int
        get() = appCtx.getPrefInt(PreferKey.ttsCachePrefetchCount, 5).coerceIn(1, 500)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsCachePrefetchCount, value.coerceIn(1, 500))
        }

    /**
     * 实时缓存单段合成超时秒数（看门狗）：引擎挂死时回调永不到来，
     * 超时按失败清理在途记录；当前段超时走重试链解卡引擎。
     */
    var ttsCacheSegmentTimeoutSeconds: Int
        get() = appCtx.getPrefInt(PreferKey.ttsCacheSegmentTimeoutSeconds, 90).coerceIn(5, 600)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsCacheSegmentTimeoutSeconds, value.coerceIn(5, 600))
        }

    /**
     * 批量 TTS 缓存在线(HTTP)引擎的单元并发合成线程数；仅作用于 TEXT+TTS 下载
     * 缓存的 HTTP 引擎分支，系统 TTS 引擎串行合成不适用，实时缓存不适用。
     */
    var ttsCacheHttpThreadCount: Int
        get() = appCtx.getPrefInt(PreferKey.ttsCacheHttpThreadCount, 8).coerceIn(1, 32)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsCacheHttpThreadCount, value.coerceIn(1, 32))
        }

    /**
     * TTS 缓存命中 key 是否包含语速维度。默认包含；
     * 跟随系统语速（ttsFollowSys）时语速感知不到系统内部设置，该维度退化为常量标记。
     */
    var ttsCacheKeySpeed: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.ttsCacheKeySpeed, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.ttsCacheKeySpeed, value)
        }

    /** TTS 缓存命中 key 是否包含音色维度。默认包含；关闭后换音色仍会命中旧音频。 */
    var ttsCacheKeyVoice: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.ttsCacheKeyVoice, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.ttsCacheKeyVoice, value)
        }

    /** 书源请求遇到人机验证时是否禁止弹出验证码/内置浏览器（直接失败）。 */
    var preventSourceVerification: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.preventSourceVerification, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.preventSourceVerification, value)

    /** 缓存包备份是否包含 TTS 缓存。默认不包含：wav 体积大且可由文本+引擎重新合成。 */
    var ttsCacheIncludeInPackage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.ttsCacheIncludeInPackage, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.ttsCacheIncludeInPackage, value)
        }

    var readAloudScrollFollowTimeout: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudScrollFollowTimeout, 3000).coerceIn(0, 10000)
        set(value) {
            appCtx.putPrefInt(PreferKey.readAloudScrollFollowTimeout, value.coerceIn(0, 10000))
        }

    var readAloudProgressPollInterval: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudProgressPollInterval, 500).coerceIn(100, 5000)
        set(value) {
            appCtx.putPrefInt(PreferKey.readAloudProgressPollInterval, value.coerceIn(100, 5000))
        }

    var bluetoothReadAloudSkipInterval: Int
        get() = appCtx.getPrefInt(
            PreferKey.bluetoothReadAloudSkipInterval,
            DEFAULT_BLUETOOTH_READ_ALOUD_SKIP_INTERVAL
        )
        set(value) {
            appCtx.putPrefInt(PreferKey.bluetoothReadAloudSkipInterval, value)
        }

    var bookshelfSort: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfSort, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfSort, value)
        }

    fun getBookSortByGroupId(groupId: Long): Int {
        return appDb.bookGroupDao.getByID(groupId)?.getRealBookSort()
            ?: bookshelfSort
    }

    private fun getPrefUserAgent(): String {
        val ua = appCtx.getPrefString(PreferKey.userAgent)
        if (ua.isNullOrBlank()) {
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + BuildConfig.Cronet_Main_Version + " Safari/537.36"
        }
        return ua
    }

    var bitmapCacheSize: Int
        get() = appCtx.getPrefInt(PreferKey.bitmapCacheSize, 50)
        set(value) {
            appCtx.putPrefInt(PreferKey.bitmapCacheSize, value)
        }

    var imageRetainNum: Int
        get() = appCtx.getPrefInt(PreferKey.imageRetainNum, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.imageRetainNum, value)
        }

    var showReadTitleBarAddition: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showReadTitleAddition, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showReadTitleAddition, value)
        }
    var readBarStyleFollowPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readBarStyleFollowPage, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readBarStyleFollowPage, value)
        }
    var readScrollFollowBackground: Boolean
        get() = ReadBookConfig.durConfig.curReadScrollFollowBackground()
        set(value) {
            ReadBookConfig.durConfig.setCurReadScrollFollowBackground(value)
        }

    var pageAnimationSpeed: Int
        get() = appCtx.getPrefInt(PreferKey.pageAnimationSpeed, 300).coerceIn(0, 2000)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageAnimationSpeed, value.coerceIn(0, 2000))
        }

    var keyPageAnimationSpeed: Int
        get() = appCtx.getPrefInt(PreferKey.keyPageAnimationSpeed, 100).coerceIn(0, 2000)
        set(value) {
            appCtx.putPrefInt(PreferKey.keyPageAnimationSpeed, value.coerceIn(0, 2000))
        }

    var sourceEditMaxLine: Int
        get() {
            val maxLine = appCtx.getPrefInt(PreferKey.sourceEditMaxLine, Int.MAX_VALUE)
            if (maxLine < 10) {
                return Int.MAX_VALUE
            }
            return maxLine
        }
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceEditMaxLine, value)
        }

    var brightnessVwPos: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.brightnessVwPos)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.brightnessVwPos, value)
        }

    fun detectClickArea() {
        if (clickActionTL * clickActionTC * clickActionTR
            * clickActionML * clickActionMC * clickActionMR
            * clickActionBL * clickActionBC * clickActionBR != 0
        ) {
            appCtx.putPrefInt(PreferKey.clickActionMC, 0)
            appCtx.toastOnUi("当前没有配置菜单区域,自动恢复中间区域为菜单.")
        }
    }

    //跳转到漫画界面不使用富文本模式
    val showMangaUi: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showMangaUi, true)

    //禁用漫画缩放
    var disableMangaScale: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.disableMangaScale, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableMangaScale, value)
        }

    var disableMangaPageAnim: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.disableMangaPageAnim, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableMangaPageAnim, value)
        }

    //漫画预加载数量
    var mangaPreDownloadNum
        get() = appCtx.getPrefInt(PreferKey.mangaPreDownloadNum, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaPreDownloadNum, value)
        }

    //点击翻页
    var disableClickScroll
        get() = appCtx.getPrefBoolean(PreferKey.disableClickScroll, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableClickScroll, value)
        }

    //漫画滚动速度
    var mangaAutoPageSpeed
        get() = appCtx.getPrefInt(PreferKey.mangaAutoPageSpeed, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaAutoPageSpeed, value)
        }

    //漫画页脚配置
    var mangaFooterConfig
        get() = appCtx.getPrefString(PreferKey.mangaFooterConfig, "")
        set(value) {
            appCtx.putPrefString(PreferKey.mangaFooterConfig, value)
        }

    //漫画水平滚动
    var enableMangaHorizontalScroll
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaHorizontalScroll, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaHorizontalScroll, value)
        }

    var mangaColorFilter
        get() = appCtx.getPrefString(PreferKey.mangaColorFilter, "")
        set(value) {
            appCtx.putPrefString(PreferKey.mangaColorFilter, value)
        }

    //禁用漫画内标题
    var hideMangaTitle
        get() = appCtx.getPrefBoolean(PreferKey.hideMangaTitle, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.hideMangaTitle, value)
        }

    //开启墨水屏模式
    var enableMangaEInk
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaEInk, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaEInk, value)
        }

    var mangaEInkThreshold
        get() = appCtx.getPrefInt(PreferKey.mangaEInkThreshold, 150)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaEInkThreshold, value)
        }

    var disableHorizontalPageSnap
        get() = appCtx.getPrefBoolean(PreferKey.disableHorizontalPageSnap, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableHorizontalPageSnap, value)
        }

    var enableMangaGray
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaGray, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaGray, value)
        }

}
