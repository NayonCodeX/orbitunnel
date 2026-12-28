package com.nayoncodex.orbitunnel

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.TrafficStats
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var store: ServerStore
    private var servers: List<ServerConfig> = emptyList()

    private val pages = mutableListOf<View>()
    private val navItems = mutableListOf<LinearLayout>()
    private var currentTab = 0

    // Home widgets
    private lateinit var statusPillText: TextView
    private lateinit var statusDot: View
    private lateinit var orbitButton: OrbitButton
    private lateinit var socksPillText: TextView
    private lateinit var homeServerName: TextView
    private lateinit var homeServerSub: TextView
    private lateinit var homeServerChip: TextView
    private lateinit var downloadSpeed: TextView
    private lateinit var uploadSpeed: TextView
    private lateinit var downloadSpark: SparkView
    private lateinit var uploadSpark: SparkView
    private lateinit var sessionTime: TextView
    private lateinit var dataUsed: TextView
    private lateinit var encryptionText: TextView
    private lateinit var autoReconnectSwitch: Switch

    private lateinit var serverListContainer: LinearLayout
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView

    private val handler = Handler(Looper.getMainLooper())
    private var lastRx = -1L
    private var lastTx = -1L
    private var baseRx = -1L
    private var baseTx = -1L
    private var pendingConnectServerId: String? = null
    private var protocolFilter: Protocol? = null
    private lateinit var protocolChipsRow: LinearLayout
    private lateinit var filterChipsRow: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private var pulseOn = false

    private val statusListener: (TunnelStatus) -> Unit = { status ->
        runOnUiThread { renderStatus(status) }
    }
    private val logListener: () -> Unit = {
        runOnUiThread { renderLogs() }
    }
    private val ticker = object : Runnable {
        override fun run() {
            tickStats()
            pulseStatusDot()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Pal.apply(prefs.themeMode)
        if (prefs.secureScreen) {
            window.setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE
            )
        }
        store = ServerStore(this)
        servers = store.load()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor(Pal.bgTop), Color.parseColor(Pal.bgMid), Color.parseColor(Pal.bgBottom))
            )
        }
        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        pages.add(buildHomePage())
        pages.add(buildServersPage())
        pages.add(buildLogsPage())
        pages.add(buildSettingsPage())
        pages.forEach { content.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        root.addView(buildBottomNav())
        setContentView(root)
        showTab(0)
        refreshServers()
        renderStatus(TunnelManager.status)
        renderLogs()
        UpdateManager.check(this, manual = false)
    }

    override fun onResume() {
        super.onResume()
        TunnelManager.addListener(statusListener)
        LogStore.addListener(logListener)
        handler.post(ticker)
        renderStatus(TunnelManager.status)
    }

    override fun onPause() {
        super.onPause()
        TunnelManager.removeListener(statusListener)
        LogStore.removeListener(logListener)
        handler.removeCallbacks(ticker)
    }

    // ---------- helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Fits small screens (e.g. Galaxy A10s 720p) without clipping. */
    private fun orbitSizeDp(): Int {
        val widthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        return minOf(290, (widthDp - 64).coerceAtLeast(210))
    }

    private fun text(
        value: String, sizeSp: Float, color: String = Pal.text,
        bold: Boolean = false, gravity: Int = Gravity.START
    ): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        this.gravity = gravity
        includeFontPadding = true
    }

    private fun card(radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(Color.parseColor(Pal.card))
        setStroke(dp(1), Color.parseColor(Pal.border))
    }

    private fun pillBg(color: String): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(999).toFloat()
        setColor(Color.parseColor(Pal.pill))
        setStroke(dp(1), Color.parseColor(color))
    }

    private fun icon(resId: Int, sizeDp: Int, tint: String = Pal.text): ImageView =
        ImageView(this).apply {
            setImageResource(resId)
            setColorFilter(Color.parseColor(tint))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun column(paddingDp: Int = 18): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
    }

    private fun row(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    private fun space(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
    }

    private fun chip(value: String, color: String = Pal.accent): TextView =
        text(value, 12f, color, bold = true).apply {
            background = pillBg(color)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }

    private fun actionButton(label: String, iconRes: Int, onClick: () -> Unit): LinearLayout {
        val button = row(Gravity.CENTER).apply {
            background = card(14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            setOnClickListener { onClick() }
        }
        button.addView(icon(iconRes, 18, Pal.accent))
        button.addView(text("  $label", 14f, Pal.text, bold = true))
        return button
    }

    private fun scrollPage(content: LinearLayout): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }

    private fun selectedServer(): ServerConfig? =
        servers.firstOrNull { it.id == prefs.selectedServerId } ?: servers.firstOrNull()

    // ---------- bottom nav ----------

    private fun buildBottomNav(): LinearLayout {
        val nav = row().apply {
            setBackgroundColor(Color.parseColor(Pal.nav))
            setPadding(dp(10), dp(8), dp(10), dp(12))
        }
        val items = listOf(
            Triple(R.drawable.ic_home, "হোম", 0),
            Triple(R.drawable.ic_globe, "সার্ভার", 1),
            Triple(R.drawable.ic_logs, "লগ", 2),
            Triple(R.drawable.ic_settings, "সেটিংস", 3)
        )
        for ((iconRes, label, index) in items) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                isClickable = true
                setOnClickListener { showTab(index) }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            item.addView(icon(iconRes, 24))
            item.addView(text(label, 12f, Pal.muted, gravity = Gravity.CENTER))
            navItems.add(item)
            nav.addView(item)
        }
        return nav
    }

    private fun showTab(index: Int) {
        currentTab = index
        pages.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { i, item ->
            item.background = if (i == index) GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor(Pal.cardAlt))
                setStroke(dp(1), Color.parseColor(Pal.borderStrong))
            } else null
            val iconView = item.getChildAt(0) as ImageView
            val labelView = item.getChildAt(1) as TextView
            iconView.setColorFilter(Color.parseColor(if (i == index) Pal.accent else Pal.muted))
            labelView.setTextColor(Color.parseColor(if (i == index) Pal.text else Pal.muted))
        }
        if (index == 2) renderLogs()
    }

    // ---------- home ----------

    private fun buildHomePage(): View {
        val page = column(18)

        // Header
        val header = row()
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        }
        header.addView(logo)
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val title = SpannableString("OrbiTunnel").apply {
            setSpan(ForegroundColorSpan(Pal.current.textColor), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Color.parseColor(Pal.accent)), 4, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Color.parseColor(Pal.violet)), 7, 10, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        titleColumn.addView(TextView(this).apply {
            text = title; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
        })
        titleColumn.addView(text("SECURE • FAST • PRIVATE", 11f, Pal.muted, bold = true))
        header.addView(titleColumn)
        val updateBtn = icon(R.drawable.ic_refresh, 26, Pal.muted).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            contentDescription = "আপডেট চেক"
            setOnClickListener { UpdateManager.check(this@MainActivity, manual = true) }
        }
        header.addView(updateBtn)
        page.addView(header)
        page.addView(space(14))

        // Status pill
        val pill = row(Gravity.CENTER).apply {
            background = pillBg("#1E7A6B")
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#8A94B8"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
        }
        pill.addView(statusDot)
        statusPillText = text("  বন্ধ আছে", 14f, Pal.soft, bold = true)
        pill.addView(statusPillText)
        val pillWrap = row(Gravity.CENTER)
        pillWrap.addView(pill)
        page.addView(pillWrap)
        page.addView(space(10))

        // Big orbit connect button
        orbitButton = OrbitButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(orbitSizeDp().let { dp(it) }, orbitSizeDp().let { dp(it) }).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            contentDescription = "কানেক্ট / ডিসকানেক্ট"
            setOnClickListener { onConnectTap() }
        }
        val orbitWrap = row(Gravity.CENTER)
        orbitWrap.addView(orbitButton)
        page.addView(orbitWrap)
        page.addView(space(6))

        socksPillText = chip("সার্ভার বাছুন", Pal.dim)
        val socksWrap = row(Gravity.CENTER)
        socksWrap.addView(socksPillText)
        page.addView(socksWrap)
        page.addView(space(14))

        // Protocol selector
        page.addView(text("প্রোটোকল বাছুন", 13f, Pal.muted, bold = true))
        page.addView(space(6))
        protocolChipsRow = row()
        page.addView(protocolChipsRow)
        renderProtocolChips()
        page.addView(space(16))

        // Server card
        val serverCard = row().apply {
            background = card()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            setOnClickListener { showTab(1) }
        }
        val serverIconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor(Pal.cardAlt))
            }
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        }
        serverIconWrap.addView(icon(R.drawable.ic_globe, 30, Pal.accent).apply {
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
        })
        serverCard.addView(serverIconWrap)
        val serverTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        homeServerName = text("কোনো সার্ভার নেই", 19f, Pal.text, bold = true)
        homeServerSub = text("সার্ভার যোগ করতে ট্যাপ করুন", 13f, Pal.muted)
        serverTexts.addView(homeServerName)
        serverTexts.addView(homeServerSub)
        serverCard.addView(serverTexts)
        homeServerChip = chip("SSH")
        serverCard.addView(homeServerChip)
        serverCard.addView(icon(R.drawable.ic_chevron, 22, Pal.muted))
        page.addView(serverCard)
        page.addView(space(14))

        // Speed cards
        val speedRow = row()
        val downCard = speedCard("Download", R.drawable.ic_download, Pal.accent)
        downloadSpeed = downCard.second
        downloadSpark = downCard.third
        val upCard = speedCard("Upload", R.drawable.ic_upload, Pal.violet)
        uploadSpeed = upCard.second
        uploadSpark = upCard.third
        speedRow.addView(downCard.first, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(7)
        })
        speedRow.addView(upCard.first, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(7)
        })
        page.addView(speedRow)
        page.addView(space(14))

        // Session row
        val sessionCard = row().apply {
            background = card()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        sessionTime = statBlock(sessionCard, R.drawable.ic_clock, "Session Time", "00:00:00", Pal.accent)
        dataUsed = statBlock(sessionCard, R.drawable.ic_database, "Data Used", "0 B", Pal.violet)
        encryptionText = statBlock(sessionCard, R.drawable.ic_shield, "Protocol", "—", Pal.accent)
        page.addView(sessionCard)
        page.addView(space(14))

        // Auto-reconnect row
        val reconnectCard = row().apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor(Pal.gradA), Color.parseColor(Pal.gradB))
            ).apply { cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        reconnectCard.addView(icon(R.drawable.ic_shield, 26, Pal.accent))
        val reconnectTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        reconnectTexts.addView(text("Auto-Reconnect", 16f, Pal.text, bold = true))
        reconnectTexts.addView(text("সংযোগ ছিন্ন হলে আবার কানেক্ট করবে", 12f, Pal.muted))
        reconnectCard.addView(reconnectTexts)
        autoReconnectSwitch = Switch(this).apply {
            isChecked = prefs.autoReconnect
            setOnCheckedChangeListener { _, checked -> prefs.autoReconnect = checked }
        }
        reconnectCard.addView(autoReconnectSwitch)
        page.addView(reconnectCard)
        page.addView(space(14))

        // Honesty note
        val note = column(14).apply { background = card() }
        note.addView(text("কীভাবে কাজ করে", 15f, Pal.accent, bold = true))
        note.addView(text(
            "SSH ও Trojan / VMess / VLESS / Shadowsocks — সব প্রোটোকলেই আসল নেটিভ কোরে কানেক্ট হয় " +
                "(Xray কোর), আর TUN দিয়ে পুরো ফোনের ট্রাফিক টানেলে যায়। SlowDNS/Payload ফিল্ড সেভ হয়, " +
                "কিন্তু ওই মোডে কানেক্ট হয় না — শুধু কনফিগ সেভ হয়।",
            13f, Pal.soft2
        ))
        page.addView(note)
        page.addView(space(10))
        page.addView(text(
            "Made by Nayon Ahamed (NayonCodeX)", 12f, Pal.faint,
            gravity = Gravity.CENTER
        ))
        return scrollPage(page)
    }

    private fun speedCard(
        label: String, iconRes: Int, color: String
    ): Triple<LinearLayout, TextView, SparkView> {
        val cardView = column(14).apply { background = card() }
        val head = row()
        head.addView(icon(iconRes, 22, color))
        head.addView(text("  $label", 14f, Pal.muted, bold = true))
        cardView.addView(head)
        val value = text("0 B/s", 24f, Pal.text, bold = true)
        cardView.addView(value)
        val spark = SparkView(this, Color.parseColor(color)).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44))
        }
        cardView.addView(spark)
        return Triple(cardView, value, spark)
    }

    private fun statBlock(
        parent: LinearLayout, iconRes: Int, label: String, value: String, color: String
    ): TextView {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val head = row()
        head.addView(icon(iconRes, 18, color))
        head.addView(text(" $label", 11f, Pal.muted, bold = true))
        block.addView(head)
        val valueView = text(value, 16f, Pal.text, bold = true)
        block.addView(valueView)
        parent.addView(block)
        return valueView
    }

    private fun renderProtocolChips() {
        if (!::protocolChipsRow.isInitialized) return
        protocolChipsRow.removeAllViews()
        val selected = selectedServer()?.protocol
        for (protocol in Protocol.values()) {
            val active = protocol == selected
            val chipView = text(protocol.label, 12f, if (active) Pal.accent else Pal.muted, bold = true).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.parseColor(if (active) Pal.cardSelected else Pal.pill))
                    setStroke(dp(if (active) 2 else 1),
                        Color.parseColor(if (active) Pal.accent else Pal.border))
                }
                setPadding(dp(10), dp(7), dp(10), dp(7))
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener {
                    val match = Logic.sortServers(servers).firstOrNull { it.protocol == protocol }
                    if (match != null) {
                        prefs.selectedServerId = match.id
                        refreshServers(); renderStatus(TunnelManager.status)
                    } else {
                        Toast.makeText(this@MainActivity,
                            "${protocol.label} সার্ভার নেই — যোগ করুন", Toast.LENGTH_SHORT).show()
                        showTab(1)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginEnd = dp(4)
                }
            }
            protocolChipsRow.addView(chipView)
        }
    }

    // ---------- servers ----------

    private fun buildServersPage(): View {
        val page = column(18)
        val header = row()
        header.addView(text("সার্ভার", 24f, Pal.text, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(actionButton("যোগ করুন", R.drawable.ic_plus) { showServerEditor(null) })
        page.addView(header)
        page.addView(space(12))

        val actions1 = row()
        actions1.addView(actionButton("ইমপোর্ট", R.drawable.ic_import) { showImportMenu() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        actions1.addView(actionButton("এক্সপোর্ট", R.drawable.ic_export) { showExportMenu() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        page.addView(actions1)
        page.addView(space(10))
        val actions2 = row()
        actions2.addView(actionButton("শেয়ার", R.drawable.ic_share) { shareAllServers() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        actions2.addView(actionButton("লক এক্সপোর্ট", R.drawable.ic_lock) { lockExportAll() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        page.addView(actions2)
        page.addView(space(10))
        page.addView(actionButton("সব সার্ভার পিং করুন", R.drawable.ic_refresh) { pingAll() })
        page.addView(space(12))
        filterChipsRow = row()
        page.addView(filterChipsRow)
        renderFilterChips()
        page.addView(space(14))

        serverListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(serverListContainer)
        page.addView(space(8))
        page.addView(text("সাম্প্রতিক হিস্ট্রি", 16f, Pal.text, bold = true))
        page.addView(space(8))
        historyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(historyContainer)
        renderHistory()
        return scrollPage(page)
    }

    private fun renderFilterChips() {
        if (!::filterChipsRow.isInitialized) return
        filterChipsRow.removeAllViews()
        val options = listOf<Pair<String, Protocol?>>("সব" to null) +
            Protocol.values().map { it.label to it as Protocol? }
        for ((label, protocol) in options) {
            val active = protocolFilter == protocol
            val chipView = text(label, 11f, if (active) Pal.accent else Pal.muted, bold = true).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.parseColor(if (active) Pal.cardSelected else Pal.pill))
                    setStroke(dp(if (active) 2 else 1),
                        Color.parseColor(if (active) Pal.accent else Pal.border))
                }
                setPadding(dp(6), dp(6), dp(6), dp(6))
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { protocolFilter = protocol; renderFilterChips(); refreshServers() }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) }
            }
            filterChipsRow.addView(chipView)
        }
    }

    private fun renderHistory() {
        if (!::historyContainer.isInitialized) return
        historyContainer.removeAllViews()
        val entries = HistoryStore(this).load().takeLast(5).reversed()
        if (entries.isEmpty()) {
            historyContainer.addView(text("এখনো কোনো কানেকশন হিস্ট্রি নেই", 13f, Pal.muted))
            return
        }
        val fmt = java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US)
        for (entry in entries) {
            val rowView = row().apply {
                background = card(12)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            rowView.addView(text(fmt.format(java.util.Date(entry.atMs)), 12f, Pal.muted))
            rowView.addView(text("  ${entry.serverName} — ${entry.result}", 13f, Pal.soft))
            historyContainer.addView(rowView)
            historyContainer.addView(space(6))
        }
    }

    /** Real TCP-connect latency measurement (no fake numbers). */
    private fun measureLatency(server: ServerConfig, done: (Long) -> Unit) {
        Thread {
            val started = System.currentTimeMillis()
            val ms = try {
                java.net.Socket().use {
                    it.connect(java.net.InetSocketAddress(server.host, server.port), 5000)
                }
                System.currentTimeMillis() - started
            } catch (_: Exception) { -2L }
            runOnUiThread { done(ms) }
        }.start()
    }

    private fun pingServer(server: ServerConfig) {
        Toast.makeText(this, "পিং হচ্ছে… ${server.name}", Toast.LENGTH_SHORT).show()
        measureLatency(server) { ms ->
            if (ms < 0) {
                Toast.makeText(this, "${server.name}: পৌঁছানো যাচ্ছে না", Toast.LENGTH_LONG).show()
            } else {
                store.save(servers.map { if (it.id == server.id) it.copy(lastLatencyMs = ms) else it })
                refreshServers()
                Toast.makeText(this, "${server.name}: ${Logic.latencyLabel(ms)}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pingAll() {
        if (servers.isEmpty()) {
            Toast.makeText(this, "সার্ভার নেই", Toast.LENGTH_SHORT).show(); return
        }
        Toast.makeText(this, "সব সার্ভার পিং হচ্ছে…", Toast.LENGTH_SHORT).show()
        val snapshot = servers
        Thread {
            val results = snapshot.associate { server ->
                val started = System.currentTimeMillis()
                val ms = try {
                    java.net.Socket().use {
                        it.connect(java.net.InetSocketAddress(server.host, server.port), 5000)
                    }
                    System.currentTimeMillis() - started
                } catch (_: Exception) { -1L }
                server.id to ms
            }
            runOnUiThread {
                store.save(servers.map { it.copy(lastLatencyMs = results[it.id] ?: it.lastLatencyMs) })
                refreshServers()
                Toast.makeText(this, "পিং শেষ", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun refreshServers() {
        servers = store.load()
        if (prefs.selectedServerId.isBlank() && servers.isNotEmpty()) {
            prefs.selectedServerId = servers.first().id
        }
        serverListContainer.removeAllViews()
        if (servers.isEmpty()) {
            val empty = column(20).apply { background = card(); gravity = Gravity.CENTER }
            empty.addView(icon(R.drawable.ic_server, 44, Pal.dim).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            })
            empty.addView(text("কোনো সার্ভার নেই", 17f, Pal.text, bold = true, gravity = Gravity.CENTER))
            empty.addView(text(
                "নিজের সার্ভারের তথ্য দিয়ে যোগ করুন, অথবা কনফিগ ইমপোর্ট করুন।",
                13f, Pal.muted, gravity = Gravity.CENTER
            ))
            serverListContainer.addView(empty)
        }
        val visible = Logic.sortServers(servers)
            .filter { protocolFilter == null || it.protocol == protocolFilter }
        if (servers.isNotEmpty() && visible.isEmpty()) {
            serverListContainer.addView(text("এই প্রোটোকলের সার্ভার নেই", 14f, Pal.muted))
            serverListContainer.addView(space(10))
        }
        for (server in visible) {
            serverListContainer.addView(serverCard(server))
            serverListContainer.addView(space(10))
        }
        renderHomeServer()
        renderProtocolChips()
        renderHistory()
    }

    private fun serverCard(server: ServerConfig): View {
        val selected = server.id == prefs.selectedServerId
        val cardView = column(14).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor(if (selected) Pal.cardSelected else Pal.card))
                setStroke(dp(if (selected) 2 else 1),
                    Color.parseColor(if (selected) Pal.accent else Pal.border))
            }
            isClickable = true
            setOnClickListener {
                prefs.selectedServerId = server.id
                refreshServers()
                renderStatus(TunnelManager.status)
            }
        }
        val top = row()
        top.addView(icon(R.drawable.ic_server, 26, if (selected) Pal.accent else Pal.muted))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        texts.addView(text(server.name, 17f, Pal.text, bold = true))
        texts.addView(text(
            "${server.host}:${server.port}" +
                if (server.username.isNotBlank()) " • ${server.username}" else "",
            13f, Pal.muted
        ))
        top.addView(texts)
        top.addView(icon(R.drawable.ic_star, 22, if (server.favorite) "#FFC857" else Pal.faint).apply {
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = "ফেভারিট"
            isClickable = true
            setOnClickListener {
                store.save(servers.map {
                    if (it.id == server.id) it.copy(favorite = !it.favorite) else it
                })
                refreshServers()
            }
        })
        if (server.isLocked) top.addView(icon(R.drawable.ic_lock, 20, "#FFC857"))
        top.addView(chip(server.protocol.label))
        if (selected) {
            top.addView(icon(R.drawable.ic_check, 22, Pal.accent).apply {
                setPadding(dp(6), 0, 0, 0)
            })
        }
        cardView.addView(top)

        val meta = mutableListOf<String>()
        Logic.daysLeft(server.expiryDate, System.currentTimeMillis())?.let { days ->
            meta.add(if (days < 0) "মেয়াদ শেষ (${server.expiryDate})"
                     else "মেয়াদ: ${server.expiryDate} ($days দিন বাকি)")
        }
        if (server.slowDnsNs.isNotBlank()) meta.add("SlowDNS NS: ${server.slowDnsNs}")
        if (server.udpGwPort > 0) meta.add("UDPGW: ${server.udpGwPort}")
        if (server.customDns.isNotBlank()) meta.add("DNS: ${server.customDns}")
        meta.add(Logic.latencyLabel(server.lastLatencyMs))
        if (server.connectCount > 0) meta.add("${server.connectCount} বার কানেক্ট")
        if (meta.isNotEmpty()) {
            cardView.addView(space(6))
            cardView.addView(text(meta.joinToString("  •  "), 12f,
                if (Logic.isExpired(server.expiryDate, System.currentTimeMillis())) "#FF7A90" else Pal.muted))
        }

        cardView.addView(space(10))
        val buttons = row()
        buttons.addView(actionButton("এডিট", R.drawable.ic_edit) {
            withUnlock(server) { showServerEditor(server) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
        buttons.addView(actionButton("শেয়ার", R.drawable.ic_share) {
            withUnlock(server) { shareServers(listOf(server)) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        buttons.addView(actionButton("পিং", R.drawable.ic_refresh) {
            pingServer(server)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        buttons.addView(actionButton("মুছুন", R.drawable.ic_delete) {
            withUnlock(server) { confirmDelete(server) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(5) })
        cardView.addView(buttons)
        return cardView
    }

    private fun renderHomeServer() {
        val server = selectedServer()
        if (server == null) {
            homeServerName.text = "কোনো সার্ভার নেই"
            homeServerSub.text = "সার্ভার যোগ করতে ট্যাপ করুন"
            homeServerChip.text = "—"
            encryptionText.text = "—"
        } else {
            homeServerName.text = server.name
            val days = Logic.daysLeft(server.expiryDate, System.currentTimeMillis())
            homeServerSub.text = "${server.host}:${server.port}" +
                if (days != null) "  •  " + if (days < 0) "মেয়াদ শেষ" else "$days দিন বাকি" else ""
            homeServerChip.text = server.protocol.label
            encryptionText.text = server.protocol.label
        }
    }

    private fun confirmDelete(server: ServerConfig) {
        AlertDialog.Builder(this)
            .setTitle("সার্ভার মুছবেন?")
            .setMessage("\"${server.name}\" মুছে ফেলা হবে।")
            .setPositiveButton("মুছুন") { _, _ ->
                store.save(servers.filter { it.id != server.id })
                if (prefs.selectedServerId == server.id) prefs.selectedServerId = ""
                refreshServers()
                Toast.makeText(this, "মুছে ফেলা হয়েছে", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("না", null)
            .show()
    }

    /** Runs [action] after unlocking a locked config (password check). */
    private fun withUnlock(server: ServerConfig, action: () -> Unit) {
        if (!server.isLocked) { action(); return }
        val input = EditText(this).apply {
            hint = "লক পাসওয়ার্ড"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("কনফিগ লক করা")
            .setMessage("\"${server.name}\" খুলতে পাসওয়ার্ড দিন।")
            .setView(input)
            .setPositiveButton("খুলুন") { _, _ ->
                if (Logic.verifyLock(server.lockHash, input.text.toString())) action()
                else Toast.makeText(this, "পাসওয়ার্ড ভুল", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    // ---------- logs ----------

    private fun buildLogsPage(): View {
        val page = column(18)
        val header = row()
        header.addView(text("লগ", 24f, Pal.text, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(actionButton("কপি", R.drawable.ic_copy) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("OrbiTunnel logs", LogStore.all().joinToString("\n")))
            Toast.makeText(this, "লগ কপি হয়েছে", Toast.LENGTH_SHORT).show()
        })
        page.addView(header)
        page.addView(space(10))
        val actions = row()
        actions.addView(actionButton("শেয়ার", R.drawable.ic_share) {
            shareText(LogStore.all().joinToString("\n"), "OrbiTunnel লগ")
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        actions.addView(actionButton("মুছুন", R.drawable.ic_delete) { LogStore.clear() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        page.addView(actions)
        page.addView(space(12))
        logText = text("লগ খালি", 12f, Pal.logText).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.25f)
        }
        val logCard = column(14).apply { background = card() }
        logCard.addView(logText)
        logScroll = ScrollView(this)
        logScroll.addView(logCard)
        page.addView(logScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        return page
    }

    private fun renderLogs() {
        if (!::logText.isInitialized) return
        val lines = LogStore.all()
        logText.text = if (lines.isEmpty()) "লগ খালি" else lines.joinToString("\n")
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- settings ----------

    private fun buildSettingsPage(): View {
        val page = column(18)
        page.addView(text("সেটিংস", 24f, Pal.text, bold = true))
        page.addView(space(14))

        val settingsCard = column(16).apply { background = card() }
        val reconnectRow = row()
        val reconnectTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        reconnectTexts.addView(text("Auto-Reconnect", 16f, Pal.text, bold = true))
        reconnectTexts.addView(text("সংযোগ ছিন্ন হলে ৩ বার পর্যন্ত আবার চেষ্টা", 12f, Pal.muted))
        reconnectRow.addView(reconnectTexts)
        reconnectRow.addView(Switch(this).apply {
            isChecked = prefs.autoReconnect
            setOnCheckedChangeListener { _, checked ->
                prefs.autoReconnect = checked
                if (::autoReconnectSwitch.isInitialized) autoReconnectSwitch.isChecked = checked
            }
        })
        settingsCard.addView(reconnectRow)
        settingsCard.addView(space(16))

        val themeRow = row()
        val themeTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        themeTexts.addView(text("লাইট মোড", 16f, Pal.text, bold = true))
        themeTexts.addView(text("বেগুনি/সায়ান প্রিমিয়াম থিম — ডার্ক বা লাইট", 12f, Pal.muted))
        themeRow.addView(themeTexts)
        themeRow.addView(Switch(this).apply {
            isChecked = prefs.themeMode == "light"
            setOnCheckedChangeListener { _, checked ->
                prefs.themeMode = if (checked) "light" else "dark"
                recreate()
            }
        })
        settingsCard.addView(themeRow)
        settingsCard.addView(space(16))

        val secureRow = row()
        val secureTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        secureTexts.addView(text("স্ক্রিন সুরক্ষা", 16f, Pal.text, bold = true))
        secureTexts.addView(text("স্ক্রিনশট/রেকর্ডিং আটকাবে (পরের চালু থেকে)", 12f, Pal.muted))
        secureRow.addView(secureTexts)
        secureRow.addView(Switch(this).apply {
            isChecked = prefs.secureScreen
            setOnCheckedChangeListener { _, checked -> prefs.secureScreen = checked }
        })
        settingsCard.addView(secureRow)
        settingsCard.addView(space(16))

        settingsCard.addView(text("কানেক্ট টাইমআউট (সেকেন্ড)", 16f, Pal.text, bold = true))
        settingsCard.addView(text("5–60 সেকেন্ডের মধ্যে সার্ভার সাড়া না দিলে ব্যর্থ দেখাবে", 12f, Pal.muted))
        val timeoutInput = EditText(this).apply {
            setText(prefs.connectTimeoutSec.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Pal.current.textColor)
            setHintTextColor(Color.parseColor(Pal.faint))
        }
        settingsCard.addView(timeoutInput)
        settingsCard.addView(space(8))
        settingsCard.addView(actionButton("টাইমআউট সেভ করুন", R.drawable.ic_check) {
            val sec = timeoutInput.text.toString().toIntOrNull()
            if (sec == null || sec !in 5..60) {
                Toast.makeText(this, "5–60 সেকেন্ড দিন", Toast.LENGTH_SHORT).show()
            } else {
                prefs.connectTimeoutSec = sec
                Toast.makeText(this, "সেভ হয়েছে", Toast.LENGTH_SHORT).show()
            }
        })
        settingsCard.addView(space(16))

        settingsCard.addView(text("SOCKS5 পোর্ট", 16f, Pal.text, bold = true))
        settingsCard.addView(text("SSH টানেলের লোকাল প্রক্সি পোর্ট (1024–65535)", 12f, Pal.muted))
        val portInput = EditText(this).apply {
            setText(prefs.socksPort.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Pal.current.textColor)
            setHintTextColor(Color.parseColor(Pal.faint))
        }
        settingsCard.addView(portInput)
        settingsCard.addView(space(8))
        settingsCard.addView(actionButton("পোর্ট সেভ করুন", R.drawable.ic_check) {
            val port = portInput.text.toString().toIntOrNull()
            if (port == null || port !in 1024..65535) {
                Toast.makeText(this, "পোর্ট 1024–65535 দিন", Toast.LENGTH_SHORT).show()
            } else {
                prefs.socksPort = port
                Toast.makeText(this, "সেভ হয়েছে — পরের কানেক্ট থেকে চালু", Toast.LENGTH_SHORT).show()
            }
        })
        settingsCard.addView(space(16))

        settingsCard.addView(text("Custom DNS", 16f, Pal.text, bold = true))
        settingsCard.addView(text("ডিফল্ট DNS (সার্ভারভিত্তিক DNS থাকলে সেটাই আগে)", 12f, Pal.muted))
        val dnsInput = EditText(this).apply {
            setText(prefs.customDns)
            hint = "যেমন 1.1.1.1"
            setTextColor(Pal.current.textColor)
            setHintTextColor(Color.parseColor(Pal.faint))
        }
        settingsCard.addView(dnsInput)
        settingsCard.addView(space(8))
        settingsCard.addView(actionButton("DNS সেভ করুন", R.drawable.ic_check) {
            val dns = dnsInput.text.toString().trim()
            if (dns.isNotEmpty() && !Logic.isValidHost(dns)) {
                Toast.makeText(this, "DNS ঠিকমতো দিন (যেমন 1.1.1.1)", Toast.LENGTH_SHORT).show()
            } else {
                prefs.customDns = dns
                Toast.makeText(this, "DNS সেভ হয়েছে", Toast.LENGTH_SHORT).show()
            }
        })
        page.addView(settingsCard)
        page.addView(space(14))

        val coreCard = column(16).apply { background = card() }
        coreCard.addView(text("প্রোটোকল কোর", 16f, Pal.text, bold = true))
        coreCard.addView(space(6))
        coreCard.addView(text("SSH — চালু (আসল টানেল + SOCKS5)", 14f, Pal.accent))
        coreCard.addView(text("Trojan / VMess / VLESS / Shadowsocks — নেটিভ Xray কোরে চালু", 14f, Pal.accent))
        coreCard.addView(text("SlowDNS / Payload / UDPGW — শুধু কনফিগ সেভ হয়, কানেক্ট হয় না", 14f, Pal.muted))
        page.addView(coreCard)
        page.addView(space(14))

        val diagCard = column(16).apply { background = card() }
        diagCard.addView(text("ডায়াগনস্টিকস", 16f, Pal.text, bold = true))
        diagCard.addView(text(
            "বাছা সার্ভারের আসল পরীক্ষা: DNS, TCP, SSL/TLS, WebSocket, HTTP CONNECT, UDPGW, কোর।",
            12f, Pal.muted))
        diagCard.addView(space(8))
        val diagResult = text("", 13f, Pal.soft)
        diagCard.addView(actionButton("পরীক্ষা চালান", R.drawable.ic_shield) {
            diagResult.text = "পরীক্ষা চলছে…"
            val server = selectedServer()
            Thread {
                val checks = Diagnostics.run(server, prefs.connectTimeoutSec * 1000)
                runOnUiThread {
                    diagResult.text = checks.joinToString("\n") {
                        (if (it.ok) "✓ " else "✗ ") + it.name + " — " + it.detail
                    }
                }
            }.start()
        })
        diagCard.addView(space(8))
        diagCard.addView(diagResult)
        page.addView(diagCard)
        page.addView(space(14))

        page.addView(actionButton("আপডেট চেক করুন", R.drawable.ic_refresh) {
            UpdateManager.check(this, manual = true)
        })
        page.addView(space(14))

        val about = column(16).apply { background = card() }
        val aboutHead = row()
        aboutHead.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        val aboutTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        aboutTexts.addView(text("OrbiTunnel", 18f, Pal.text, bold = true))
        aboutTexts.addView(text("ভার্সন ${versionName()}", 13f, Pal.muted))
        aboutHead.addView(aboutTexts)
        about.addView(aboutHead)
        about.addView(space(10))
        about.addView(text("Made by Nayon Ahamed (NayonCodeX)", 14f, Pal.soft, bold = true))
        about.addView(space(10))
        val links = row()
        links.addView(actionButton("GitHub", R.drawable.ic_globe) {
            openUrl("https://github.com/NayonCodeX")
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        links.addView(actionButton("Facebook", R.drawable.ic_globe) {
            openUrl("https://www.facebook.com/NayonAhamedOfficial")
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        about.addView(links)
        page.addView(about)
        return scrollPage(page)
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
    } catch (e: Exception) { "1.0.0" }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "লিংক খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- connect / status / stats ----------

    private fun onConnectTap() {
        val status = TunnelManager.status
        when (status.state) {
            TunnelState.CONNECTED, TunnelState.CONNECTING -> {
                startService(Intent(this, OrbiVpnService::class.java)
                    .setAction(OrbiVpnService.ACTION_DISCONNECT))
            }
            TunnelState.DISCONNECTING -> { /* wait */ }
            else -> {
                val server = selectedServer()
                if (server == null) {
                    Toast.makeText(this, "আগে সার্ভার যোগ করুন", Toast.LENGTH_SHORT).show()
                    showTab(1)
                    return
                }
                val error = Logic.validate(server)
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    return
                }
                if (Logic.isExpired(server.expiryDate, System.currentTimeMillis())) {
                    Toast.makeText(this, "এই সার্ভারের মেয়াদ শেষ", Toast.LENGTH_LONG).show()
                    return
                }
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS
                    )
                }
                pendingConnectServerId = server.id
                val prepareIntent = VpnService.prepare(this)
                if (prepareIntent != null) {
                    startActivityForResult(prepareIntent, REQ_VPN_PERMISSION)
                } else {
                    startTunnel(server.id)
                }
            }
        }
    }

    private fun startTunnel(serverId: String) {
        val intent = Intent(this, OrbiVpnService::class.java)
            .setAction(OrbiVpnService.ACTION_CONNECT)
            .putExtra(OrbiVpnService.EXTRA_SERVER_ID, serverId)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN_PERMISSION -> {
                val serverId = pendingConnectServerId
                pendingConnectServerId = null
                if (resultCode == RESULT_OK && serverId != null) {
                    startTunnel(serverId)
                } else {
                    Toast.makeText(this, "VPN অনুমতি ছাড়া কানেক্ট হবে না", Toast.LENGTH_LONG).show()
                }
            }
            REQ_IMPORT_FILE -> {
                if (resultCode == RESULT_OK) {
                    val uri = data?.data ?: return
                    threadRead(uri) { text -> importFromText(text) }
                }
            }
            REQ_EXPORT_FILE -> {
                if (resultCode == RESULT_OK) {
                    val uri = data?.data ?: return
                    val text = pendingExportText ?: return
                    pendingExportText = null
                    threadWrite(uri, text)
                }
            }
        }
    }

    private var pendingExportText: String? = null

    private fun threadRead(uri: Uri, onText: (String) -> Unit) {
        Thread {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw Exception("empty")
                runOnUiThread { onText(text) }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "ফাইল পড়া যায়নি", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun threadWrite(uri: Uri, text: String) {
        Thread {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ?: throw Exception("no stream")
                runOnUiThread { Toast.makeText(this, "এক্সপোর্ট হয়েছে", Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "এক্সপোর্ট ব্যর্থ", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    private fun renderStatus(status: TunnelStatus) {
        if (!::orbitButton.isInitialized) return
        orbitButton.setState(status.state)
        val (dotColor, label) = when (status.state) {
            TunnelState.CONNECTED -> "#00E676" to "কানেক্টেড"
            TunnelState.CONNECTING -> "#FFC857" to "কানেক্ট হচ্ছে…"
            TunnelState.DISCONNECTING -> "#FFC857" to "বন্ধ হচ্ছে…"
            TunnelState.ERROR -> "#FF7A90" to "ত্রুটি"
            TunnelState.DISCONNECTED -> "#8A94B8" to "বন্ধ আছে"
        }
        (statusDot.background as GradientDrawable).setColor(Color.parseColor(dotColor))
        val protocol = status.server?.protocol?.label ?: selectedServer()?.protocol?.label ?: ""
        statusPillText.text = "  $label" + if (protocol.isNotBlank()) "  •  $protocol" else ""
        socksPillText.text = when (status.state) {
            TunnelState.CONNECTED -> "SOCKS5  127.0.0.1:${status.socksPort}"
            TunnelState.ERROR -> status.message.ifBlank { "ত্রুটি হয়েছে" }
            else -> selectedServer()?.let { "${it.host}:${it.port}" } ?: "সার্ভার বাছুন"
        }
        if (status.state != TunnelState.CONNECTED) {
            downloadSpeed.text = "0 B/s"
            uploadSpeed.text = "0 B/s"
            if (status.state == TunnelState.DISCONNECTED || status.state == TunnelState.ERROR) {
                sessionTime.text = "00:00:00"
                dataUsed.text = "0 B"
                baseRx = -1; baseTx = -1; lastRx = -1; lastTx = -1
                downloadSpark.clear(); uploadSpark.clear()
            }
        }
        renderHomeServer()
    }

    /** Animated status dot pulse while connecting/connected. */
    private fun pulseStatusDot() {
        if (!::statusDot.isInitialized) return
        val state = TunnelManager.status.state
        if (state == TunnelState.CONNECTING || state == TunnelState.CONNECTED) {
            pulseOn = !pulseOn
            val scale = if (pulseOn) 1.45f else 1.0f
            statusDot.animate().scaleX(scale).scaleY(scale).setDuration(420).start()
        } else {
            statusDot.scaleX = 1f; statusDot.scaleY = 1f
        }
    }

    private fun tickStats() {
        val status = TunnelManager.status
        if (status.state != TunnelState.CONNECTED) return
        val uid = android.os.Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        if (rx < 0 || tx < 0) return
        if (baseRx < 0) { baseRx = rx; baseTx = tx; lastRx = rx; lastTx = tx }
        val downPerSec = (rx - lastRx).coerceAtLeast(0)
        val upPerSec = (tx - lastTx).coerceAtLeast(0)
        lastRx = rx; lastTx = tx
        downloadSpeed.text = Logic.formatSpeed(downPerSec)
        uploadSpeed.text = Logic.formatSpeed(upPerSec)
        downloadSpark.push(downPerSec.toFloat())
        uploadSpark.push(upPerSec.toFloat())
        sessionTime.text = Logic.formatDuration(System.currentTimeMillis() - status.connectedSinceMs)
        dataUsed.text = Logic.formatBytes((rx - baseRx) + (tx - baseTx))
    }

    // ---------- server editor ----------

    private fun field(
        parent: LinearLayout, label: String, value: String,
        hint: String = "", numeric: Boolean = false, password: Boolean = false,
        multiline: Boolean = false
    ): EditText {
        parent.addView(text(label, 13f, Pal.muted, bold = true))
        val input = EditText(this).apply {
            setText(value)
            this.hint = hint
            setTextColor(Pal.current.textColor)
            setHintTextColor(Color.parseColor(Pal.faint))
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric -> InputType.TYPE_CLASS_NUMBER
                multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiline) minLines = 2
        }
        parent.addView(input)
        parent.addView(space(8))
        return input
    }

    private fun sectionTitle(parent: LinearLayout, title: String) {
        parent.addView(space(6))
        parent.addView(text(title, 15f, Pal.accent, bold = true))
        parent.addView(space(6))
    }

    private fun showServerEditor(existing: ServerConfig?) {
        val form = column(16)
        val scroll = ScrollView(this).apply { addView(form) }

        sectionTitle(form, "মূল তথ্য")
        val nameInput = field(form, "নাম", existing?.name ?: "", "যেমন Singapore-1")
        form.addView(text("প্রোটোকল", 13f, Pal.muted, bold = true))
        val protocolSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                Protocol.values().map { it.label }
            )
            setSelection(Protocol.values().indexOf(existing?.protocol ?: Protocol.SSH))
        }
        form.addView(protocolSpinner)
        form.addView(space(8))
        val hostInput = field(form, "হোস্ট / IP", existing?.host ?: "", "server.example.com")
        val portInput = field(
            form, "পোর্ট",
            (existing?.port ?: 22).toString(), "22", numeric = true
        )
        val usernameInput = field(form, "ইউজারনেম / UUID-এর জন্য খালি রাখুন", existing?.username ?: "")
        val passwordInput = field(
            form, "পাসওয়ার্ড / UUID", existing?.password ?: "",
            password = true
        )
        val sniInput = field(form, "SNI (Trojan/VLESS)", existing?.sni ?: "")
        val methodInput = field(
            form, "Encryption Method (Shadowsocks)",
            existing?.encryptionMethod ?: "", "aes-256-gcm"
        )

        sectionTitle(form, "ট্রান্সপোর্ট (Xray)")
        val networkInput = field(form, "Network (tcp/ws/grpc/xhttp)", existing?.network ?: "tcp", "ws")
        val pathInput = field(form, "Path (ws/xhttp)", existing?.path ?: "", "/")
        val hostHeaderInput = field(form, "Host Header", existing?.hostHeader ?: "")
        val serviceNameInput = field(form, "gRPC Service Name", existing?.serviceName ?: "", "grpc")
        val securityInput = field(form, "Security (tls/none/reality)", existing?.security ?: "", "tls")
        val flowInput = field(form, "Flow (VLESS)", existing?.flow ?: "", "xtls-rprx-vision")
        val fingerprintInput = field(form, "Fingerprint (uTLS)", existing?.fingerprint ?: "", "chrome")
        val publicKeyInput = field(form, "REALITY Public Key", existing?.publicKey ?: "")
        val shortIdInput = field(form, "REALITY Short ID", existing?.shortId ?: "")

        sectionTitle(form, "SlowDNS (শুধু কনফিগ সেভ — কানেক্ট হয় না)")
        val slowNsInput = field(form, "SlowDNS NS (Nameserver)", existing?.slowDnsNs ?: "", "ns.example.com")
        val slowServerInput = field(form, "SlowDNS DNS সার্ভার", existing?.slowDnsServer ?: "", "8.8.8.8")

        sectionTitle(form, "Payload / Inject")
        val payloadInput = field(
            form, "Payload", existing?.payload ?: "",
            "GET http://[host]/ HTTP/1.1[crlf]Host: [host][crlf][crlf]",
            multiline = true
        )
        form.addView(actionButton("Payload প্রিভিউ (পাঠানো হয় না)", R.drawable.ic_info) {
            val result = Payload.preview(
                payloadInput.text.toString(),
                hostInput.text.toString().trim().ifBlank { "host" },
                portInput.text.toString().toIntOrNull() ?: 443,
                Protocol.values()[protocolSpinner.selectedItemPosition].label
            )
            AlertDialog.Builder(this)
                .setTitle("Payload প্রিভিউ")
                .setMessage(result.message + if (result.preview.isNotBlank()) "\n\n" + result.preview else "")
                .setPositiveButton("ঠিক আছে", null)
                .show()
        })
        form.addView(space(8))
        val proxyHostInput = field(form, "Proxy Host", existing?.proxyHost ?: "")
        val proxyPortInput = field(
            form, "Proxy Port",
            if ((existing?.proxyPort ?: 0) > 0) existing!!.proxyPort.toString() else "",
            "8080", numeric = true
        )
        val injectInput = field(
            form, "Inject Method", existing?.injectMethod ?: "", "direct / ssl / http / websocket"
        )

        sectionTitle(form, "আরো")
        val udpGwInput = field(
            form, "UDPGW Port",
            if ((existing?.udpGwPort ?: 0) > 0) existing!!.udpGwPort.toString() else "",
            "7300", numeric = true
        )
        val dnsInput = field(form, "Custom DNS", existing?.customDns ?: "", "1.1.1.1")
        val expiryInput = field(
            form, "মেয়াদ শেষের তারিখ", existing?.expiryDate ?: "", "2027-01-31"
        )
        val noteInput = field(form, "নোট", existing?.note ?: "", multiline = true)

        sectionTitle(form, "কনফিগ লক")
        val lockInput = field(
            form,
            if (existing?.isLocked == true) "নতুন লক পাসওয়ার্ড (খালি = আগেরটাই থাকবে)"
            else "লক পাসওয়ার্ড (খালি = লক নেই)",
            "", password = true
        )
        if (existing?.isLocked == true) {
            form.addView(actionButton("লক তুলে দিন", R.drawable.ic_lock) {
                val updated = existing.copy(lockHash = "")
                store.save(servers.map { if (it.id == existing.id) updated else it })
                refreshServers()
                Toast.makeText(this, "লক তোলা হয়েছে — আবার এডিট খুলুন", Toast.LENGTH_LONG).show()
            })
        }

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "সার্ভার যোগ করুন" else "সার্ভার এডিট")
            .setView(scroll)
            .setPositiveButton("সেভ") { _, _ ->
                val protocol = Protocol.values()[protocolSpinner.selectedItemPosition]
                val lockPassword = lockInput.text.toString()
                val server = ServerConfig(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = nameInput.text.toString().trim(),
                    host = hostInput.text.toString().trim(),
                    port = portInput.text.toString().toIntOrNull() ?: 0,
                    username = usernameInput.text.toString().trim(),
                    password = passwordInput.text.toString(),
                    protocol = protocol,
                    sni = sniInput.text.toString().trim(),
                    note = noteInput.text.toString().trim(),
                    encryptionMethod = methodInput.text.toString().trim(),
                    slowDnsNs = slowNsInput.text.toString().trim(),
                    slowDnsServer = slowServerInput.text.toString().trim(),
                    payload = payloadInput.text.toString(),
                    proxyHost = proxyHostInput.text.toString().trim(),
                    proxyPort = proxyPortInput.text.toString().toIntOrNull() ?: 0,
                    injectMethod = injectInput.text.toString().trim(),
                    udpGwPort = udpGwInput.text.toString().toIntOrNull() ?: 0,
                    customDns = dnsInput.text.toString().trim(),
                    expiryDate = expiryInput.text.toString().trim(),
                    network = networkInput.text.toString().trim().lowercase().ifBlank { "tcp" },
                    path = pathInput.text.toString().trim(),
                    hostHeader = hostHeaderInput.text.toString().trim(),
                    serviceName = serviceNameInput.text.toString().trim(),
                    security = securityInput.text.toString().trim().lowercase(),
                    flow = flowInput.text.toString().trim(),
                    alterId = existing?.alterId ?: 0,
                    fingerprint = fingerprintInput.text.toString().trim(),
                    publicKey = publicKeyInput.text.toString().trim(),
                    shortId = shortIdInput.text.toString().trim(),
                    allowInsecure = existing?.allowInsecure ?: false,
                    favorite = existing?.favorite ?: false,
                    lastLatencyMs = existing?.lastLatencyMs ?: -1L,
                    lastConnectedAt = existing?.lastConnectedAt ?: 0L,
                    connectCount = existing?.connectCount ?: 0,
                    lockHash = when {
                        lockPassword.isNotEmpty() -> Logic.newLockHash(lockPassword)
                        existing != null -> servers.firstOrNull { it.id == existing.id }?.lockHash ?: ""
                        else -> ""
                    }
                )
                val error = Logic.validate(server)
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    showServerEditor(server)
                    return@setPositiveButton
                }
                val updated = if (existing == null) servers + server
                    else servers.map { if (it.id == server.id) server else it }
                store.save(updated)
                prefs.selectedServerId = server.id
                refreshServers()
                Toast.makeText(this, "সেভ হয়েছে", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    // ---------- import / export / share ----------

    private fun showImportMenu() {
        AlertDialog.Builder(this)
            .setTitle("কনফিগ ইমপোর্ট")
            .setItems(arrayOf("ফাইল থেকে", "পেস্ট করে")) { _, which ->
                when (which) {
                    0 -> {
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                        try {
                            startActivityForResult(intent, REQ_IMPORT_FILE)
                        } catch (e: Exception) {
                            Toast.makeText(this, "ফাইল পিকার খোলা যায়নি", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        val input = EditText(this).apply {
                            hint = "trojan:// vless:// vmess:// ss:// লিংক বা JSON পেস্ট করুন"
                            minLines = 4
                            setTextColor(Pal.current.textColor)
                        }
                        AlertDialog.Builder(this)
                            .setTitle("পেস্ট করে ইমপোর্ট")
                            .setView(input)
                            .setPositiveButton("ইমপোর্ট") { _, _ -> importFromText(input.text.toString()) }
                            .setNegativeButton("বাতিল", null)
                            .show()
                    }
                }
            }
            .show()
    }

    private fun importFromText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            Toast.makeText(this, "কিছু পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            return
        }
        if (Logic.isLockedExport(trimmed)) {
            val input = EditText(this).apply {
                hint = "লক পাসওয়ার্ড"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            AlertDialog.Builder(this)
                .setTitle("লক করা কনফিগ")
                .setMessage("খুলতে পাসওয়ার্ড দিন।")
                .setView(input)
                .setPositiveButton("খুলুন") { _, _ ->
                    val unlocked = Logic.unlockExport(trimmed, input.text.toString())
                    if (unlocked == null) {
                        Toast.makeText(this, "পাসওয়ার্ড ভুল", Toast.LENGTH_SHORT).show()
                    } else {
                        importFromText(unlocked)
                    }
                }
                .setNegativeButton("বাতিল", null)
                .show()
            return
        }
        val incoming = Logic.parseShareLinks(trimmed).ifEmpty { Logic.serversFromJson(trimmed) }
        if (incoming.isEmpty()) {
            Toast.makeText(this, "সঠিক কনফিগ পাওয়া যায়নি", Toast.LENGTH_LONG).show()
            return
        }
        val before = servers.size
        val merged = Logic.mergeServers(servers, incoming)
        store.save(merged)
        refreshServers()
        Toast.makeText(
            this, "${merged.size - before}টি নতুন সার্ভার যোগ হয়েছে", Toast.LENGTH_LONG
        ).show()
        LogStore.add("কনফিগ ইমপোর্ট: ${merged.size - before}টি নতুন সার্ভার")
    }

    private fun showExportMenu() {
        if (servers.isEmpty()) {
            Toast.makeText(this, "এক্সপোর্ট করার সার্ভার নেই", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("কনফিগ এক্সপোর্ট")
            .setItems(arrayOf("পাসওয়ার্ডসহ ফাইল", "পাসওয়ার্ড ছাড়া ফাইল")) { _, which ->
                pendingExportText = Logic.serversToJson(servers, includePasswords = which == 0)
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "orbitunnel-config.json")
                }
                try {
                    startActivityForResult(intent, REQ_EXPORT_FILE)
                } catch (e: Exception) {
                    pendingExportText = null
                    Toast.makeText(this, "ফাইল তৈরি করা যায়নি", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun shareAllServers() {
        if (servers.isEmpty()) {
            Toast.makeText(this, "শেয়ার করার সার্ভার নেই", Toast.LENGTH_SHORT).show()
            return
        }
        shareServers(servers)
    }

    private fun shareServers(list: List<ServerConfig>) {
        AlertDialog.Builder(this)
            .setTitle("শেয়ার")
            .setMessage("পাসওয়ার্ডসহ শেয়ার করলে যার কাছে যাবে সে সার্ভার ব্যবহার করতে পারবে।")
            .setPositiveButton("পাসওয়ার্ডসহ") { _, _ ->
                shareText(Logic.serversToJson(list, includePasswords = true), "OrbiTunnel কনফিগ")
            }
            .setNegativeButton("পাসওয়ার্ড ছাড়া") { _, _ ->
                shareText(Logic.serversToJson(list, includePasswords = false), "OrbiTunnel কনফিগ")
            }
            .setNeutralButton("বাতিল", null)
            .show()
    }

    private fun lockExportAll() {
        if (servers.isEmpty()) {
            Toast.makeText(this, "লক করার সার্ভার নেই", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "লক পাসওয়ার্ড"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("লক এক্সপোর্ট")
            .setMessage("এই পাসওয়ার্ড ছাড়া কনফিগ খোলা যাবে না। পাসওয়ার্ড ভুলে গেলে ফেরত পাওয়া যাবে না।")
            .setView(input)
            .setPositiveButton("লক করে শেয়ার") { _, _ ->
                val password = input.text.toString()
                if (password.length < 4) {
                    Toast.makeText(this, "কমপক্ষে ৪ অক্ষরের পাসওয়ার্ড দিন", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val locked = Logic.lockExport(
                    Logic.serversToJson(servers, includePasswords = true), password
                )
                shareText(locked, "OrbiTunnel লক কনফিগ")
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun shareText(text: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(intent, title))
        } catch (e: Exception) {
            Toast.makeText(this, "শেয়ার করা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val REQ_VPN_PERMISSION = 1001
        private const val REQ_IMPORT_FILE = 1002
        private const val REQ_EXPORT_FILE = 1003
        private const val REQ_NOTIFICATIONS = 1004
    }
}
