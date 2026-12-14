package com.github.kr328.clash.warp

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

data class ProfileCardItem(
    val id: String,
    val displayName: String,
    val protocolTag: String, // "WARP", "PROTON", "AWG", "VLESS", "HY2", "TUIC", "SS", "Trojan", "BYEDPI"
    val subtitle: String,
    val confContent: String,
    val isWarp: Boolean = false,
    val isProton: Boolean = false,
    val patchMode: String? = null,
    val activePort: Int? = null,
    val portOptions: List<Pair<Int, String>> = emptyList(),
    val cascadeViaWarp: Boolean = false,
    val warpNodeMode: String? = null,
    val isUriProfile: Boolean = false,
    val isByeDpi: Boolean = false,
    val isBuiltIn: Boolean = false,
    val pingResult: StoredPingResult? = null,
)

class WgProfileAdapter(
    private val onPing: (ProfileCardItem) -> Unit,
    private val onSwitchPatchMode: (ProfileCardItem) -> Unit,
    private val onSwitchPort: (ProfileCardItem, Int) -> Unit,
    private val onToggleProtonCascade: (ProfileCardItem, Boolean) -> Unit,
    private val onSwitchWarpNodeMode: (ProfileCardItem, String) -> Unit,
    private val onView: (ProfileCardItem) -> Unit,
    private val onExport: (ProfileCardItem) -> Unit,
    private val onDelete: (ProfileCardItem) -> Unit,
) : RecyclerView.Adapter<WgProfileAdapter.VH>() {

    private var items: List<ProfileCardItem> = emptyList()
    private val pingingIds = mutableSetOf<String>()

    fun submitList(newItems: List<ProfileCardItem>) {
        val oldItems = items
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldItems[oldItemPosition].id == newItems[newItemPosition].id

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldItems[oldItemPosition] == newItems[newItemPosition]
        })
        items = newItems
        diff.dispatchUpdatesTo(this)
    }

    fun setPinging(id: String, active: Boolean) {
        if (active) pingingIds.add(id) else pingingIds.remove(id)
        val idx = items.indexOfFirst { it.id == id }
        if (idx >= 0) notifyItemChanged(idx)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_wg_profile, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.name.text = item.displayName
        holder.details.text = item.subtitle
        holder.protoBadge.text = item.protocolTag.uppercase()

        val badgeColor = when (item.protocolTag.uppercase()) {
            "WARP" -> Color.parseColor("#38BDF8")
            "PROTON" -> Color.parseColor("#A78BFA")
            "AWG" -> Color.parseColor("#2DD4BF")
            "VLESS" -> Color.parseColor("#60A5FA")
            "HY2" -> Color.parseColor("#34D399")
            "TUIC" -> Color.parseColor("#FBBF24")
            "SS" -> Color.parseColor("#FB923C")
            "TROJAN" -> Color.parseColor("#F472B6")
            "BYEDPI" -> Color.parseColor("#FBBF24")
            else -> Color.parseColor("#38BDF8")
        }
        holder.protoBadge.setTextColor(badgeColor)
        holder.protoBadge.backgroundTintList = ColorStateList.valueOf(
            Color.argb(42, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor))
        )

        holder.icon.setImageResource(
            when {
                item.isWarp -> R.drawable.ic_cloud_warp
                item.isByeDpi -> R.drawable.ic_bolt_byedpi
                item.isUriProfile -> R.drawable.ic_link_add
                else -> R.drawable.ic_shield_vpn
            }
        )
        holder.icon.imageTintList = ColorStateList.valueOf(badgeColor)

        val isPinging = item.id in pingingIds
        holder.btnPingOne.isEnabled = !isPinging
        holder.btnPingOne.alpha = if (isPinging) 0.45f else 1.0f
        if (isPinging) {
            holder.pingBadge.text = "..."
            val c = Color.parseColor("#38BDF8")
            holder.pingBadge.setTextColor(c)
            holder.pingBadge.backgroundTintList = ColorStateList.valueOf(Color.argb(38, Color.red(c), Color.green(c), Color.blue(c)))
        } else {
            bindPingBadge(holder.pingBadge, item.pingResult)
        }

        holder.btnPingOne.setOnClickListener { onPing(item) }

        val supportsObfsModes = item.isProton || item.isWarp
        holder.btnSwitchPatchMode.visibility = if (supportsObfsModes) View.VISIBLE else View.GONE
        holder.btnSwitchPatchMode.setOnClickListener { onSwitchPatchMode(item) }

        if (item.portOptions.isNotEmpty()) {
            holder.warpPortRow.visibility = View.VISIBLE
            val slotButtons = listOf(
                holder.btnPort2408,
                holder.btnPort500,
                holder.btnPort1701,
                holder.btnPort4500,
            )
            for (idx in slotButtons.indices) {
                val btn = slotButtons[idx]
                val option = item.portOptions.getOrNull(idx)
                if (option == null) {
                    btn.visibility = View.GONE
                    btn.setOnClickListener(null)
                    continue
                }
                val (portNum, label) = option
                btn.visibility = View.VISIBLE
                btn.text = label
                btn.maxLines = 1
                val active = item.activePort == portNum
                val textColor = if (active) Color.parseColor("#00F5D4") else Color.parseColor("#94A3B8")
                val strokeColor = if (active) Color.parseColor("#8800F5D4") else Color.parseColor("#33FFFFFF")
                val fill = if (active) Color.argb(34, 0, 245, 212) else Color.TRANSPARENT
                btn.setTextColor(textColor)
                btn.strokeColor = ColorStateList.valueOf(strokeColor)
                btn.backgroundTintList = ColorStateList.valueOf(fill)
                btn.setOnClickListener { onSwitchPort(item, portNum) }
            }
        } else {
            holder.warpPortRow.visibility = View.GONE
        }

        if (item.isWarp) {
            holder.warpNodeModeRow.visibility = View.VISIBLE
            val isDme = item.warpNodeMode == WarpAppState.WARP_NODE_DME_ONLY
            bindModeButton(holder.btnWarpNodeForeign, active = !isDme)
            bindModeButton(holder.btnWarpNodeDme, active = isDme)
            holder.btnWarpNodeForeign.setOnClickListener {
                onSwitchWarpNodeMode(item, WarpAppState.WARP_NODE_FOREIGN)
            }
            holder.btnWarpNodeDme.setOnClickListener {
                onSwitchWarpNodeMode(item, WarpAppState.WARP_NODE_DME_ONLY)
            }
        } else {
            holder.warpNodeModeRow.visibility = View.GONE
            holder.btnWarpNodeForeign.setOnClickListener(null)
            holder.btnWarpNodeDme.setOnClickListener(null)
        }

        if (item.isProton) {
            holder.protonCascadeRow.visibility = View.VISIBLE
            holder.switchProtonCascade.setOnCheckedChangeListener(null)
            holder.switchProtonCascade.isChecked = item.cascadeViaWarp
            holder.txtProtonCascadeHint.text = if (item.cascadeViaWarp) {
                "Активно: трафик через Auto-WARP (MTU 1200)"
            } else {
                "Прямое подключение (MTU 1280)"
            }
            holder.switchProtonCascade.setOnCheckedChangeListener { _, isChecked ->
                onToggleProtonCascade(item, isChecked)
            }
        } else {
            holder.protonCascadeRow.visibility = View.GONE
            holder.switchProtonCascade.setOnCheckedChangeListener(null)
        }

        holder.btnView.setOnClickListener { onView(item) }
        holder.btnExport.setOnClickListener { onExport(item) }
        holder.btnExport.visibility = if (item.isBuiltIn) View.GONE else View.VISIBLE
        holder.btnDelete.visibility = if (item.isBuiltIn) View.GONE else View.VISIBLE
        holder.btnDelete.setOnClickListener { onDelete(item) }
    }

    private fun bindModeButton(btn: MaterialButton, active: Boolean) {
        val textColor = if (active) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8")
        val strokeColor = if (active) Color.parseColor("#8838BDF8") else Color.parseColor("#33FFFFFF")
        val fill = if (active) Color.argb(34, 56, 189, 248) else Color.TRANSPARENT
        btn.setTextColor(textColor)
        btn.strokeColor = ColorStateList.valueOf(strokeColor)
        btn.backgroundTintList = ColorStateList.valueOf(fill)
    }

    override fun getItemCount(): Int = items.size

    companion object {
        fun bindPingBadge(badge: TextView, result: StoredPingResult?) {
            val delay = result?.delayMs
            val (label, color) = when {
                result == null -> "—" to Color.parseColor("#94A3B8")
                delay == null || delay <= 0 -> "Не отвечает" to Color.parseColor("#FB7185")
                delay < 150 -> "$delay ms" to Color.parseColor("#22C55E")
                delay <= 350 -> "$delay ms" to Color.parseColor("#FBBF24")
                else -> "$delay ms" to Color.parseColor("#FB7185")
            }
            badge.text = label
            badge.setTextColor(color)
            badge.backgroundTintList = ColorStateList.valueOf(
                Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))
            )
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.profileIcon)
        val name: TextView = view.findViewById(R.id.profileName)
        val protoBadge: TextView = view.findViewById(R.id.profileProtoBadge)
        val pingBadge: TextView = view.findViewById(R.id.profilePingBadge)
        val btnPingOne: ImageButton = view.findViewById(R.id.btnPingOne)
        val details: TextView = view.findViewById(R.id.profileDetails)
        val warpPortRow: View = view.findViewById(R.id.warpPortSelectorRow)
        val btnPort2408: MaterialButton = view.findViewById(R.id.btnWarpPort2408)
        val btnPort500: MaterialButton = view.findViewById(R.id.btnWarpPort500)
        val btnPort1701: MaterialButton = view.findViewById(R.id.btnWarpPort1701)
        val btnPort4500: MaterialButton = view.findViewById(R.id.btnWarpPort4500)
        val warpNodeModeRow: View = view.findViewById(R.id.warpNodeModeRow)
        val btnWarpNodeForeign: MaterialButton = view.findViewById(R.id.btnWarpNodeForeign)
        val btnWarpNodeDme: MaterialButton = view.findViewById(R.id.btnWarpNodeDme)
        val protonCascadeRow: View = view.findViewById(R.id.protonCascadeRow)
        val switchProtonCascade: MaterialSwitch = view.findViewById(R.id.switchProtonCascade)
        val txtProtonCascadeHint: TextView = view.findViewById(R.id.txtProtonCascadeHint)
        val btnView: MaterialButton = view.findViewById(R.id.btnViewConf)
        val btnExport: MaterialButton = view.findViewById(R.id.btnExportConf)
        val btnDelete: MaterialButton = view.findViewById(R.id.btnDeleteConf)
        val btnSwitchPatchMode: MaterialButton = view.findViewById(R.id.btnSwitchPatchMode)
    }
}
