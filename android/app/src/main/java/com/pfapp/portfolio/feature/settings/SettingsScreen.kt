package com.pfapp.portfolio.feature.settings

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalDensity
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
import com.pfapp.portfolio.data.backup.ImportMode
import java.time.Instant

/**
 * 设置页（v1.21.0 改版）：按功能分成 4 组主题卡，设置项统一为「左侧 14sp 标签 + 右侧紧凑控件 / ›」行式布局。
 * - 外观与币种 / 行情与缓存 / 备份与恢复 / 关于与连接
 * - 说明文字一律 11sp tertiary，每张卡最多一句，放卡片底部
 * - 页面级按钮只留 2 个（导出 / 导入）；服务器地址、测试连接这类低频诊断信息收进「服务连接」行，点开弹层
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val exportRequest by vm.exportRequest.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val serverSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showServerSheet by remember { mutableStateOf(false) }

    // SAF：保存 / 打开备份文件（不需要任何存储权限）
    val createBackupFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> vm.onExportUri(uri) }
    val openBackupFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> vm.onImportUri(uri) }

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

    val scrollState = rememberScrollState()
    val scrolled by remember { derivedStateOf { scrollState.value > 0 } }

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
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                .height(44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("设置", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
                        }
                    }
                },
            ) { topInset ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(scrollState)
                        .padding(top = topInset + 8.dp, bottom = 112.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                // ---------------- 外观与币种 ----------------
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

                // ---------------- 行情与缓存 ----------------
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

                // ---------------- 备份与恢复 ----------------
                AppCard {
                    Column {
                        SectionTitle("备份与恢复")
                        Spacer(Modifier.height(6.dp))
                        SettingStatRow(
                            label = "本机数据",
                            value = "${state.localCounts.portfolios} 组合 · ${state.localCounts.holdings} 持仓 · " +
                                "${state.localCounts.familyItems} 项家庭资产",
                        )
                        SettingStatRow(
                            label = "历史记录",
                            value = "${state.localCounts.familyDays} 天资产点位 · " +
                                "${state.localCounts.dailySnapshots} 条净值 · ${state.localCounts.aiReports} 份 AI 报告",
                        )
                        SettingStatRow(
                            label = "上次备份",
                            value = state.lastBackupAt?.let { MoneyFormatter.formatDateTime(Instant.ofEpochMilli(it)) }
                                ?: "从未备份",
                            valueColor = if (state.lastBackupAt == null) WarningYellow else TextPrimary,
                        )
                        Spacer(Modifier.height(12.dp))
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
                            "备份内含组合、成本、家庭资产、净值与 AI 报告，可加密（AES-256）后存网盘；密码遗忘无法找回。",
                        )
                    }
                }

                // ---------------- 关于与连接 ----------------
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
                        SettingFootnote(
                            "健康分由确定性规则计算，AI 诊断基于本机脱敏数据生成，均不构成投资建议；行情来自公开数据源，可能有延迟。",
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
                aiReports = preview.counts.aiReports,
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
    aiReports: Int,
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
                InfoRow("AI 报告", "$aiReports 份")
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
