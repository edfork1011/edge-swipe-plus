package me.edfork.ohoplus.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.PathInterpolator
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import com.topjohnwu.superuser.Shell
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.edfork.ohoplus.BuildConfig
import me.edfork.ohoplus.R
import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.AngleConfig
import me.edfork.ohoplus.core.model.AnimationStyle
import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.GestureDirection
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.core.model.OhoConfigJson
import me.edfork.ohoplus.core.model.ProfileGeometryConfig
import me.edfork.ohoplus.core.model.ShellCommandPreset
import me.edfork.ohoplus.core.shell.ShellFluidFormatter
import me.edfork.ohoplus.databinding.ActivityMainBinding
import me.edfork.ohoplus.fluidcloud.FluidCloudController
import me.edfork.ohoplus.ipc.IShellExecService
import me.edfork.ohoplus.provider.ConfigProvider
import me.edfork.ohoplus.provider.EngineStatusSnapshot
import me.edfork.ohoplus.rom.RomDetector
import me.edfork.ohoplus.rom.RomType
import me.edfork.ohoplus.service.ShellExecService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

class MainActivity : AppCompatActivity() {

    private enum class DetailMode {
        LEFT_HANDLE,
        RIGHT_HANDLE,
        GESTURE_SETTINGS,
        ANIMATION_SETTINGS,
        ADVANCED_SETTINGS,
        CUSTOM_SHELL,
        BACKUP_RESTORE,
        STATUS,
        ABOUT,
    }

    private data class LaunchableAppEntry(
        val label: String,
        val componentFlat: String,
        val packageName: String,
    )

    private data class NavRowRefs(
        val leftHandleRow: SwitchRowHandle,
        val rightHandleRow: SwitchRowHandle,
        val unifyRow: SwitchRowHandle,
        val hideHandlesRow: SwitchRowHandle,
        val gestureRow: ListRowHandle,
        val animationRow: ListRowHandle,
        val advancedRow: ListRowHandle,
        val shellRow: ListRowHandle,
        val backupRow: ListRowHandle,
        val statusRow: ListRowHandle,
        val aboutRow: ListRowHandle,
    )

    private lateinit var binding: ActivityMainBinding
    private lateinit var palette: OneUiPalette

    private var config: OhoConfig = OhoConfig()
    private var engineStatus: EngineStatusSnapshot = EngineStatusSnapshot()
    private var currentProfile: DisplayProfile = DisplayProfile.COVER
    private var editingProfileOverride: DisplayProfile? = null
    private var activeLeftSlot: Int = 0
    private var activeRightSlot: Int = 1
    private var xposedStatus: String = "等待 LSPosed / Vector 连接"
    private var rootStatus: String = "检测中…"
    private var rootAuthorized: Boolean? = null
    private var displayStatus: String = "检测中"
    private var detailMode: DetailMode = DetailMode.LEFT_HANDLE
    private var suppressSwitchEvent: Boolean = false
    private var suppressNavSwitchEvent: Boolean = false
    private var navRows: NavRowRefs? = null
    private var isTwoPaneMode: Boolean = false
    private var showingDetailInSinglePane: Boolean = false
    private val isColorOsDevice: Boolean by lazy { RomDetector.detect() == RomType.COLOROS }

    private val oneUiInterpolator = PathInterpolator(0.22f, 0.25f, 0f, 1f)

    private var baseHeaderLeft = 0
    private var baseHeaderTop = 0
    private var baseHeaderRight = 0
    private var baseHeaderBottom = 0
    private var baseDetailHeaderLeft = 0
    private var baseDetailHeaderTop = 0
    private var baseDetailHeaderRight = 0
    private var baseDetailHeaderBottom = 0
    private var baseListLeft = 0
    private var baseListTop = 0
    private var baseListRight = 0
    private var baseListBottom = 0
    private var baseDetailLeft = 0
    private var baseDetailTop = 0
    private var baseDetailRight = 0
    private var baseDetailBottom = 0
    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0

