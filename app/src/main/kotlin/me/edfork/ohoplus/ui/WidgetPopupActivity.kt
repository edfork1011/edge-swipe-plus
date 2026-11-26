package me.edfork.ohoplus.ui

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import me.edfork.ohoplus.provider.ConfigProvider

/**
 * Floating translucent Activity hosting `AppWidgetHost` for the `WIDGET_POPUP` action.
 * Keeping `AppWidgetHost` inside `:app` avoids polluting `com.android.systemui` with widget bindings.
 */
class WidgetPopupActivity : AppCompatActivity() {

    private lateinit var appWidgetManager: AppWidgetManager
    private lateinit var appWidgetHost: AppWidgetHost
    private lateinit var widgetsContainer: LinearLayout

    private var pendingWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingProvider: AppWidgetProviderInfo? = null

    private val bindWidgetLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val id = pendingWidgetId
        val provider = pendingProvider
        if (result.resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID && provider != null) {
            proceedAfterBind(id, provider)
        } else {
            cleanupPendingWidget()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appWidgetManager = AppWidgetManager.getInstance(applicationContext)
        appWidgetHost = AppWidgetHost(applicationContext, HOST_ID)

        val dm = resources.displayMetrics
        val rootBackdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finishWithoutAnim() }
        }

        val cardWidth = (dm.widthPixels * 0.90f).toInt().coerceIn(dp(280), dp(460))
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(22).toFloat()
                setColor(0xF51D2028.toInt())
                setStroke(dp(1), 0x38FFFFFF)
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = "桌面小组件弹窗"
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addBtn = createPill("＋ 添加", 0xFF1E88E5.toInt()) { showWidgetPicker() }
        val closeBtn = createPill("关闭", 0x2AFFFFFF) { finishWithoutAnim() }
        header.addView(titleTv)
        header.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
        header.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)))
        card.addView(header)

        widgetsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val scroll = ScrollView(this).apply {
            addView(widgetsContainer)
        }
        val maxH = (dm.heightPixels * 0.64f).toInt().coerceAtLeast(dp(220))
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        rootBackdrop.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        setContentView(rootBackdrop)
        renderBoundWidgets()
    }

    override fun onStart() {
        super.onStart()
        runCatching { appWidgetHost.startListening() }
    }

    override fun onStop() {
        super.onStop()
        runCatching { appWidgetHost.stopListening() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONFIGURE_WIDGET) {
            val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidgetId) ?: pendingWidgetId
            if (resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                commitWidgetId(id)
            } else {
                cleanupPendingWidget()
            }
        }
    }

    private fun renderBoundWidgets() {
        widgetsContainer.removeAllViews()
        val cfg = ConfigProvider.loadConfig(this)
        val validIds = mutableListOf<Int>()
        for (id in cfg.widgetPopupIds) {
            val info = appWidgetManager.getAppWidgetInfo(id)
            if (info != null) {
                validIds += id
            } else {
                runCatching { appWidgetHost.deleteAppWidgetId(id) }
            }
        }
        if (validIds.size != cfg.widgetPopupIds.size) {
            ConfigProvider.saveConfig(this, cfg.copy(widgetPopupIds = validIds))
        }

        val specificId = intent.getIntExtra("widget_id", AppWidgetManager.INVALID_APPWIDGET_ID)
        val idsToShow = if (specificId != AppWidgetManager.INVALID_APPWIDGET_ID && specificId in validIds) {
            listOf(specificId)
        } else {
            validIds
        }

        if (idsToShow.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "尚未添加任何小组件。点击右上角“＋ 添加”从系统已安装小组件中选择并绑定。"
                textSize = 13.5f
                setTextColor(0xAAFFFFFF.toInt())
                setPadding(dp(8), dp(28), dp(8), dp(28))
                gravity = Gravity.CENTER
            }
            widgetsContainer.addView(emptyTv)
            return
        }

        for (id in idsToShow) {
            val info = appWidgetManager.getAppWidgetInfo(id) ?: continue
            widgetsContainer.addView(createWidgetCard(id, info))
        }
    }

    private fun createWidgetCard(appWidgetId: Int, info: AppWidgetProviderInfo): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(0x18FFFFFF)
                setStroke(dp(1), 0x26FFFFFF)
            }
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(10) }
        wrapper.layoutParams = lp

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val labelTv = TextView(this).apply {
            text = runCatching { info.loadLabel(packageManager) }.getOrDefault(info.provider.packageName)
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xCCFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val removeBtn = createPill("移除", 0x33D32F2F) {
            removeWidgetId(appWidgetId)
        }
        topBar.addView(labelTv)
        topBar.addView(removeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        wrapper.addView(topBar)

        val hostView: AppWidgetHostView = appWidgetHost.createView(applicationContext, appWidgetId, info)
        hostView.setAppWidget(appWidgetId, info)
        val heightPx = info.minHeight.coerceIn(dp(110), dp(280))
        wrapper.addView(
            hostView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx),
        )
        return wrapper
    }

    private fun showWidgetPicker() {
        val providers = appWidgetManager.installedProviders
            .sortedBy { runCatching { it.loadLabel(packageManager).lowercase() }.getOrDefault("") }
        if (providers.isEmpty()) {
            Toast.makeText(this, "未检测到可用的桌面小组件", Toast.LENGTH_SHORT).show()
            return
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val searchEt = EditText(this).apply {
            hint = "搜索小组件名称或包名..."
            isSingleLine = true
        }
        val listView = ListView(this)
        box.addView(searchEt)
        box.addView(listView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(340)).apply { topMargin = dp(8) })

        fun labelFor(p: AppWidgetProviderInfo): String {
            val lbl = runCatching { p.loadLabel(packageManager) }.getOrDefault(p.provider.shortClassName)
            return "$lbl (${p.provider.packageName})"
        }

        var filtered = providers
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, filtered.map(::labelFor).toMutableList())
        listView.adapter = adapter

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim().orEmpty().lowercase()
                filtered = if (q.isEmpty()) providers else providers.filter { labelFor(it).lowercase().contains(q) }
                adapter.clear()
                adapter.addAll(filtered.map(::labelFor))
                adapter.notifyDataSetChanged()
            }
        })

        val dlg = AlertDialog.Builder(this)
            .setTitle("添加桌面小组件")
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        listView.setOnItemClickListener { _, _, pos, _ ->
            val provider = filtered.getOrNull(pos) ?: return@setOnItemClickListener
            dlg.dismiss()
            beginBindProvider(provider)
        }
        dlg.show()
    }

    private fun beginBindProvider(provider: AppWidgetProviderInfo) {
        cleanupPendingWidget()
        val id = appWidgetHost.allocateAppWidgetId()
        pendingWidgetId = id
        pendingProvider = provider

        val allowed = runCatching {
            appWidgetManager.bindAppWidgetIdIfAllowed(id, provider.provider)
        }.getOrDefault(false)

        if (allowed) {
            proceedAfterBind(id, provider)
        } else {
            val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
            }
            runCatching { bindWidgetLauncher.launch(bindIntent) }
                .onFailure {
                    cleanupPendingWidget()
                    Toast.makeText(this, "无法请求绑定权限：${it.message}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    private fun proceedAfterBind(widgetId: Int, provider: AppWidgetProviderInfo) {
        if (provider.configure != null) {
            runCatching {
                appWidgetHost.startAppWidgetConfigureActivityForResult(
                    this,
                    widgetId,
                    0,
                    REQ_CONFIGURE_WIDGET,
                    null,
                )
            }.onFailure {
                // If system forbids starting configuration directly, still attempt commit or cleanup
                commitWidgetId(widgetId)
            }
        } else {
            commitWidgetId(widgetId)
        }
    }

    private fun commitWidgetId(widgetId: Int) {
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        pendingProvider = null
        val cur = ConfigProvider.loadConfig(this)
        if (widgetId !in cur.widgetPopupIds) {
            ConfigProvider.saveConfig(this, cur.copy(widgetPopupIds = cur.widgetPopupIds + widgetId))
        }
        renderBoundWidgets()
    }

    private fun removeWidgetId(widgetId: Int) {
        runCatching { appWidgetHost.deleteAppWidgetId(widgetId) }
        val cur = ConfigProvider.loadConfig(this)
        ConfigProvider.saveConfig(this, cur.copy(widgetPopupIds = cur.widgetPopupIds.filterNot { it == widgetId }))
        renderBoundWidgets()
    }

    private fun cleanupPendingWidget() {
        val id = pendingWidgetId
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        pendingProvider = null
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            runCatching { appWidgetHost.deleteAppWidgetId(id) }
        }
    }

    private fun createPill(label: String, bgColor: Int, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        setTextColor(Color.WHITE)
        minimumWidth = 0
        minWidth = 0
        minimumHeight = 0
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(bgColor)
        }
        setOnClickListener { onClick() }
    }

    private fun finishWithoutAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val HOST_ID = 0x4F484F
        const val REQ_CONFIGURE_WIDGET = 1091
    }
}
