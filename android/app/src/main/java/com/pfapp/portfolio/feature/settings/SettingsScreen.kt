package com.pfapp.portfolio.feature.settings

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.fragment.app.FragmentActivity
import com.pfapp.portfolio.core.lock.AppLockPolicy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.BuildConfig
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.CompactSegmented
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
import com.pfapp.portfolio.core.ui.components.InfoRow
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.SettingActionRow
import com.pfapp.portfolio.core.ui.components.SettingDivider
import com.pfapp.portfolio.core.ui.components.SettingFootnote
import com.pfapp.portfolio.core.ui.components.SettingRow
import com.pfapp.portfolio.core.ui.components.SettingStatRow
import com.pfapp.portfolio.core.ui.components.SettingValueRow
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.data.backup.AutoBackupConfig
import com.pfapp.portfolio.data.backup.ImportMode
import com.pfapp.portfolio.data.backup.RemoteBackupFile
import java.time.Instant

/**
 * 设置页（v1.21.0 改版）：按功能分成 4 组主题卡，设置项统一为「左侧 14sp 标签 + 右侧紧凑控件 / ›」行式布局。
 * - 外观与币种 / 行情与缓存 / 备份与恢复 / 关于与连接
 * - 说明文字一律 11sp tertiary，每张卡最多一句，放卡片底部
 * - 页面级按钮只留 2 个（导出 / 导入）；服务器地址、测试连接这类低频诊断信息收进「服务连接」行，点开弹层
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: (() -> Unit)? = null, vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val exportRequest by vm.exportRequest.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val activity = LocalContext.current as? FragmentActivity
    val appContext = LocalContext.current.applicationContext
    val serverSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val autoBackupSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showServerSheet by remember { mutableStateOf(false) }
    var showAutoBackupSheet by remember { mutableStateOf(false) }

    // SAF：保存 / 打开备份文件 / 持久授权自动备份目录（不需要任何存储权限）
    val createBackupFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> vm.onExportUri(uri) }
    val openBackupFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> vm.onImportUri(uri) }
    val pickAutoBackupDir = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> vm.onAutoBackupFolderPicked(uri) }

    LaunchedEffect(exportRequest) {
        exportRequest?.let { request -> createBackupFile.launch(request.fileName) }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    // 连接状态只用于「服务连接」行右侧的小状态文字，不再占主版面
    val connMeta = when (state.testOk) {
        true -> "已内置 · 正常"
        false -> "已内置 · 连接异常"
        null -> if (state.hasToken) "已内置" else "未内置"
    }
    val connDot = when (state.testOk) {
        true -> DownGreen
        false -> ErrorRed
        null -> TextTertiary
    }

    val autoCfg = state.autoBackup
    val autoMeta = when {
        !autoCfg.enabled -> "未开启"
        autoCfg.hasSafTarget && autoCfg.hasWebDavTarget -> "已开启 · 目录 + WebDAV"
        autoCfg.hasWebDavTarget -> "已开启 · WebDAV"
        autoCfg.hasSafTarget -> "已开启 · 本机目录"
        else -> "待配置目标"
    }
    val autoDot = when {
        !autoCfg.enabled -> TextTertiary
        !autoCfg.hasAnyTarget -> WarningYellow
        autoCfg.lastAutoBackupOk == false -> ErrorRed
        else -> DownGreen
    }

    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }

    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState, bottomInset = 88.dp) },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            GlassHeaderScaffold(
                featherOverlap = 18.dp,
                header = {
                    GlassScrollHeader(
                        scrolled = scrolled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = if (onBack != null) 4.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                .height(44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onBack != null) {
                                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowBack,
                                        contentDescription = "返回",
                                        tint = TextPrimary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Spacer(Modifier.width(2.dp))
                            }
                            Text("设置", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
                        }
                    }
                },
            ) { topInset ->
                // 设置页卡片较多：用 LazyColumn 只组合首屏可见卡片，减少首次进入设置页的首帧耗时
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = topInset + 8.dp,
                        bottom = 112.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                // ---------------- 外观与币种 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("外观与币种")
                        Spacer(Modifier.height(2.dp))
                        SettingRow("外观") {
                            CompactSegmented(
                                options = listOf("跟随系统", "浅色", "深色"),
                                selectedIndex = when (state.themeMode) {
                                    "light" -> 1
                                    "dark" -> 2
                                    else -> 0
                                },
                                onSelect = {
                                    vm.onThemeModeChange(
                                        when (it) {
                                            1 -> "light"
                                            2 -> "dark"
                                            else -> "system"
                                        },
                                    )
                                },
                            )
                        }
                        SettingDivider()
                        SettingRow("币种") {
                            CompactSegmented(
                                options = listOf("人民币", "美元"),
                                selectedIndex = if (state.currency == "CNY") 0 else 1,
                                onSelect = { vm.onCurrencyChange(if (it == 0) "CNY" else "USD") },
                            )
                        }
                        SettingDivider()
                        SettingRow("涨跌配色") {
                            CompactSegmented(
                                options = listOf("红涨绿跌", "绿涨红跌"),
                                selectedIndex = if (state.redUpGreenDown) 0 else 1,
                                onSelect = { vm.onRedUpGreenDownChange(it == 0) },
                            )
                        }
                        SettingFootnote("总资产、市值等全部金额统一按所选币种折算。")
                    }
                }
                }

                // ---------------- 行情与缓存 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("行情与缓存")
                        Spacer(Modifier.height(2.dp))
                        SettingActionRow(
                            title = "刷新行情与汇率",
                            subtitle = "手机直连行情源，重拉全部持仓最新价与美元汇率",
                            busy = state.refreshingAll,
                            onClick = vm::refreshAll,
                        )
                        SettingDivider()
                        SettingActionRow(
                            title = "清除本地缓存",
                            subtitle = "只清行情与新闻缓存，不动本机组合与资产数据",
                            onClick = vm::clearCache,
                        )
                        SettingFootnote("平时行情按需轻量拉取；汇率每天第一次打开 App 自动刷新一次。")
                    }
                }
                }

                // ---------------- 记账模式 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("记账模式")
                        Spacer(Modifier.height(2.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("极简记账模式", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("只留账本：隐藏资讯洞察等非记账入口", fontSize = 11.sp, color = TextTertiary)
                            }
                            Switch(
                                checked = state.minimalMode,
                                onCheckedChange = vm::setMinimalMode,
                            )
                        }
                        SettingFootnote("开启后隐藏资讯洞察等非记账入口，持仓详情与资产详情不显示资讯区；数据与计算口径完全不变，随时可关。")
                        SettingDivider(Modifier.padding(vertical = 6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("收支联动现金", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("记一笔收支时，顺手加减资产页里的现金余额", fontSize = 11.sp, color = TextTertiary)
                            }
                            Switch(
                                checked = state.cashbookLinkCash,
                                onCheckedChange = vm::setCashbookLinkCash,
                            )
                        }
                        SettingFootnote("这里是默认值：记一笔面板里的开关只影响当笔。关掉后只记账，不动家庭资产，余额你自己维护。")
                    }
                }
                }

                // ---------------- 备份与恢复 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("备份与恢复")
                        Spacer(Modifier.height(6.dp))
                        SettingStatRow(
                            label = "本机数据",
                            value = "${state.localCounts.portfolios} 组合 · ${state.localCounts.holdings} 持仓 · " +
                                "${state.localCounts.familyItems} 项家庭资产 · ${state.localCounts.cashTx} 条收支",
                        )
                        SettingStatRow(
                            label = "历史记录",
                            value = "${state.localCounts.familyDays} 天资产点位 · " +
                                "${state.localCounts.dailySnapshots} 条净值",
                        )
                        SettingStatRow(
                            label = "上次备份",
                            value = state.lastBackupAt?.let { MoneyFormatter.formatDateTime(Instant.ofEpochMilli(it)) }
                                ?: "从未备份",
                            valueColor = if (state.lastBackupAt == null || state.backupReminder.shouldRemind) WarningYellow else TextPrimary,
                        )
                        if (state.backupReminder.shouldRemind && state.backupReminder.reason != null) {
                            Text(
                                text = "提醒：${state.backupReminder.reason}",
                                fontSize = 11.sp,
                                color = WarningYellow,
                                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                            )
                        }
                        SettingDivider(Modifier.padding(vertical = 4.dp))
                        SettingActionRow(
                            title = "自动备份与云同步",
                            subtitle = autoCfg.lastAutoBackupStatus ?: "改动后自动备份到本机目录或 WebDAV（坚果云 / NAS）",
                            meta = autoMeta,
                            metaColor = TextSecondary,
                            metaDot = autoDot,
                            onClick = { showAutoBackupSheet = true },
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = vm::onExportClick,
                                enabled = !state.backupBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                            ) {
                                if (state.backupBusy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = OnChipDark, strokeWidth = 2.dp)
                                } else {
                                    Text("导出备份", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    openBackupFile.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                                },
                                enabled = !state.backupBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, DividerColor),
                            ) {
                                Text("导入恢复", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                            }
                        }
                        SettingFootnote(
                            "备份内含组合、成本、家庭资产、净值与收支，可加密（AES-256）后存网盘；密码遗忘无法找回。",
                        )
                    }
                }
                }

                // ---------------- 安全与隐私 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("安全与隐私")
                        Spacer(Modifier.height(2.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("应用锁", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("进入时验证指纹、面容或锁屏密码", fontSize = 11.sp, color = TextTertiary)
                            }
                            Switch(
                                checked = state.appLockEnabled,
                                onCheckedChange = { wantEnable ->
                                    val host = activity
                                    when {
                                        wantEnable && host == null ->
                                            vm.showMessage("当前界面无法调起系统验证")
                                        wantEnable && !vm.canUseAppLock() ->
                                            vm.showMessage("请先在系统设置中开启锁屏密码、指纹或面容")
                                        !wantEnable && (!vm.canUseAppLock() || host == null) ->
                                            // 系统锁屏凭证已被移除时允许直接关闭，避免死锁
                                            vm.setAppLockEnabled(false)
                                        else ->
                                            vm.promptAppLockVerification(host!!, enabling = wantEnable)
                                    }
                                },
                            )
                        }
                        if (state.appLockEnabled) {
                            SettingDivider()
                            SettingRow("锁定时机") {
                                CompactSegmented(
                                    options = AppLockPolicy.GRACE_OPTIONS.map(AppLockPolicy::graceLabel),
                                    selectedIndex = AppLockPolicy.graceIndex(state.appLockGraceSeconds),
                                    onSelect = { idx ->
                                        vm.onAppLockGraceChange(AppLockPolicy.GRACE_OPTIONS[idx])
                                    },
                                )
                            }
                        }
                        SettingFootnote("开启后打开应用或回到前台需验证指纹、面容或系统锁屏密码，退到后台超过设定时间后自动重新上锁；截屏与录屏不受限制。")
                    }
                }
                }

                // ---------------- 关于与连接 ----------------
                item {
                AppCard {
                    Column {
                        SectionTitle("关于与连接")
                        Spacer(Modifier.height(2.dp))
                        SettingValueRow("版本", BuildConfig.VERSION_NAME, valueColor = TextSecondary)
                        SettingDivider()
                        SettingActionRow(
                            title = "服务连接",
                            meta = connMeta,
                            metaColor = TextSecondary,
                            metaDot = connDot,
                            onClick = { showServerSheet = true },
                        )
                        SettingDivider(Modifier.padding(vertical = 6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("诊断日志采集", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("记录切页、掉帧与初始化耗时，用于排查卡顿", fontSize = 11.sp, color = TextTertiary)
                            }
                            Switch(
                                checked = state.perfLogEnabled,
                                onCheckedChange = vm::setPerfLogEnabled,
                            )
                        }
                        if (state.perfLogEnabled) {
                            SettingDivider()
                            SettingActionRow(
                                title = "分享诊断日志",
                                subtitle = "复现卡顿后，把最近一次采集的日志文件发给开发者",
                                onClick = {
                                    val file = vm.latestPerfLogFile()
                                    if (file == null || !file.exists() || file.length() == 0L) {
                                        vm.showMessage("暂无日志，先切几次 Tab 复现卡顿后再分享")
                                    } else {
                                        runCatching {
                                            val uri = FileProvider.getUriForFile(
                                                appContext,
                                                appContext.packageName + ".fileprovider",
                                                file,
                                            )
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                putExtra(Intent.EXTRA_SUBJECT, file.name)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            activity?.startActivity(Intent.createChooser(intent, "分享诊断日志"))
                                        }.onFailure { vm.showMessage("分享失败：${it.message}") }
                                    }
                                },
                            )
                        }
                        SettingFootnote(
                            "数据与统计均不构成投资建议；行情来自公开数据源，可能有延迟。",
                        )
                    }
                }
                }
                }
            }
        }

        if (showServerSheet) {
            ModalBottomSheet(
                onDismissRequest = { showServerSheet = false },
                sheetState = serverSheetState,
                containerColor = PageBg,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                dragHandle = null,
            ) {
                ServerConnectionSheet(
                    state = state,
                    onTest = vm::testConnection,
                    onDismiss = { showServerSheet = false },
                )
            }
        }

        if (showAutoBackupSheet) {
            ModalBottomSheet(
                onDismissRequest = { showAutoBackupSheet = false },
                sheetState = autoBackupSheetState,
                containerColor = PageBg,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                dragHandle = null,
            ) {
                AutoBackupSheet(
                    state = state,
                    onToggleEnabled = vm::setAutoBackupEnabled,
                    onPickFolder = { pickAutoBackupDir.launch(null) },
                    onClearFolder = vm::clearAutoBackupFolder,
                    onSaveConfig = vm::saveAutoBackupConfig,
                    onTestWebDav = vm::testWebDav,
                    onBackupNow = vm::runAutoBackupNow,
                    onRestoreFromWebDav = vm::openWebDavRestoreList,
                    onDismiss = { showAutoBackupSheet = false },
                )
            }
        }

        state.webDavFiles?.let { files ->
            WebDavRestoreDialog(
                files = files,
                onDismiss = vm::dismissWebDavRestoreList,
                onSelect = vm::selectWebDavFile,
            )
        }

        if (state.showExportDialog) {
            ExportPasswordDialog(
                onDismiss = vm::dismissExportDialog,
                onConfirm = vm::confirmExport,
            )
        }

        if (state.importNeedsPassword) {
            ImportPasswordDialog(
                error = state.importPasswordError,
                onDismiss = vm::dismissImportPassword,
                onConfirm = vm::submitImportPassword,
            )
        }

        state.importPreview?.let { preview ->
            ImportPreviewDialog(
                source = preview.source,
                exportedAt = preview.exportedAt,
                encrypted = preview.encrypted,
                portfolios = preview.counts.portfolios,
                holdings = preview.counts.holdings,
                familyItems = preview.counts.familyItems,
                dailySnapshots = preview.counts.dailySnapshots,
                busy = state.backupBusy,
                onDismiss = vm::dismissImportPreview,
                onOverwrite = { vm.confirmImport(ImportMode.OVERWRITE) },
                onMerge = { vm.confirmImport(ImportMode.MERGE) },
            )
        }
    }
}

/**
 * 「服务连接」弹层：服务器地址与访问凭证只读展示 + 一次健康自检。
 * 这些低频诊断信息从主版面移到弹层里，设置页首屏不再出现 IP 与大按钮。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerConnectionSheet(
    state: SettingsUiState,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp),
    ) {
        Box(
            Modifier
                .padding(top = 8.dp)
                .align(Alignment.CenterHorizontally)
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(TextTertiary),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "服务连接",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(ChipLightBg)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭",
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        AppCard {
            Column {
                SettingValueRow("服务器", state.serverUrl.ifBlank { "未内置" }, valueColor = TextPrimary)
                SettingDivider()
                SettingValueRow("访问凭证", if (state.hasToken) "已内置" else "未内置", valueColor = TextPrimary)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onTest,
                    enabled = !state.testing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, DividerColor),
                ) {
                    if (state.testing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("测试连接", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    }
                }
            }
        }
        val tm = state.testMessage
        if (tm != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = tm,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = if (state.testOk == true) DownGreen else ErrorRed,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "服务器地址与访问凭证已随安装包内置，装好即可使用，无需填写；只有在自建/调试服务器时才需要重新打包。",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = TextTertiary,
        )
    }
}

@Composable
private fun ExportPasswordDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = password.isNotBlank() && confirm != password
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出备份") },
        text = {
            Column {
                Text(
                    "不填密码 = 明文 JSON（方便核对，但含全部财务数据）；填写密码 = AES-256-GCM 加密的 .pfbackup。",
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码（可留空）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (password.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("再次输入密码") },
                        singleLine = true,
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (mismatch) "两次输入不一致" else "密码遗忘将无法解密，请自行妥善保管。",
                        fontSize = 11.sp,
                        color = if (mismatch) ErrorRed else TextTertiary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(password) },
                enabled = !mismatch,
            ) { Text("导出") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ImportPasswordDialog(error: String?, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入备份密码") },
        text = {
            Column {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("导出时设置的密码") },
                    singleLine = true,
                    isError = error != null,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, fontSize = 11.sp, color = ErrorRed)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) }) { Text("解密") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ImportPreviewDialog(
    source: String,
    exportedAt: String,
    encrypted: Boolean,
    portfolios: Int,
    holdings: Int,
    familyItems: Int,
    dailySnapshots: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onOverwrite: () -> Unit,
    onMerge: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入预检") },
        text = {
            Column {
                Text(
                    "来源：$source${if (encrypted) " · 已加密" else ""}\n导出时间：$exportedAt",
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                InfoRow("组合", "$portfolios 个")
                InfoRow("持仓", "$holdings 条")
                InfoRow("家庭资产", "$familyItems 项")
                InfoRow("历史快照", "$dailySnapshots 条")
               Spacer(Modifier.height(10.dp))
                Text(
                    "覆盖恢复：先清空本机数据再写入（重装/换机推荐）。\n合并导入：按主键合并，冲突时保留较新的那条。\n两种方式都在单个事务里完成，失败会整笔回滚。",
                    fontSize = 11.sp,
                    color = TextTertiary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onOverwrite, enabled = !busy) { Text("覆盖恢复") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onMerge, enabled = !busy) { Text("合并导入") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun AutoBackupSheet(
    state: SettingsUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onPickFolder: () -> Unit,
    onClearFolder: () -> Unit,
    onSaveConfig: (encPw: String, url: String, user: String, pass: String, remoteDir: String) -> Unit,
    onTestWebDav: (url: String, user: String, pass: String, remoteDir: String) -> Unit,
    onBackupNow: () -> Unit,
    onRestoreFromWebDav: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cfg = state.autoBackup
    var encPassword by remember(cfg.encryptionPassword) { mutableStateOf(cfg.encryptionPassword) }
    var webDavUrl by remember(cfg.webDavUrl) { mutableStateOf(cfg.webDavUrl) }
    var webDavUser by remember(cfg.webDavUsername) { mutableStateOf(cfg.webDavUsername) }
    var webDavPass by remember(cfg.webDavPassword) { mutableStateOf(cfg.webDavPassword) }
    var remoteDir by remember(cfg.webDavRemoteDir) { mutableStateOf(cfg.webDavRemoteDir) }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp),
    ) {
        Box(
            Modifier
                .padding(top = 8.dp)
                .align(Alignment.CenterHorizontally)
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(TextTertiary),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "自动备份与云同步",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(ChipLightBg)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭",
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        if (!cfg.secureStorageAvailable) {
            Text(
                "当前设备 Keystore 安全存储不可用，无法保存自动备份密码与 WebDAV 凭证，请继续使用手动导出。",
                fontSize = 12.sp,
                color = ErrorRed,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AppCard {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("每日自动备份", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                        Text("后台每天补采净值快照，滚动保留最近 30 份自动备份", fontSize = 11.sp, color = TextTertiary)
                    }
                    Switch(
                        checked = cfg.enabled,
                        onCheckedChange = onToggleEnabled,
                        enabled = cfg.secureStorageAvailable,
                    )
                }
                SettingDivider(Modifier.padding(vertical = 8.dp))
                SettingStatRow(
                    label = "上次自动备份",
                    value = cfg.lastAutoBackupAt?.let { MoneyFormatter.formatDateTime(Instant.ofEpochMilli(it)) } ?: "尚未执行",
                )
                cfg.lastAutoBackupStatus?.let { status ->
                    Text(
                        text = status,
                        fontSize = 11.sp,
                        color = if (cfg.lastAutoBackupOk == false) ErrorRed else TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        AppCard {
            Column {
                SectionTitle("本机目录（可配合网盘同步文件夹）")
                Spacer(Modifier.height(4.dp))
                SettingStatRow(
                    label = "当前目录",
                    value = cfg.safFolderLabel ?: "未选择",
                    valueColor = if (cfg.hasSafTarget) TextPrimary else TextTertiary,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPickFolder,
                        enabled = cfg.secureStorageAvailable,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, DividerColor),
                    ) {
                        Text(if (cfg.hasSafTarget) "更换目录" else "选择目录", fontSize = 13.sp, color = TextPrimary)
                    }
                    if (cfg.hasSafTarget) {
                        OutlinedButton(
                            onClick = onClearFolder,
                            modifier = Modifier.height(40.dp),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, DividerColor),
                        ) {
                            Text("清除", fontSize = 13.sp, color = TextSecondary)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("加密密码与 WebDAV（坚果云 / NAS）")
                OutlinedTextField(
                    value = encPassword,
                    onValueChange = { encPassword = it },
                    label = { Text("自动备份加密密码（可留空，建议填写）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = webDavUrl,
                    onValueChange = { webDavUrl = it },
                    label = { Text("WebDAV 地址（如 https://dav.jianguoyun.com/dav/）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = webDavUser,
                    onValueChange = { webDavUser = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = webDavPass,
                    onValueChange = { webDavPass = it },
                    label = { Text("应用密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = remoteDir,
                    onValueChange = { remoteDir = it },
                    label = { Text("远端目录") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onTestWebDav(webDavUrl, webDavUser, webDavPass, remoteDir) },
                        enabled = !state.webDavTesting,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, DividerColor),
                    ) {
                        if (state.webDavTesting) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("测试连接", fontSize = 13.sp, color = TextPrimary)
                        }
                    }
                    Button(
                        onClick = { onSaveConfig(encPassword, webDavUrl, webDavUser, webDavPass, remoteDir) },
                        enabled = cfg.secureStorageAvailable,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                    ) {
                        Text("保存配置", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                state.webDavTestMessage?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 11.sp,
                        color = if (state.webDavTestOk == true) DownGreen else ErrorRed,
                    )
                }
                SettingFootnote("凭证与密码仅存在手机 Keystore 加密存储中，不经过本项目服务器；加密密码遗忘将无法恢复云端备份。")
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onBackupNow,
                enabled = !state.autoBackupBusy && cfg.hasAnyTarget,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
            ) {
                if (state.autoBackupBusy) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = OnChipDark, strokeWidth = 2.dp)
                } else {
                    Text("立即备份", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            OutlinedButton(
                onClick = onRestoreFromWebDav,
                enabled = !state.webDavListBusy && cfg.hasWebDavTarget,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, DividerColor),
            ) {
                if (state.webDavListBusy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text("从云端恢复", fontSize = 14.sp, color = TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun WebDavRestoreDialog(
    files: List<RemoteBackupFile>,
    onDismiss: () -> Unit,
    onSelect: (RemoteBackupFile) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从 WebDAV 恢复") },
        text = {
            if (files.isEmpty()) {
                Text("远端目录下暂无备份文件。", fontSize = 13.sp, color = TextSecondary)
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    files.forEach { file ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ChipLightBg)
                                .clickable { onSelect(file) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(file.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text(
                                    "${(file.sizeBytes / 1024).coerceAtLeast(1)} KB" +
                                        (file.lastModified?.let { " · $it" } ?: ""),
                                    fontSize = 10.sp,
                                    color = TextTertiary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
