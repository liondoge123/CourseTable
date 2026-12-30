package com.coursetable.app.ui

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coursetable.app.update.GithubReleaseCheck
import com.coursetable.app.update.UpdateCheckResult
import com.coursetable.app.update.UpdateRepository
import com.coursetable.app.update.UpdateFrequency
import com.coursetable.app.CourseApp
import java.io.IOException
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.coursetable.app.R
import com.coursetable.app.ui.icons.Icons
import com.coursetable.app.ui.liquid.*
import com.coursetable.app.ui.theme.LiquidTheme as MaterialTheme
import com.kyant.shapes.Capsule

private const val GITHUB_REPO_URL = "https://github.com/liondoge123/CourseTable"
private const val GITHUB_ISSUES_URL = "https://github.com/liondoge123/CourseTable/issues"
private const val APACHE_LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

@Composable
internal fun rememberUrlOpener(): (String, String) -> Unit {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    return remember(context, uriHandler, clipboard) {
        { url, label ->
            try {
                uriHandler.openUri(url)
            } catch (_: Exception) {
                clipboard.setText(AnnotatedString(url))
                Toast.makeText(context, "$label 链接已复制到剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
internal fun AboutScreen(
    appVersionName: String,
    onBack: () -> Unit,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 0.dp,
    updates: UpdateRepository = (LocalContext.current.applicationContext as CourseApp).updates
) {
    val context = LocalContext.current
    val openUrlOrCopy = rememberUrlOpener()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val appVersionCode = remember(context) { getAppVersionCode(context) }
    val appIconBitmap = remember(context) {
        try {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            val sizePx = (72 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            drawable.toBitmap(sizePx, sizePx).asImageBitmap()
        } catch (_: Exception) {
            null
        }
    }

    val scope = rememberCoroutineScope()
    val updateState by updates.state.collectAsState(initial = null)
    var checkingForUpdate by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<UpdateCheckResult.UpdateAvailable?>(null) }

    fun saveUpdateChoice(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (_: IOException) {
                Toast.makeText(context, "更新偏好保存失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun checkForUpdate() {
        if (checkingForUpdate) return
        checkingForUpdate = true
        scope.launch {
            try {
                when (val result = updates.check()) {
                    UpdateCheckResult.UpToDate -> Toast.makeText(context, "已是最新版本", Toast.LENGTH_SHORT).show()
                    is UpdateCheckResult.UpdateAvailable -> details = result
                    is UpdateCheckResult.Failed -> Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                }
            } finally {
                checkingForUpdate = false
            }
        }
    }

    details?.let { release ->
        UpdateDialog(release, onDismiss = { details = null }, onSkip = {
            saveUpdateChoice { updates.skip(release.latestVersion) }
        }, onOpen = { openUrlOrCopy(it, "新版本") })
    }

    LiquidScrollablePage(Modifier.testTag("about-page"), topBar = {
        LiquidPageTopBar("关于 CourseTable", onBack)
    }) { pageInsets ->
            val direction = LocalLayoutDirection.current
            val contentPadding = pageInsets.pagePadding(extraBottom = bottomContentPadding)
            Column(
                Modifier
                    .fillMaxSize()
                    // Reserve the fixed header outside the scroll viewport.
                    .padding(top = pageInsets.calculateTopPadding())
                    .testTag("about-scroll")
                    .verticalScroll(rememberPageScrollState())
                    .padding(
                        start = contentPadding.calculateStartPadding(direction),
                        top = 16.dp,
                        end = contentPadding.calculateEndPadding(direction),
                        bottom = contentPadding.calculateBottomPadding()
                    ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header: Logo + App Name + Version + Slogan
                SectionFrame {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (appIconBitmap != null) {
                            Image(
                                bitmap = appIconBitmap,
                                contentDescription = "CourseTable 应用图标",
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(18.dp))
                            )
                        } else {
                            Box(
                                Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_launcher_background),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Image(
                                    painter = painterResource(R.drawable.ic_launcher_foreground),
                                    contentDescription = "CourseTable 应用图标",
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Text(
                            text = "CourseTable 课程表",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Surface(
                                shape = Capsule(),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                            ) {
                                Text(
                                    text = "v$appVersionName (b$appVersionCode)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Text(
                                text = if (checkingForUpdate) "正在检查" else "检查更新",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (checkingForUpdate) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !checkingForUpdate, onClick = ::checkForUpdate)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("check-update")
                            )
                        }

                        Text(
                            text = "轻量精致 · 本地优先 · 玻璃拟态设计",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                updateState?.let { state ->
                    SectionFrame {
                        Column {
                            state.available?.let { release ->
                                SettingItem(
                                    icon = Icons.Filled.CloudDownload,
                                    title = "发现新版本 v${release.latestVersion}",
                                    subtitle = "查看更新日志和下载方式",
                                    onClick = { details = release }
                                )
                                AboutDivider()
                            }
                            SettingsChoiceItem(
                                id = "auto-update",
                                icon = Icons.Filled.Settings,
                                title = "自动检查更新",
                                selectedKey = state.frequency.key,
                                choices = UpdateFrequency.entries.map { SettingsChoice(it.key, it.label) },
                                onSelect = { key ->
                                    val selected = UpdateFrequency.entries.first { it.key == key }
                                    saveUpdateChoice { updates.setFrequency(selected) }
                                }
                            )
                        }
                    }
                }

                // Section 1: Project & Community
                PageSectionTitle("项目与开源")
                SectionFrame {
                    Column {
                        AboutActionItem(
                            icon = Icons.Filled.Code,
                            title = "GitHub 开源仓库",
                            subtitle = "liondoge123/CourseTable",
                            trailingText = "访问仓库",
                            onClick = { openUrlOrCopy(GITHUB_REPO_URL, "GitHub 仓库") },
                            onLongClick = {
                                clipboard.setText(AnnotatedString(GITHUB_REPO_URL))
                                Toast.makeText(context, "仓库地址已复制", Toast.LENGTH_SHORT).show()
                            }
                        )
                        AboutDivider()
                        AboutActionItem(
                            icon = Icons.Filled.Info,
                            title = "问题反馈与建议",
                            subtitle = "向开发者提交 Bug 或新功能建议",
                            trailingText = "Issues",
                            onClick = { openUrlOrCopy(GITHUB_ISSUES_URL, "Issue 反馈") }
                        )
                        AboutDivider()
                        AboutActionItem(
                            icon = Icons.Filled.CloudDownload,
                            title = "版本发布与更新日志",
                            subtitle = "查看历史版本记录与更新说明",
                            trailingText = "Releases",
                            onClick = { openUrlOrCopy(GithubReleaseCheck.RELEASES_URL, "Releases") }
                        )
                        AboutDivider()
                        AboutActionItem(
                            icon = Icons.Filled.Security,
                            title = "开源许可",
                            subtitle = "Apache License 2.0",
                            trailingText = "查看",
                            onClick = { openUrlOrCopy(APACHE_LICENSE_URL, "许可证") }
                        )
                    }
                }

                // Section 4: Privacy & Features
                PageSectionTitle("特性与设计理念")
                SectionFrame {
                    Column {
                        AboutInfoItem(
                            icon = Icons.Filled.Save,
                            title = "本地离线优先 · 隐私安全",
                            description = "所有课表、时间偏好完全存储在本地 SQLite/Room 数据库中，无中心服务器收集，课表数据完全属于您自己。"
                        )
                        AboutDivider()
                        AboutInfoItem(
                            icon = Icons.Filled.CheckCircle,
                            title = "纯净体验 · 零广告追踪",
                            description = "完全开源透明，无内置广告推广，无第三方用户画像追踪与分析 SDK。"
                        )
                        AboutDivider()
                        AboutInfoItem(
                            icon = Icons.Filled.IosShare,
                            title = "日历生态互通",
                            description = "支持导出标准 RFC 5545 iCalendar (ICS) 日历，与系统日历、其他日历软件无缝连接；支持教务系统与 PDF 智能导入。"
                        )
                    }
                }

                // Section 5: Third-Party Libraries
                PageSectionTitle("第三方开源库与致谢")
                SectionFrame {
                    Column {
                        LibraryCreditItem(
                            name = "Backdrop & Kyant Shapes",
                            license = "Apache 2.0",
                            copyright = "© Kyant",
                            description = "Liquid Glass 拟态玻璃渲染引擎与平滑圆角几何支持"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "Lucide Icons",
                            license = "ISC",
                            copyright = "© Lucide Contributors",
                            description = "精美一致的轻量级矢量轮廓图标库"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "AndroidX & Jetpack Compose",
                            license = "Apache 2.0",
                            copyright = "© Google / AOSP",
                            description = "现代 Android 声明式 UI 工具集与核心架构组件"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "Room & DataStore",
                            license = "Apache 2.0",
                            copyright = "© Google / AOSP",
                            description = "设备端高效本地关系型数据库与轻量偏好存储引擎"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "PDFBox-Android",
                            license = "Apache 2.0",
                            copyright = "© Tom Roush / Apache Software Foundation",
                            description = "高效可靠的 PDF 课表文档智能解析引擎"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "ML Kit Text Recognition",
                            license = "Android SDK License",
                            copyright = "© Google LLC",
                            description = "设备端离线智能 OCR 课程表图像识别"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "OkHttp & Jsoup",
                            license = "Apache 2.0 / MIT",
                            copyright = "© Square, Inc. & Jonathan Hedley",
                            description = "网络请求传输与教务系统 HTML 页面安全解析"
                        )
                        AboutDivider(inset = 16.dp)
                        LibraryCreditItem(
                            name = "ONNX Runtime & PaddleOCR",
                            license = "MIT / Apache 2.0",
                            copyright = "© Microsoft & PaddlePaddle Authors",
                            description = "PP-OCRv6 Tiny 端侧推理模型与跨平台运行时环境"
                        )
                    }
                }

                // Footer
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "CourseTable · Apache-2.0 License",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Copyright © 2026 liondoge123",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
    }
}

@Composable
private fun AboutDivider(inset: androidx.compose.ui.unit.Dp = ListItemDefaults.TextInset) {
    HorizontalDivider(Modifier.padding(start = inset, end = 16.dp))
}

@Composable
private fun AboutActionItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailingText: String? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ListItemIcon(icon)
        Spacer(Modifier.width(ListItemDefaults.IconGap))
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }
        if (trailingText != null) {
            Surface(
                shape = Capsule(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
            ) {
                Text(
                    text = trailingText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        ListItemChevron()
    }
}

@Composable
private fun AboutInfoItem(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        ListItemIcon(icon, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(ListItemDefaults.IconGap))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun LibraryCreditItem(
    name: String,
    license: String,
    copyright: String,
    description: String
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                name,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            Surface(
                shape = Capsule(),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            ) {
                Text(
                    license,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    fontWeight = FontWeight.Medium
                )
            }
        }
        Text(
            copyright,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun UpdateDialog(
    release: UpdateCheckResult.UpdateAvailable,
    onDismiss: () -> Unit,
    onSkip: () -> Unit,
    onOpen: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新版本 v${release.latestVersion}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    release.notes.ifBlank { "此版本未提供更新说明。" },
                    modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                )
                Text("将打开 GitHub 发布页，请选择适合设备的 APK 下载。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            val controller = LocalDialogDismissController.current
            val open = { onDismiss(); onOpen(release.releaseUrl) }
            TextButton(onClick = { controller?.dismiss(open) ?: open() }) { Text("立即更新") }
        },
        dismissButton = {
            val controller = LocalDialogDismissController.current
            val skip = { onDismiss(); onSkip() }
            TextButton(onClick = { controller?.dismiss(skip) ?: skip() }) { Text("跳过此版本") }
        }
    )
}

private fun getAppVersionCode(context: Context): Long {
    return try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
    } catch (_: Exception) {
        166L
    }
}
