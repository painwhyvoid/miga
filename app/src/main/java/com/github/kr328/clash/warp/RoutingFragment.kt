package com.github.kr328.clash.warp

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import com.github.kr328.clash.util.withClash
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RoutingFragment : Fragment() {

    private lateinit var store: WarpPreferencesStore
    private lateinit var adapter: ServiceRouteAdapter
    private lateinit var txtBypassAppsCount: TextView
    private var currentState = WarpAppState()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_routing, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = WarpPreferencesStore(requireContext())

        val cardBypassApps: View = view.findViewById(R.id.cardBypassApps)
        txtBypassAppsCount = view.findViewById(R.id.txtBypassAppsCount)
        cardBypassApps.setOnClickListener {
            AppLogger.ui("Маршрутизация: открытие Split Tunneling (Приложения без VPN)")
            showSplitTunnelingDialog()
        }

        val recyclerView: RecyclerView = view.findViewById(R.id.servicesRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())

        adapter = ServiceRouteAdapter(
            categories = MihomoConfigBuilder.categories,
            onChannelSelected = { groupName, channelName ->
                AppLogger.ui("Клик смены маршрута: $groupName -> $channelName")
                viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                    store.saveServiceSelection(groupName, channelName, source = "RoutingFragment")
                    val vpnActive = Remote.broadcasts.clashRunning || MihomoApiClient.isControllerReachable()
                    if (vpnActive) {
                        runCatching {
                            withClash {
                                patchSelector(groupName, channelName)
                            }
                        }
                        val res = MihomoApiClient.switchProxy(groupName, channelName)
                        if (res.isSuccess) {
                            AppLogger.core("REST API мгновенно переключил $groupName -> $channelName (без перезапуска VPN)")
                            showMsg("Маршрут переключён на лету: $groupName → $channelName")
                        } else {
                            AppLogger.core("Ошибка REST API при переключении $groupName -> $channelName: ${res.exceptionOrNull()?.message}", res.exceptionOrNull())
                            showErr("Ошибка REST API Mihomo: ${res.exceptionOrNull()?.message}")
                        }
                    } else {
                        AppLogger.system("Маршрут сохранён: $groupName -> $channelName")
                        showMsg("Сохранено: $groupName → $channelName (применится при старте VPN)")
                    }
                }
            },
            onEditDomains = { groupName ->
                AppLogger.ui("Открытие диалога доменов для категории: $groupName")
                showEditDomainsDialog(groupName)
            },
        )
        recyclerView.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            store.stateFlow.collectLatest { state ->
                currentState = state
                txtBypassAppsCount.text = "Исключено пакетов: ${state.bypassedApps.size} • без флага TRANSPORT_VPN"
                val channels = MihomoConfigBuilder.availableChannels(state)
                adapter.updateData(channels, state.serviceSelections)
            }
        }
    }

    private data class InstalledAppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        val isRuDefault: Boolean,
    )

    private class BypassAppAdapter(
        private val selected: MutableSet<String>,
        private val onSelectionChanged: () -> Unit,
    ) : RecyclerView.Adapter<BypassAppAdapter.VH>() {

        private var items: List<InstalledAppEntry> = emptyList()

        fun submitList(list: List<InstalledAppEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val d = ctx.resources.displayMetrics.density
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
                isClickable = true
                isFocusable = true
            }
            val icon = ImageView(ctx).apply {
                val sz = (36 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginEnd = (10 * d).toInt()
                }
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (6 * d).toInt()
                }
            }
            val title = TextView(ctx).apply {
                textSize = 13.5f
                setTextColor(Color.parseColor("#F1F5F9"))
                maxLines = 1
            }
            val pkg = TextView(ctx).apply {
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
                maxLines = 1
            }
            textCol.addView(title)
            textCol.addView(pkg)
            val check = MaterialCheckBox(ctx).apply {
                text = "Без VPN"
                textSize = 11f
                setTextColor(Color.parseColor("#38BDF8"))
            }
            row.addView(icon)
            row.addView(textCol)
            row.addView(check)
            return VH(row, icon, title, pkg, check)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.icon.setImageDrawable(item.icon)
            holder.title.text = item.label
            holder.pkg.text = if (item.isRuDefault) "${item.packageName} • РФ" else item.packageName
            holder.check.setOnCheckedChangeListener(null)
            holder.check.isChecked = selected.contains(item.packageName)

            val toggle = { nextChecked: Boolean ->
                if (nextChecked) {
                    selected.add(item.packageName)
                } else {
                    selected.remove(item.packageName)
                }
                onSelectionChanged()
            }
            holder.check.setOnCheckedChangeListener { _, isChecked -> toggle(isChecked) }
            holder.itemView.setOnClickListener {
                val next = !holder.check.isChecked
                holder.check.isChecked = next
            }
        }

        override fun getItemCount(): Int = items.size

        class VH(
            view: View,
            val icon: ImageView,
            val title: TextView,
            val pkg: TextView,
            val check: MaterialCheckBox,
        ) : RecyclerView.ViewHolder(view)
    }

    private fun showSplitTunnelingDialog() {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, 0)
        }

        val summaryLabel = TextView(ctx).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        val searchInput = EditText(ctx).apply {
            hint = "Поиск приложения или пакета..."
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13.5f
            isSingleLine = true
        }
        val actionsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        }
        val btnAutoSelectRu = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Автовыбор РФ (1 клик)"
            textSize = 11.5f
            setTextColor(Color.parseColor("#38BDF8"))
            strokeColor = ColorStateList.valueOf(Color.parseColor("#6638BDF8"))
            cornerRadius = (12 * d).toInt()
            insetTop = 0
            insetBottom = 0
            minHeight = 0
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1.3f).apply {
                marginEnd = (6 * d).toInt()
            }
        }
        val btnClearAll = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Снять все"
            textSize = 11.5f
            setTextColor(Color.parseColor("#FB7185"))
            strokeColor = ColorStateList.valueOf(Color.parseColor("#66FB7185"))
            cornerRadius = (12 * d).toInt()
            insetTop = 0
            insetBottom = 0
            minHeight = 0
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 0.7f)
        }
        actionsRow.addView(btnAutoSelectRu)
        actionsRow.addView(btnClearAll)

        val loadingBar = ProgressBar(ctx).apply {
            isIndeterminate = true
            setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt())
        }
        val appsRecycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (330 * d).toInt(),
            )
            visibility = View.GONE
        }

        root.addView(summaryLabel)
        root.addView(searchInput)
        root.addView(actionsRow)
        root.addView(loadingBar)
        root.addView(appsRecycler)

        val selected = currentState.bypassedApps.toMutableSet()
        var allApps: List<InstalledAppEntry> = emptyList()

        fun refreshSummary() {
            val installedSelected = allApps.count { selected.contains(it.packageName) }
            summaryLabel.text = if (allApps.isEmpty()) {
                "В списке исключений: ${selected.size}"
            } else {
                "Выбрано: ${selected.size} (установлено на устройстве: $installedSelected)"
            }
        }

        lateinit var appAdapter: BypassAppAdapter
        fun applyFilter() {
            val q = searchInput.text?.toString()?.trim()?.lowercase().orEmpty()
            val filtered = if (q.isEmpty()) {
                allApps
            } else {
                allApps.filter {
                    it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
            appAdapter.submitList(filtered)
        }

        appAdapter = BypassAppAdapter(selected) { refreshSummary() }
        appsRecycler.adapter = appAdapter
        refreshSummary()

        btnAutoSelectRu.setOnClickListener {
            val detectedInstalled = allApps.filter { it.isRuDefault }.map { it.packageName }
            selected.addAll(ServiceStore.DEFAULT_RUSSIAN_BYPASS_PACKAGES)
            selected.addAll(detectedInstalled)
            allApps = allApps.sortedWith(
                compareByDescending<InstalledAppEntry> { selected.contains(it.packageName) }
                    .thenByDescending { it.isRuDefault }
                    .thenBy { it.label.lowercase() }
            )
            refreshSummary()
            applyFilter()
            AppLogger.ui("Split Tunneling: «Автовыбор РФ (1 клик)» — отмечено ${detectedInstalled.size} установленных РФ-приложений (всего ${selected.size})")
        }

        btnClearAll.setOnClickListener {
            selected.clear()
            allApps = allApps.sortedWith(
                compareByDescending<InstalledAppEntry> { it.isRuDefault }
                    .thenBy { it.label.lowercase() }
            )
            refreshSummary()
            applyFilter()
            AppLogger.ui("Split Tunneling: нажата кнопка «Снять все»")
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = applyFilter()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.ThemeOverlay_WarpMihomo_GlassDialog)
            .setTitle("Приложения без VPN")
            .setView(root)
            .setNegativeButton("Отмена") { _, _ ->
                AppLogger.ui("Split Tunneling: диалог закрыт без сохранения")
            }
            .setPositiveButton("Сохранить") { _, _ ->
                val toSave = selected.toSet()
                AppLogger.ui("Split Tunneling: сохранение ${toSave.size} исключённых пакетов")
                viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                    val wasRunning = Remote.broadcasts.clashRunning
                    store.saveBypassedApps(toSave, source = "RoutingFragment")
                    if (wasRunning) {
                        AppLogger.system("Split Tunneling: перезапуск VpnService для применения addDisallowedApplication (${toSave.size})")
                        showMsg("Исключения сохранены (${toSave.size}). Перезапуск VPN...")
                        ctx.stopClashService()
                        var waited = 0
                        while (Remote.broadcasts.clashRunning && waited < 2500) {
                            delay(150)
                            waited += 150
                        }
                        delay(250)
                        ctx.startClashService()
                    } else {
                        showMsg("Список «Без VPN» сохранён (${toSave.size} прил.)")
                    }
                }
            }
            .create()

        dialog.show()

        viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
            val loaded = withContext(Dispatchers.IO) {
                loadInstalledAppsForSplitTunnel(ctx.packageManager, ctx.packageName, selected)
            }
            if (!dialog.isShowing) return@launch
            allApps = loaded
            loadingBar.visibility = View.GONE
            appsRecycler.visibility = View.VISIBLE
            refreshSummary()
            applyFilter()
        }
    }

    private fun loadInstalledAppsForSplitTunnel(
        pm: PackageManager,
        selfPkg: String,
        selected: Set<String>,
    ): List<InstalledAppEntry> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchablePkgs = runCatching {
            pm.queryIntentActivities(launcherIntent, 0).mapNotNull { it.activityInfo?.packageName }.toSet()
        }.getOrDefault(emptySet())

        val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, InstalledAppEntry>()
        for (app in installed) {
            val pkg = app.packageName ?: continue
            if (pkg == selfPkg) continue
            val label = runCatching { pm.getApplicationLabel(app).toString().trim() }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: pkg
            val isUserApp = (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0
            val isRuDefault = ServiceStore.isRussianPresetApp(pkg, label)
            if (!isUserApp && !launchablePkgs.contains(pkg) && !isRuDefault && !selected.contains(pkg)) {
                continue
            }
            val icon = runCatching { pm.getApplicationIcon(app) }.getOrNull()
            map[pkg] = InstalledAppEntry(
                packageName = pkg,
                label = label,
                icon = icon,
                isRuDefault = isRuDefault,
            )
        }
        return map.values.sortedWith(
            compareByDescending<InstalledAppEntry> { selected.contains(it.packageName) }
                .thenByDescending { it.isRuDefault }
                .thenBy { it.label.lowercase() }
        )
    }

    private fun showEditDomainsDialog(groupName: String) {
        val isByeDpi = groupName == "ByeDPIList"
        val currentList = if (isByeDpi) currentState.byedpiCustomDomains else currentState.vpnCustomDomains
        val title = if (isByeDpi) "Свои домены (byedpi.list)" else "Свои домены (vpn-custom.list)"

        val density = resources.displayMetrics.density
        val pad = (18 * density).toInt()
        val container = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, (10 * density).toInt(), pad, 0)
        }
        val hintLabel = android.widget.TextView(requireContext()).apply {
            text = "По одному домену на строку (https:// и пути очищаются автоматически):"
            textSize = 12f
            setTextColor(android.graphics.Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, (8 * density).toInt())
        }
        val input = EditText(requireContext()).apply {
            minLines = 6
            maxLines = 12
            hint = "youtube.com\ndiscord.gg\nexample.org"
            setText(currentList.joinToString("\n"))
        }
        container.addView(hintLabel)
        container.addView(input)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val domains = input.text.toString().lines()
                    .map { ByeDpiFragment.cleanDomainLine(it) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                AppLogger.ui("Сохранение списка $groupName (${domains.size} доменов) из Маршрутизации")
                viewLifecycleOwner.lifecycleScope.launch(AppLogger.uiExceptionHandler) {
                    try {
                        if (isByeDpi) {
                            store.saveByedpiCustomDomains(domains, source = "RoutingFragment")
                        } else {
                            store.saveVpnCustomDomains(domains, source = "RoutingFragment")
                        }
                        val updated = store.getState()
                        WarpProfileSync.syncProfile(requireContext(), updated)
                        showMsg("Список сохранён (${domains.size} доменов)")
                    } catch (e: Exception) {
                        AppLogger.system("Ошибка сохранения доменов $groupName: ${e.message}", e)
                        showErr("Ошибка сохранения доменов: ${e.message}")
                    }
                }
            }
            .setNegativeButton("Отмена") { _, _ ->
                AppLogger.ui("Закрыт диалог редактирования доменов $groupName (Отмена)")
            }
            .show()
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
