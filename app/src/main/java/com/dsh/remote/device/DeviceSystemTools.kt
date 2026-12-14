package com.dsh.remote.device

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Android 非 Root 系统 API 工具集（屏幕信息、剪贴板、应用列表与启动、URL/DeepLink 跳转）。
 */
object DeviceSystemTools {

    data class ScreenInfo(
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        val foregroundPackage: String,
    )

    data class InstalledAppInfo(
        val packageName: String,
        val label: String,
    )

    data class LaunchAppResult(
        val ok: Boolean,
        val packageName: String = "",
        val label: String = "",
        val error: String? = null,
    )

    data class OpenUrlResult(
        val ok: Boolean,
        val url: String,
        val error: String? = null,
    )

    private val ALLOWED_URL_SCHEMES = setOf(
        "http", "https", "tel", "mailto", "geo", "sms", "smsto", "market",
        "weixin", "alipays", "taobao", "bilibili", "zhihu", "snssdk1128",
        "openapp.jdmobile", "meituanwaimai", "baidumap", "androidamap", "qqmap",
    )

    /** 获取真实屏幕像素宽高、DPI 与当前无障碍观测到的前台应用包名。 */
    fun getScreenInfo(context: Context): ScreenInfo {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val (w, h) = if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(dm)
            val fallback = context.resources.displayMetrics
            val rw = if (dm.widthPixels > 0) dm.widthPixels else fallback.widthPixels
            val rh = if (dm.heightPixels > 0) dm.heightPixels else fallback.heightPixels
            rw to rh
        }
        val dpi = context.resources.displayMetrics.densityDpi
        val fg = QuayAccessibilityService.instance?.lastPackageName.orEmpty()
        return ScreenInfo(width = w, height = h, densityDpi = dpi, foregroundPackage = fg)
    }

    /** 读取系统剪贴板文本（自动切回主线程，Android 10+ 后台受系统限制时可能返回空）。 */
    fun getClipboardText(context: Context): String? = runOnMainSync(null) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runOnMainSync null
        val clip = cm.primaryClip ?: return@runOnMainSync null
        if (clip.itemCount <= 0) return@runOnMainSync ""
        clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    /** 写入文本到系统剪贴板。 */
    fun setClipboardText(context: Context, text: String, label: String = "QuayBot"): Boolean =
        runOnMainSync(false) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runOnMainSync false
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        }

    /** 列出手机已安装的可启动应用（按名称/包名过滤）。 */
    fun listLaunchableApps(context: Context, query: String = "", limit: Int = 60): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val q = query.trim().lowercase()
        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (ri in activities) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (seen.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm)?.toString()?.trim() }.getOrNull().orEmpty().ifEmpty { pkg }
            if (q.isEmpty() || label.lowercase().contains(q) || pkg.lowercase().contains(q)) {
                seen[pkg] = InstalledAppInfo(packageName = pkg, label = label)
            }
        }
        return seen.values
            .sortedBy { it.label.lowercase() }
            .take(limit.coerceIn(1, 200))
    }

    /**
     * 启动手机 App：优先使用精确 `packageName`，否则按 `appName` 模糊匹配已安装的可启动应用。
     */
    fun launchApp(
        context: Context,
        packageName: String? = null,
        appName: String? = null,
    ): LaunchAppResult {
        val pm = context.packageManager
        val pkgInput = packageName?.trim().orEmpty()
        val nameInput = appName?.trim().orEmpty()

        val resolved: InstalledAppInfo? = when {
            pkgInput.isNotEmpty() -> InstalledAppInfo(
                packageName = pkgInput,
                label = runCatching {
                    val ai = pm.getApplicationInfo(pkgInput, 0)
                    pm.getApplicationLabel(ai).toString()
                }.getOrDefault(pkgInput),
            )
            nameInput.isNotEmpty() -> {
                val all = listLaunchableApps(context, query = nameInput, limit = 20)
                all.firstOrNull { it.label.equals(nameInput, ignoreCase = true) }
                    ?: all.firstOrNull { it.label.startsWith(nameInput, ignoreCase = true) }
                    ?: all.firstOrNull()
            }
            else -> return LaunchAppResult(ok = false, error = "必须提供 packageName 或 appName")
        }

        if (resolved == null) {
            return LaunchAppResult(ok = false, error = "未找到匹配的应用「$nameInput」，可先调用 list_apps 查询已安装应用")
        }

        val launchIntent = pm.getLaunchIntentForPackage(resolved.packageName)
            ?: return LaunchAppResult(
                ok = false,
                packageName = resolved.packageName,
                label = resolved.label,
                error = "未找到应用启动入口（${resolved.packageName}）",
            )
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(launchIntent)
            LaunchAppResult(ok = true, packageName = resolved.packageName, label = resolved.label)
        }.getOrElse { e ->
            LaunchAppResult(
                ok = false,
                packageName = resolved.packageName,
                label = resolved.label,
                error = "启动应用失败: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    /** 通过系统 `Intent.ACTION_VIEW` 打开网页或常见 App DeepLink。 */
    fun openUrl(context: Context, rawUrl: String): OpenUrlResult {
        val url = rawUrl.trim()
        if (url.isEmpty()) {
            return OpenUrlResult(ok = false, url = url, error = "url 不能为空")
        }
        val uri = runCatching { Uri.parse(url) }.getOrNull()
            ?: return OpenUrlResult(ok = false, url = url, error = "无效的 URL")
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme.isEmpty() || scheme == "file" || scheme == "content" || scheme == "javascript") {
            return OpenUrlResult(ok = false, url = url, error = "不支持或受限的 URI scheme: '$scheme'")
        }
        // 允许常见 http/https/DeepLink，同时禁止危险本地 scheme
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        return runCatching {
            context.startActivity(intent)
            OpenUrlResult(ok = true, url = url)
        }.getOrElse {
            // 部分 DeepLink 不声明 BROWSABLE category，回退一次普通 ACTION_VIEW（仍排除 file/content）
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                context.startActivity(fallbackIntent)
                OpenUrlResult(ok = true, url = url)
            }.getOrElse { e ->
                val hint = if (scheme !in ALLOWED_URL_SCHEMES) "（未安装支持 $scheme:// 的应用）" else ""
                OpenUrlResult(ok = false, url = url, error = "无法打开链接$hint: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 清理容器 `/tmp` 中历史截屏文件，仅保留最近 [keepLatest] 张。 */
    fun pruneOldScreenshots(tmpDir: File, keepLatest: Int = 8) {
        runCatching {
            val files = tmpDir.listFiles { f ->
                f.isFile && f.name.startsWith("quaybot-screen-") && f.name.endsWith(".jpg")
            } ?: return
            if (files.size <= keepLatest) return
            files.sortedByDescending { it.lastModified() }
                .drop(keepLatest)
                .forEach { it.delete() }
        }
    }

    private fun <T> runOnMainSync(defaultValue: T, block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching(block).getOrDefault(defaultValue)
        }
        val latch = CountDownLatch(1)
        val ref = AtomicReference(defaultValue)
        Handler(Looper.getMainLooper()).post {
            ref.set(runCatching(block).getOrDefault(defaultValue))
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return ref.get()
    }
}
