package me.edfork.ohoplus.engine.overlay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.engine.action.TaskAndPanelActions
import me.edfork.ohoplus.rom.MultiWindowAdapter

class QuickLauncherOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val configProvider: () -> OhoConfig,
    private val multiWindowAdapter: MultiWindowAdapter,
    private val taskActions: TaskAndPanelActions,
) {
    private data class LauncherTile(
        val label: String,
        val icon: Drawable?,
        val intent: Intent,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var windowManager: WindowManager? = null

    fun toggle(displayId: Int) {
        if (rootView != null) {
            dismiss()
            return
        }
        bgHandler.post {
            val tiles = loadLauncherTiles()
            mainHandler.post {
                showWithTiles(displayId, tiles)
            }
        }
    }

    fun dismiss() {
        val view = rootView ?: return
        val wm = windowManager
        rootView = null
        windowManager = null
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun loadLauncherTiles(): List<LauncherTile> {
        val pm = appContext.packageManager
        val configured = configProvider().quickLauncherPackages
        if (configured.isNotEmpty()) {
            val customTiles = configured.mapNotNull { entry ->
                val trimmed = entry.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                val cn = ComponentName.unflattenFromString(trimmed)
                val intent = if (cn != null) {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        component = cn
                    }
                } else {
                    pm.getLaunchIntentForPackage(trimmed)
                } ?: return@mapNotNull null
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                val label = runCatching {
                    if (cn != null) pm.getActivityInfo(cn, 0).loadLabel(pm).toString()
                    else pm.getApplicationLabel(pm.getApplicationInfo(trimmed, 0)).toString()
                }.getOrDefault(cn?.packageName ?: trimmed)

                val icon = runCatching {
                    if (cn != null) pm.getActivityIcon(cn)
                    else pm.getApplicationIcon(trimmed)
                }.getOrNull()

                LauncherTile(label = label, icon = icon, intent = intent)
            }
            if (customTiles.isNotEmpty()) return customTiles
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        return pm.queryIntentActivities(mainIntent, 0)
            .asSequence()
            .filter { it.activityInfo?.packageName != appContext.packageName }
            .distinctBy { "${it.activityInfo.packageName}/${it.activityInfo.name}" }
            .take(16)
            .mapNotNull { ri ->
                val ai = ri.activityInfo ?: return@mapNotNull null
                val cn = ComponentName(ai.packageName, ai.name)
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = cn
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                LauncherTile(
                    label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(ai.packageName),
                    icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                    intent = intent,
                )
            }
            .toList()
    }

    private fun showWithTiles(displayId: Int, tiles: List<LauncherTile>) {
        if (rootView != null) return
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        if (tiles.isEmpty()) {
            Toast.makeText(displayCtx, "暂无可启动应用", Toast.LENGTH_SHORT).show()
            return
        }

        val cardWidth = (dm.widthPixels * 0.88f).toInt().coerceIn(dp(270), dp(430))
        val card = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = OverlayWindowHelper.createCardDrawable(radiusPx = dp(20).toFloat())
        }

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(
            TextView(displayCtx).apply {
                text = "快速启动器"
                textSize = 16f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
            },
        )
        titleCol.addView(
            TextView(displayCtx).apply {
                text = "点按正常打开 · 长按以小窗启动"
                textSize = 11f
                setTextColor(0x99FFFFFF.toInt())
            },
        )
        header.addView(titleCol)
        header.addView(OverlayWindowHelper.createPillButton(displayCtx, "关闭", cornerDp = 10, textSizeSp = 12f) { dismiss() })
        card.addView(header)

        val gridCol = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        val columns = 4
        tiles.chunked(columns).forEach { chunk ->
            val row = LinearLayout(displayCtx).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (colIdx in 0 until columns) {
                val tile = chunk.getOrNull(colIdx)
                if (tile == null) {
                    row.addView(View(displayCtx), LinearLayout.LayoutParams(0, 1, 1f))
                    continue
                }
                val cell = LinearLayout(displayCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    background = OverlayWindowHelper.createCardDrawable(
                        bgColor = 0x16FFFFFF,
                        radiusPx = dp(12).toFloat(),
                        strokeColor = 0,
                        strokePx = 0,
                    )
                    setOnClickListener {
                        dismiss()
                        bgHandler.post { runCatching { appContext.startActivity(tile.intent) } }
                    }
                    setOnLongClickListener {
                        dismiss()
                        bgHandler.post {
                            val uid = taskActions.getCurrentUserId()
                            multiWindowAdapter.launchInPopup(appContext, displayId, tile.intent, uid)
                        }
                        true
                    }
                }
                val iv = ImageView(displayCtx).apply {
                    if (tile.icon != null) setImageDrawable(tile.icon)
                    else setImageResource(android.R.drawable.sym_def_app_icon)
                }
                val tv = TextView(displayCtx).apply {
                    text = tile.label
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(5), 0, 0)
                }
                cell.addView(iv, LinearLayout.LayoutParams(dp(40), dp(40)))
                cell.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                row.addView(
                    cell,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    },
                )
            }
            gridCol.addView(row)
        }

        val scroll = ScrollView(displayCtx).apply { addView(gridCol) }
        val maxH = (dm.heightPixels * 0.54f).toInt().coerceAtLeast(dp(180))
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        val root = OverlayWindowHelper.wrapDismissibleBackdrop(
            displayCtx = displayCtx,
            cardView = card,
            cardWidthPx = cardWidth,
            onDismiss = ::dismiss,
        )
        runCatching {
            wm.addView(root, OverlayWindowHelper.createModalLayoutParams("OHO+ Quick Launcher"))
            rootView = root
            windowManager = wm
        }
    }
}
