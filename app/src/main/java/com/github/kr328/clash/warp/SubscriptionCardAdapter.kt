package com.github.kr328.clash.warp

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SubscriptionCardAdapter(
    private val onPing: (SubscriptionProfile) -> Unit,
    private val onPingNode: (SubscriptionProfile, SubscriptionNode) -> Unit,
    private val onRefresh: (SubscriptionProfile) -> Unit,
    private val onOpenCabinet: (SubscriptionProfile) -> Unit,
    private val onDelete: (SubscriptionProfile) -> Unit,
) : RecyclerView.Adapter<SubscriptionCardAdapter.VH>() {

    private var items: List<SubscriptionProfile> = emptyList()
    private val expandedIds = mutableSetOf<String>()
    private val pingingSubIds = mutableSetOf<String>()
    private val pingingNodeKeys = mutableSetOf<String>()

    fun submitList(newItems: List<SubscriptionProfile>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun setPinging(subId: String, active: Boolean) {
        if (active) pingingSubIds.add(subId) else pingingSubIds.remove(subId)
        val idx = items.indexOfFirst { it.id == subId }
        if (idx >= 0) notifyItemChanged(idx)
    }

    fun setNodePinging(subId: String, nodeName: String, active: Boolean) {
        val key = "$subId::$nodeName"
        if (active) pingingNodeKeys.add(key) else pingingNodeKeys.remove(key)
        val idx = items.indexOfFirst { it.id == subId }
        if (idx >= 0) notifyItemChanged(idx)
    }

    fun expand(subId: String) {
        if (expandedIds.add(subId)) {
            val idx = items.indexOfFirst { it.id == subId }
            if (idx >= 0) notifyItemChanged(idx)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_subscription_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val sub = items[position]
        val ctx = holder.itemView.context

        holder.title.text = sub.title
        holder.nodeCountBadge.text = "${sub.nodes.size} серв."

        val usedBytes = sub.uploadBytes + sub.downloadBytes
        if (sub.totalBytes > 0L) {
            val fraction = (usedBytes.toDouble() / sub.totalBytes.toDouble()).coerceIn(0.0, 1.0)
            holder.trafficBar.progress = (fraction * 1000).toInt()
            holder.trafficBar.visibility = View.VISIBLE
            holder.trafficText.text = "${formatBytes(usedBytes)} / ${formatBytes(sub.totalBytes)}"
        } else {
            holder.trafficBar.progress = 1000
            holder.trafficBar.visibility = View.VISIBLE
            holder.trafficText.text = if (usedBytes > 0L) {
                "Использовано: ${formatBytes(usedBytes)} • Безлимит"
            } else {
                "Трафик: Безлимит"
            }
        }

        holder.expiry.text = if (sub.expireEpochSec > 0L) {
            val dateStr = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                .format(Date(sub.expireEpochSec * 1000L))
            "Истекает: $dateStr • ${sub.autoGroupName}"
        } else {
            "Бессрочно • ${sub.autoGroupName}"
        }

        val isPinging = sub.id in pingingSubIds
        holder.btnPing.text = if (isPinging) "Пинг..." else "Проверить пинг"
        holder.btnPing.isEnabled = !isPinging
        holder.btnPing.setOnClickListener { onPing(sub) }
        holder.btnRefresh.setOnClickListener { onRefresh(sub) }

        val hasCabinet = !sub.webPageUrl.isNullOrBlank() || !sub.supportUrl.isNullOrBlank()
        holder.btnCabinet.isEnabled = true
        holder.btnCabinet.alpha = if (hasCabinet) 1.0f else 0.5f
        holder.btnCabinet.setOnClickListener { onOpenCabinet(sub) }
        holder.btnDelete.setOnClickListener { onDelete(sub) }

        val isExpanded = sub.id in expandedIds
        holder.expandLabel.text = if (isExpanded) {
            "Скрыть серверы (${sub.nodes.size})"
        } else {
            "Серверы подписки (${sub.nodes.size})"
        }
        holder.expandArrow.rotation = if (isExpanded) 180f else 0f
        holder.nodesContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE

        holder.expandHeader.setOnClickListener {
            if (isExpanded) expandedIds.remove(sub.id) else expandedIds.add(sub.id)
            notifyItemChanged(holder.bindingAdapterPosition)
        }

        holder.nodesContainer.removeAllViews()
        if (isExpanded) {
            val sortedNodes = sub.nodes.sortedWith(
                compareBy<SubscriptionNode>(
                    { node ->
                        val ms = node.pingMs
                        when {
                            ms != null && ms > 0 -> 0
                            ms == null -> 1
                            else -> 2
                        }
                    },
                    { node -> node.pingMs?.takeIf { it > 0 } ?: Int.MAX_VALUE }
                )
            )
            val fastestNodeName = sortedNodes.firstOrNull { (it.pingMs ?: -1) > 0 }?.name
            val density = ctx.resources.displayMetrics.density

            for (node in sortedNodes) {
                val isFastest = node.name == fastestNodeName
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    if (isFastest) {
                        setBackgroundColor(Color.argb(26, 0, 245, 212))
                    }
                    setPadding(
                        (8 * density).toInt(),
                        (6 * density).toInt(),
                        (4 * density).toInt(),
                        (6 * density).toInt(),
                    )
                }

                val protoView = TextView(ctx).apply {
                    text = node.protocol
                    textSize = 10f
                    setTextColor(Color.parseColor("#38BDF8"))
                    setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                    setBackgroundResource(R.drawable.bg_protocol_badge)
                }

                val nameView = TextView(ctx).apply {
                    text = if (isFastest) "⚡ ${node.name}" else node.name
                    textSize = 12.5f
                    setTextColor(if (isFastest) Color.parseColor("#00F5D4") else Color.parseColor("#E2E8F0"))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = (8 * density).toInt()
                        marginEnd = (6 * density).toInt()
                    }
                }

                val nodePinging = isPinging || "${sub.id}::${node.name}" in pingingNodeKeys
                val pingBadge = TextView(ctx).apply {
                    textSize = 10.5f
                    setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                    setBackgroundResource(R.drawable.bg_protocol_badge)
                    if (nodePinging) {
                        text = "..."
                        val c = Color.parseColor("#38BDF8")
                        setTextColor(c)
                        backgroundTintList = ColorStateList.valueOf(Color.argb(38, Color.red(c), Color.green(c), Color.blue(c)))
                    } else {
                        val stored = when {
                            node.pingMs == null -> null
                            node.pingMs > 0 -> StoredPingResult(delayMs = node.pingMs)
                            else -> StoredPingResult(delayMs = -1, error = node.pingError ?: "Не отвечает")
                        }
                        WgProfileAdapter.bindPingBadge(this, stored)
                    }
                }

                val singlePingBtn = ImageButton(ctx).apply {
                    setImageResource(R.drawable.ic_speed)
                    imageTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                    setBackgroundColor(Color.TRANSPARENT)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    isEnabled = !nodePinging
                    alpha = if (nodePinging) 0.45f else 1.0f
                    contentDescription = "Пинг ${node.name}"
                    val sizePx = (28 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginStart = (4 * density).toInt()
                    }
                    setPadding((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
                    setOnClickListener { onPingNode(sub, node) }
                }

                row.addView(protoView)
                row.addView(nameView)
                row.addView(pingBadge)
                row.addView(singlePingBtn)
                holder.nodesContainer.addView(row)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    private fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L).toDouble()
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        return when {
            b >= gb -> String.format(Locale.US, "%.1f ГБ", b / gb)
            b >= mb -> String.format(Locale.US, "%.0f МБ", b / mb)
            else -> String.format(Locale.US, "%.0f КБ", b / 1024.0)
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.subTitle)
        val expiry: TextView = view.findViewById(R.id.subExpiry)
        val nodeCountBadge: TextView = view.findViewById(R.id.subNodeCountBadge)
        val trafficBar: LinearProgressIndicator = view.findViewById(R.id.subTrafficBar)
        val trafficText: TextView = view.findViewById(R.id.subTrafficText)
        val btnPing: MaterialButton = view.findViewById(R.id.btnSubPing)
        val btnRefresh: MaterialButton = view.findViewById(R.id.btnSubRefresh)
        val btnCabinet: MaterialButton = view.findViewById(R.id.btnSubCabinet)
        val btnDelete: MaterialButton = view.findViewById(R.id.btnSubDelete)
        val expandHeader: View = view.findViewById(R.id.subExpandHeader)
        val expandLabel: TextView = view.findViewById(R.id.subExpandLabel)
        val expandArrow: ImageView = view.findViewById(R.id.subExpandArrow)
        val nodesContainer: LinearLayout = view.findViewById(R.id.subNodesContainer)
    }
}
