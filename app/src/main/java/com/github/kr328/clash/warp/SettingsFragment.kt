package com.github.kr328.clash.warp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.github.kr328.clash.RestartReceiver
import com.github.kr328.clash.common.util.componentName
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.store.ServiceStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment() {

    private lateinit var store: WarpPreferencesStore
    private lateinit var serviceStore: ServiceStore

    private lateinit var switchDohDns: MaterialSwitch
    private lateinit var switchIpv6: MaterialSwitch
    private lateinit var switchAutostart: MaterialSwitch
    private lateinit var editPingTestUrl: TextInputEditText
    private lateinit var routingProgress: LinearProgressIndicator
    private lateinit var txtAppsLoading: TextView

    private val editableUrls = linkedMapOf<String, String>()
    private var allApps: List<AppToggleItem> = emptyList()
    private val selectedPackages = mutableSetOf<String>()
    private var appSearchQuery = ""
    private var appsAdapter: AppToggleAdapter? = null
    private var isUpdatingSwitches = false

    private val exportLogsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val content = AppLogger.readAllText()
                    requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("Не удалось открыть файл для записи")
                }
            }
            if (res.isSuccess) {
                AppLogger.system("Журнал работы экспортирован в файл")
                showMsg("Логи успешно экспортированы")
            } else {
                AppLogger.system("Ошибка экспорта логов: ${res.exceptionOrNull()?.message}", res.exceptionOrNull())
                showErr("Ошибка экспорта логов: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    data class AppToggleItem(
        val packageName: String,
        val label: String,
        val icon: Drawable,
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        store = WarpPreferencesStore(ctx)
        serviceStore = ServiceStore(ctx)

        switchDohDns = view.findViewById(R.id.switchDohDns)
        switchIpv6 = view.findViewById(R.id.switchIpv6)
        switchAutostart = view.findViewById(R.id.switchAutostart)
        editPingTestUrl = view.findViewById(R.id.editPingTestUrl)
        routingProgress = view.findViewById(R.id.routingProgress)
        txtAppsLoading = view.findViewById(R.id.txtAppsLoading)

        fun applyPingUrl(url: String) {
            val clean = url.trim()
            if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                showErr("Укажите корректный HTTP/HTTPS URL для пинга")
                return
            }
            AppLogger.ui("Настройки: выбор URL для HTTP GET-пинга -> $clean")
            editPingTestUrl.setText(clean)
            viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                store.savePingTestUrl(clean)
                AppLogger.ping("Сохранён URL для HTTP GET-пинга: $clean")
                showMsg("URL для пинга сохранён: $clean")
            }
        }

        view.findViewById<MaterialButton>(R.id.btnPresetGstatic).setOnClickListener {
            applyPingUrl("http://www.gstatic.com/generate_204")
        }
        view.findViewById<MaterialButton>(R.id.btnPresetCloudflare).setOnClickListener {
            applyPingUrl("https://cp.cloudflare.com/generate_204")
        }
        view.findViewById<MaterialButton>(R.id.btnPresetYoutube).setOnClickListener {
            applyPingUrl("https://www.youtube.com/generate_204")
        }
        view.findViewById<MaterialButton>(R.id.btnSavePingTestUrl).setOnClickListener {
            applyPingUrl(editPingTestUrl.text?.toString().orEmpty())
        }

        val receiverState = ctx.packageManager.getComponentEnabledSetting(RestartReceiver::class.componentName)
        switchAutostart.isChecked = receiverState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        switchAutostart.setOnCheckedChangeListener { _, isChecked ->
            val newState = if (isChecked) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            ctx.packageManager.setComponentEnabledSetting(
                RestartReceiver::class.componentName,
                newState,
                PackageManager.DONT_KILL_APP,
            )
            AppLogger.system("Автозапуск VPN при включении: $isChecked")
            showMsg(if (isChecked) "Автозапуск VPN включён" else "Автозапуск VPN отключён")
        }

        switchDohDns.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    store.saveUseDohDns(isChecked)
                    val updated = store.getState()
                    WarpProfileSync.syncProfile(ctx, updated)
                    AppLogger.system("Переключён DNS режим: ${if (isChecked) "DoH" else "Системный"}")
                    showMsg(if (isChecked) "DNS: DoH (1.1.1.1 / Google)" else "DNS: Системный")
                }.onFailure {
                    AppLogger.system("Ошибка переключения DNS: ${it.message}", it)
                    showErr("Ошибка применения DNS: ${it.message}")
                }
            }
        }

        switchIpv6.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    serviceStore.allowIpv6 = isChecked
                    store.saveEnableIpv6(isChecked)
                    val updated = store.getState()
                    WarpProfileSync.syncProfile(ctx, updated)
                    AppLogger.system("Переключена поддержка IPv6: $isChecked")
                    showMsg(if (isChecked) "IPv6 включён" else "IPv6 отключён")
                }.onFailure {
                    AppLogger.system("Ошибка переключения IPv6: ${it.message}", it)
                    showErr("Ошибка применения IPv6: ${it.message}")
                }
            }
        }

        view.findViewById<MaterialButton>(R.id.btnOpenLogs).setOnClickListener {
            AppLogger.ui("Настройки: нажата кнопка «Открыть логи»")
            showLogsDialog()
        }

        view.findViewById<MaterialButton>(R.id.btnExportLogs).setOnClickListener {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
            AppLogger.ui("Настройки: экспорт логов (.txt) miga_log_$stamp.txt")
            exportLogsLauncher.launch("miga_log_$stamp.txt")
        }

        val radioGroup: RadioGroup = view.findViewById(R.id.radioAccessMode)
        val radioAll: RadioButton = view.findViewById(R.id.radioModeAll)
        val radioAllow: RadioButton = view.findViewById(R.id.radioModeAllow)
        val radioDeny: RadioButton = view.findViewById(R.id.radioModeDeny)

        when (serviceStore.accessControlMode) {
            AccessControlMode.AcceptAll -> radioAll.isChecked = true
            AccessControlMode.AcceptSelected -> radioAllow.isChecked = true
            AccessControlMode.DenySelected -> radioDeny.isChecked = true
        }
        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.radioModeAllow -> AccessControlMode.AcceptSelected
                R.id.radioModeDeny -> AccessControlMode.DenySelected
                else -> AccessControlMode.AcceptAll
            }
            serviceStore.accessControlMode = mode
            AppLogger.system("Изменён режим Per-App VPN: $mode")
            showMsg("Режим Per-App VPN обновлён")
        }

        selectedPackages.addAll(serviceStore.accessControlPackages)
        val appsRv: RecyclerView = view.findViewById(R.id.appsRecyclerView)
        appsRv.layoutManager = LinearLayoutManager(ctx)
        appsAdapter = AppToggleAdapter(selectedPackages) { pkg, checked ->
            if (checked) selectedPackages.add(pkg) else selectedPackages.remove(pkg)
            serviceStore.accessControlPackages = selectedPackages.toSet()
        }
        appsRv.adapter = appsAdapter

        view.findViewById<TextInputEditText>(R.id.editAppSearch).doAfterTextChanged { text ->
            appSearchQuery = text?.toString()?.trim().orEmpty()
            filterApps()
        }

        loadInstalledApps()

        val rulesRv: RecyclerView = view.findViewById(R.id.ruleProvidersRecyclerView)
        rulesRv.layoutManager = LinearLayoutManager(ctx)

        viewLifecycleOwner.lifecycleScope.launch {
            store.stateFlow.collectLatest { state ->
                isUpdatingSwitches = true
                switchDohDns.isChecked = state.useDohDns
                switchIpv6.isChecked = state.enableIpv6
                isUpdatingSwitches = false

                if (!editPingTestUrl.hasFocus() && editPingTestUrl.text?.toString() != state.pingTestUrl) {
                    editPingTestUrl.setText(state.pingTestUrl)
                }

                if (editableUrls.isEmpty()) {
                    editableUrls.putAll(state.ruleProviderUrls)
                    rulesRv.adapter = RuleProviderAdapter(editableUrls.keys.toList(), editableUrls)
                }
            }
        }

        view.findViewById<MaterialButton>(R.id.btnSaveRules).setOnClickListener {
            AppLogger.ui("Настройки: нажата кнопка «Сохранить ссылки роутинга»")
            viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                try {
                    store.saveRuleProviderUrls(editableUrls.toMap())
                    val updated = store.getState()
                    WarpProfileSync.syncProfile(ctx, updated)
                    AppLogger.system("Ссылки roscomvpn-routing сохранены")
                    showMsg("Ссылки роутинга сохранены")
                } catch (e: Exception) {
                    AppLogger.system("Ошибка сохранения ссылок роутинга: ${e.message}", e)
                    showErr("Ошибка сохранения ссылок: ${e.message}")
                }
            }
        }

        view.findViewById<MaterialButton>(R.id.btnForceUpdateRules).setOnClickListener {
            AppLogger.ui("Настройки: нажата кнопка «Обновить базы маршрутизации сейчас»")
            routingProgress.visibility = View.VISIBLE
            viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                try {
                    store.saveRuleProviderUrls(editableUrls.toMap())
                    val updated = store.getState()
                    WarpProfileSync.syncProfile(ctx, updated)
                    if (!Remote.broadcasts.clashRunning) {
                        AppLogger.system("Ссылки роутинга обновлены; VPN не запущен для PUT /providers/rules")
                        showMsg("Ссылки сохранены. Подключите VPN для обновления баз через REST API.")
                    } else {
                        val results = MihomoApiClient.updateAllRuleProviders(editableUrls.keys)
                        val okCount = results.count { it.second.isSuccess }
                        val errCount = results.size - okCount
                        if (errCount == 0) {
                            AppLogger.core("Обновлены все rule-providers roscomvpn-routing ($okCount/${results.size})")
                            showMsg("Обновлены все базы ($okCount/${results.size})")
                        } else {
                            val firstErr = results.firstOrNull { it.second.isFailure }?.second?.exceptionOrNull()
                            AppLogger.core("Частичное обновление баз ($okCount/${results.size}): ${firstErr?.message}", firstErr)
                            showErr("Обновлено $okCount/${results.size}. Ошибка: ${firstErr?.message}")
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.core("Ошибка обновления баз маршрутизации: ${e.message}", e)
                    showErr("Ошибка обновления баз: ${e.message}")
                } finally {
                    routingProgress.visibility = View.GONE
                }
            }
        }
    }

    private fun loadInstalledApps() {
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = requireContext().packageManager
                val selfPkg = requireContext().packageName
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .filter { it.packageName != selfPkg && (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                    .map { info ->
                        AppToggleItem(
                            packageName = info.packageName,
                            label = pm.getApplicationLabel(info).toString(),
                            icon = pm.getApplicationIcon(info),
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
            allApps = loaded
            txtAppsLoading.visibility = View.GONE
            filterApps()
        }
    }

    private fun filterApps() {
        val filtered = if (appSearchQuery.isBlank()) {
            allApps
        } else {
            val q = appSearchQuery.lowercase()
            allApps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        }
        appsAdapter?.submitList(filtered)
    }

    private fun showLogsDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            val logText = withContext(Dispatchers.IO) {
                AppLogger.readAllText()
            }

            val tv = TextView(requireContext()).apply {
                text = logText
                textSize = 11f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(32, 24, 32, 24)
            }
            val scroll = ScrollView(requireContext()).apply {
                addView(tv)
                post { fullScroll(View.FOCUS_DOWN) }
            }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Журнал работы (Логи)")
                .setView(scroll)
                .setPositiveButton("Скопировать") { _, _ ->
                    val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MIGA_Logs", tv.text))
                    showMsg("Логи скопированы в буфер обмена")
                }
                .setNeutralButton("Очистить") { _, _ ->
                    AppLogger.clear()
                    showMsg("Журнал очищен")
                }
                .setNegativeButton("Закрыть", null)
                .show()
        }
    }

    private class AppToggleAdapter(
        private val selected: MutableSet<String>,
        private val onToggle: (String, Boolean) -> Unit,
    ) : RecyclerView.Adapter<AppToggleAdapter.VH>() {

        private var items: List<AppToggleItem> = emptyList()

        fun submitList(newItems: List<AppToggleItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_toggle, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.icon.setImageDrawable(item.icon)
            holder.label.text = item.label
            holder.pkg.text = item.packageName
            holder.checkbox.setOnCheckedChangeListener(null)
            holder.checkbox.isChecked = item.packageName in selected
            holder.checkbox.setOnCheckedChangeListener { _, checked ->
                onToggle(item.packageName, checked)
            }
            holder.itemView.setOnClickListener {
                holder.checkbox.isChecked = !holder.checkbox.isChecked
            }
        }

        override fun getItemCount(): Int = items.size

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.appIcon)
            val label: TextView = view.findViewById(R.id.appLabel)
            val pkg: TextView = view.findViewById(R.id.appPackage)
            val checkbox: MaterialCheckBox = view.findViewById(R.id.appCheckbox)
        }
    }

    private class RuleProviderAdapter(
        private val keys: List<String>,
        private val urls: MutableMap<String, String>,
    ) : RecyclerView.Adapter<RuleProviderAdapter.VH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_rule_provider, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val key = keys[position]
            holder.name.text = key
            holder.urlInput.setText(urls[key] ?: "")
            holder.urlInput.doAfterTextChanged { text ->
                urls[key] = text?.toString()?.trim() ?: ""
            }
        }

        override fun getItemCount(): Int = keys.size

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.ruleProviderName)
            val urlInput: TextInputEditText = view.findViewById(R.id.ruleProviderUrl)
        }
    }

    private fun showMsg(msg: String) {
        view?.let {
            val sb = Snackbar.make(it, msg, Snackbar.LENGTH_SHORT)
            activity?.findViewById<View>(R.id.floatingNavCard)?.let { anchor -> sb.anchorView = anchor }
            sb.show()
        }
    }

    private fun showErr(msg: String) {
        view?.let {
            val sb = Snackbar.make(it, msg, Snackbar.LENGTH_LONG)
            activity?.findViewById<View>(R.id.floatingNavCard)?.let { anchor -> sb.anchorView = anchor }
            sb.show()
        }
    }
}
