package io.legado.app.ui.config

import android.content.Intent
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.ai.AiBudgetGate
import io.legado.app.help.ai.AiToolRegistry
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
import io.legado.app.ui.widget.compose.AppSemanticColors
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeMultiChoiceDialog
import io.legado.app.ui.widget.compose.showComposeNumberPickerDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.ui.widget.compose.showComposeTextFormDialogWithChecks
import io.legado.app.ui.main.ai.AiModelConfig
import io.legado.app.ui.main.ai.AiMcpServerConfig
import io.legado.app.ui.main.ai.AiImageGalleryActivity
import io.legado.app.ui.main.ai.AiSkillConfig
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.utils.observeEvent
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AiConfigFragment : ComposeSettingFragment() {

    private val defaultSkillUrls = listOf(
        "https://raw.githubusercontent.com/DandanLLab/legadoSkill/main/.trae/skills/legado-book-source-tamer/SKILL.md",
        "https://raw.githubusercontent.com/DandanLLab/legadoSkill/main/skills/SKILLV0.7.md",
        "https://raw.githubusercontent.com/DandanLLab/legadoSkill/main/SKILL.md"
    )

    private companion object {
        const val KEY_IMPORT_DEFAULT_SKILL = "aiImportDefaultSkill"
        const val KEY_MANAGE_NATIVE_TOOLS = "aiManageNativeTools"
        const val KEY_AI_WORKSPACE = "aiWorkspace"
        const val KEY_CONTEXT_COMPRESSION = "aiContextCompression"
        const val KEY_SYSTEM_PROMPT = "aiSystemPrompt"
        const val KEY_WORLD_BOOK_MANAGE = "aiWorldBookManage"
        const val KEY_DEFAULT_MODEL_SETTINGS = "aiDefaultModelSettings"

        /** 未配置模型的占位文案（B1.3：摘要分行与 danger 判定共用同一真值，避免多处硬编码漂移） */
        private const val UNCONFIGURED_LABEL = "未配置"

        /** 摘要中的生图角色短标签（B1.3：未配置时需附「生图将不可用」提示） */
        private const val IMAGE_ROLE_LABEL = "生图"
        const val KEY_IMAGE_GALLERY = "aiImageGallery"
        const val KEY_IMAGE_PROVIDER_MANAGE = "aiImageProviderManage"
        const val KEY_MANAGE_PROVIDERS = "aiManageProviders"
        const val KEY_ADD_MCP_SERVER = "aiAddMcpServer"
        const val KEY_MANAGE_MCP_SERVERS = "aiManageMcpServers"

        // W4-5.7（R-NS-06）：预算相关设置项（纯 UI key，不落 prefs；值走 AppConfig）
        const val KEY_AI_BUDGET_DAILY = "aiBudgetDaily"
        const val KEY_AI_BUDGET_BOOK = "aiBudgetBook"
        const val KEY_AI_PRICE = "aiModelPrice"
        const val KEY_AI_BUDGET_USAGE = "aiBudgetTodayUsage"
    }

    override val titleRes: Int = R.string.ai_setting

    override fun onViewCreated(view: android.view.View, savedInstanceState: android.os.Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observeEvent<Boolean>(EventBus.AI_CONFIG_CHANGED) {
            refreshUi()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun buildPageSpec(): SettingPageSpec {
        val canEnable = AppConfig.aiCurrentModelConfig != null
        val currentProvider = AppConfig.aiCurrentProvider
        val mcpServers = AppConfig.aiMcpServerList
        val enabledMcpCount = mcpServers.count { it.enabled }
        val imageProviders = AppConfig.aiImageProviderList
        val skills = AppConfig.aiSkillList
        val enabledSkillCount = skills.count { it.enabled }
        val worldBooks = AppConfig.aiWorldBookList
        return SettingPageSpec(
            titleRes = titleRes,
            sections = listOf(
                // ===== 1. 助手与工具（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_assistant),
                    items = listOf(
                        SettingSwitchSpec(
                            key = PreferKey.aiAssistantEnabled,
                            title = getString(R.string.ai_enable),
                            summary = getString(
                                if (canEnable) {
                                    R.string.ai_enable_summary
                                } else {
                                    R.string.ai_enable_summary_disabled
                                }
                            ),
                            checked = AppConfig.aiAssistantEnabled,
                            enabled = canEnable,
                            onCheckedChange = { AppConfig.aiAssistantEnabled = it }
                        ),
                        SettingActionSpec(
                            key = KEY_IMPORT_DEFAULT_SKILL,
                            title = getString(R.string.ai_import_default_skill),
                            summary = getString(R.string.ai_import_default_skill_summary),
                            onClick = ::importDefaultSkill
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiSkillPrompt,
                            title = getString(R.string.ai_skill_prompt),
                            summary = if (skills.isEmpty()) {
                                getString(R.string.ai_skill_prompt_summary_empty)
                            } else {
                                getString(
                                    R.string.ai_skill_prompt_summary,
                                    enabledSkillCount,
                                    skills.size
                                )
                            },
                            onClick = ::showManageSkillsDialog
                        ),
                        SettingActionSpec(
                            key = KEY_MANAGE_NATIVE_TOOLS,
                            title = getString(R.string.ai_manage_native_tools),
                            summary = "${getString(R.string.ai_manage_native_tools_summary)} · ${AiToolRegistry.effectiveEnabledToolNames().size}",
                            onClick = ::showManageNativeToolsDialog
                        ),
                        SettingActionSpec(
                            key = KEY_AI_WORKSPACE,
                            title = getString(R.string.uiux_b4_ai_workspace_title),
                            summary = getString(R.string.uiux_b4_ai_workspace_summary),
                            onClick = ::openAiWorkspace
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiAgentMaxToolRounds,
                            title = getString(R.string.uiux_b4_ai_tool_rounds_title),
                            summary = getString(
                                R.string.uiux_b4_ai_agent_max_rounds_summary,
                                AppConfig.aiAgentMaxToolRounds
                            ),
                            onClick = ::showAgentMaxToolRoundsDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiReadToolMode,
                            title = getString(R.string.uiux_b4_ai_read_tool_scope_title),
                            summary = readToolModeLabel(),
                            onClick = ::showReadToolModeDialog
                        ),
                        switch(
                            key = PreferKey.aiEnterToSend,
                            title = getString(R.string.ai_enter_to_send),
                            summary = getString(R.string.ai_enter_to_send_summary),
                            defaultValue = true
                        ),
                        switch(
                            key = PreferKey.aiThinkingToolbarEnabled,
                            title = getString(R.string.uiux_b4_ai_thinking_toolbar_title),
                            summary = getString(R.string.uiux_b4_ai_thinking_toolbar_summary),
                            defaultValue = true
                        ),
                        SettingActionSpec(
                            key = KEY_CONTEXT_COMPRESSION,
                            title = getString(R.string.ai_context_compression),
                            summary = if (AppConfig.aiContextCompressionEnabled) {
                                "${AppConfig.aiContextWindowTokens} / ${AppConfig.aiThinkingContextTokens}"
                            } else {
                                getString(R.string.ai_context_compression_summary_default)
                            },
                            onClick = ::showContextCompressionDialog
                        ),
                        // NEW-43：接线「AI 系统提示词」编辑入口
                        SettingActionSpec(
                            key = KEY_SYSTEM_PROMPT,
                            title = getString(R.string.ai_system_prompt),
                            summary = if (AppConfig.aiSystemPrompt == AppConfig.DEFAULT_AI_SYSTEM_PROMPT) {
                                getString(R.string.uiux_b4_ai_system_prompt_default)
                            } else {
                                getString(R.string.uiux_b4_ai_system_prompt_custom, AppConfig.aiSystemPrompt.length)
                            },
                            onClick = ::showSystemPromptDialog
                        )
                    )
                ),
                // ===== 2. 模型与供应商（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_model),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_DEFAULT_MODEL_SETTINGS,
                            title = getString(R.string.uiux_b4_ai_default_model_title),
                            summary = defaultModelSummary(),
                            onClick = ::showDefaultModelSettingsDialog
                        ),
                        SettingActionSpec(
                            key = KEY_MANAGE_PROVIDERS,
                            title = getString(R.string.ai_manage_providers),
                            summary = if (AppConfig.aiProviderList.isEmpty()) {
                                getString(R.string.ai_no_providers)
                            } else {
                                buildString {
                                    append(currentProvider?.name ?: getString(R.string.ai_current_provider_summary_empty))
                                    append(" · ")
                                    append(getString(R.string.ai_manage_providers_summary, AppConfig.aiProviderList.size))
                                }
                            },
                            onClick = {
                                startActivity(Intent(requireContext(), AiProviderManageActivity::class.java))
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_WORLD_BOOK_MANAGE,
                            title = getString(R.string.uiux_b4_ai_world_book_manage_title),
                            summary = if (worldBooks.isEmpty()) {
                                getString(R.string.uiux_b4_ai_world_book_empty)
                            } else {
                                "${worldBooks.count { it.enabled }}/${worldBooks.size} 启用 · ${worldBooks.sumOf { it.entries.size }} 条目"
                            },
                            onClick = {
                                startActivity(Intent(requireContext(), AiWorldBookManageActivity::class.java))
                            }
                        )
                    )
                ),
                // ===== 3. 联网搜索（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_search),
                    items = listOf(
                        SettingSwitchSpec(
                            key = PreferKey.aiTavilyEnabled,
                            title = getString(R.string.ai_tavily_enable),
                            summary = getString(
                                if (AppConfig.aiTavilyApiKey.isBlank()) {
                                    R.string.ai_tavily_enable_summary_missing
                                } else {
                                    R.string.ai_tavily_enable_summary
                                }
                            ),
                            checked = booleanSetting(PreferKey.aiTavilyEnabled, false),
                            onCheckedChange = { updateBooleanSetting(PreferKey.aiTavilyEnabled, it) }
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiTavilyApiKey,
                            title = getString(R.string.ai_tavily_api_key),
                            summary = if (AppConfig.aiTavilyApiKey.isBlank()) {
                                getString(R.string.ai_tavily_api_key_summary)
                            } else {
                                getString(R.string.ai_tavily_api_key_summary_ready)
                            },
                            onClick = ::showTavilyApiKeyDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiTavilyBaseUrl,
                            title = getString(R.string.ai_tavily_base_url),
                            summary = AppConfig.aiTavilyBaseUrl,
                            onClick = ::showTavilyBaseUrlDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiTavilyTopic,
                            title = getString(R.string.ai_tavily_topic),
                            summary = tavilyTopicLabel(),
                            onClick = ::showTavilyTopicDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiTavilySearchDepth,
                            title = getString(R.string.ai_tavily_search_depth),
                            summary = tavilySearchDepthLabel(),
                            onClick = ::showTavilySearchDepthDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.aiTavilyMaxResults,
                            title = getString(R.string.ai_tavily_max_results),
                            summary = AppConfig.aiTavilyMaxResults.toString(),
                            onClick = ::showTavilyMaxResultsDialog
                        )
                    )
                ),
                // ===== 4. 生图（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_image),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_IMAGE_GALLERY,
                            title = getString(R.string.ai_image_gallery),
                            summary = getString(R.string.ai_image_gallery_summary),
                            onClick = {
                                startActivity(Intent(requireContext(), AiImageGalleryActivity::class.java))
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_IMAGE_PROVIDER_MANAGE,
                            title = getString(R.string.ai_image_provider_manage),
                            summary = if (imageProviders.isEmpty()) {
                                getString(R.string.ai_image_provider_summary_empty)
                            } else {
                                getString(
                                    R.string.ai_image_provider_summary,
                                    imageProviders.count { it.enabled },
                                    imageProviders.size
                                )
                            },
                            onClick = {
                                startActivity(Intent(requireContext(), AiImageProviderManageActivity::class.java))
                            }
                        ),
                        switch(
                            key = PreferKey.aiSceneDescEnabled,
                            title = getString(R.string.uiux_b4_ai_scene_desc_title),
                            summary = getString(R.string.uiux_b4_ai_scene_desc_summary),
                            defaultValue = true
                        )
                    )
                ),
                // ===== 5. MCP（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_mcp),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_ADD_MCP_SERVER,
                            title = getString(R.string.ai_add_mcp_server),
                            summary = getString(R.string.ai_add_mcp_server_summary),
                            onClick = { showEditMcpServerDialog() }
                        ),
                        SettingActionSpec(
                            key = KEY_MANAGE_MCP_SERVERS,
                            title = getString(R.string.ai_manage_mcp_servers),
                            summary = if (mcpServers.isEmpty()) {
                                getString(R.string.ai_no_mcp_servers)
                            } else {
                                getString(
                                    R.string.ai_manage_mcp_servers_summary,
                                    enabledMcpCount,
                                    mcpServers.size
                                )
                            },
                            onClick = ::showManageMcpServersDialog
                        )
                    )
                ),
                // ===== 6. 预算与用量（AD-27）=====
                SettingSectionSpec(
                    title = getString(R.string.uiux_a_ai_sec_budget),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_AI_BUDGET_DAILY,
                            title = getString(R.string.uiux_b4_ai_daily_budget_title),
                            summary = budgetDailyLabel(),
                            onClick = ::showDailyBudgetDialog
                        ),
                        SettingActionSpec(
                            key = KEY_AI_BUDGET_BOOK,
                            title = getString(R.string.uiux_b4_ai_book_budget_title),
                            summary = budgetBookLabel(),
                            onClick = ::showBookBudgetDialog
                        ),
                        SettingActionSpec(
                            key = KEY_AI_PRICE,
                            title = getString(R.string.uiux_b4_ai_model_price_title),
                            summary = priceLabel(),
                            onClick = ::showPriceDialog
                        ),
                        SettingActionSpec(
                            key = KEY_AI_BUDGET_USAGE,
                            title = getString(R.string.uiux_b4_ai_usage_today_title),
                            summary = AiBudgetGate.summaryText(),
                            onClick = ::showBudgetUsageDialog
                        )
                    )
                )
            )
        )
    }

    override fun onSettingPreferenceChanged(key: String) {
        when (key) {
            PreferKey.aiAssistantEnabled -> refreshUi(notifyMain = true)
            PreferKey.aiAskModelId,
            PreferKey.aiSummaryModelId,
            PreferKey.aiReadAloudRoleModelId,
            PreferKey.aiCurrentImageProviderId -> refreshUi()
            PreferKey.aiReadToolMode -> refreshUi()
            PreferKey.aiSceneDescEnabled -> refreshUi()
        }
    }

    private fun openAiWorkspace() {
        val root = File(requireContext().filesDir, "ai_workspace").apply { mkdirs() }
        startActivity(
            Intent(requireContext(), FileManageActivity::class.java)
                .putExtra(FileManageActivity.EXTRA_ROOT_PATH, root.absolutePath)
                .putExtra(FileManageActivity.EXTRA_TITLE, "AI 工作区")
        )
    }

    private fun showAgentMaxToolRoundsDialog() {
        showComposeNumberPickerDialog(
            title = getString(R.string.uiux_b4_ai_tool_rounds_title),
            value = AppConfig.aiAgentMaxToolRounds,
            minValue = 4,
            maxValue = 64,
            onValue = { value ->
                AppConfig.aiAgentMaxToolRounds = value
                refreshUi()
            }
        )
    }

    private fun switch(
        key: String,
        title: String,
        summary: String,
        defaultValue: Boolean
    ): SettingSwitchSpec {
        return SettingSwitchSpec(
            key = key,
            title = title,
            summary = summary,
            checked = booleanSetting(key, defaultValue),
            onCheckedChange = { updateBooleanSetting(key, it) }
        )
    }

    private fun readToolModeLabel(): String {
        return when (AppConfig.aiReadToolMode) {
            AppConfig.AI_READ_TOOL_MODE_ALL -> "全量工具"
            AppConfig.AI_READ_TOOL_MODE_SAFE -> "阅读安全工具"
            else -> "使用已启用工具"
        }
    }

    private fun tavilyTopicLabel(): String {
        return getString(
            when (AppConfig.aiTavilyTopic) {
                "news" -> R.string.ai_tavily_topic_news
                "finance" -> R.string.ai_tavily_topic_finance
                else -> R.string.ai_tavily_topic_general
            }
        )
    }

    private fun tavilySearchDepthLabel(): String {
        return getString(
            when (AppConfig.aiTavilySearchDepth) {
                "advanced" -> R.string.ai_tavily_search_depth_advanced
                "ultra-fast" -> R.string.ai_tavily_search_depth_ultra_fast
                else -> R.string.ai_tavily_search_depth_basic
            }
        )
    }

    private fun showReadToolModeDialog() {
        val values = listOf(
            AppConfig.AI_READ_TOOL_MODE_ENABLED,
            AppConfig.AI_READ_TOOL_MODE_SAFE,
            AppConfig.AI_READ_TOOL_MODE_ALL
        )
        val labels = listOf(
            "使用已启用工具",
            "阅读安全工具",
            "全量工具"
        )
        showComposeActionListDialog(
            title = getString(R.string.uiux_b4_ai_read_tool_scope_title),
            labels = labels.mapIndexed { index, label ->
                if (values[index] == AppConfig.aiReadToolMode) "$label ✓" else label
            }
        ) { index ->
            AppConfig.aiReadToolMode = values[index]
            refreshUi()
        }
    }

    private fun showDefaultModelSettingsDialog() {
        val items = listOf(
            "正文问 AI：${modelLabel(AppConfig.aiAskModelConfig)}",
            "文章总结：${modelLabel(AppConfig.aiSummaryModelConfig)}",
            "多角色：${modelLabel(AppConfig.aiReadAloudRoleModelConfig)}",
            "图像生成供应商：${imageProviderLabel()}"
        )
        showComposeActionListDialog(
            title = getString(R.string.uiux_b4_ai_default_model_title),
            labels = items
        ) { index ->
            when (index) {
                0 -> selectDefaultModel("正文问 AI 模型", AppConfig.aiAskModelId) {
                    AppConfig.aiAskModelId = it
                }
                1 -> selectDefaultModel("文章总结模型", AppConfig.aiSummaryModelId) {
                    AppConfig.aiSummaryModelId = it
                }
                2 -> selectDefaultModel("多角色模型", AppConfig.aiReadAloudRoleModelId) {
                    AppConfig.aiReadAloudRoleModelId = it
                }
                3 -> selectDefaultImageProvider()
            }
        }
    }

    private fun selectDefaultModel(
        title: String,
        currentId: String?,
        onSelect: (String) -> Unit
    ) {
        val models = AppConfig.aiModelConfigList
        if (models.isEmpty()) {
            toastOnUi(R.string.ai_no_models)
            return
        }
        val providerNameMap = AppConfig.aiProviderList.associateBy({ it.id }, { it.name })
        showComposeActionListDialog(
            title = title,
            labels = models.map { model ->
                val label = providerNameMap[model.providerId]?.takeIf { it.isNotBlank() }
                    ?.let { "${model.modelId} - $it" }
                    ?: model.modelId
                if (model.id == currentId) "$label ✓" else label
            }
        ) { index ->
            onSelect(models[index].id)
            refreshUi()
        }
    }

    private fun selectDefaultImageProvider() {
        val providers = AppConfig.aiEnabledImageProviders
        if (providers.isEmpty()) {
            toastOnUi(R.string.ai_image_provider_summary_empty)
            return
        }
        val currentId = AppConfig.aiCurrentImageProvider?.id
        showComposeActionListDialog(
            title = getString(R.string.uiux_b4_ai_image_provider_title),
            labels = providers.map { provider ->
                val label = provider.displayName()
                if (provider.id == currentId) "$label ✓" else label
            }
        ) { index ->
            AppConfig.aiCurrentImageProviderId = providers[index].id
            refreshUi()
        }
    }

    private fun modelLabel(model: AiModelConfig?): String {
        model ?: return UNCONFIGURED_LABEL
        val providerName = AppConfig.aiProviderList.firstOrNull { it.id == model.providerId }
            ?.name
            ?.takeIf { it.isNotBlank() }
        return providerName?.let { "${model.modelId} - $it" } ?: model.modelId
    }

    private fun imageProviderLabel(): String {
        return AppConfig.aiCurrentImageProvider?.displayName() ?: UNCONFIGURED_LABEL
    }

    /**
     * 默认模型摘要（B1.3 优化 2）：按角色**分行**展示，未配置角色 danger 着色并显性提示后果。
     *
     * 原实现把 4 段模型文案用 ` / ` 单行拼接，窄屏下被 2 行截断 ⇒ 后段角色（多角色/生图）
     * 永远不可见，且「生图 未配置」这一功能不可用关键态无任何视觉权重。
     * 分行后 4 行封顶（[SettingSpecScreen] 摘要 maxLines=4），每角色状态可扫读。
     */
    private fun defaultModelSummary(): CharSequence {
        val danger = AppSemanticColors.Danger
        // 角色短标签沿用原摘要措辞（不改文案语义，仅拆行）
        val roles = listOf(
            "问AI" to modelLabel(AppConfig.aiAskModelConfig),
            "总结" to modelLabel(AppConfig.aiSummaryModelConfig),
            "多角色" to modelLabel(AppConfig.aiReadAloudRoleModelConfig),
            "生图" to imageProviderLabel()
        )
        return buildAnnotatedString {
            roles.forEachIndexed { index, (role, label) ->
                if (index > 0) append("\n")
                append("$role ")
                if (label == UNCONFIGURED_LABEL) {
                    // 生图未配置会直接导致生图功能不可用，额外显性化后果（新增文案）
                    val text = if (role == IMAGE_ROLE_LABEL) {
                        getString(R.string.ai_image_role_unavailable)
                    } else {
                        UNCONFIGURED_LABEL
                    }
                    withStyle(SpanStyle(color = danger)) { append(text) }
                } else {
                    append(label)
                }
            }
        }
    }

    // ============ W4-5.7（R-NS-06）：AI 预算与用量 ============

    private fun budgetDailyLabel(): String = budgetLabel(AppConfig.aiBudgetDailyCents)

    private fun budgetBookLabel(): String = budgetLabel(AppConfig.aiBudgetBookCents)

    private fun budgetLabel(cents: Int): String =
        if (cents <= 0) "不限" else "¥%.2f".format(cents / 100.0)

    private fun priceLabel(): String {
        val input = AppConfig.aiPriceInputCentsPerMTok
        val output = AppConfig.aiPriceOutputCentsPerMTok
        if (input <= 0 && output <= 0) return "未设置（没有单价时预算不可用）"
        return "输入 ¥%.2f/M · 输出 ¥%.2f/M".format(input / 100.0, output / 100.0)
    }

    private fun showDailyBudgetDialog() {
        showBudgetPresetDialog(
            title = getString(R.string.uiux_b4_ai_daily_budget_title),
            currentCents = AppConfig.aiBudgetDailyCents
        ) { cents ->
            AppConfig.aiBudgetDailyCents = cents
            refreshUi()
        }
    }

    private fun showBookBudgetDialog() {
        showBudgetPresetDialog(
            title = getString(R.string.uiux_b4_ai_book_budget_title),
            currentCents = AppConfig.aiBudgetBookCents
        ) { cents ->
            AppConfig.aiBudgetBookCents = cents
            refreshUi()
        }
    }

    /** 预算预设（0 = 不限）。用预设避免自由输入产生 "0.001 元" 这类无意义配置。 */
    private fun showBudgetPresetDialog(
        title: String,
        currentCents: Int,
        onSelect: (Int) -> Unit
    ) {
        val presets = listOf(0, 100, 300, 500, 1000, 2000, 5000, 10000)
        val labels = presets.map { cents ->
            val label = if (cents == 0) "不限" else "¥%.2f".format(cents / 100.0)
            if (cents == currentCents) "$label ✓" else label
        }
        showComposeActionListDialog(title = title, labels = labels) { index ->
            onSelect(presets[index])
        }
    }

    /** 单价（元 / 百万 token，换算为分存储）。 */
    private fun showPriceDialog() {
        showComposeTextFormDialogWithChecks(
            title = getString(R.string.uiux_b4_ai_model_price_unit_title),
            labels = listOf("输入单价", "输出单价"),
            initialValues = listOf(
                if (AppConfig.aiPriceInputCentsPerMTok <= 0) "" else
                    "%.2f".format(AppConfig.aiPriceInputCentsPerMTok / 100.0),
                if (AppConfig.aiPriceOutputCentsPerMTok <= 0) "" else
                    "%.2f".format(AppConfig.aiPriceOutputCentsPerMTok / 100.0)
            ),
            checkboxLabels = emptyList(),
            checkedIndices = emptySet(),
            validateInput = { values ->
                val input = values.getOrNull(0).orEmpty().trim()
                val output = values.getOrNull(1).orEmpty().trim()
                val ok = (input.isEmpty() || input.toDoubleOrNull() != null) &&
                    (output.isEmpty() || output.toDoubleOrNull() != null)
                if (!ok) toastOnUi("请输入数字（可留空表示未知）")
                ok
            },
            onPositive = { values, _ ->
                AppConfig.aiPriceInputCentsPerMTok = parseYuanToCents(values.getOrNull(0))
                AppConfig.aiPriceOutputCentsPerMTok = parseYuanToCents(values.getOrNull(1))
                refreshUi()
            }
        )
    }

    private fun parseYuanToCents(text: String?): Int {
        val yuan = text?.trim()?.toDoubleOrNull() ?: return 0
        if (yuan <= 0.0) return 0
        return (yuan * 100).toInt()
    }

    private fun showBudgetUsageDialog() {
        showComposeActionListDialog(
            title = getString(R.string.uiux_b4_ai_usage_today_title),
            labels = listOf(
                AiBudgetGate.summaryText(),
                "同意今日继续（超限后本日放行）",
                "重置今日用量"
            )
        ) { index ->
            when (index) {
                1 -> {
                    AiBudgetGate.grantConsentToday()
                    toastOnUi("已同意今日继续")
                    refreshUi()
                }

                2 -> {
                    AiBudgetGate.resetToday()
                    toastOnUi("今日用量已重置")
                    refreshUi()
                }

                else -> Unit
            }
        }
    }

    private fun showEditMcpServerDialog(server: AiMcpServerConfig? = null) {
        showComposeTextFormDialogWithChecks(
            title = getString(
                if (server == null) R.string.ai_add_mcp_server else R.string.ai_edit_mcp_server
            ),
            labels = listOf(
                getString(R.string.ai_mcp_server_name),
                getString(R.string.ai_mcp_server_endpoint),
                getString(R.string.ai_api_key)
            ),
            initialValues = listOf(
                server?.name.orEmpty(),
                server?.endpoint.orEmpty(),
                server?.apiKey.orEmpty()
            ),
            passwordFields = setOf(2),
            checkboxLabels = listOf(getString(R.string.ai_mcp_server_enabled)),
            checkedIndices = if (server?.enabled != false) setOf(0) else emptySet(),
            validateInput = { values ->
                val name = values.getOrNull(0).orEmpty().trim()
                val endpoint = values.getOrNull(1).orEmpty().trim()
                when {
                    name.isEmpty() -> {
                        toastOnUi(R.string.ai_mcp_server_name_required)
                        false
                    }
                    endpoint.isEmpty() -> {
                        toastOnUi(R.string.ai_mcp_server_endpoint_required)
                        false
                    }
                    else -> true
                }
            },
            onPositive = { values, checked ->
                val name = values[0].trim()
                val endpoint = values[1].trim()
                val apiKey = values[2].trim()
                val enabled = checked.getOrElse(0) { true }
                val servers = AppConfig.aiMcpServerList.toMutableList()
                val updated = server?.copy(
                    name = name,
                    endpoint = endpoint,
                    apiKey = apiKey,
                    enabled = enabled
                ) ?: AiMcpServerConfig(
                    name = name,
                    endpoint = endpoint,
                    apiKey = apiKey,
                    enabled = enabled
                )
                val targetIndex = servers.indexOfFirst { it.id == updated.id }
                if (targetIndex >= 0) {
                    servers[targetIndex] = updated
                } else {
                    servers.add(updated)
                }
                AppConfig.aiMcpServerList = servers
                refreshUi()
                toastOnUi(R.string.ai_mcp_server_saved)
            }
        )
    }

    private fun showManageMcpServersDialog() {
        val servers = AppConfig.aiMcpServerList
        if (servers.isEmpty()) {
            toastOnUi(R.string.ai_no_mcp_servers)
            return
        }
        showComposeActionListDialog(
            title = getString(R.string.ai_manage_mcp_servers),
            labels = servers.map { server ->
                buildString {
                    append(server.name)
                    if (!server.enabled) append(" (off)")
                }
            }
        ) { index ->
            val server = servers[index]
            showComposeActionListDialog(
                title = server.name,
                labels = listOf(
                    getString(
                        if (server.enabled) {
                            R.string.ai_disable_mcp_server
                        } else {
                            R.string.ai_enable_mcp_server
                        }
                    ),
                    getString(R.string.ai_edit_mcp_server),
                    getString(R.string.ai_remove_mcp_server)
                )
            ) { action ->
                when (action) {
                    0 -> {
                        AppConfig.aiMcpServerList = AppConfig.aiMcpServerList.map {
                            if (it.id == server.id) it.copy(enabled = !it.enabled) else it
                        }
                        refreshUi()
                    }

                    1 -> showEditMcpServerDialog(server)
                    2 -> confirmRemoveMcpServer(server)
                }
            }
        }
    }

    private fun confirmRemoveMcpServer(server: AiMcpServerConfig) {
        showComposeConfirmDialog(
            title = server.name,
            message = getString(R.string.ai_remove_mcp_server_confirm),
            onPositive = {
                AppConfig.aiMcpServerList = AppConfig.aiMcpServerList.filterNot { it.id == server.id }
                refreshUi()
                toastOnUi(R.string.ai_mcp_server_removed)
            }
        )
    }

    private fun showSystemPromptDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.ai_system_prompt),
            hint = getString(R.string.ai_system_prompt_hint),
            initialValue = AppConfig.aiSystemPrompt,
            minLines = 8,
            maxLines = 16,
            neutralText = getString(R.string.restore_default),
            onPositive = { text ->
                AppConfig.aiSystemPrompt = text
                refreshUi()
            },
            onNeutral = {
                AppConfig.aiSystemPrompt = AppConfig.DEFAULT_AI_SYSTEM_PROMPT
                refreshUi()
            }
        )
    }

    private fun showContextCompressionDialog() {
        val enabledText = if (AppConfig.aiContextCompressionEnabled) "关闭上下文压缩" else "启用上下文压缩"
        showComposeActionListDialog(
            title = getString(R.string.ai_context_compression),
            labels = listOf(
                enabledText,
                "上下文长度: ${AppConfig.aiContextWindowTokens}",
                "思考上下文: ${AppConfig.aiThinkingContextTokens}"
            )
        ) { index ->
            when (index) {
                0 -> {
                    AppConfig.aiContextCompressionEnabled = !AppConfig.aiContextCompressionEnabled
                    refreshUi()
                }
                1 -> showTokenSelector(true)
                2 -> showTokenSelector(false)
            }
        }
    }

    private fun showTokenSelector(contextWindow: Boolean) {
        val values = if (contextWindow) {
            listOf(32_000, 64_000, 128_000, 258_000, 512_000, 1_000_000)
        } else {
            listOf(0, 32_000, 64_000, 128_000, 258_000)
        }
        showComposeActionListDialog(
            title = if (contextWindow) getString(R.string.ai_context_tokens) else getString(R.string.ai_thinking_context_tokens),
            labels = values.map { it.toString() }
        ) { index ->
            if (contextWindow) AppConfig.aiContextWindowTokens = values[index]
            else AppConfig.aiThinkingContextTokens = values[index]
            refreshUi()
        }
    }

    private fun showManageNativeToolsDialog() {
        lifecycleScope.launch {
            val tools = runCatching { AiToolRegistry.resolveAllToolNamesForManage() }
                .getOrDefault(emptyList())
            if (tools.isEmpty()) {
                toastOnUi(R.string.not_available)
                return@launch
            }
            val groupedTools = tools.map { AiToolRegistry.metaOfTool(it) }
                .groupBy { it.group }
                .toSortedMap(compareBy { groupOrder(it) })
            val toolNames = mutableListOf<String>()
            val toolLabels = mutableListOf<String>()
            groupedTools.forEach { (group, groupTools) ->
                toolNames.add("__group_$group")
                toolLabels.add("--- $group ---")
                groupTools.sortedBy { it.label }.forEach { tool ->
                    toolNames.add(tool.name)
                    toolLabels.add(tool.label)
                }
            }
            val enabledToolNames = AiToolRegistry.effectiveEnabledToolNames()
            val checkedIndices = toolNames.indices
                .filter { i -> toolNames[i] in enabledToolNames }
                .toSet()
            showComposeMultiChoiceDialog(
                title = getString(R.string.ai_manage_native_tools),
                labels = toolLabels,
                checkedIndices = checkedIndices,
                positiveText = getString(android.R.string.ok),
                negativeText = getString(R.string.cancel),
                onPositive = { checked ->
                    val newEnabled = mutableSetOf<String>()
                    checked.forEachIndexed { index, isChecked ->
                        if (isChecked && !toolNames[index].startsWith("__group_")) {
                            newEnabled.add(toolNames[index])
                        }
                    }
                    AppConfig.aiEnabledToolNames = newEnabled
                    refreshUi()
                }
            )
        }
    }

    private fun groupOrder(group: String): Int {
        return when (group) {
            "书架" -> 0
            "AI workspace" -> 1
            "书源" -> 2
            "阅读" -> 3
            "阅读网络" -> 4
            "联网搜索" -> 5
            "AI 生图" -> 6
            "角色资料" -> 7
            "设置" -> 8
            "MCP 工具" -> 9
            else -> 9
        }
    }

    private fun showTavilyApiKeyDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.ai_tavily_api_key),
            hint = getString(R.string.ai_tavily_api_key_hint),
            initialValue = AppConfig.aiTavilyApiKey,
            onPositive = { text ->
                AppConfig.aiTavilyApiKey = text
                refreshUi()
            }
        )
    }

    private fun showTavilyBaseUrlDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.ai_tavily_base_url),
            hint = "https://api.tavily.com/search",
            initialValue = AppConfig.aiTavilyBaseUrl,
            neutralText = getString(R.string.restore_default),
            onPositive = { text ->
                AppConfig.aiTavilyBaseUrl = text
                refreshUi()
            },
            onNeutral = {
                AppConfig.aiTavilyBaseUrl = "https://api.tavily.com/search"
                refreshUi()
            }
        )
    }

    private fun showTavilyTopicDialog() {
        val values = listOf("general", "news", "finance")
        val labels = listOf(
            getString(R.string.ai_tavily_topic_general),
            getString(R.string.ai_tavily_topic_news),
            getString(R.string.ai_tavily_topic_finance)
        )
        showComposeActionListDialog(
            title = getString(R.string.ai_tavily_topic),
            labels = labels
        ) { index ->
            AppConfig.aiTavilyTopic = values[index]
            refreshUi()
        }
    }

    private fun showTavilySearchDepthDialog() {
        val values = listOf("basic", "advanced", "ultra-fast")
        val labels = listOf(
            getString(R.string.ai_tavily_search_depth_basic),
            getString(R.string.ai_tavily_search_depth_advanced),
            getString(R.string.ai_tavily_search_depth_ultra_fast)
        )
        showComposeActionListDialog(
            title = getString(R.string.ai_tavily_search_depth),
            labels = labels
        ) { index ->
            AppConfig.aiTavilySearchDepth = values[index]
            refreshUi()
        }
    }

    private fun showTavilyMaxResultsDialog() {
        showComposeNumberPickerDialog(
            title = getString(R.string.ai_tavily_max_results),
            value = AppConfig.aiTavilyMaxResults,
            minValue = 1,
            maxValue = 10,
            onValue = { value ->
                AppConfig.aiTavilyMaxResults = value
                refreshUi()
            }
        )
    }

    private fun importDefaultSkill() {
        toastOnUi(R.string.ai_skill_importing)
        lifecycleScope.launch {
            val result = withContext(IO) {
                runCatching {
                    var lastError = ""
                    defaultSkillUrls.forEach { skillUrl ->
                        okHttpClient.newCallResponse {
                            url(skillUrl)
                        }.use { response ->
                            if (response.isSuccessful) {
                                return@runCatching skillUrl to response.body.string()
                            }
                            lastError = "${response.code} ${response.message}"
                        }
                    }
                    error(lastError.ifBlank { "No available SKILL.md" })
                }
            }
            result.onSuccess { (skillUrl, skill) ->
                if (skill.isBlank()) {
                    toastOnUi(R.string.ai_skill_import_empty)
                    return@onSuccess
                }
                val skillConfig = parseSkillConfig(skill, skillUrl)
                AppConfig.aiSkillList = AppConfig.aiSkillList
                    .filterNot { it.sourceUrl == skillConfig.sourceUrl || it.name == skillConfig.name }
                    .plus(skillConfig)
                refreshUi()
                toastOnUi(R.string.ai_skill_imported)
            }.onFailure {
                toastOnUi(getString(R.string.ai_skill_import_failed, it.localizedMessage ?: "Error"))
            }
        }
    }

    private fun showManageSkillsDialog() {
        val skills = AppConfig.aiSkillList
        val actions = mutableListOf(getString(R.string.ai_add_skill_manual))
        actions += skills.map { skill ->
            buildString {
                append(skill.name)
                append(" · ")
                append(
                    getString(
                        if (skill.enabled) R.string.enabled else R.string.disabled
                    )
                )
            }
        }
        showComposeActionListDialog(
            title = getString(R.string.ai_manage_skills),
            labels = actions
        ) { index ->
            if (index == 0) {
                showSkillEditDialog()
            } else {
                showSkillActionDialog(skills[index - 1])
            }
        }
    }

    private fun showSkillActionDialog(skill: AiSkillConfig) {
        showComposeActionListDialog(
            title = skill.name,
            labels = listOf(
                getString(if (skill.enabled) R.string.disable else R.string.enable),
                getString(R.string.edit),
                getString(R.string.delete)
            )
        ) { action ->
            when (action) {
                0 -> {
                    AppConfig.aiSkillList = AppConfig.aiSkillList.map {
                        if (it.id == skill.id) it.copy(enabled = !it.enabled) else it
                    }
                    refreshUi()
                }

                1 -> showSkillEditDialog(skill)
                2 -> confirmRemoveSkill(skill)
            }
        }
    }

    private fun showSkillEditDialog(skill: AiSkillConfig? = null) {
        showComposeTextInputDialog(
            title = getString(R.string.ai_skill_prompt),
            hint = getString(R.string.ai_skill_prompt_hint),
            initialValue = skill?.content.orEmpty(),
            minLines = 8,
            maxLines = 16,
            validateInput = { text ->
                if (text.isBlank()) {
                    toastOnUi(R.string.ai_skill_import_empty)
                    false
                } else {
                    true
                }
            },
            onPositive = { content ->
                val updated = parseSkillConfig(content, skill?.sourceUrl.orEmpty(), skill)
                val skills = AppConfig.aiSkillList.toMutableList()
                val index = skills.indexOfFirst { it.id == updated.id }
                if (index >= 0) {
                    skills[index] = updated
                } else {
                    skills.add(updated)
                }
                AppConfig.aiSkillList = skills
                refreshUi()
            }
        )
    }

    private fun confirmRemoveSkill(skill: AiSkillConfig) {
        showComposeConfirmDialog(
            title = skill.name,
            message = getString(R.string.ai_remove_skill_confirm),
            onPositive = {
                AppConfig.aiSkillList = AppConfig.aiSkillList.filterNot { it.id == skill.id }
                refreshUi()
            }
        )
    }

    private fun parseSkillConfig(
        content: String,
        sourceUrl: String = "",
        oldSkill: AiSkillConfig? = null
    ): AiSkillConfig {
        val name = Regex("""(?m)^\s*name:\s*["']?([^"'\n]+)["']?\s*$""")
            .find(content)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            .orEmpty()
        val description = Regex("""(?m)^\s*description:\s*["']?([^"'\n]+)["']?\s*$""")
            .find(content)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            .orEmpty()
        return (oldSkill ?: AiSkillConfig(
            name = name.ifBlank { getString(R.string.ai_skill_default_name) },
            content = content
        )).copy(
            name = name.ifBlank { oldSkill?.name ?: getString(R.string.ai_skill_default_name) },
            description = description.ifBlank { oldSkill?.description.orEmpty() },
            content = content.trim(),
            sourceUrl = sourceUrl.ifBlank { oldSkill?.sourceUrl.orEmpty() },
            enabled = oldSkill?.enabled ?: true
        )
    }

    private fun refreshUi(notifyMain: Boolean = false) {
        val canEnable = AppConfig.aiCurrentModelConfig != null
        val storedEnabled = booleanSetting(PreferKey.aiAssistantEnabled, false)
        if (!canEnable && storedEnabled) {
            AppConfig.aiAssistantEnabled = false
        }
        refreshSettings()
        if (notifyMain || (!canEnable && storedEnabled)) {
            postEvent(EventBus.NOTIFY_MAIN, false)
        }
    }

}