    private val singlePaneBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (!isTwoPaneMode && showingDetailInSinglePane) {
                showingDetailInSinglePane = false
                applyPaneVisibility(animated = true)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val configObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            onChange(selfChange, null)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val latest = ConfigProvider.loadConfig(this@MainActivity)
            if (latest != config) {
                config = latest
                syncMasterCard()
                updateHeaderStatusBadge()
                refreshNavListState()
            }
        }
    }

    private val statusObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            onChange(selfChange, null)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val latest = ConfigProvider.loadEngineStatus(this@MainActivity)
            if (latest.copy(updatedAtMs = 0L) != engineStatus.copy(updatedAtMs = 0L)) {
                engineStatus = latest
                updateHeaderStatusBadge()
                refreshNavListState()
                if (detailMode == DetailMode.STATUS) {
                    showStatusPane(openPane = false)
                }
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (detailMode == DetailMode.CUSTOM_SHELL || detailMode == DetailMode.STATUS) {
            renderCurrentDetail(openPane = false)
        }
    }

    private val exportConfigLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val jsonText = OhoConfigJson.encode(config)
                    contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
                        writer.write(jsonText)
                    }
                    true
                }.getOrDefault(false)
            }
            val msg = if (ok) "配置已导出保存" else "导出配置失败"
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private val importConfigLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: return@runCatching null
                    OhoConfigJson.decode(raw)
                }.getOrNull()
            }
            if (decoded == null) {
                Toast.makeText(this@MainActivity, "导入失败：JSON 格式无效或不兼容", Toast.LENGTH_LONG).show()
                return@launch
            }
            config = decoded
            ConfigProvider.saveConfig(this@MainActivity, decoded)
            syncMasterCard()
            refreshNavListState()
            showBackupRestorePane(openPane = false)
            Toast.makeText(this@MainActivity, "已成功还原配置并热同步至 SystemUI", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        palette = OneUiPalette(this)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this, singlePaneBackCallback)
        isTwoPaneMode = computeIsTwoPaneMode()
        currentProfile = detectDisplayProfile()
        showingDetailInSinglePane = false

        applyBaseThemeColors()
        setupEdgeToEdgeInsets()
        setupHeaderActions()

        config = ConfigProvider.loadConfig(this)
        engineStatus = ConfigProvider.loadEngineStatus(this)
        syncMasterCard()
        updateHeaderStatusBadge()
        buildNavListOnce()

        binding.masterCard.setOnClickListener {
            binding.masterSwitch.toggle()
        }
        binding.masterSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvent) return@setOnCheckedChangeListener
            updateAndSaveConfig { cur -> cur.copy(enabled = isChecked) }
            syncMasterCard()
            updateHeaderStatusBadge()
            refreshNavListState()
            if (detailMode == DetailMode.STATUS) {
                showStatusPane(openPane = false)
            }
        }

        binding.btnPaneBack.setOnClickListener {
            showingDetailInSinglePane = false
            applyPaneVisibility(animated = true)
        }

        registerXposedListener()
        checkRootAsync()
        observeFoldableLayout()
        showHandleEditor(HandleSide.LEFT, activeLeftSlot, openPane = false)
        applyPaneVisibility(animated = false)
        if (intent?.getBooleanExtra(FluidCloudController.EXTRA_DISMISS_SHELL_FLUID, false) == true) {
            FluidCloudController.dismissIfCompleted(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(FluidCloudController.EXTRA_DISMISS_SHELL_FLUID, false)) {
            FluidCloudController.dismissIfCompleted(this)
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(ConfigProvider.CONTENT_URI, false, configObserver)
        contentResolver.registerContentObserver(ConfigProvider.CONTENT_URI_STATUS, false, statusObserver)
        config = ConfigProvider.loadConfig(this)
        engineStatus = ConfigProvider.loadEngineStatus(this)
        syncMasterCard()
        updateHeaderStatusBadge()
        refreshNavListState()
        renderCurrentDetail(openPane = false)
    }

    override fun onResume() {
        super.onResume()
        if (detailMode == DetailMode.CUSTOM_SHELL || detailMode == DetailMode.STATUS) {
            renderCurrentDetail(openPane = false)
        }
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(configObserver)
        contentResolver.unregisterContentObserver(statusObserver)
    }

    private fun fluidCloudStatusSummary(): Triple<String, Int, Boolean> = when {
        !isColorOsDevice -> Triple("仅限 ColorOS 机型可用", palette.textSecondary, false)
        !FluidCloudController.areNotificationsEnabled(this) -> Triple("需开启应用通知权限", palette.danger, false)
        Build.VERSION.SDK_INT >= 36 && !FluidCloudController.canPostPromoted(this) ->
            Triple("需开启「实时通知 / 流体云」权限", palette.danger, false)
        else -> Triple("已就绪 · 触发常驻，完成 3 秒消失", palette.success, true)
    }

    private fun requestFluidCloudPermission() {
        if (!isColorOsDevice) {
            Toast.makeText(this, "当前系统非 ColorOS，不支持流体云", Toast.LENGTH_SHORT).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= 36 && !FluidCloudController.canPostPromoted(this@MainActivity)) {
                add(
                    Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        putExtra("app_uid", applicationInfo.uid)
                    },
                )
            }
            add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                },
            )
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                },
            )
        }
        for (intent in intents) {
            if (runCatching { startActivity(intent) }.isSuccess) {
                return
            }
        }
        Toast.makeText(this, "无法打开系统通知设置页面", Toast.LENGTH_SHORT).show()
    }

    private fun applyBaseThemeColors() {
        binding.root.setBackgroundColor(palette.pageBg)
        binding.listPaneContainer.setBackgroundColor(palette.pageBg)
        binding.headerBar.setBackgroundColor(palette.pageBg)
        binding.listScroll.setBackgroundColor(palette.pageBg)
        binding.detailPaneContainer.setBackgroundColor(palette.pageBg)
        binding.detailHeaderBar.setBackgroundColor(palette.pageBg)
        binding.detailScroll.setBackgroundColor(palette.pageBg)
        binding.headerTitle.setTextColor(palette.textPrimary)
        binding.btnOverflowMenu.setColorFilter(palette.textPrimary)
        binding.btnPaneBack.setColorFilter(palette.textPrimary)
        binding.detailTitle.setTextColor(palette.textPrimary)
        binding.masterSwitchTitle.setTextColor(palette.textPrimary)
    }

    private fun setupHeaderActions() {
        binding.headerStatusBadge.setOnClickListener {
            showStatusPane(openPane = true)
        }
        binding.headerRootBadge.setOnClickListener {
            showStatusPane(openPane = true)
        }
        binding.btnOverflowMenu.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, 1, 0, "导出 JSON 配置备份")
                menu.add(0, 2, 1, "从 JSON 导入还原")
                menu.add(0, 3, 2, "服务与运行状态")
                menu.add(0, 4, 3, "关于 ${getString(R.string.app_name)}")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            val dateStr = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                            exportConfigLauncher.launch("oho_plus_config_$dateStr.json")
                            true
                        }
                        2 -> {
                            importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            true
                        }
                        3 -> {
                            showStatusPane(openPane = true)
                            true
                        }
                        4 -> {
                            showAboutPane(openPane = true)
                            true
                        }
                        else -> false
                    }
                }
                show()
            }
        }
    }

    private fun setupEdgeToEdgeInsets() {
        baseHeaderLeft = binding.headerBar.paddingLeft
        baseHeaderTop = binding.headerBar.paddingTop
        baseHeaderRight = binding.headerBar.paddingRight
        baseHeaderBottom = binding.headerBar.paddingBottom
        baseDetailHeaderLeft = binding.detailHeaderBar.paddingLeft
        baseDetailHeaderTop = binding.detailHeaderBar.paddingTop
        baseDetailHeaderRight = binding.detailHeaderBar.paddingRight
        baseDetailHeaderBottom = binding.detailHeaderBar.paddingBottom
        baseListLeft = binding.listScroll.paddingLeft
        baseListTop = binding.listScroll.paddingTop
        baseListRight = binding.listScroll.paddingRight
        baseListBottom = binding.listScroll.paddingBottom
        baseDetailLeft = binding.detailScroll.paddingLeft
        baseDetailTop = binding.detailScroll.paddingTop
        baseDetailRight = binding.detailScroll.paddingRight
        baseDetailBottom = binding.detailScroll.paddingBottom

        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            insetLeft = bars.left
            insetTop = bars.top
            insetRight = bars.right
            insetBottom = bars.bottom
            applyStoredInsets()
            insets
        }
        binding.root.requestApplyInsets()
    }

    private fun applyStoredInsets() {
        if (isTwoPaneMode) {
            binding.headerBar.setPadding(
                baseHeaderLeft + insetLeft,
                baseHeaderTop + insetTop,
                baseHeaderRight,
                baseHeaderBottom,
            )
            binding.listScroll.setPadding(
                baseListLeft + insetLeft,
                baseListTop,
                baseListRight,
                baseListBottom + insetBottom,
            )
            binding.detailHeaderBar.setPadding(
                baseDetailHeaderLeft,
                baseDetailHeaderTop + insetTop,
                baseDetailHeaderRight + insetRight,
                baseDetailHeaderBottom,
            )
            binding.detailScroll.setPadding(
                baseDetailLeft,
                baseDetailTop,
                baseDetailRight + insetRight,
                baseDetailBottom + insetBottom,
            )
        } else {
            binding.headerBar.setPadding(
                baseHeaderLeft + insetLeft,
                baseHeaderTop + insetTop,
                baseHeaderRight + insetRight,
                baseHeaderBottom,
            )
            binding.listScroll.setPadding(
                baseListLeft + insetLeft,
                baseListTop,
                baseListRight + insetRight,
                baseListBottom + insetBottom,
            )
            binding.detailHeaderBar.setPadding(
                baseDetailHeaderLeft + insetLeft,
                baseDetailHeaderTop + insetTop,
                baseDetailHeaderRight + insetRight,
                baseDetailHeaderBottom,
            )
            binding.detailScroll.setPadding(
                baseDetailLeft + insetLeft,
                baseDetailTop,
                baseDetailRight + insetRight,
                baseDetailBottom + insetBottom,
            )
        }
    }

    private fun computeIsTwoPaneMode(): Boolean {
        val metrics = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this)
        val widthDp = metrics.bounds.width() / resources.displayMetrics.density
        return widthDp >= 600f
    }

    private fun cancelPaneAnimations() {
        binding.listPaneContainer.animate().setListener(null).cancel()
        binding.detailPaneContainer.animate().setListener(null).cancel()
        binding.detailScroll.animate().setListener(null).cancel()
        binding.detailTitle.animate().setListener(null).cancel()
    }

    private fun applyPaneVisibility(animated: Boolean = false) {
        cancelPaneAnimations()
        binding.paneDivider.setBackgroundColor(palette.divider)

        if (isTwoPaneMode) {
            val listWidth = OneUiComponents.dp(this, 300)
            binding.listPaneContainer.apply {
                visibility = View.VISIBLE
                translationX = 0f
                alpha = 1f
                elevation = 0f
                layoutParams = (layoutParams as FrameLayout.LayoutParams).apply {
                    width = listWidth
                    marginStart = 0
                }
            }
            binding.paneDivider.apply {
                visibility = View.VISIBLE
                layoutParams = (layoutParams as FrameLayout.LayoutParams).apply {
                    width = 1
                    marginStart = listWidth
                }
            }
            binding.detailPaneContainer.apply {
                visibility = View.VISIBLE
                translationX = 0f
                alpha = 1f
                elevation = 0f
                layoutParams = (layoutParams as FrameLayout.LayoutParams).apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    marginStart = listWidth + 1
                }
            }
            binding.btnPaneBack.visibility = View.GONE
            singlePaneBackCallback.isEnabled = false
        } else {
            binding.paneDivider.visibility = View.GONE
            binding.listPaneContainer.layoutParams =
                (binding.listPaneContainer.layoutParams as FrameLayout.LayoutParams).apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    marginStart = 0
                }
            binding.detailPaneContainer.layoutParams =
                (binding.detailPaneContainer.layoutParams as FrameLayout.LayoutParams).apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    marginStart = 0
                }
            binding.btnPaneBack.visibility = if (showingDetailInSinglePane) View.VISIBLE else View.GONE
            singlePaneBackCallback.isEnabled = showingDetailInSinglePane

            if (!animated) {
                binding.listPaneContainer.apply {
                    visibility = if (showingDetailInSinglePane) View.GONE else View.VISIBLE
                    translationX = 0f
                    alpha = 1f
                    elevation = 0f
                }
                binding.detailPaneContainer.apply {
                    visibility = if (showingDetailInSinglePane) View.VISIBLE else View.GONE
                    translationX = 0f
                    alpha = 1f
                    elevation = 0f
                }
            } else {
                val widthPx = binding.root.width.takeIf { it > 0 }?.toFloat()
                    ?: resources.displayMetrics.widthPixels.toFloat()
                val panelElevation = OneUiComponents.dp(this, 10).toFloat()

                if (showingDetailInSinglePane) {
                    binding.listPaneContainer.visibility = View.VISIBLE
                    binding.listPaneContainer.translationX = 0f
                    binding.listPaneContainer.alpha = 1f
                    binding.listPaneContainer.elevation = 0f

                    binding.detailPaneContainer.visibility = View.VISIBLE
                    binding.detailPaneContainer.translationX = widthPx * 0.32f
                    binding.detailPaneContainer.alpha = 0f
                    binding.detailPaneContainer.elevation = panelElevation
                    binding.detailPaneContainer.bringToFront()

                    binding.listPaneContainer.animate()
                        .translationX(-widthPx * 0.22f)
                        .alpha(0.75f)
                        .setDuration(250L)
                        .setInterpolator(oneUiInterpolator)
                        .start()

                    binding.detailPaneContainer.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(oneUiInterpolator)
                        .withEndAction {
                            if (!isTwoPaneMode && showingDetailInSinglePane) {
                                binding.listPaneContainer.visibility = View.GONE
                                binding.listPaneContainer.translationX = 0f
                                binding.listPaneContainer.alpha = 1f
                                binding.detailPaneContainer.elevation = 0f
                            }
                        }
                        .start()
                } else {
                    binding.listPaneContainer.visibility = View.VISIBLE
                    binding.listPaneContainer.translationX = -widthPx * 0.22f
                    binding.listPaneContainer.alpha = 0.75f
                    binding.listPaneContainer.elevation = 0f

                    binding.detailPaneContainer.visibility = View.VISIBLE
                    binding.detailPaneContainer.translationX = 0f
                    binding.detailPaneContainer.alpha = 1f
                    binding.detailPaneContainer.elevation = panelElevation
                    binding.detailPaneContainer.bringToFront()

                    binding.listPaneContainer.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(oneUiInterpolator)
                        .start()

                    binding.detailPaneContainer.animate()
                        .translationX(widthPx * 0.32f)
                        .alpha(0f)
                        .setDuration(220L)
                        .setInterpolator(oneUiInterpolator)
                        .withEndAction {
                            if (!isTwoPaneMode && !showingDetailInSinglePane) {
                                binding.detailPaneContainer.visibility = View.GONE
                                binding.detailPaneContainer.translationX = 0f
                                binding.detailPaneContainer.alpha = 1f
                                binding.detailPaneContainer.elevation = 0f
                            }
                        }
                        .start()
                }
            }
        }
        applyStoredInsets()
    }

    private fun navigateToDetailPane(modeChanged: Boolean) {
        if (!isTwoPaneMode) {
            if (!showingDetailInSinglePane) {
                showingDetailInSinglePane = true
                applyPaneVisibility(animated = true)
            }
        } else if (modeChanged) {
            binding.detailScroll.animate().setListener(null).cancel()
            binding.detailTitle.animate().setListener(null).cancel()
            binding.detailScroll.alpha = 0f
            binding.detailScroll.translationY = OneUiComponents.dp(this, 10).toFloat()
            binding.detailScroll.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(oneUiInterpolator)
                .start()
            binding.detailTitle.alpha = 0.35f
            binding.detailTitle.animate()
                .alpha(1f)
                .setDuration(160L)
                .setInterpolator(oneUiInterpolator)
                .start()
        }
        binding.detailScroll.post { binding.detailScroll.scrollTo(0, 0) }
    }

    private fun syncMasterCard() {
        if (binding.masterSwitch.isChecked != config.enabled) {
            suppressSwitchEvent = true
            binding.masterSwitch.isChecked = config.enabled
            suppressSwitchEvent = false
        }
        val bgColor = if (config.enabled) palette.masterActiveBg else palette.masterInactiveBg
        binding.masterCard.background = OneUiComponents.roundedBg(
            bgColor,
            OneUiComponents.dp(this, 26).toFloat(),
        )
    }

    private fun updateHeaderStatusBadge() {
        val status = engineStatus
        val (text, bg, fg) = when {
            status.circuitBroken -> Triple("保护暂停", palette.dangerBg, palette.danger)
            !config.enabled -> Triple("已关闭", palette.masterInactiveBg, palette.textSecondary)
            status.active -> Triple("运行中", palette.accentSoft, palette.accent)
            else -> Triple("等待激活", palette.masterInactiveBg, palette.textSecondary)
        }
        binding.headerStatusBadge.text = text
        binding.headerStatusBadge.setTextColor(fg)
        binding.headerStatusBadge.background = OneUiComponents.roundedBg(
            bg,
            OneUiComponents.dp(this, 12).toFloat(),
        )

        val (rootText, rootBg, rootFg) = when (rootAuthorized) {
            true -> Triple("Root ✓", palette.successBg, palette.success)
            false -> Triple("无 Root", palette.dangerBg, palette.danger)
            null -> Triple("Root…", palette.masterInactiveBg, palette.textSecondary)
        }
        binding.headerRootBadge.text = rootText
        binding.headerRootBadge.setTextColor(rootFg)
        binding.headerRootBadge.background = OneUiComponents.roundedBg(
            rootBg,
            OneUiComponents.dp(this, 12).toFloat(),
        )
    }

    private fun buildNavListOnce() {
        val nav = binding.navListContainer
        nav.removeAllViews()

        val activeProf = config.profileFor(effectiveEditingProfile())
        val leftPrimary = activeProf.handles.first { it.index == 0 }
        val rightPrimary = activeProf.handles.first { it.index == 1 }

        // Card 1: Handles & Core Toggles
        val handlesCard = OneUiComponents.createCard(this, nav, topMarginDp = 2)
        val leftHandleRow = OneUiComponents.addSwitchListRow(
            context = this,
            card = handlesCard,
            title = getString(R.string.item_left_handle),
            subtitle = buildHandleBrief(leftPrimary),
            initialChecked = leftPrimary.enabled,
            trailingColorDot = if (config.sceneRules.completelyHideHandles) 0x33808080 else leftPrimary.colorArgb,
            selected = detailMode == DetailMode.LEFT_HANDLE,
            onRowClick = { showHandleEditor(HandleSide.LEFT, activeLeftSlot, openPane = true) },
            onToggle = { checked ->
                if (suppressNavSwitchEvent) return@addSwitchListRow
                toggleHandleSlot(0, checked)
            },
        )
        OneUiComponents.addInsetDivider(this, handlesCard)
        val rightHandleRow = OneUiComponents.addSwitchListRow(
            context = this,
            card = handlesCard,
            title = getString(R.string.item_right_handle),
            subtitle = buildHandleBrief(rightPrimary),
            initialChecked = rightPrimary.enabled,
            trailingColorDot = if (config.sceneRules.completelyHideHandles) 0x33808080 else rightPrimary.colorArgb,
            selected = detailMode == DetailMode.RIGHT_HANDLE,
            onRowClick = { showHandleEditor(HandleSide.RIGHT, activeRightSlot, openPane = true) },
            onToggle = { checked ->
                if (suppressNavSwitchEvent) return@addSwitchListRow
                toggleHandleSlot(1, checked)
            },
        )
        OneUiComponents.addInsetDivider(this, handlesCard)
        val unifyRow = OneUiComponents.addSwitchListRow(
            context = this,
            card = handlesCard,
            title = "内外屏统一操作",
            subtitle = buildUnifySubtitle(),
            initialChecked = config.unifyCoverAndMain,
            onToggle = { checked ->
                if (suppressNavSwitchEvent) return@addSwitchListRow
                applyUnifyCoverAndMain(checked)
            },
        )
        OneUiComponents.addInsetDivider(this, handlesCard)
        val hideHandlesRow = OneUiComponents.addSwitchListRow(
            context = this,
            card = handlesCard,
            title = "完全隐藏手柄",
            subtitle = "平时与触发手势时均不显示边缘手柄条",
            initialChecked = config.sceneRules.completelyHideHandles,
            onToggle = { checked ->
                if (suppressNavSwitchEvent) return@addSwitchListRow
                updateAndSaveConfig { cur ->
                    cur.copy(sceneRules = cur.sceneRules.copy(completelyHideHandles = checked))
                }
                refreshNavListState()
                renderCurrentDetail(openPane = false)
            },
        )

        // Card 2: Settings Categories
        val settingsCard = OneUiComponents.createCard(this, nav, topMarginDp = 10)
        val gestureRow = OneUiComponents.addListRow(
            context = this,
            card = settingsCard,
            title = getString(R.string.item_gesture_settings),
            subtitle = "滑动距离 · 悬停时间 ${config.gesture.longHoldStep * 50}ms · 角度 · 振动",
            selected = detailMode == DetailMode.GESTURE_SETTINGS,
        ) {
            showGestureSettings(openPane = true)
        }
        OneUiComponents.addInsetDivider(this, settingsCard)
        val animationRow = OneUiComponents.addListRow(
            context = this,
            card = settingsCard,
            title = getString(R.string.item_animation_settings),
            subtitle = "${animStyleShortName(config.animation.style)} · 尺寸与配色",
            selected = detailMode == DetailMode.ANIMATION_SETTINGS,
        ) {
            showAnimationSettings(openPane = true)
        }
        OneUiComponents.addInsetDivider(this, settingsCard)
        val advancedRow = OneUiComponents.addListRow(
            context = this,
            card = settingsCard,
            title = getString(R.string.item_advanced_settings),
            subtitle = "例外应用 (${config.sceneRules.exceptionPackages.size}) · 快速启动器 · 小组件",
            selected = detailMode == DetailMode.ADVANCED_SETTINGS,
        ) {
            showAdvancedSettings(openPane = true)
        }
        OneUiComponents.addInsetDivider(this, settingsCard)
        val shellRow = OneUiComponents.addListRow(
            context = this,
            card = settingsCard,
            title = getString(R.string.item_custom_shell),
            subtitle = if (config.shellPresets.isEmpty()) "支持普通与 Root (uid=0) 脚本" else "已配置 ${config.shellPresets.size} 个指令预设",
            selected = detailMode == DetailMode.CUSTOM_SHELL,
        ) {
            showCustomShellManager(openPane = true)
        }

        // Card 3: Backup & Status
        val moreCard = OneUiComponents.createCard(this, nav, topMarginDp = 10)
        val backupRow = OneUiComponents.addListRow(
            context = this,
            card = moreCard,
            title = getString(R.string.item_backup_restore),
            subtitle = "导出 JSON 备份 · 导入还原 · 恢复默认",
            selected = detailMode == DetailMode.BACKUP_RESTORE,
        ) {
            showBackupRestorePane(openPane = true)
        }
        OneUiComponents.addInsetDivider(this, moreCard)
        val runtimeSub = if (engineStatus.active) {
            "${RomDetector.detect()} · ${engineStatus.handleCount} 个激活手柄"
        } else {
            xposedStatus
        }
        val statusRow = OneUiComponents.addListRow(
            context = this,
            card = moreCard,
            title = getString(R.string.item_diagnostics),
            subtitle = runtimeSub,
            selected = detailMode == DetailMode.STATUS,
        ) {
            showStatusPane(openPane = true)
        }
        OneUiComponents.addInsetDivider(this, moreCard)
        val aboutRow = OneUiComponents.addListRow(
            context = this,
            card = moreCard,
            title = getString(R.string.item_about),
            subtitle = "${getString(R.string.app_name)} · ${BuildConfig.VERSION_DISPLAY} (${BuildConfig.VERSION_NAME})",
            selected = detailMode == DetailMode.ABOUT,
        ) {
            showAboutPane(openPane = true)
        }

        navRows = NavRowRefs(
            leftHandleRow = leftHandleRow,
            rightHandleRow = rightHandleRow,
            unifyRow = unifyRow,
            hideHandlesRow = hideHandlesRow,
            gestureRow = gestureRow,
            animationRow = animationRow,
            advancedRow = advancedRow,
            shellRow = shellRow,
            backupRow = backupRow,
            statusRow = statusRow,
            aboutRow = aboutRow,
        )
        refreshNavListState()
    }

    private fun refreshNavListState() {
        val refs = navRows ?: return
        val activeProf = config.profileFor(effectiveEditingProfile())
        val leftPrimary = activeProf.handles.first { it.index == 0 }
        val rightPrimary = activeProf.handles.first { it.index == 1 }

        fun syncSwitch(row: SwitchRowHandle, checked: Boolean) {
            if (row.switchView.isChecked != checked) {
                suppressNavSwitchEvent = true
                row.switchView.isChecked = checked
                suppressNavSwitchEvent = false
            }
        }

        refs.leftHandleRow.subtitleView?.text = buildHandleBrief(leftPrimary)
        refs.leftHandleRow.updateTrailingColorDot(
            if (config.sceneRules.completelyHideHandles) 0x33808080 else leftPrimary.colorArgb,
        )
        refs.leftHandleRow.setSelectedState(detailMode == DetailMode.LEFT_HANDLE)
        syncSwitch(refs.leftHandleRow, leftPrimary.enabled)

        refs.rightHandleRow.subtitleView?.text = buildHandleBrief(rightPrimary)
        refs.rightHandleRow.updateTrailingColorDot(
            if (config.sceneRules.completelyHideHandles) 0x33808080 else rightPrimary.colorArgb,
        )
        refs.rightHandleRow.setSelectedState(detailMode == DetailMode.RIGHT_HANDLE)
        syncSwitch(refs.rightHandleRow, rightPrimary.enabled)

        refs.unifyRow.subtitleView?.text = buildUnifySubtitle()
        syncSwitch(refs.unifyRow, config.unifyCoverAndMain)

        syncSwitch(refs.hideHandlesRow, config.sceneRules.completelyHideHandles)

        refs.gestureRow.subtitleView?.text = "滑动距离 · 悬停时间 ${config.gesture.longHoldStep * 50}ms · 角度 · 振动"
        refs.gestureRow.setSelectedState(detailMode == DetailMode.GESTURE_SETTINGS)

        refs.animationRow.subtitleView?.text = "${animStyleShortName(config.animation.style)} · 尺寸与配色"
        refs.animationRow.setSelectedState(detailMode == DetailMode.ANIMATION_SETTINGS)

        refs.advancedRow.subtitleView?.text = "例外应用 (${config.sceneRules.exceptionPackages.size}) · 快速启动器 · 小组件"
        refs.advancedRow.setSelectedState(detailMode == DetailMode.ADVANCED_SETTINGS)

        refs.shellRow.subtitleView?.text = if (config.shellPresets.isEmpty()) {
            "支持普通与 Root (uid=0) 脚本"
        } else {
            "已配置 ${config.shellPresets.size} 个指令预设"
        }
        refs.shellRow.setSelectedState(detailMode == DetailMode.CUSTOM_SHELL)

        refs.backupRow.setSelectedState(detailMode == DetailMode.BACKUP_RESTORE)

        refs.statusRow.subtitleView?.text = if (engineStatus.active) {
            "${RomDetector.detect()} · ${engineStatus.handleCount} 个激活手柄"
        } else {
            xposedStatus
        }
        refs.statusRow.setSelectedState(detailMode == DetailMode.STATUS)
        refs.aboutRow.setSelectedState(detailMode == DetailMode.ABOUT)
    }

    private fun buildUnifySubtitle(): String = if (config.unifyCoverAndMain) {
        "外屏与内屏使用完全一致的手柄与动作"
    } else {
        "外屏与内屏独立保存手柄与手势（当前：${if (currentProfile == DisplayProfile.MAIN) "内屏" else "外屏"}）"
    }

    private fun renderCurrentDetail(openPane: Boolean) {
        when (detailMode) {
            DetailMode.LEFT_HANDLE -> showHandleEditor(HandleSide.LEFT, activeLeftSlot, openPane)
            DetailMode.RIGHT_HANDLE -> showHandleEditor(HandleSide.RIGHT, activeRightSlot, openPane)
            DetailMode.GESTURE_SETTINGS -> showGestureSettings(openPane)
            DetailMode.ANIMATION_SETTINGS -> showAnimationSettings(openPane)
            DetailMode.ADVANCED_SETTINGS -> showAdvancedSettings(openPane)
            DetailMode.CUSTOM_SHELL -> showCustomShellManager(openPane)
            DetailMode.BACKUP_RESTORE -> showBackupRestorePane(openPane)
            DetailMode.STATUS -> showStatusPane(openPane)
            DetailMode.ABOUT -> showAboutPane(openPane)
        }
    }

    private fun showHandleEditor(
        side: HandleSide,
        slotIndex: Int,
        openPane: Boolean = true,
    ) {
        val targetMode = if (side == HandleSide.LEFT) DetailMode.LEFT_HANDLE else DetailMode.RIGHT_HANDLE
        val modeChanged = detailMode != targetMode
        detailMode = targetMode
        val sideSlots = if (side == HandleSide.LEFT) intArrayOf(0, 2, 4) else intArrayOf(1, 3, 5)
        val activeSlot = if (slotIndex in sideSlots) slotIndex else sideSlots.first()
        if (side == HandleSide.LEFT) activeLeftSlot = activeSlot else activeRightSlot = activeSlot

        val profile = effectiveEditingProfile()
        val isLand = config.sceneRules.useLandscapeMode &&
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        fun currentHandle(): HandleConfig =
            config.profileFor(profile).handles.first { it.index == activeSlot }

        fun currentSensitivity(): Int {
            val prof = config.profileFor(profile)
            return when {
                isLand && side == HandleSide.LEFT -> prof.landLeftSensitivity
                isLand && side == HandleSide.RIGHT -> prof.landRightSensitivity
                side == HandleSide.LEFT -> prof.leftSensitivity
                else -> prof.rightSensitivity
            }
        }

        fun updateActiveProfile(mutator: (OhoConfig, DisplayProfile) -> OhoConfig) {
            updateAndSaveConfig { cur ->
                val targetProf = if (cur.unifyCoverAndMain) DisplayProfile.MAIN else profile
                mutator(cur, targetProf)
            }
        }

        fun updateHandleField(transform: (HandleConfig) -> HandleConfig) {
            updateActiveProfile { cur, targetProf ->
                val prof = cur.profileFor(targetProf)
                val nextHandles = prof.handles.map { h ->
                    if (h.index == activeSlot) transform(h) else h
                }
                replaceProfile(cur, targetProf, prof.copy(handles = nextHandles))
            }
        }

        fun updateHandleAction(direction: GestureDirection, pickedBinding: ActionBinding) {
            updateActiveProfile { cur, targetProf ->
                replaceHandleActionInProfile(cur, targetProf, activeSlot, direction, pickedBinding)
            }
        }

        val title = getString(if (side == HandleSide.LEFT) R.string.item_left_handle else R.string.item_right_handle)
        setDetailHeader(title)

        val container = binding.detailControls
        container.removeAllViews()

        // Foldable Profile Bar (hidden when unified!)
        if (!config.unifyCoverAndMain) {
            val profBar = OneUiComponents.createSegmentedBar(
                context = this,
                labels = listOf("外屏 (Cover)", "内屏 (Main)"),
                selectedIndex = if (profile == DisplayProfile.COVER) 0 else 1,
            ) { idx ->
                editingProfileOverride = if (idx == 0) DisplayProfile.COVER else DisplayProfile.MAIN
                refreshNavListState()
                showHandleEditor(side, activeSlot, openPane = false)
            }
            container.addView(
                profBar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = OneUiComponents.dp(this@MainActivity, 8) },
            )
        }

        // 3-Slot Segmented Bar
        val profHandles = config.profileFor(profile).handles
        val slotLabels = sideSlots.mapIndexed { order, idx ->
            val on = profHandles.firstOrNull { it.index == idx }?.enabled == true
            val base = if (order == 0) "主控点" else "扩展 ${order + 1}"
            if (on) "● $base" else "○ $base"
        }
        val slotBar = OneUiComponents.createSegmentedBar(
            context = this,
            labels = slotLabels,
            selectedIndex = sideSlots.indexOf(activeSlot).coerceAtLeast(0),
        ) { idx ->
            showHandleEditor(side, sideSlots[idx], openPane = false)
        }
        container.addView(
            slotBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = OneUiComponents.dp(this@MainActivity, 6) },
        )

        val handle = currentHandle()

        // Card 1: Handle slot enable switch
        val slotEnableCard = OneUiComponents.createCard(this, container, topMarginDp = 6)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = slotEnableCard,
            title = "启用此手柄",
            subtitle = if (handle.enabled) "已在屏幕${if (side == HandleSide.LEFT) "左" else "右"}侧激活手势检测" else "关闭后放行该区域原生边缘手势",
            initialChecked = handle.enabled,
        ) { checked ->
            updateHandleField { it.copy(enabled = checked) }
            refreshNavListState()
            showHandleEditor(side, activeSlot, openPane = false)
        }

        // Card 2: Short Swipe Gestures (Proper OneUI List Card!)
        OneUiComponents.addSectionLabel(this, container, "手势动作 · 短滑")
        val shortCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        val horizIcon = if (side == HandleSide.LEFT) "→" else "←"
        val diagUpIcon = if (side == HandleSide.LEFT) "↗" else "↖"
        val diagDownIcon = if (side == HandleSide.LEFT) "↘" else "↙"

        OneUiComponents.addListRow(
            context = this,
            card = shortCard,
            title = "直向滑动",
            subtitle = formatBindingSummary(handle.shortHorizontal),
            subtitleAccent = handle.shortHorizontal.action != ActionId.NONE,
            leadingBadgeText = horizIcon,
        ) {
            openActionPicker("短滑 · 直向滑动", handle.shortHorizontal) { picked ->
                updateHandleAction(GestureDirection.SHORT_HORIZONTAL, picked)
                refreshNavListState()
                showHandleEditor(side, activeSlot, openPane = false)
            }
        }
        OneUiComponents.addInsetDivider(this, shortCard)
        OneUiComponents.addListRow(
            context = this,
            card = shortCard,
            title = "斜向上滑",
            subtitle = formatBindingSummary(handle.shortDiagUp),
            subtitleAccent = handle.shortDiagUp.action != ActionId.NONE,
            leadingBadgeText = diagUpIcon,
        ) {
            openActionPicker("短滑 · 斜向上滑", handle.shortDiagUp) { picked ->
                updateHandleAction(GestureDirection.SHORT_DIAG_UP, picked)
                refreshNavListState()
                showHandleEditor(side, activeSlot, openPane = false)
            }
        }
        OneUiComponents.addInsetDivider(this, shortCard)
        OneUiComponents.addListRow(
            context = this,
            card = shortCard,
            title = "斜向下滑",
            subtitle = formatBindingSummary(handle.shortDiagDown),
            subtitleAccent = handle.shortDiagDown.action != ActionId.NONE,
            leadingBadgeText = diagDownIcon,
        ) {
            openActionPicker("短滑 · 斜向下滑", handle.shortDiagDown) { picked ->
                updateHandleAction(GestureDirection.SHORT_DIAG_DOWN, picked)
                refreshNavListState()
                showHandleEditor(side, activeSlot, openPane = false)
            }
        }

        // Card 3: Hover Actions (List rows REMOVED when disabled per Req #5!)
        OneUiComponents.addSectionLabel(this, container, "悬停动作")
        val hoverCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = hoverCard,
            title = "启用悬停动作",
            subtitle = "滑动任意有效距离后停顿 ${config.gesture.longHoldStep * 50}ms 触发",
            initialChecked = handle.longSwipeEnabled,
        ) { checked ->
            updateHandleField { it.copy(longSwipeEnabled = checked) }
            refreshNavListState()
            showHandleEditor(side, activeSlot, openPane = false)
        }
        if (handle.longSwipeEnabled) {
            OneUiComponents.addInsetDivider(this, hoverCard)
            OneUiComponents.addListRow(
                context = this,
                card = hoverCard,
                title = "直向悬停",
                subtitle = formatBindingSummary(handle.longHorizontal),
                subtitleAccent = handle.longHorizontal.action != ActionId.NONE,
                leadingBadgeText = horizIcon,
            ) {
                openActionPicker("悬停 · 直向滑动", handle.longHorizontal) { picked ->
                    updateHandleAction(GestureDirection.LONG_HORIZONTAL, picked)
                    refreshNavListState()
                    showHandleEditor(side, activeSlot, openPane = false)
                }
            }
            OneUiComponents.addInsetDivider(this, hoverCard)
            OneUiComponents.addListRow(
                context = this,
                card = hoverCard,
                title = "斜上悬停",
                subtitle = formatBindingSummary(handle.longDiagUp),
                subtitleAccent = handle.longDiagUp.action != ActionId.NONE,
                leadingBadgeText = diagUpIcon,
            ) {
                openActionPicker("悬停 · 斜向上滑", handle.longDiagUp) { picked ->
                    updateHandleAction(GestureDirection.LONG_DIAG_UP, picked)
                    refreshNavListState()
                    showHandleEditor(side, activeSlot, openPane = false)
                }
            }
            OneUiComponents.addInsetDivider(this, hoverCard)
            OneUiComponents.addListRow(
                context = this,
                card = hoverCard,
                title = "斜下悬停",
                subtitle = formatBindingSummary(handle.longDiagDown),
                subtitleAccent = handle.longDiagDown.action != ActionId.NONE,
                leadingBadgeText = diagDownIcon,
            ) {
                openActionPicker("悬停 · 斜向下滑", handle.longDiagDown) { picked ->
                    updateHandleAction(GestureDirection.LONG_DIAG_DOWN, picked)
                    refreshNavListState()
                    showHandleEditor(side, activeSlot, openPane = false)
                }
            }
        }

        // Card 4: Appearance & Geometry Sliders (matching reference photo!)
        OneUiComponents.addSectionLabel(this, container, "控点范围与外观")
        val geomCard = OneUiComponents.createCard(this, container, topMarginDp = 2)

        OneUiComponents.addSliderRow(
            context = this,
            card = geomCard,
            title = "触控宽度",
            min = 0,
            max = 100,
            initialValue = currentSensitivity(),
            minLabel = "小",
            maxLabel = "大",
            formatter = { v -> "${computePreviewTouchWidthDp(v, profile)}dp" },
        ) { v ->
            updateActiveProfile { cur, targetProf ->
                val prof = cur.profileFor(targetProf)
                val nextProf = when {
                    isLand && side == HandleSide.LEFT -> prof.copy(landLeftSensitivity = v)
                    isLand && side == HandleSide.RIGHT -> prof.copy(landRightSensitivity = v)
                    side == HandleSide.LEFT -> prof.copy(leftSensitivity = v)
                    else -> prof.copy(rightSensitivity = v)
                }
                replaceProfile(cur, targetProf, nextProf)
            }
        }

        OneUiComponents.addInsetDivider(this, geomCard)
        val initSize = if (isLand) handle.landSizePercent else handle.sizePercent
        OneUiComponents.addSliderRow(
            context = this,
            card = geomCard,
            title = "大小",
            min = 0,
            max = 100,
            initialValue = initSize,
            minLabel = "小",
            maxLabel = "大",
            formatter = { "$it%" },
        ) { v ->
            updateHandleField { h ->
                if (isLand) h.copy(landSizePercent = v) else h.copy(sizePercent = v)
            }
        }

        OneUiComponents.addInsetDivider(this, geomCard)
        val initPos = if (isLand) handle.landPositionPercent else handle.positionPercent
        OneUiComponents.addSliderRow(
            context = this,
            card = geomCard,
            title = "位置",
            min = 0,
            max = 100,
            initialValue = initPos,
            minLabel = "低",
            maxLabel = "高",
            formatter = { "$it%" },
        ) { v ->
            updateHandleField { h ->
                if (isLand) h.copy(landPositionPercent = v) else h.copy(positionPercent = v)
            }
        }

        OneUiComponents.addInsetDivider(this, geomCard)
        val hideCompletely = config.sceneRules.completelyHideHandles
        OneUiComponents.addListRow(
            context = this,
            card = geomCard,
            title = "控点色彩",
            subtitle = if (hideCompletely) "已开启完全隐藏手柄" else ColorPickerHelper.formatHex(handle.colorArgb),
            leadingColorDot = handle.colorArgb,
            enabled = !hideCompletely,
        ) {
            ColorPickerHelper.showColorPickerDialog(this, "控点色彩", handle.colorArgb) { newColor ->
                updateHandleField { it.copy(colorArgb = newColor) }
                refreshNavListState()
                showHandleEditor(side, activeSlot, openPane = false)
            }
        }

        OneUiComponents.addInsetDivider(this, geomCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = geomCard,
            title = "完全隐藏手柄",
            subtitle = "静息与触发手势时均彻底隐藏边缘白条（仍可正常盲滑触发）",
            initialChecked = hideCompletely,
        ) { checked ->
            updateAndSaveConfig { cur ->
                cur.copy(sceneRules = cur.sceneRules.copy(completelyHideHandles = checked))
            }
            refreshNavListState()
            showHandleEditor(side, activeSlot, openPane = false)
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showGestureSettings(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.GESTURE_SETTINGS
        detailMode = DetailMode.GESTURE_SETTINGS
        setDetailHeader(getString(R.string.item_gesture_settings))
        val container = binding.detailControls
        container.removeAllViews()

        OneUiComponents.addSectionLabel(this, container, "滑动与悬停阈值")
        val triggerCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addSliderRow(
            context = this,
            card = triggerCard,
            title = "滑动触发距离",
            min = 0,
            max = 100,
            initialValue = config.gesture.shortDistancePercent,
            minLabel = "近",
            maxLabel = "远",
            formatter = { v -> "~${(360f * (0.06f + 0.19f * (v / 100f))).toInt()}dp" },
        ) { v ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(shortDistancePercent = v)) }
        }
        OneUiComponents.addInsetDivider(this, triggerCard)
        OneUiComponents.addSliderRow(
            context = this,
            card = triggerCard,
            title = "悬停触发停留时间",
            min = 1,
            max = 20,
            initialValue = config.gesture.longHoldStep.coerceIn(1, 20),
            minLabel = "快",
            maxLabel = "慢",
            formatter = { step -> "${step * 50} ms" },
        ) { step ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(longHoldStep = step)) }
            refreshNavListState()
        }
        OneUiComponents.addInsetDivider(this, triggerCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = triggerCard,
            title = "悬停到位直接触发",
            subtitle = "停顿满设定时间后无需抬手立即触发；关闭则切换双箭头等待抬手",
            initialChecked = config.gesture.quickLongAction,
        ) { checked ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(quickLongAction = checked)) }
        }
        OneUiComponents.addInsetDivider(this, triggerCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = triggerCard,
            title = "未启用悬停时达标即触发",
            subtitle = "关闭控点悬停开关时，滑过触发距离立即执行短滑动作",
            initialChecked = config.gesture.quickAction,
        ) { checked ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(quickAction = checked)) }
        }

        // Visual Angles Card
        OneUiComponents.addSectionLabel(this, container, "手势判定角度")
        val angleCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        val angleView = AngleVisualizerView(this).apply {
            setAngles(config.gesture.angles)
            setPadding(OneUiComponents.dp(this@MainActivity, 16), OneUiComponents.dp(this@MainActivity, 12), OneUiComponents.dp(this@MainActivity, 16), 0)
        }
        angleCard.addView(
            angleView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(
                    OneUiComponents.dp(this@MainActivity, 16),
                    OneUiComponents.dp(this@MainActivity, 14),
                    OneUiComponents.dp(this@MainActivity, 16),
                    OneUiComponents.dp(this@MainActivity, 6),
                )
            },
        )

        var diagUpDeg = slopeToDeg(config.gesture.angles.shortDiagUpSlope, 25).coerceIn(10, 55)
        var diagDownDeg = slopeToDeg(-config.gesture.angles.shortDiagDownSlope, 45).coerceIn(10, 60)
        var scrollIgnoreDeg = slopeToDeg(config.gesture.angles.shortScrollUpSlope, 75).coerceIn(60, 85)

        fun applyAngles() {
            val safeUp = diagUpDeg.coerceIn(10, scrollIgnoreDeg - 5)
            val safeDown = diagDownDeg.coerceIn(10, scrollIgnoreDeg - 5)
            val upSlope = tan(Math.toRadians(safeUp.toDouble()))
            val downSlope = -tan(Math.toRadians(safeDown.toDouble()))
            val scrollSlope = tan(Math.toRadians(scrollIgnoreDeg.toDouble()))
            val nextAngles = AngleConfig(
                shortScrollUpSlope = scrollSlope,
                shortDiagUpSlope = upSlope,
                shortDiagDownSlope = downSlope,
                shortScrollDownSlope = -scrollSlope,
                longScrollUpSlope = scrollSlope,
                longDiagUpSlope = upSlope,
                longDiagDownSlope = downSlope,
                longScrollDownSlope = -scrollSlope,
            )
            angleView.setAngles(nextAngles)
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(angles = nextAngles)) }
        }

        OneUiComponents.addSliderRow(this, angleCard, "斜上方向起始角度", 10, 55, diagUpDeg, "窄", "宽", { "$it°" }) { deg ->
            diagUpDeg = deg
            applyAngles()
        }
        OneUiComponents.addInsetDivider(this, angleCard)
        OneUiComponents.addSliderRow(this, angleCard, "斜下方向起始角度", 10, 60, diagDownDeg, "窄", "宽", { "$it°" }) { deg ->
            diagDownDeg = deg
            applyAngles()
        }
        OneUiComponents.addInsetDivider(this, angleCard)
        OneUiComponents.addSliderRow(this, angleCard, "纵向滚动忽略角度", 60, 85, scrollIgnoreDeg, "宽", "严", { "$it°" }) { deg ->
            scrollIgnoreDeg = deg
            applyAngles()
        }
        OneUiComponents.addInsetDivider(this, angleCard)
        OneUiComponents.addListRow(this, angleCard, "恢复默认角度", subtitle = "重置为默认推荐扇区比例") {
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(angles = AngleConfig())) }
            showGestureSettings(openPane = false)
        }

        // Vibration Card
        OneUiComponents.addSectionLabel(this, container, "震动反馈")
        val vibCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = vibCard,
            title = "快速震动反馈",
            subtitle = "滑过有效触发距离时立即给予轻微触感提示",
            initialChecked = config.gesture.quickVibration,
        ) { checked ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(quickVibration = checked)) }
        }
        OneUiComponents.addInsetDivider(this, vibCard)
        OneUiComponents.addSliderRow(
            context = this,
            card = vibCard,
            title = "震动强度",
            min = 1,
            max = 10,
            initialValue = config.gesture.vibrationLevel.coerceIn(1, 10),
            minLabel = "弱",
            maxLabel = "强",
            formatter = { "$it / 10" },
        ) { lvl ->
            updateAndSaveConfig { it.copy(gesture = it.gesture.copy(vibrationLevel = lvl)) }
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showAnimationSettings(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.ANIMATION_SETTINGS
        detailMode = DetailMode.ANIMATION_SETTINGS
        setDetailHeader(getString(R.string.item_animation_settings))
        val container = binding.detailControls
        container.removeAllViews()

        val animStyleLabels = arrayOf(
            "曲线（经典黑色流体指示器）",
            "箭头 1（简洁小箭头 25dp）",
            "箭头 2（圆形徽标箭头 45dp）",
            "箭头 3（OneUI 胶囊气泡 48dp）",
        )
        val animStyles = arrayOf(
            AnimationStyle.CURVE,
            AnimationStyle.ARROW_1,
            AnimationStyle.ARROW_2,
            AnimationStyle.ARROW_3,
        )

        OneUiComponents.addSectionLabel(this, container, "指示器开关与尺寸")
        val animCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = animCard,
            title = "启用手势动画",
            subtitle = "滑动时显示边缘曲线或方向箭头提示",
            initialChecked = config.animation.enabled,
        ) { checked ->
            updateAndSaveConfig { it.copy(animation = it.animation.copy(enabled = checked)) }
        }
        OneUiComponents.addInsetDivider(this, animCard)
        OneUiComponents.addListRow(
            context = this,
            card = animCard,
            title = "动画样式",
            subtitle = animStyleShortName(config.animation.style),
            subtitleAccent = true,
        ) {
            val activeIdx = animStyles.indexOf(config.animation.style).coerceAtLeast(0)
            AlertDialog.Builder(this@MainActivity)
                .setTitle("选择动画样式")
                .setSingleChoiceItems(animStyleLabels, activeIdx) { dlg, which ->
                    updateAndSaveConfig { cur ->
                        cur.copy(animation = cur.animation.copy(style = animStyles[which]))
                    }
                    dlg.dismiss()
                    refreshNavListState()
                    showAnimationSettings(openPane = false)
                }
                .show()
        }
        OneUiComponents.addInsetDivider(this, animCard)
        OneUiComponents.addSliderRow(
            context = this,
            card = animCard,
            title = "指示器根部长度",
            min = 60,
            max = 240,
            initialValue = config.animation.curveRootHeightDp.coerceIn(60, 240),
            minLabel = "短",
            maxLabel = "长",
            formatter = { "$it dp" },
        ) { dpVal ->
            updateAndSaveConfig { it.copy(animation = it.animation.copy(curveRootHeightDp = dpVal)) }
        }
        OneUiComponents.addInsetDivider(this, animCard)
        OneUiComponents.addSliderRow(
            context = this,
            card = animCard,
            title = "指示器最大深度",
            min = 16,
            max = 72,
            initialValue = config.animation.curveMaxDepthDp.coerceIn(16, 72),
            minLabel = "浅",
            maxLabel = "深",
            formatter = { "$it dp" },
        ) { dpVal ->
            updateAndSaveConfig { it.copy(animation = it.animation.copy(curveMaxDepthDp = dpVal)) }
        }

        OneUiComponents.addSectionLabel(this, container, "指示器自定义配色")
        val colorCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        val colorItems = listOf(
            Triple("流体指示器填充色", config.animation.fluidFillColor) { c: Int ->
                updateAndSaveConfig { it.copy(animation = it.animation.copy(fluidFillColor = c)) }
            },
            Triple("流体指示器箭头色", config.animation.fluidArrowColor) { c: Int ->
                updateAndSaveConfig { it.copy(animation = it.animation.copy(fluidArrowColor = c)) }
            },
            Triple("流体指示器描边色", config.animation.fluidStrokeColor) { c: Int ->
                updateAndSaveConfig { it.copy(animation = it.animation.copy(fluidStrokeColor = c)) }
            },
            Triple("箭头样式背景色", config.animation.arrowFillColor) { c: Int ->
                updateAndSaveConfig { it.copy(animation = it.animation.copy(arrowFillColor = c)) }
            },
            Triple("箭头样式图标色", config.animation.arrowIconColor) { c: Int ->
                updateAndSaveConfig { it.copy(animation = it.animation.copy(arrowIconColor = c)) }
            },
        )
        colorItems.forEachIndexed { idx, (label, colorVal, saver) ->
            if (idx > 0) OneUiComponents.addInsetDivider(this, colorCard)
            OneUiComponents.addListRow(
                context = this,
                card = colorCard,
                title = label,
                subtitle = ColorPickerHelper.formatHex(colorVal),
                leadingColorDot = colorVal,
            ) {
                ColorPickerHelper.showColorPickerDialog(this, label, colorVal) { newColor ->
                    saver(newColor)
                    showAnimationSettings(openPane = false)
                }
            }
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showAdvancedSettings(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.ADVANCED_SETTINGS
        detailMode = DetailMode.ADVANCED_SETTINGS
        setDetailHeader(getString(R.string.item_advanced_settings))
        val container = binding.detailControls
        container.removeAllViews()

        OneUiComponents.addSectionLabel(this, container, "折叠屏与屏幕规则")
        val foldCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = foldCard,
            title = "内外屏统一操作",
            subtitle = "开启后外屏与内屏使用完全一致的手柄位置、尺寸与手势动作",
            initialChecked = config.unifyCoverAndMain,
        ) { checked ->
            applyUnifyCoverAndMain(checked)
        }
        OneUiComponents.addInsetDivider(this, foldCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = foldCard,
            title = "横屏独立尺寸与位置",
            subtitle = "开启后在横屏模式下使用独立的横屏控点位置与宽度",
            initialChecked = config.sceneRules.useLandscapeMode,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(useLandscapeMode = checked)) }
        }
        OneUiComponents.addInsetDivider(this, foldCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = foldCard,
            title = "折叠屏外屏隐藏手柄",
            subtitle = "合起手机在外屏使用时临时禁用侧边手势",
            initialChecked = config.sceneRules.hideOnCoverScreen,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(hideOnCoverScreen = checked)) }
        }

        OneUiComponents.addSectionLabel(this, container, "场景避让与例外应用")
        val sceneCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addListRow(
            context = this,
            card = sceneCard,
            title = "应用程序例外情况",
            subtitle = if (config.sceneRules.exceptionPackages.isEmpty()) {
                "选择全屏游戏或绘图等需自动停用手势的应用"
            } else {
                "已排除 ${config.sceneRules.exceptionPackages.size} 个应用"
            },
            subtitleAccent = config.sceneRules.exceptionPackages.isNotEmpty(),
        ) {
            pickExceptionApps {
                refreshNavListState()
                showAdvancedSettings(openPane = false)
            }
        }
        OneUiComponents.addInsetDivider(this, sceneCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = sceneCard,
            title = "主屏幕隐藏手柄",
            subtitle = "在默认桌面隐藏侧边控点",
            initialChecked = config.sceneRules.hideOnHomeScreen,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(hideOnHomeScreen = checked)) }
        }
        OneUiComponents.addInsetDivider(this, sceneCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = sceneCard,
            title = "下拉通知与控制中心时隐藏",
            subtitle = "展开系统面板期间自动停用手势",
            initialChecked = config.sceneRules.hideOnQuickPanel,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(hideOnQuickPanel = checked)) }
        }
        OneUiComponents.addInsetDivider(this, sceneCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = sceneCard,
            title = "锁屏界面隐藏",
            subtitle = "锁屏状态下隐藏侧边控点",
            initialChecked = config.sceneRules.hideOnLockScreen,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(hideOnLockScreen = checked)) }
        }
        OneUiComponents.addInsetDivider(this, sceneCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = sceneCard,
            title = "输入法弹出自动上移避让",
            subtitle = "软键盘弹出时自动将低位控点上移避免误触",
            initialChecked = config.sceneRules.adjustForKeyboard,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(adjustForKeyboard = checked)) }
        }
        OneUiComponents.addInsetDivider(this, sceneCard)
        OneUiComponents.addSwitchListRow(
            context = this,
            card = sceneCard,
            title = "保留控点外系统侧滑返回",
            subtitle = "仅在手势控点区域内接管滑动，其余边缘保留系统返回",
            initialChecked = config.sceneRules.keepSystemBackOutsideHandles,
        ) { checked ->
            updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(keepSystemBackOutsideHandles = checked)) }
        }

        OneUiComponents.addSectionLabel(this, container, "扩展浮窗内容")
        val extCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addListRow(
            context = this,
            card = extCard,
            title = "快速启动器常驻应用",
            subtitle = if (config.quickLauncherPackages.isEmpty()) "默认显示前 16 个常用应用" else "已自定义 ${config.quickLauncherPackages.size} 个应用",
        ) {
            pickQuickLauncherApps { showAdvancedSettings(openPane = false) }
        }
        OneUiComponents.addInsetDivider(this, extCard)
        OneUiComponents.addListRow(
            context = this,
            card = extCard,
            title = "桌面小组件弹窗管理",
            subtitle = "已绑定 ${config.widgetPopupIds.size} 个桌面小组件",
        ) {
            startActivity(Intent(this@MainActivity, WidgetPopupActivity::class.java))
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showCustomShellManager(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.CUSTOM_SHELL
        detailMode = DetailMode.CUSTOM_SHELL
        setDetailHeader(getString(R.string.item_custom_shell))
        val container = binding.detailControls
        container.removeAllViews()

        val addBtn = OneUiComponents.createPillButton(this, "＋ 新增 Shell 指令预设", primary = true) {
            showShellPresetDialog(existing = null)
        }
        container.addView(
            addBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = OneUiComponents.dp(this@MainActivity, 4)
                bottomMargin = OneUiComponents.dp(this@MainActivity, 8)
            },
        )

        if (isColorOsDevice) {
            val (fluidSummary, _, fluidReady) = fluidCloudStatusSummary()
            OneUiComponents.addSectionLabel(this, container, "ColorOS 流体云支持")
            val fluidCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
            OneUiComponents.addListRow(
                context = this,
                card = fluidCard,
                title = "流体云通知状态",
                subtitle = fluidSummary,
                subtitleAccent = fluidReady,
                titleColorOverride = if (fluidReady) null else palette.danger,
                showChevron = !fluidReady,
                onClick = if (fluidReady) null else {
                    { requestFluidCloudPermission() }
                },
            )
            OneUiComponents.addInsetDivider(this, fluidCard)
            if (fluidReady) {
                OneUiComponents.addListRow(
                    context = this,
                    card = fluidCard,
                    title = "发送流体云演示胶囊",
                    subtitle = "模拟“执行中 → 完成后 3 秒消失”的 ColorOS 胶囊效果",
                    subtitleAccent = true,
                ) {
                    FluidCloudController.sendDemoSequence(this)
                }
                OneUiComponents.addInsetDivider(this, fluidCard)
            }
            OneUiComponents.addListRow(
                context = this,
                card = fluidCard,
                title = "管理通知与实时通知权限",
                subtitle = "可在下方预设中分别为触发时、完成后自定义显示文案",
            ) {
                requestFluidCloudPermission()
            }
        }

        if (config.shellPresets.isEmpty()) {
            val emptyCard = OneUiComponents.createCard(this, container, topMarginDp = 4)
            OneUiComponents.addListRow(
                context = this,
                card = emptyCard,
                title = "尚未添加 Shell 指令预设",
                subtitle = "点击上方“新增 Shell 指令预设”，配置后可在左右控点手势中直接绑定执行",
                showChevron = false,
            )
            if (openPane) navigateToDetailPane(modeChanged)
            return
        }

        OneUiComponents.addSectionLabel(this, container, "已配置预设（${config.shellPresets.size}）")
        for (preset in config.shellPresets) {
            val card = OneUiComponents.createCard(this, container, topMarginDp = 6)
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    OneUiComponents.dp(this@MainActivity, 18),
                    OneUiComponents.dp(this@MainActivity, 14),
                    OneUiComponents.dp(this@MainActivity, 18),
                    OneUiComponents.dp(this@MainActivity, 14),
                )
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(
                TextView(this).apply {
                    text = preset.name
                    textSize = 16f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            topRow.addView(
                TextView(this).apply {
                    text = if (preset.useRoot) "Root uid=0" else "普通 Shell"
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (preset.useRoot) palette.danger else palette.accent)
                    setPadding(
                        OneUiComponents.dp(this@MainActivity, 10),
                        OneUiComponents.dp(this@MainActivity, 4),
                        OneUiComponents.dp(this@MainActivity, 10),
                        OneUiComponents.dp(this@MainActivity, 4),
                    )
                    background = OneUiComponents.roundedBg(
                        if (preset.useRoot) palette.dangerBg else palette.accentSoft,
                        OneUiComponents.dp(this@MainActivity, 10).toFloat(),
                    )
                },
            )
            content.addView(topRow)

            val flags = buildList {
                if (isColorOsDevice && preset.fluidCloudEnabled) add("流体云")
                if (preset.confirmBeforeRun) add("执行前弹窗确认")
                if (preset.showOutputToast) add("结果 Toast")
                add("超时 ${preset.timeoutMs}ms")
            }.joinToString(" · ")
            content.addView(
                TextView(this).apply {
                    text = flags
                    textSize = 12f
                    setTextColor(palette.textSecondary)
                    setPadding(0, OneUiComponents.dp(this@MainActivity, 4), 0, OneUiComponents.dp(this@MainActivity, 8))
                },
            )

            content.addView(
                TextView(this).apply {
                    text = preset.command
                    textSize = 12.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(palette.textPrimary)
                    maxLines = 3
                    setPadding(
                        OneUiComponents.dp(this@MainActivity, 12),
                        OneUiComponents.dp(this@MainActivity, 10),
                        OneUiComponents.dp(this@MainActivity, 12),
                        OneUiComponents.dp(this@MainActivity, 10),
                    )
                    background = OneUiComponents.roundedBg(
                        palette.pageBg,
                        OneUiComponents.dp(this@MainActivity, 12).toFloat(),
                    )
                },
            )

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, OneUiComponents.dp(this@MainActivity, 10), 0, 0)
            }
            val testBtn = OneUiComponents.createPillButton(this, "测试运行", primary = true) {
                testRunShellPreset(preset)
            }
            val editBtn = OneUiComponents.createPillButton(this, "编辑", primary = false) {
                showShellPresetDialog(existing = preset)
            }
            val delBtn = OneUiComponents.createPillButton(this, "删除", primary = false, destructive = true) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("删除预设")
                    .setMessage("确定删除 Shell 预设“${preset.name}”吗？")
                    .setPositiveButton("删除") { _, _ ->
                        updateAndSaveConfig { cur ->
                            cur.copy(shellPresets = cur.shellPresets.filterNot { it.id == preset.id })
                        }
                        refreshNavListState()
                        showCustomShellManager(openPane = false)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            btnRow.addView(testBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            btnRow.addView(
                editBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = OneUiComponents.dp(this@MainActivity, 8)
                },
            )
            btnRow.addView(
                delBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = OneUiComponents.dp(this@MainActivity, 8)
                },
            )
            content.addView(btnRow)
            card.addView(content)
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showBackupRestorePane(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.BACKUP_RESTORE
        detailMode = DetailMode.BACKUP_RESTORE
        setDetailHeader(getString(R.string.item_backup_restore))
        val container = binding.detailControls
        container.removeAllViews()

        val coverEnabled = config.coverProfile.handles.count { it.enabled }
        val mainEnabled = config.mainProfile.handles.count { it.enabled }

        OneUiComponents.addSectionLabel(this, container, "当前配置概览")
        val summaryCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addKeyValueRow(this, summaryCard, "屏幕模式", if (config.unifyCoverAndMain) "内外屏统一" else "外屏 / 内屏独立")
        OneUiComponents.addInsetDivider(this, summaryCard)
        OneUiComponents.addKeyValueRow(
            this,
            summaryCard,
            "已激活控点",
            if (config.unifyCoverAndMain) "统一模式 · $mainEnabled 个" else "外屏 $coverEnabled 个 · 内屏 $mainEnabled 个",
        )
        OneUiComponents.addInsetDivider(this, summaryCard)
        OneUiComponents.addKeyValueRow(this, summaryCard, "Shell 指令预设", "${config.shellPresets.size} 个")
        OneUiComponents.addInsetDivider(this, summaryCard)
        OneUiComponents.addKeyValueRow(this, summaryCard, "例外应用", "${config.sceneRules.exceptionPackages.size} 个")

        OneUiComponents.addSectionLabel(this, container, "备份与操作")
        val actionCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addListRow(
            context = this,
            card = actionCard,
            title = "导出配置为 JSON 文件",
            subtitle = "完整保存手势、外观、角度、Shell 预设与例外应用",
            subtitleAccent = true,
        ) {
            val dateStr = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            exportConfigLauncher.launch("oho_plus_config_$dateStr.json")
        }
        OneUiComponents.addInsetDivider(this, actionCard)
        OneUiComponents.addListRow(
            context = this,
            card = actionCard,
            title = "从 JSON 文件导入并还原",
            subtitle = "校验结构后立即写入并热同步至 SystemUI",
        ) {
            importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        OneUiComponents.addInsetDivider(this, actionCard)
        OneUiComponents.addListRow(
            context = this,
            card = actionCard,
            title = "恢复全部默认配置",
            subtitle = "清空当前自定义并回到默认侧边返回 / 最近任务 / 主页映射",
            titleColorOverride = palette.danger,
        ) {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("恢复默认配置")
                .setMessage("确定重置全部手柄配置、外观配色与预设为默认值吗？此操作无法撤销。")
                .setPositiveButton("确定重置") { _, _ ->
                    val defaults = OhoConfig(enabled = true)
                    config = defaults
                    ConfigProvider.saveConfig(this@MainActivity, defaults)
                    syncMasterCard()
                    updateHeaderStatusBadge()
                    refreshNavListState()
                    showBackupRestorePane(openPane = false)
                    Toast.makeText(this@MainActivity, "已恢复默认配置", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showStatusPane(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.STATUS
        detailMode = DetailMode.STATUS
        setDetailHeader(getString(R.string.section_status))
        val container = binding.detailControls
        container.removeAllViews()

        val status = engineStatus
        val engineStateText = when {
            !status.reported -> "等待 SystemUI 重启或模块激活"
            status.circuitBroken -> "保护性熔断（连续异常后已暂停）"
            status.active -> "运行中 (${status.framework})"
            else -> "已停用"
        }
        val engineStateColor = when {
            status.circuitBroken -> palette.danger
            status.active -> palette.accent
            else -> palette.textSecondary
        }

        OneUiComponents.addSectionLabel(this, container, "核心服务状态")
        val coreCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addKeyValueRow(this, coreCard, "引擎状态", engineStateText, engineStateColor)
        OneUiComponents.addInsetDivider(this, coreCard)
        OneUiComponents.addKeyValueRow(this, coreCard, "ROM 与系统", "${RomDetector.detect()} · Android SDK ${Build.VERSION.SDK_INT}")
        OneUiComponents.addInsetDivider(this, coreCard)
        OneUiComponents.addKeyValueRow(this, coreCard, "Xposed 框架", xposedStatus)
        OneUiComponents.addInsetDivider(this, coreCard)
        OneUiComponents.addKeyValueRow(this, coreCard, "Root 权限", rootStatus)
        if (isColorOsDevice) {
            val (fluidText, fluidColor, _) = fluidCloudStatusSummary()
            OneUiComponents.addInsetDivider(this, coreCard)
            OneUiComponents.addKeyValueRow(this, coreCard, "ColorOS 流体云", fluidText, fluidColor)
        }
        OneUiComponents.addInsetDivider(this, coreCard)
        OneUiComponents.addKeyValueRow(this, coreCard, "当前窗口形态", displayStatus)

        OneUiComponents.addSectionLabel(this, container, "SystemUI 运行详情")
        val sysCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addKeyValueRow(this, sysCard, "输入监听", status.inputMonitor)
        OneUiComponents.addInsetDivider(this, sysCard)
        OneUiComponents.addKeyValueRow(this, sysCard, "Hook 目标", "${status.hookTarget} (${status.hooked})")
        OneUiComponents.addInsetDivider(this, sysCard)
        OneUiComponents.addKeyValueRow(this, sysCard, "激活显示与句柄", "${status.displaysSummary} · 共 ${status.handleCount} 个")
        OneUiComponents.addInsetDivider(this, sysCard)
        OneUiComponents.addKeyValueRow(this, sysCard, "前台应用", status.foregroundPackage)
        OneUiComponents.addInsetDivider(this, sysCard)
        OneUiComponents.addKeyValueRow(this, sysCard, "场景状态", status.sceneSummary)
        OneUiComponents.addInsetDivider(this, sysCard)
        OneUiComponents.addKeyValueRow(this, sysCard, "最近一次触发", status.lastGesture)

        val refreshBtn = OneUiComponents.createPillButton(this, "立即刷新运行状态", primary = false) {
            config = ConfigProvider.loadConfig(this)
            ConfigProvider.saveConfig(this, config)
            engineStatus = ConfigProvider.loadEngineStatus(this)
            updateHeaderStatusBadge()
            showStatusPane(openPane = false)
            Toast.makeText(this, "已请求刷新引擎状态", Toast.LENGTH_SHORT).show()
        }
        container.addView(
            refreshBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = OneUiComponents.dp(this@MainActivity, 10) },
        )

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun showAboutPane(openPane: Boolean = true) {
        val modeChanged = detailMode != DetailMode.ABOUT
        detailMode = DetailMode.ABOUT
        setDetailHeader(getString(R.string.item_about))
        val container = binding.detailControls
        container.removeAllViews()

        val heroCard = OneUiComponents.createCard(this, container, topMarginDp = 4)
        val heroContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                OneUiComponents.dp(this@MainActivity, 20),
                OneUiComponents.dp(this@MainActivity, 26),
                OneUiComponents.dp(this@MainActivity, 20),
                OneUiComponents.dp(this@MainActivity, 24),
            )
        }

        val logoSizePx = OneUiComponents.dp(this, 78)
        val logoBadge = FrameLayout(this).apply {
            clipToOutline = true
            elevation = OneUiComponents.dp(this@MainActivity, 4).toFloat()
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1E88E5.toInt(), 0xFF0369E8.toInt()),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = OneUiComponents.dp(this@MainActivity, 22).toFloat()
                setStroke(OneUiComponents.dp(this@MainActivity, 1), 0x33FFFFFF)
            }
        }
        val logoIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        logoBadge.addView(
            logoIcon,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        heroContent.addView(
            logoBadge,
            LinearLayout.LayoutParams(logoSizePx, logoSizePx),
        )

        heroContent.addView(
            TextView(this).apply {
                text = getString(R.string.app_name)
                textSize = 22f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = OneUiComponents.dp(this@MainActivity, 14) },
        )

        heroContent.addView(
            TextView(this).apply {
                text = "${BuildConfig.VERSION_DISPLAY} (${BuildConfig.VERSION_NAME})"
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.accent)
                setPadding(
                    OneUiComponents.dp(this@MainActivity, 12),
                    OneUiComponents.dp(this@MainActivity, 5),
                    OneUiComponents.dp(this@MainActivity, 12),
                    OneUiComponents.dp(this@MainActivity, 5),
                )
                background = OneUiComponents.roundedBg(
                    palette.accentSoft,
                    OneUiComponents.dp(this@MainActivity, 14).toFloat(),
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = OneUiComponents.dp(this@MainActivity, 8) },
        )

        heroContent.addView(
            TextView(this).apply {
                text = "面向 Android 14–17、ColorOS 流体云与折叠屏双形态打造的清洁实现单手边缘手势引擎"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.textSecondary)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = OneUiComponents.dp(this@MainActivity, 10) },
        )
        heroCard.addView(heroContent)

        OneUiComponents.addSectionLabel(this, container, "版本信息")
        val versionCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        OneUiComponents.addKeyValueRow(
            this,
            versionCard,
            "版本号",
            "${BuildConfig.VERSION_DISPLAY} (${BuildConfig.VERSION_NAME})",
        )
        OneUiComponents.addInsetDivider(this, versionCard)
        OneUiComponents.addKeyValueRow(this, versionCard, "Build Code", "${BuildConfig.VERSION_CODE}")
        OneUiComponents.addInsetDivider(this, versionCard)
        OneUiComponents.addKeyValueRow(this, versionCard, "应用包名", BuildConfig.APPLICATION_ID)
        OneUiComponents.addInsetDivider(this, versionCard)
        OneUiComponents.addKeyValueRow(
            this,
            versionCard,
            "构建版本",
            if (BuildConfig.DEBUG) "Debug" else "Release",
        )

        data class OpenSourceCredit(
            val name: String,
            val detail: String,
            val url: String,
        )

        val credits = listOf(
            OpenSourceCredit(
                name = "libxposed (API & Service)",
                detail = "Apache-2.0 · 现代 Xposed 模块接口与跨进程框架服务",
                url = "https://github.com/libxposed/api",
            ),
            OpenSourceCredit(
                name = "libsu (topjohnwu)",
                detail = "Apache-2.0 · Root (uid=0) 隔离 Shell 执行与提权管理",
                url = "https://github.com/topjohnwu/libsu",
            ),
            OpenSourceCredit(
                name = "OneUI Design / SESL (tribalfs)",
                detail = "Apache-2.0 · OneUI 8 视觉主题与基础设计组件",
                url = "https://github.com/tribalfs/oneui-design",
            ),
            OpenSourceCredit(
                name = "AndroidX Window (Jetpack)",
                detail = "Apache-2.0 · 折叠屏姿态检测与双屏窗口度量",
                url = "https://developer.android.com/jetpack/androidx/releases/window",
            ),
            OpenSourceCredit(
                name = "Kotlin · kotlinx.serialization & coroutines",
                detail = "Apache-2.0 · 配置 JSON 编解码与结构化异步协程",
                url = "https://github.com/Kotlin/kotlinx.serialization",
            ),
            OpenSourceCredit(
                name = "LSPosed / Vector & KernelSU",
                detail = "GPL-3.0 · 现代 Android Hook 生态与内核级 Root 框架",
                url = "https://github.com/tiann/KernelSU",
            ),
        )

        OneUiComponents.addSectionLabel(this, container, "致谢的开源项目")
        val creditsCard = OneUiComponents.createCard(this, container, topMarginDp = 2)
        credits.forEachIndexed { idx, credit ->
            if (idx > 0) OneUiComponents.addInsetDivider(this, creditsCard)
            OneUiComponents.addListRow(
                context = this,
                card = creditsCard,
                title = credit.name,
                subtitle = credit.detail,
            ) {
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(credit.url)))
                }.onFailure {
                    Toast.makeText(this@MainActivity, credit.url, Toast.LENGTH_LONG).show()
                }
            }
        }

        if (openPane) navigateToDetailPane(modeChanged)
    }

    private fun toggleHandleSlot(slotIdx: Int, checked: Boolean) {
        val profile = effectiveEditingProfile()
        updateAndSaveConfig { cur ->
            val targetProf = if (cur.unifyCoverAndMain) DisplayProfile.MAIN else profile
            val prof = cur.profileFor(targetProf)
            val updatedHandles = prof.handles.map { h ->
                if (h.index == slotIdx) h.copy(enabled = checked) else h
            }
            replaceProfile(cur, targetProf, prof.copy(handles = updatedHandles))
        }
        refreshNavListState()
        if ((slotIdx % 2 == 0 && detailMode == DetailMode.LEFT_HANDLE) ||
            (slotIdx % 2 == 1 && detailMode == DetailMode.RIGHT_HANDLE)
        ) {
            val side = if (slotIdx % 2 == 0) HandleSide.LEFT else HandleSide.RIGHT
            showHandleEditor(side, if (side == HandleSide.LEFT) activeLeftSlot else activeRightSlot, openPane = false)
        }
    }

    private fun applyUnifyCoverAndMain(checked: Boolean) {
        val editingSource = editingProfileOverride ?: currentProfile
        updateAndSaveConfig { cur ->
            if (checked) {
                val shouldSeedMainFromCover = editingSource == DisplayProfile.COVER &&
                    cur.mainProfile == ProfileGeometryConfig.defaultFor(DisplayProfile.MAIN)
                val targetMain = if (shouldSeedMainFromCover) cur.coverProfile else cur.mainProfile
                cur.copy(
                    unifyCoverAndMain = true,
                    syncActionsAcrossProfiles = false,
                    mainProfile = targetMain,
                )
            } else {
                cur.copy(
                    unifyCoverAndMain = false,
                    syncActionsAcrossProfiles = false,
                )
            }
        }
        if (checked) {
            editingProfileOverride = null
        }
        refreshNavListState()
        renderCurrentDetail(openPane = false)
    }

    private fun effectiveEditingProfile(): DisplayProfile =
        if (config.unifyCoverAndMain) DisplayProfile.MAIN else (editingProfileOverride ?: currentProfile)

    private fun buildHandleBrief(handle: HandleConfig): String {
        if (!handle.enabled) return "已关闭"
        return "${actionDisplayName(handle.shortHorizontal.action)} · ${actionDisplayName(handle.shortDiagUp.action)} · ${actionDisplayName(handle.shortDiagDown.action)}"
    }

    private fun setDetailHeader(title: String) {
        binding.detailTitle.text = title
        refreshNavListState()
    }

    private fun openActionPicker(
        title: String,
        currentBinding: ActionBinding,
        onPicked: (ActionBinding) -> Unit,
    ) {
        val actions = ActionId.entries
        val names = actions.map { actionDisplayName(it) }.toTypedArray()
        val curIdx = actions.indexOf(currentBinding.action).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(names, curIdx) { dlg, which ->
                dlg.dismiss()
                val selected = actions[which]
                when (selected) {
                    ActionId.LAUNCH_APP,
                    ActionId.LAUNCH_IN_POPUP,
                    -> pickLaunchableAppForAction(selected, onPicked)

                    ActionId.CUSTOM_SHELL -> pickShellPresetForAction(currentBinding, onPicked)

                    ActionId.QUICK_LAUNCHER -> {
                        onPicked(ActionBinding(action = ActionId.QUICK_LAUNCHER, argument = ""))
                        if (config.quickLauncherPackages.isEmpty()) {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("配置快速启动器应用")
                                .setMessage("尚未指定常驻应用列表（未配置时默认展示前 16 个应用），是否现在挑选常用应用？")
                                .setPositiveButton("挑选应用") { _, _ -> pickQuickLauncherApps() }
                                .setNegativeButton("稍后再说", null)
                                .show()
                        }
                    }

                    ActionId.WIDGET_POPUP -> {
                        onPicked(ActionBinding(action = ActionId.WIDGET_POPUP, argument = ""))
                        if (config.widgetPopupIds.isEmpty()) {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("添加桌面小组件")
                                .setMessage("当前尚未绑定桌面小组件，是否现在打开小组件弹窗添加？")
                                .setPositiveButton("立即添加") { _, _ ->
                                    startActivity(Intent(this@MainActivity, WidgetPopupActivity::class.java))
                                }
                                .setNegativeButton("稍后再说", null)
                                .show()
                        }
                    }

                    else -> onPicked(ActionBinding(action = selected, argument = ""))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickLaunchableAppForAction(
        action: ActionId,
        onPicked: (ActionBinding) -> Unit,
    ) {
        Toast.makeText(this, "正在加载应用列表...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { loadLaunchableApps() }
            if (apps.isEmpty()) {
                Toast.makeText(this@MainActivity, "未找到可启动应用", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val pad = OneUiComponents.dp(this@MainActivity, 16)
            val wrapper = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 2)
            }
            val searchEt = EditText(this@MainActivity).apply {
                hint = "搜索应用名称或包名..."
                isSingleLine = true
            }
            val listView = ListView(this@MainActivity)
            wrapper.addView(searchEt)
            wrapper.addView(
                listView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    OneUiComponents.dp(this@MainActivity, 360),
                ).apply { topMargin = OneUiComponents.dp(this@MainActivity, 8) },
            )

            var filtered = apps
            val adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_list_item_1,
                filtered.map { "${it.label} (${it.packageName})" }.toMutableList(),
            )
            listView.adapter = adapter

            searchEt.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString()?.trim().orEmpty().lowercase()
                    filtered = if (q.isEmpty()) {
                        apps
                    } else {
                        apps.filter {
                            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                        }
                    }
                    adapter.clear()
                    adapter.addAll(filtered.map { "${it.label} (${it.packageName})" })
                    adapter.notifyDataSetChanged()
                }
            })

            val dlg = AlertDialog.Builder(this@MainActivity)
                .setTitle("选择目标应用（${actionDisplayName(action)}）")
                .setView(wrapper)
                .setNegativeButton(android.R.string.cancel, null)
                .create()

            listView.setOnItemClickListener { _, _, position, _ ->
                val chosen = filtered.getOrNull(position) ?: return@setOnItemClickListener
                dlg.dismiss()
                onPicked(ActionBinding(action = action, argument = chosen.componentFlat))
            }
            dlg.show()
        }
    }

    private fun pickShellPresetForAction(
        currentBinding: ActionBinding,
        onPicked: (ActionBinding) -> Unit,
    ) {
        val presets = config.shellPresets
        if (presets.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("尚未配置 Shell 预设")
                .setMessage("当前没有可用的 Shell 指令预设，是否立即新建一个？")
                .setPositiveButton("新建预设") { _, _ ->
                    showShellPresetDialog(existing = null) { created ->
                        onPicked(ActionBinding(action = ActionId.CUSTOM_SHELL, argument = created.id))
                    }
                }
                .setNegativeButton("前往管理页") { _, _ ->
                    showCustomShellManager(openPane = true)
                }
                .setNeutralButton(android.R.string.cancel, null)
                .show()
            return
        }

        val labels = presets.map { p -> "${p.name} [${if (p.useRoot) "Root" else "普通"}]" }.toTypedArray()
        val curIdx = presets.indexOfFirst { it.id == currentBinding.argument }.coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("选择绑定的 Shell 预设")
            .setSingleChoiceItems(labels, curIdx) { dlg, which ->
                dlg.dismiss()
                val chosen = presets[which]
                onPicked(ActionBinding(action = ActionId.CUSTOM_SHELL, argument = chosen.id))
            }
            .setNeutralButton("新增预设") { dlg, _ ->
                dlg.dismiss()
                showShellPresetDialog(existing = null) { created ->
                    onPicked(ActionBinding(action = ActionId.CUSTOM_SHELL, argument = created.id))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickQuickLauncherApps(onSaved: (() -> Unit)? = null) {
        Toast.makeText(this, "正在加载应用列表...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { loadLaunchableApps() }
            if (apps.isEmpty()) {
                Toast.makeText(this@MainActivity, "未找到可启动应用", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val selectedSet = config.quickLauncherPackages.toMutableSet()
            val labels = apps.map { "${it.label} (${it.packageName})" }.toTypedArray()
            val checked = BooleanArray(apps.size) { idx ->
                val entry = apps[idx]
                entry.componentFlat in selectedSet || entry.packageName in selectedSet
            }

            AlertDialog.Builder(this@MainActivity)
                .setTitle("配置快速启动器应用")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    val comp = apps[which].componentFlat
                    val pkg = apps[which].packageName
                    if (isChecked) {
                        selectedSet += comp
                    } else {
                        selectedSet -= comp
                        selectedSet -= pkg
                    }
                }
                .setPositiveButton("保存") { _, _ ->
                    val ordered = apps.filter { it.componentFlat in selectedSet }.map { it.componentFlat }
                    updateAndSaveConfig { it.copy(quickLauncherPackages = ordered) }
                    Toast.makeText(this@MainActivity, "已保存 ${ordered.size} 个快速启动器应用", Toast.LENGTH_SHORT).show()
                    onSaved?.invoke()
                }
                .setNeutralButton("恢复默认前16个") { _, _ ->
                    updateAndSaveConfig { it.copy(quickLauncherPackages = emptyList()) }
                    Toast.makeText(this@MainActivity, "已恢复默认自动列表", Toast.LENGTH_SHORT).show()
                    onSaved?.invoke()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun pickExceptionApps(onSaved: (() -> Unit)? = null) {
        Toast.makeText(this, "正在加载应用列表...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { loadLaunchableApps().distinctBy { it.packageName } }
            if (apps.isEmpty()) {
                Toast.makeText(this@MainActivity, "未找到已安装应用", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val excludedSet = config.sceneRules.exceptionPackages.toMutableSet()
            val labels = apps.map { "${it.label} (${it.packageName})" }.toTypedArray()
            val checked = BooleanArray(apps.size) { idx -> apps[idx].packageName in excludedSet }

            AlertDialog.Builder(this@MainActivity)
                .setTitle("选择例外应用（前台自动隐藏手柄）")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    val pkg = apps[which].packageName
                    if (isChecked) excludedSet += pkg else excludedSet -= pkg
                }
                .setPositiveButton("保存") { _, _ ->
                    val sortedPkgs = excludedSet.sorted()
                    updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(exceptionPackages = sortedPkgs)) }
                    Toast.makeText(this@MainActivity, "已保存 ${sortedPkgs.size} 个例外应用", Toast.LENGTH_SHORT).show()
                    onSaved?.invoke()
                }
                .setNeutralButton("清空列表") { _, _ ->
                    updateAndSaveConfig { it.copy(sceneRules = it.sceneRules.copy(exceptionPackages = emptyList())) }
                    onSaved?.invoke()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun showShellPresetDialog(
        existing: ShellCommandPreset?,
        onCreated: ((ShellCommandPreset) -> Unit)? = null,
    ) {
        val pad = OneUiComponents.dp(this, 20)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, OneUiComponents.dp(this@MainActivity, 14), pad, OneUiComponents.dp(this@MainActivity, 10))
        }

        val nameEt = EditText(this).apply {
            hint = "预设名称，例如：推送剪贴板"
            setText(existing?.name.orEmpty())
            isSingleLine = true
        }
        val cmdEt = EditText(this).apply {
            hint = "Shell 命令，例如：whoami && id"
            setText(existing?.command.orEmpty())
            typeface = Typeface.MONOSPACE
            textSize = 13f
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val rootSwitch = SwitchCompat(this).apply {
            text = "以 Root (uid=0) 执行"
            isChecked = existing?.useRoot ?: false
            setPadding(0, OneUiComponents.dp(this@MainActivity, 10), 0, OneUiComponents.dp(this@MainActivity, 4))
        }
        val confirmSwitch = SwitchCompat(this).apply {
            text = "执行前弹窗确认"
            isChecked = existing?.confirmBeforeRun ?: false
            setPadding(0, OneUiComponents.dp(this@MainActivity, 6), 0, OneUiComponents.dp(this@MainActivity, 4))
        }
        val toastSwitch = SwitchCompat(this).apply {
            text = "执行后显示输出 Toast"
            isChecked = existing?.showOutputToast ?: true
            setPadding(0, OneUiComponents.dp(this@MainActivity, 6), 0, OneUiComponents.dp(this@MainActivity, 8))
        }
        val timeoutEt = EditText(this).apply {
            hint = "超时时间 ms (500–60000)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((existing?.timeoutMs ?: 10_000).toString())
        }

        form.addView(nameEt)
        form.addView(cmdEt)
        form.addView(rootSwitch)
        form.addView(confirmSwitch)
        form.addView(toastSwitch)
        form.addView(timeoutEt)

        var fluidSwitch: SwitchCompat? = null
        var runningCapEt: EditText? = null
        var runningTitleEt: EditText? = null
        var runningDetailEt: EditText? = null
        var doneCapEt: EditText? = null
        var doneTitleEt: EditText? = null
        var doneDetailEt: EditText? = null
        var errorCapEt: EditText? = null
        var errorTitleEt: EditText? = null
        var errorDetailEt: EditText? = null

        if (isColorOsDevice) {
            fun sectionTitle(label: String): TextView = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.accent)
                setPadding(0, OneUiComponents.dp(this@MainActivity, 10), 0, OneUiComponents.dp(this@MainActivity, 4))
            }

            fun singleLineField(hintText: String, initial: String): EditText = EditText(this).apply {
                hint = hintText
                setText(initial)
                textSize = 13.5f
                isSingleLine = true
            }

            val fSwitch = SwitchCompat(this).apply {
                text = "启用 ColorOS 流体云（执行中常驻，完成后 3 秒消失）"
                isChecked = existing?.fluidCloudEnabled ?: false
                setPadding(0, OneUiComponents.dp(this@MainActivity, 10), 0, OneUiComponents.dp(this@MainActivity, 6))
            }.also { fluidSwitch = it }

            val fSection = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (fSwitch.isChecked) View.VISIBLE else View.GONE
            }

            fSwitch.setOnCheckedChangeListener { _, isChecked ->
                fSection.visibility = if (isChecked) View.VISIBLE else View.GONE
            }

            val rCap = singleLineField("胶囊短文案（默认：执行中）", existing?.fluidRunningCapsule.orEmpty()).also { runningCapEt = it }
            val rTitle = singleLineField("卡片标题（默认：正在执行 {name}）", existing?.fluidRunningTitle.orEmpty()).also { runningTitleEt = it }
            val rDetail = singleLineField("卡片详情（默认显示命令首行）", existing?.fluidRunningDetail.orEmpty()).also { runningDetailEt = it }

            val dCap = singleLineField("胶囊短文案（默认：已完成）", existing?.fluidDoneCapsule.orEmpty()).also { doneCapEt = it }
            val dTitle = singleLineField("卡片标题（默认：{name} 已完成）", existing?.fluidDoneTitle.orEmpty()).also { doneTitleEt = it }
            val dDetail = singleLineField("卡片详情（默认：{output}）", existing?.fluidDoneDetail.orEmpty()).also { doneDetailEt = it }

            val eCap = singleLineField("失败胶囊文案（默认：执行失败）", existing?.fluidErrorCapsule.orEmpty()).also { errorCapEt = it }
            val eTitle = singleLineField("失败标题（默认：{name} 执行失败）", existing?.fluidErrorTitle.orEmpty()).also { errorTitleEt = it }
            val eDetail = singleLineField("失败详情（默认：{error}）", existing?.fluidErrorDetail.orEmpty()).also { errorDetailEt = it }

            // One-tap clipboard push/pull presets matching ClipBridge / Workspace workflow
            val tplRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, OneUiComponents.dp(this@MainActivity, 4), 0, OneUiComponents.dp(this@MainActivity, 4))
            }
            val pushTplBtn = OneUiComponents.createPillButton(this, "模板：剪贴板推送", primary = false) {
                rCap.setText("推送中")
                rTitle.setText("正在推送剪贴板")
                rDetail.setText("同步本地剪贴板到电脑…")
                dCap.setText("已推送")
                dTitle.setText("剪贴板推送完成")
                dDetail.setText("{output}")
                eCap.setText("推送失败")
                eTitle.setText("剪贴板推送失败")
                eDetail.setText("{error}")
            }
            val pullTplBtn = OneUiComponents.createPillButton(this, "模板：剪贴板拉取", primary = false) {
                rCap.setText("拉取中")
                rTitle.setText("正在拉取剪贴板")
                rDetail.setText("从电脑获取最新剪贴板…")
                dCap.setText("已拉取")
                dTitle.setText("剪贴板拉取完成")
                dDetail.setText("{output}")
                eCap.setText("拉取失败")
                eTitle.setText("剪贴板拉取失败")
                eDetail.setText("{error}")
            }
            tplRow.addView(pushTplBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            tplRow.addView(
                pullTplBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = OneUiComponents.dp(this@MainActivity, 8)
                },
            )

            fSection.addView(tplRow)
            fSection.addView(sectionTitle("触发时（一直显示直到命令完成）"))
            fSection.addView(rCap)
            fSection.addView(rTitle)
            fSection.addView(rDetail)
            fSection.addView(sectionTitle("完成后（停留 3 秒无操作消失）"))
            fSection.addView(dCap)
            fSection.addView(dTitle)
            fSection.addView(dDetail)
            fSection.addView(sectionTitle("失败 / 超时时（可选，停留 3 秒消失）"))
            fSection.addView(eCap)
            fSection.addView(eTitle)
            fSection.addView(eDetail)
            fSection.addView(
                TextView(this).apply {
                    text = "留空则使用默认文案；支持变量：{name} {stdout} {stderr} {output} {error} {exitCode} {durationMs}"
                    textSize = 11.5f
                    setTextColor(palette.textSecondary)
                    setPadding(0, OneUiComponents.dp(this@MainActivity, 6), 0, OneUiComponents.dp(this@MainActivity, 4))
                },
            )
            if (!FluidCloudController.isReady(this)) {
                val (permText, _, _) = fluidCloudStatusSummary()
                val permBtn = OneUiComponents.createPillButton(this, "⚠️ $permText（点击去开启）", primary = false, destructive = true) {
                    requestFluidCloudPermission()
                }
                fSection.addView(
                    permBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = OneUiComponents.dp(this@MainActivity, 6)
                    },
                )
            }

            form.addView(fSwitch)
            form.addView(fSection)
        }

        val scrollForm = ScrollView(this).apply {
            addView(form)
        }

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新增 Shell 指令预设" else "编辑 Shell 指令预设")
            .setView(scrollForm)
            .setPositiveButton("保存") { _, _ ->
                val name = nameEt.text.toString().trim().ifEmpty { "Shell 指令" }
                val cmd = cmdEt.text.toString().trim()
                if (cmd.isEmpty()) {
                    Toast.makeText(this, "Shell 命令不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val timeoutMs = (timeoutEt.text.toString().toIntOrNull() ?: 10_000).coerceIn(500, 60_000)
                val saved = ShellCommandPreset(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = name,
                    command = cmd,
                    useRoot = rootSwitch.isChecked,
                    confirmBeforeRun = confirmSwitch.isChecked,
                    showOutputToast = toastSwitch.isChecked,
                    timeoutMs = timeoutMs,
                    fluidCloudEnabled = if (isColorOsDevice) fluidSwitch?.isChecked == true else (existing?.fluidCloudEnabled ?: false),
                    fluidRunningCapsule = if (isColorOsDevice) runningCapEt?.text?.toString()?.trim().orEmpty() else existing?.fluidRunningCapsule.orEmpty(),
                    fluidRunningTitle = if (isColorOsDevice) runningTitleEt?.text?.toString()?.trim().orEmpty() else existing?.fluidRunningTitle.orEmpty(),
                    fluidRunningDetail = if (isColorOsDevice) runningDetailEt?.text?.toString()?.trim().orEmpty() else existing?.fluidRunningDetail.orEmpty(),
                    fluidDoneCapsule = if (isColorOsDevice) doneCapEt?.text?.toString()?.trim().orEmpty() else existing?.fluidDoneCapsule.orEmpty(),
                    fluidDoneTitle = if (isColorOsDevice) doneTitleEt?.text?.toString()?.trim().orEmpty() else existing?.fluidDoneTitle.orEmpty(),
                    fluidDoneDetail = if (isColorOsDevice) doneDetailEt?.text?.toString()?.trim().orEmpty() else existing?.fluidDoneDetail.orEmpty(),
                    fluidErrorCapsule = if (isColorOsDevice) errorCapEt?.text?.toString()?.trim().orEmpty() else existing?.fluidErrorCapsule.orEmpty(),
                    fluidErrorTitle = if (isColorOsDevice) errorTitleEt?.text?.toString()?.trim().orEmpty() else existing?.fluidErrorTitle.orEmpty(),
                    fluidErrorDetail = if (isColorOsDevice) errorDetailEt?.text?.toString()?.trim().orEmpty() else existing?.fluidErrorDetail.orEmpty(),
                )
                updateAndSaveConfig { cur ->
                    val nextList = if (existing == null) {
                        cur.shellPresets + saved
                    } else {
                        cur.shellPresets.map { if (it.id == existing.id) saved else it }
                    }
                    cur.copy(shellPresets = nextList)
                }
                refreshNavListState()
                onCreated?.invoke(saved)
                if (detailMode == DetailMode.CUSTOM_SHELL) {
                    showCustomShellManager(openPane = false)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun testRunShellPreset(preset: ShellCommandPreset) {
        Toast.makeText(this, "正在执行：${preset.name}...", Toast.LENGTH_SHORT).show()
        val useFluid = isColorOsDevice && preset.fluidCloudEnabled
        val fluidToken = if (useFluid) {
            val t = System.nanoTime().let { if (it == 0L) 1L else it }
            FluidCloudController.postOrUpdate(this, ShellFluidFormatter.formatRunning(preset), t)
            t
        } else {
            0L
        }
        lifecycleScope.launch {
            val startMs = SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.IO) { executePresetViaService(preset) }
            val exitCode = result.getInt("exitCode", -1)
            val timedOut = result.getBoolean("timedOut", false)
            val durationMs = result.getLong("durationMs", SystemClock.elapsedRealtime() - startMs)
            val rawStdout = result.getString("stdout", "")
            val rawStderr = result.getString("stderr", "")
            if (useFluid) {
                FluidCloudController.postOrUpdate(
                    this@MainActivity,
                    ShellFluidFormatter.formatResult(
                        preset = preset,
                        exitCode = exitCode,
                        stdout = rawStdout,
                        stderr = rawStderr,
                        timedOut = timedOut,
                        durationMs = durationMs,
                    ),
                    fluidToken,
                )
            }
            val stdout = rawStdout.ifEmpty { "(空)" }
            val stderr = rawStderr.ifEmpty { "(无)" }
            val message = buildString {
                appendLine("预设：${preset.name} (${if (preset.useRoot) "Root uid=0" else "普通 Shell"})")
                appendLine("退出码：$exitCode ｜ 耗时：${durationMs}ms ｜ 超时：$timedOut")
                appendLine()
                appendLine("--- stdout ---")
                appendLine(stdout)
                appendLine()
                appendLine("--- stderr ---")
                appendLine(stderr)
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Shell 执行结果")
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun executePresetViaService(preset: ShellCommandPreset): Bundle {
        val latch = CountDownLatch(1)
        var service: IShellExecService? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = IShellExecService.Stub.asInterface(binder)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        val intent = Intent(this, ShellExecService::class.java)
        val bound = runCatching { bindService(intent, conn, BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) {
            return Bundle().apply {
                putInt("exitCode", -1)
                putString("stderr", "无法绑定 ShellExecService")
            }
        }
        return try {
            val ok = latch.await(4_000L, TimeUnit.MILLISECONDS)
            val remote = service
            if (!ok || remote == null) {
                Bundle().apply {
                    putInt("exitCode", -1)
                    putString("stderr", "连接 ShellExecService 超时")
                }
            } else {
                remote.execute(preset.command, preset.useRoot, preset.timeoutMs)
            }
        } catch (tr: Throwable) {
            Bundle().apply {
                putInt("exitCode", -1)
                putString("stderr", tr.message ?: tr.javaClass.simpleName)
            }
        } finally {
            runCatching { unbindService(conn) }
        }
    }

    private fun loadLaunchableApps(): List<LaunchableAppEntry> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        return pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            val cn = ComponentName(ai.packageName, ai.name)
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
            LaunchableAppEntry(
                label = label,
                componentFlat = cn.flattenToShortString(),
                packageName = ai.packageName,
            )
        }.distinctBy { it.componentFlat }.sortedBy { it.label.lowercase() }
    }

    private fun formatBindingSummary(actionBinding: ActionBinding): String {
        val base = actionDisplayName(actionBinding.action)
        val arg = actionBinding.argument.trim()
        if (arg.isEmpty()) return base
        return when (actionBinding.action) {
            ActionId.LAUNCH_APP,
            ActionId.LAUNCH_IN_POPUP,
            -> "$base · ${resolveAppLabel(arg)}"
            ActionId.CUSTOM_SHELL -> {
                val preset = config.shellPresets.firstOrNull { it.id == arg }
                if (preset != null) {
                    "$base · ${preset.name} (${if (preset.useRoot) "Root" else "普通"})"
                } else {
                    "$base · 未找到预设"
                }
            }
            else -> base
        }
    }

    private fun resolveAppLabel(argument: String): String {
        val cn = ComponentName.unflattenFromString(argument)
        return runCatching {
            val pm = packageManager
            if (cn != null) pm.getActivityInfo(cn, 0).loadLabel(pm).toString()
            else pm.getApplicationLabel(pm.getApplicationInfo(argument, 0)).toString()
        }.getOrElse { cn?.packageName ?: argument }
    }

    private fun animStyleShortName(style: AnimationStyle): String = when (style) {
        AnimationStyle.CURVE -> "曲线指示器"
        AnimationStyle.ARROW_1 -> "箭头 1"
        AnimationStyle.ARROW_2 -> "箭头 2"
        AnimationStyle.ARROW_3 -> "箭头 3"
    }

    private fun actionDisplayName(action: ActionId): String = when (action) {
        ActionId.NONE -> "无操作"
        ActionId.KEY_BACK -> "返回"
        ActionId.KEY_HOME -> "主屏幕"
        ActionId.KEY_RECENTS -> "最近任务"
        ActionId.KEY_MENU -> "菜单键"
        ActionId.KEY_SEARCH -> "搜索"
        ActionId.KEY_FORWARD -> "前进"
        ActionId.VOLUME_UP -> "音量 +"
        ActionId.VOLUME_DOWN -> "音量 -"
        ActionId.VOLUME_MUTE -> "静音切换"
        ActionId.MEDIA_PLAY_PAUSE -> "播放 / 暂停"
        ActionId.MEDIA_PREVIOUS -> "上一首"
        ActionId.MEDIA_NEXT -> "下一首"
        ActionId.SCREEN_OFF -> "熄屏锁屏"
        ActionId.POWER_MENU -> "电源菜单"
        ActionId.NOTIFICATION_PANEL -> "下拉通知栏"
        ActionId.QUICK_PANEL -> "控制中心"
        ActionId.SCREENSHOT -> "截屏"
        ActionId.SCREEN_TIMEOUT_PANEL -> "屏幕超时"
        ActionId.COLOR_INVERSION -> "颜色反转"
        ActionId.PREVIOUS_APP -> "切换上一个应用"
        ActionId.CLOSE_APP -> "关闭当前应用"
        ActionId.TASK_SWITCHER -> "任务切换器"
        ActionId.FLASHLIGHT -> "手电筒"
        ActionId.AUTO_ROTATION -> "自动旋转"
        ActionId.ROTATE_LEFT -> "向左旋转屏幕"
        ActionId.ROTATE_RIGHT -> "向右旋转屏幕"
        ActionId.BLUETOOTH -> "蓝牙"
        ActionId.WIFI -> "WLAN"
        ActionId.HOTSPOT -> "个人热点"
        ActionId.MOBILE_DATA -> "移动数据"
        ActionId.AIRPLANE_MODE -> "飞行模式"
        ActionId.NFC -> "NFC"
        ActionId.SOUND_MODE -> "声音模式"
        ActionId.DARK_MODE -> "深色模式"
        ActionId.DND_MODE -> "勿扰模式"
        ActionId.LAUNCH_APP -> "启动应用"
        ActionId.LAUNCH_SHORTCUT -> "启动快捷方式"
        ActionId.ASSISTANT_APP -> "语音助手"
        ActionId.HIDE_HANDLES -> "临时隐藏手柄"
        ActionId.VIRTUAL_TOUCHPAD -> "虚拟触控板"
        ActionId.KEYBOARD_SHORTCUTS -> "快捷编辑面板"
        ActionId.QUICK_TOOLS -> "快捷工具面板"
        ActionId.QUICK_LAUNCHER -> "快速启动器"
        ActionId.WIDGET_POPUP -> "桌面小组件弹窗"
        ActionId.FLOATING_NAV_BUTTONS -> "悬浮导航键"
        ActionId.SCREEN_MAGNIFIER -> "屏幕放大镜"
        ActionId.SCREEN_RECORDER -> "屏幕录制"
        ActionId.REGION_CAPTURE_RECT -> "矩形区域截屏"
        ActionId.REGION_CAPTURE_OVAL -> "椭圆区域截屏"
        ActionId.REGION_CAPTURE_GIF -> "区域 GIF 录屏"
        ActionId.REGION_CAPTURE_PIN -> "截屏贴图（钉在屏幕）"
        ActionId.SPLIT_SCREEN -> "分屏视图"
        ActionId.POPUP_VIEW -> "小窗 / 弹窗视图"
        ActionId.MINIMIZE_POPUP_VIEW -> "最小化小窗"
        ActionId.LAUNCH_IN_POPUP -> "以小窗启动应用"
        ActionId.CUSTOM_SHELL -> "自定义 Shell 指令"
    }

    private fun replaceProfile(
        src: OhoConfig,
        targetProfile: DisplayProfile,
        updated: ProfileGeometryConfig,
    ): OhoConfig = when (targetProfile) {
        DisplayProfile.COVER -> src.copy(coverProfile = updated)
        DisplayProfile.MAIN -> src.copy(mainProfile = updated)
    }

    private fun replaceHandleActionInProfile(
        src: OhoConfig,
        targetProfile: DisplayProfile,
        handleIndex: Int,
        direction: GestureDirection,
        pickedBinding: ActionBinding,
    ): OhoConfig {
        val prof = src.profileFor(targetProfile)
        val nextHandles = prof.handles.map { h ->
            if (h.index != handleIndex) h else when (direction) {
                GestureDirection.SHORT_HORIZONTAL -> h.copy(shortHorizontal = pickedBinding)
                GestureDirection.SHORT_DIAG_UP -> h.copy(shortDiagUp = pickedBinding)
                GestureDirection.SHORT_DIAG_DOWN -> h.copy(shortDiagDown = pickedBinding)
                GestureDirection.LONG_HORIZONTAL -> h.copy(longHorizontal = pickedBinding)
                GestureDirection.LONG_DIAG_UP -> h.copy(longDiagUp = pickedBinding)
                GestureDirection.LONG_DIAG_DOWN -> h.copy(longDiagDown = pickedBinding)
            }
        }
        return replaceProfile(src, targetProfile, prof.copy(handles = nextHandles))
    }

    private fun slopeToDeg(slope: Double, fallbackDeg: Int): Int =
        if (slope <= 0.0) fallbackDeg else Math.toDegrees(atan(slope)).toInt()

    private fun computePreviewTouchWidthDp(sensitivity: Int, profile: DisplayProfile): Int {
        val base = 12f + (36f * (sensitivity.coerceIn(0, 100) / 100f))
        val effective = if (profile == DisplayProfile.COVER) base * 1.5f else base
        return effective.toInt()
    }

    private fun updateAndSaveConfig(transform: (OhoConfig) -> OhoConfig) {
        val updated = transform(config)
        config = updated
        ConfigProvider.saveConfig(this, updated)
    }

    private fun registerXposedListener() {
        XposedServiceHelper.registerListener(
            object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    val scope = runCatching { service.scope }.getOrDefault(emptyList())
                    xposedStatus = "${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion}), scope=$scope"
                    runOnUiThread {
                        updateHeaderStatusBadge()
                        refreshNavListState()
                        if (detailMode == DetailMode.STATUS) showStatusPane(openPane = false)
                    }
                }

                override fun onServiceDied(service: XposedService) {
                    xposedStatus = "Service died (${service.frameworkName})"
                    runOnUiThread {
                        updateHeaderStatusBadge()
                        refreshNavListState()
                        if (detailMode == DetailMode.STATUS) showStatusPane(openPane = false)
                    }
                }
            },
        )
    }

    private fun checkRootAsync() {
        lifecycleScope.launch {
            val isRoot = withContext(Dispatchers.IO) { Shell.getShell().isRoot }
            rootAuthorized = isRoot
            rootStatus = if (isRoot) "已授权 (uid=0)" else "未授权"
            updateHeaderStatusBadge()
            if (detailMode == DetailMode.STATUS) {
                showStatusPane(openPane = false)
            } else if (detailMode == DetailMode.CUSTOM_SHELL) {
                showCustomShellManager(openPane = false)
            }
        }
    }

    private fun detectDisplayProfile(hasFoldingFeature: Boolean = false): DisplayProfile {
        val bounds = WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(this).bounds
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val width = bounds.width().coerceAtLeast(1)
        val height = bounds.height().coerceAtLeast(1)
        val smallestWidthDp = min(width, height) / density
        val aspectRatio = min(width, height).toFloat() / max(width, height).toFloat()
        return if (hasFoldingFeature || smallestWidthDp >= 600f || (smallestWidthDp >= 500f && aspectRatio >= 0.72f)) {
            DisplayProfile.MAIN
        } else {
            DisplayProfile.COVER
        }
    }

    private fun observeFoldableLayout() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity)
                    .windowLayoutInfo(this@MainActivity)
                    .collect { info ->
                        val metrics = WindowMetricsCalculator.getOrCreate()
                            .computeCurrentWindowMetrics(this@MainActivity)
                        val widthDp = metrics.bounds.width() / resources.displayMetrics.density
                        val fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                        val profile = detectDisplayProfile(hasFoldingFeature = fold != null)
                        val twoPane = widthDp >= 600f
                        val paneChanged = isTwoPaneMode != twoPane
                        isTwoPaneMode = twoPane
                        val changed = currentProfile != profile
                        currentProfile = profile
                        displayStatus = "$profile (${widthDp.toInt()}dp, fold=${fold?.state ?: "NONE"})"
                        if (paneChanged) {
                            applyPaneVisibility(animated = false)
                        }
                        if (changed) {
                            editingProfileOverride = null
                            refreshNavListState()
                            renderCurrentDetail(openPane = false)
                        } else if (detailMode == DetailMode.STATUS) {
                            showStatusPane(openPane = false)
                        }
                    }
            }
        }
    }
}
