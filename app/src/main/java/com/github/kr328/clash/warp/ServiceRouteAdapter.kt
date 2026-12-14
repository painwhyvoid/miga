package com.github.kr328.clash.warp

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.google.android.material.button.MaterialButton

class ServiceRouteAdapter(
    private val categories: List<MihomoConfigBuilder.ServiceCategory>,
    private val onChannelSelected: (groupName: String, channelName: String) -> Unit,
    private val onEditDomains: (groupName: String) -> Unit,
) : RecyclerView.Adapter<ServiceRouteAdapter.ViewHolder>() {

    private var availableChannels: List<String> = listOf(
        MihomoConfigBuilder.PROXY_BYEDPI,
        MihomoConfigBuilder.PROXY_DIRECT,
    )
    private var selections: Map<String, String> = emptyMap()

    fun updateData(channels: List<String>, currentSelections: Map<String, String>) {
        val channelsChanged = availableChannels != channels
        val selectionsChanged = selections != currentSelections
        availableChannels = channels
        selections = currentSelections
        if (channelsChanged) {
            notifyDataSetChanged()
        } else if (selectionsChanged) {
            // Avoid full rebind while dropdown is closing unless a stored selection differs
            for (i in categories.indices) {
                notifyItemChanged(i, PAYLOAD_SELECTION_ONLY)
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_SELECTION_ONLY)) {
            val category = categories[position]
            val currentChannel = MihomoConfigBuilder.effectiveChannel(category, selections, availableChannels)
            val displayLabel = formatChannelLabel(category.groupName, currentChannel)
            if (holder.dropdown.text?.toString() != displayLabel) {
                applyChannelIcon(holder.icon, currentChannel)
                holder.dropdown.setText(displayLabel, false)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    companion object {
        private const val PAYLOAD_SELECTION_ONLY = "selection_only"
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_service_route, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val category = categories[position]
        holder.title.text = category.displayName
        holder.subtitle.text = category.subtitle

        val isCustomList = category.groupName == "ByeDPIList" || category.groupName == "VpnCustomList"
        holder.btnEditDomains.visibility = if (isCustomList) View.VISIBLE else View.GONE
        holder.btnEditDomains.setOnClickListener { onEditDomains(category.groupName) }

        val currentChannel = MihomoConfigBuilder.effectiveChannel(category, selections, availableChannels)
        val displayLabels = availableChannels.map { formatChannelLabel(category.groupName, it) }

        applyChannelIcon(holder.icon, currentChannel)

        val adapter = ArrayAdapter(
            holder.itemView.context,
            android.R.layout.simple_dropdown_item_1line,
            displayLabels,
        )
        holder.dropdown.setAdapter(adapter)
        holder.dropdown.setText(formatChannelLabel(category.groupName, currentChannel), false)
        holder.dropdown.setOnItemClickListener { _, _, idx, _ ->
            val chosen = availableChannels[idx]
            applyChannelIcon(holder.icon, chosen)
            onChannelSelected(category.groupName, chosen)
        }
    }

    private fun formatChannelLabel(groupName: String, channel: String): String {
        if (groupName == "Speedtest" && channel == MihomoConfigBuilder.PROXY_BYEDPI) {
            return "${MihomoConfigBuilder.PROXY_BYEDPI.removeSuffix(")")} — нужен зарубежный IP)"
        }
        return channel
    }

    override fun getItemCount(): Int = categories.size

    private fun applyChannelIcon(iconView: ImageView, channel: String) {
        val (res, tint) = when {
            channel == MihomoConfigBuilder.PROXY_AUTO_WARP -> R.drawable.ic_cloud_warp to Color.parseColor("#38BDF8")
            channel == MihomoConfigBuilder.PROXY_BYEDPI -> R.drawable.ic_bolt_byedpi to Color.parseColor("#FBBF24")
            channel == MihomoConfigBuilder.PROXY_DIRECT -> R.drawable.ic_globe_direct to Color.parseColor("#94A3B8")
            channel.startsWith("Авто:") -> R.drawable.ic_link_add to Color.parseColor("#00F5D4")
            else -> R.drawable.ic_shield_vpn to Color.parseColor("#A78BFA")
        }
        iconView.setImageResource(res)
        iconView.imageTintList = ColorStateList.valueOf(tint)
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.channelIcon)
        val title: TextView = view.findViewById(R.id.serviceTitle)
        val subtitle: TextView = view.findViewById(R.id.serviceSubtitle)
        val btnEditDomains: MaterialButton = view.findViewById(R.id.btnEditDomains)
        val dropdown: AutoCompleteTextView = view.findViewById(R.id.channelDropdown)
    }
}
