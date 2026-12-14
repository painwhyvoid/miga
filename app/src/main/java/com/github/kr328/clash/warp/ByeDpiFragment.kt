package com.github.kr328.clash.warp

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.util.stopClashService
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.romanvht.byedpi.adapters.StrategyResultAdapter
import io.github.romanvht.byedpi.data.AppStatus
import io.github.romanvht.byedpi.data.TestState
import io.github.romanvht.byedpi.services.ServiceManager
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.services.appStatus
import io.github.romanvht.byedpi.services.appStatusFlow
import io.github.romanvht.byedpi.utility.DomainListUtils
import io.github.romanvht.byedpi.utility.HistoryUtils
import io.github.romanvht.byedpi.utility.getPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ByeDpiFragment : Fragment() {

    private lateinit var store: WarpPreferencesStore
    private lateinit var strategyAdapter: StrategyResultAdapter
    private lateinit var cmdHistoryUtils: HistoryUtils

    private lateinit var proxyStatusTitle: TextView
    private lateinit var proxyCurrentArgs: TextView
    private lateinit var editArgs: TextInputEditText
    private lateinit var btnApplyArgs: MaterialButton
    private lateinit var txtTestProgress: TextView
    private lateinit var testProgressBar: LinearProgressIndicator
    private lateinit var btnStartStopTest: MaterialButton

    private var renderedRunId = -1L

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_byedpi, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        store = WarpPreferencesStore(ctx)
        cmdHistoryUtils = HistoryUtils(ctx)
        ServiceManager.refresh(ctx)

        proxyStatusTitle = view.findViewById(R.id.byeDpiProxyStatusTitle)
        proxyCurrentArgs = view.findViewById(R.id.byeDpiCurrentArgs)
        editArgs = view.findViewById(R.id.editByeDpiArgs)
        btnApplyArgs = view.findViewById(R.id.btnApplyByeDpiArgs)
        txtTestProgress = view.findViewById(R.id.txtTestProgress)
        testProgressBar = view.findViewById(R.id.testProgressBar)
        btnStartStopTest = view.findViewById(R.id.btnStartStopTest)

        val recyclerView: RecyclerView = view.findViewById(R.id.strategyResultsRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(ctx)
        strategyAdapter = StrategyResultAdapter(ctx) { command ->
            applyStrategyCommand(command, restartIfRunning = Remote.broadcasts.clashRunning)
        }
        recyclerView.adapter = strategyAdapter

        btnApplyArgs.setOnClickListener {
            val cmd = editArgs.text?.toString()?.trim().orEmpty()
            AppLogger.ui("Клик «Сохранить и применить стратегию» ByeByeDPI: $cmd")
            if (cmd.isEmpty()) {
                showError("Введите аргументы запуска ciadpi")
                return@setOnClickListener
            }
            applyStrategyCommand(cmd, restartIfRunning = Remote.broadcasts.clashRunning)
        }

        view.findViewById<MaterialButton>(R.id.btnByeDpiDomains).setOnClickListener {
            AppLogger.ui("Клик «Свои домены» на вкладке ByeByeDPI")
            showCustomDomainsDialog(ctx, viewLifecycleOwner.lifecycleScope) {
                showMessage("Список доменов ByeByeDPI (byedpi.list) обновлён")
            }
        }

        view.findViewById<MaterialButton>(R.id.btnTestSettings).setOnClickListener {
            AppLogger.ui("Клик «Опции» тестера ByeByeDPI (Liquid Glass)")
            showLiquidGlassOptionsDialog()
        }

        btnStartStopTest.setOnClickListener {
            AppLogger.ui("Клик запуска/остановки теста стратегий ByeByeDPI (running=${TestService.isRunning})")
            if (TestService.isRunning) {
                TestService.stop()
            } else {
                startStrategyTest()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
            store.stateFlow.collectLatest { state ->
                proxyCurrentArgs.text = "Аргументы: ${state.byedpiStrategyCmd}"
                if (editArgs.text.isNullOrBlank()) {
                    editArgs.setText(state.byedpiStrategyCmd)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    appStatusFlow.collectLatest { (status, _) ->
                        val running = status == AppStatus.Running
                        proxyStatusTitle.text = if (running) {
                            "SOCKS5 активен (127.0.0.1:1080)"
                        } else {
                            "Ожидает запуска с VPN (или WARP)"
                        }
                        proxyStatusTitle.setTextColor(
                            if (running) Color.parseColor("#00F5D4") else Color.parseColor("#F1F5F9")
                        )
                    }
                }
                launch {
                    TestService.state.collectLatest { state ->
                        renderTestState(state)
                        if (!state.isLoaded && !state.isRunning) {
                            TestService.loadResults(ctx.applicationContext)
                        }
                    }
                }
            }
        }
    }

    private fun showLiquidGlassOptionsDialog() {
        val ctx = requireContext()
        val prefs = ctx.getPreferences()
        val density = resources.displayMetrics.density
        val pad = (18 * density).toInt()
        val cardPad = (12 * density).toInt()

        viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
            val allLists = withContext(Dispatchers.IO) {
                DomainListUtils.syncLists(ctx)
                DomainListUtils.getAllLists(ctx)
            }

            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, (10 * density).toInt(), pad, (10 * density).toInt())
            }

            fun makeSectionCard(titleText: String, accentHex: String): LinearLayout {
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_glass_card)
                    setPadding(cardPad, cardPad, cardPad, cardPad)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = (10 * density).toInt() }
                }
                val title = TextView(ctx).apply {
                    text = titleText
                    textSize = 13f
                    setTextColor(Color.parseColor(accentHex))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, 0, 0, (6 * density).toInt())
                }
                card.addView(title)
                root.addView(card)
                return card
            }

            fun makeLabeledField(
                parent: LinearLayout,
                label: String,
                currentVal: String,
                hintText: String,
                inputTypeFlags: Int,
            ): EditText {
                val tv = TextView(ctx).apply {
                    text = label
                    textSize = 12f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, (4 * density).toInt(), 0, (2 * density).toInt())
                }
                val et = EditText(ctx).apply {
                    setText(currentVal)
                    hint = hintText
                    inputType = inputTypeFlags
                    setTextColor(Color.parseColor("#F1F5F9"))
                    setHintTextColor(Color.parseColor("#64748B"))
                    textSize = 13.5f
                }
                parent.addView(tv)
                parent.addView(et)
                return et
            }

            val netCard = makeSectionCard("Параметры тестирования стратегий", "#38BDF8")
            val delayInput = makeLabeledField(
                netCard,
                "Ожидание между проверками (0–10 сек)",
                prefs.getString("byedpi_proxytest_delay", "1") ?: "1",
                "1",
                InputType.TYPE_CLASS_NUMBER,
            )
            val requestsInput = makeLabeledField(
                netCard,
                "Количество запросов к домену (1–20)",
                prefs.getString("byedpi_proxytest_requests", "1") ?: "1",
                "1",
                InputType.TYPE_CLASS_NUMBER,
            )
            val limitInput = makeLabeledField(
                netCard,
                "Максимум доменов для проверки (1–50)",
                prefs.getString("byedpi_proxytest_limit", "20") ?: "20",
                "20",
                InputType.TYPE_CLASS_NUMBER,
            )
            val timeoutInput = makeLabeledField(
                netCard,
                "Таймаут ответа домена (1–15 сек)",
                prefs.getString("byedpi_proxytest_timeout", "5") ?: "5",
                "5",
                InputType.TYPE_CLASS_NUMBER,
            )
            val sniInput = makeLabeledField(
                netCard,
                "SNI фейк-пакетов",
                prefs.getString("byedpi_proxytest_sni", "google.com") ?: "google.com",
                "google.com",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            )

            val listsCard = makeSectionCard("Списки проверяемых доменов", "#00F5D4")
            val listCheckboxes = mutableListOf<Pair<io.github.romanvht.byedpi.data.DomainList, MaterialCheckBox>>()
            for (dl in allLists) {
                val cb = MaterialCheckBox(ctx).apply {
                    text = "${dl.name} (${dl.domains.size})"
                    isChecked = dl.isActive
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 13f
                }
                listCheckboxes.add(dl to cb)
                listsCard.addView(cb)
            }
            val editCustomBtn = MaterialButton(
                ctx,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = "Редактировать «Свои домены» (byedpi.list)"
                textSize = 12f
                setTextColor(Color.parseColor("#00F5D4"))
                setOnClickListener {
                    showCustomDomainsDialog(ctx, viewLifecycleOwner.lifecycleScope) {
                        showMessage("Список byedpi.list обновлён")
                    }
                }
            }
            listsCard.addView(editCustomBtn)

            val cmdCard = makeSectionCard("Пользовательские стратегии тестера", "#A78BFA")
            val userCmdsSwitch = MaterialSwitch(ctx).apply {
                text = "Использовать свой список команд"
                isChecked = prefs.getBoolean("byedpi_proxytest_usercommands", false)
                setTextColor(Color.parseColor("#F1F5F9"))
                textSize = 13f
            }
            val userCmdsInput = EditText(ctx).apply {
                hint = "-o1 -a1 -r-5+se\n-s1 -o1 -At -f-1"
                setText(prefs.getString("byedpi_proxytest_commands", "") ?: "")
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 3
                maxLines = 6
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(Color.parseColor("#F1F5F9"))
                setHintTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                isEnabled = userCmdsSwitch.isChecked
                alpha = if (isEnabled) 1f else 0.5f
            }
            userCmdsSwitch.setOnCheckedChangeListener { _, checked ->
                userCmdsInput.isEnabled = checked
                userCmdsInput.alpha = if (checked) 1f else 0.5f
            }
            cmdCard.addView(userCmdsSwitch)
            cmdCard.addView(userCmdsInput)

            val scroll = ScrollView(ctx).apply { addView(root) }
            val dialog = MaterialAlertDialogBuilder(ctx, R.style.ThemeOverlay_WarpMihomo_GlassDialog)
                .setTitle("Опции ByeByeDPI")
                .setView(scroll)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена") { _, _ ->
                    AppLogger.ui("Закрыт диалог «Опции» ByeByeDPI (Отмена)")
                }
                .create()

            dialog.setOnShowListener {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val dVal = delayInput.text.toString().trim().toIntOrNull()
                    if (dVal == null || dVal !in 0..10) {
                        delayInput.error = "Введите число от 0 до 10"
                        return@setOnClickListener
                    }
                    val rVal = requestsInput.text.toString().trim().toIntOrNull()
                    if (rVal == null || rVal !in 1..20) {
                        requestsInput.error = "Введите число от 1 до 20"
                        return@setOnClickListener
                    }
                    val lVal = limitInput.text.toString().trim().toIntOrNull()
                    if (lVal == null || lVal !in 1..50) {
                        limitInput.error = "Введите число от 1 до 50"
                        return@setOnClickListener
                    }
                    val tVal = timeoutInput.text.toString().trim().toIntOrNull()
                    if (tVal == null || tVal !in 1..15) {
                        timeoutInput.error = "Введите число от 1 до 15"
                        return@setOnClickListener
                    }
                    val sniVal = cleanDomainLine(sniInput.text.toString()).ifEmpty { "google.com" }
                    val useCustomCmds = userCmdsSwitch.isChecked
                    val customCmds = userCmdsInput.text?.toString().orEmpty()

                    prefs.edit(commit = true) {
                        putString("byedpi_proxytest_delay", dVal.toString())
                        putString("byedpi_proxytest_requests", rVal.toString())
                        putString("byedpi_proxytest_limit", lVal.toString())
                        putString("byedpi_proxytest_timeout", tVal.toString())
                        putString("byedpi_proxytest_sni", sniVal)
                        putBoolean("byedpi_proxytest_usercommands", useCustomCmds)
                        putString("byedpi_proxytest_commands", customCmds)
                    }

                    dialog.dismiss()
                    viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                        withContext(Dispatchers.IO) {
                            val updatedLists = listCheckboxes.map { (dl, cb) ->
                                dl.copy(isActive = cb.isChecked)
                            }
                            DomainListUtils.saveLists(ctx, updatedLists)
                        }
                        val activeNames = listCheckboxes.filter { it.second.isChecked }.joinToString(",") { it.first.id }
                        val snapshot = "delay=$dVal,req=$rVal,limit=$lVal,timeout=$tVal,sni=$sniVal,userCmds=$useCustomCmds,lists=[$activeNames]"
                        store.saveByeDpiTestOptionsSnapshot(snapshot, "ByeDpiOptionsDialog")
                        AppLogger.byedpi("Сохранены опции ByeByeDPI: $snapshot")
                        showMessage("Настройки ByeByeDPI сохранены")
                    }
                }
            }
            dialog.show()
        }
    }

    private fun startStrategyTest() {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                // Stop Mihomo VPN if active so strategy testing hits direct network via SOCKS5 127.0.0.1:1080
                if (Remote.broadcasts.clashRunning) {
                    ctx.stopClashService()
                    delay(500)
                }
                ctx.getPreferences().edit(commit = true) {
                    putString("byedpi_proxy_ip", "127.0.0.1")
                    putString("byedpi_proxy_port", "1080")
                }
                TestService.start(ctx)
                AppLogger.byedpi("Запущен тестер стратегий ByeByeDPI (проверка через SOCKS5 127.0.0.1:1080)")
            } catch (e: Exception) {
                AppLogger.byedpi("Ошибка запуска тестера: ${e.message}", e)
                showError("Ошибка запуска тестера: ${e.message}")
            }
        }
    }

    private fun applyStrategyCommand(
        command: String,
        restartIfRunning: Boolean,
        forceStart: Boolean = false,
    ) {
        val ctx = requireContext()
        editArgs.setText(command)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                syncPrefs(command)
                store.saveByedpiStrategyCmd(command)
                withContext(Dispatchers.IO) {
                    cmdHistoryUtils.addCommand(command)
                }
                val isRunning = appStatus.first == AppStatus.Running
                if ((forceStart || restartIfRunning) && isRunning) {
                    val ok = ServiceManager.ensureProxyRunning(ctx, command)
                    if (ok) {
                        showMessage("Стратегия применена к активному VPN")
                    } else {
                        AppLogger.byedpi("Не удалось перезапустить прокси после смены стратегии: $command")
                        showError("Стратегия сохранена, но не удалось перезапустить прокси")
                    }
                } else {
                    AppLogger.byedpi("Сохранена стратегия ByeByeDPI: $command")
                    showMessage("Стратегия сохранена (активируется при запуске VPN)")
                }
            } catch (e: Exception) {
                AppLogger.byedpi("Ошибка применения стратегии: ${e.message}", e)
                showError("Ошибка применения стратегии: ${e.message}")
            }
        }
    }

    private fun syncPrefs(command: String) {
        requireContext().getPreferences().edit(commit = true) {
            putBoolean("byedpi_enable_cmd_settings", true)
            putString("byedpi_cmd_args", command)
            putString("byedpi_proxy_ip", "127.0.0.1")
            putString("byedpi_proxy_port", "1080")
        }
    }

    private fun renderTestState(state: TestState) {
        val testing = state.isRunning
        btnStartStopTest.text = when {
            state.isStopping -> "Остановка..."
            testing -> "Остановить тест"
            else -> "Запустить тест стратегий"
        }
        btnStartStopTest.isEnabled = !state.isStopping

        testProgressBar.visibility = if (testing) View.VISIBLE else View.GONE
        if (testing && state.strategies.isNotEmpty()) {
            testProgressBar.isIndeterminate = false
            testProgressBar.max = state.strategies.size
            testProgressBar.progress = state.strategies.count { it.isCompleted }
            txtTestProgress.text = "Тест стратегии ${state.currentStrategy} из ${state.strategies.size} (SOCKS5 127.0.0.1:1080)"
        } else if (state.failed) {
            txtTestProgress.text = "Ошибка выполнения теста стратегий"
        } else if (state.strategies.isNotEmpty()) {
            val best = state.strategies.maxByOrNull { it.successCount }
            val bestPct = if (best != null && best.totalRequests > 0) (best.successCount * 100) / best.totalRequests else 0
            txtTestProgress.text = "Протестировано ${state.strategies.size} стратегий • Лучшая: $bestPct% (нажмите для выбора)"
        } else {
            txtTestProgress.text = "Проверка выполняется строго через SOCKS5 127.0.0.1:1080"
        }

        strategyAdapter.setTestingState(testing)
        if (state.runId != renderedRunId || !testing || state.strategies.isNotEmpty()) {
            renderedRunId = state.runId
            strategyAdapter.updateStrategies(state.strategies)
        }
    }

    private fun showMessage(msg: String) {
        view?.let {
            val sb = Snackbar.make(it, msg, Snackbar.LENGTH_SHORT)
            activity?.findViewById<View>(R.id.floatingNavCard)?.let { anchor -> sb.anchorView = anchor }
            sb.show()
        }
    }

    private fun showError(msg: String) {
        view?.let {
            val sb = Snackbar.make(it, msg, Snackbar.LENGTH_LONG)
            activity?.findViewById<View>(R.id.floatingNavCard)?.let { anchor -> sb.anchorView = anchor }
            sb.show()
        }
    }

    companion object {
        private const val CUSTOM_BYEDPI_LIST_ID = "custom_byedpi"
        private const val CUSTOM_BYEDPI_LIST_NAME = "Свои домены (byedpi.list)"

        fun cleanDomainLine(raw: String): String {
            return raw.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore("#")
                .substringBefore(":")
                .removePrefix("*.")
                .trim()
                .lowercase()
        }

        fun showCustomDomainsDialog(
            context: Context,
            scope: CoroutineScope,
            onSaved: (() -> Unit)? = null,
        ) {
            scope.launch(AppLogger.uiExceptionHandler) {
                val store = WarpPreferencesStore(context)
                val existingStoreDomains = store.getState().byedpiCustomDomains
                val existingTesterDomains = withContext(Dispatchers.IO) {
                    DomainListUtils.syncLists(context)
                    DomainListUtils.getLists(context)
                        .firstOrNull { it.id == CUSTOM_BYEDPI_LIST_ID }
                        ?.domains
                        .orEmpty()
                }
                val initialDomains = (existingStoreDomains + existingTesterDomains)
                    .map(::cleanDomainLine)
                    .filter { it.isNotEmpty() }
                    .distinct()

                val density = context.resources.displayMetrics.density
                val pad = (18 * density).toInt()
                val container = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, (10 * density).toInt(), pad, 0)
                }
                val hintLabel = TextView(context).apply {
                    text = "По одному домену на строку (ссылки https://site.com/path очищаются автоматически до site.com):"
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, (8 * density).toInt())
                }
                val input = EditText(context).apply {
                    minLines = 6
                    maxLines = 12
                    hint = "youtube.com\ndiscord.com\nx.com"
                    setText(initialDomains.joinToString("\n"))
                    setSelection(text.length)
                }
                container.addView(hintLabel)
                container.addView(input)

                AppLogger.ui("Открыт модальный диалог «Свои домены» (${initialDomains.size} доменов)")
                MaterialAlertDialogBuilder(context)
                    .setTitle("Свои домены ByeByeDPI")
                    .setView(container)
                    .setPositiveButton("Сохранить") { _, _ ->
                        val cleaned = input.text?.toString()
                            ?.lines()
                            ?.map(::cleanDomainLine)
                            ?.filter { it.isNotEmpty() }
                            ?.distinct()
                            .orEmpty()
                        scope.launch(AppLogger.uiExceptionHandler) {
                            store.saveByedpiCustomDomains(cleaned, source = "ByeDpiDomainsDialog")
                            withContext(Dispatchers.IO) {
                                val updated = DomainListUtils.updateList(
                                    context,
                                    CUSTOM_BYEDPI_LIST_ID,
                                    CUSTOM_BYEDPI_LIST_NAME,
                                    cleaned,
                                )
                                if (!updated) {
                                    DomainListUtils.addList(context, CUSTOM_BYEDPI_LIST_NAME, cleaned)
                                    val lists = DomainListUtils.getAllLists(context).map { l ->
                                        if (l.name == CUSTOM_BYEDPI_LIST_NAME) l.copy(id = CUSTOM_BYEDPI_LIST_ID, isActive = true) else l
                                    }
                                    DomainListUtils.saveLists(context, lists)
                                }
                            }
                            AppLogger.ui("Сохранены свои домены ByeByeDPI: ${cleaned.size} шт. (${cleaned.take(5).joinToString(", ")})")
                            onSaved?.invoke()
                        }
                    }
                    .setNegativeButton("Отмена") { _, _ ->
                        AppLogger.ui("Закрыт диалог «Свои домены» без сохранения")
                    }
                    .show()
            }
        }
    }
}
