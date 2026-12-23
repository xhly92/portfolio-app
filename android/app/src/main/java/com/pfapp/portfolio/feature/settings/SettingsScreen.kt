package com.pfapp.portfolio.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.BuildConfig
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.InfoRow
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary

@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showToken by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            PageHeader(title = "设置")
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 服务器连接
                AppCard {
                    Column {
                        SectionTitle("服务器连接")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.baseUrlInput,
                            onValueChange = vm::onBaseUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("服务器地址") },
                            placeholder = { Text("http://192.168.1.10:8000") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = RoundedCornerShape(14.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = state.tokenInput,
                            onValueChange = vm::onTokenChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("API Token") },
                            placeholder = { Text(if (state.hasToken) "已保存（留空则保持不变）" else "请输入 API Token") },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(onClick = { showToken = !showToken }) {
                                    Text(if (showToken) "隐藏" else "显示", fontSize = 12.sp)
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "模拟器访问本机服务器请用 http://10.0.2.2:8000；真机请填电脑的局域网 IP（手机与电脑在同一 Wi-Fi）。保存后重启 App 仍生效。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = vm::save,
                                enabled = !state.testing,
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                            ) { Text("保存") }
                            OutlinedButton(
                                onClick = vm::testConnection,
                                enabled = !state.testing,
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(50),
                            ) {
                                if (state.testing) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("测试连接")
                                }
                            }
                        }
                        val tm = state.testMessage
                        if (tm != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(tm, fontSize = 13.sp, color = if (state.testOk == true) DownGreen else ErrorRed)
                        }
                    }
                }

                // 显示
                AppCard {
                    Column {
                        SectionTitle("显示")
                        Spacer(Modifier.height(10.dp))
                        Text("外观", fontSize = 13.sp, color = TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        SegmentedTabs(
                            options = listOf("跟随系统", "浅色", "深色"),
                            selectedIndex = when (state.themeMode) {
                                "light" -> 1
                                "dark" -> 2
                                else -> 0
                            },
                            onSelect = { vm.onThemeModeChange(when (it) { 1 -> "light"; 2 -> "dark"; else -> "system" }) },
                        )
                        Spacer(Modifier.height(14.dp))
                        Text("展示币种（总资产、市值等统一折算为）", fontSize = 13.sp, color = TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        SegmentedTabs(
                            options = listOf("CNY 人民币", "USD 美元"),
                            selectedIndex = if (state.currency == "CNY") 0 else 1,
                            onSelect = { vm.onCurrencyChange(if (it == 0) "CNY" else "USD") },
                        )
                        Spacer(Modifier.height(14.dp))
                        Text("涨跌配色", fontSize = 13.sp, color = TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        SegmentedTabs(
                            options = listOf("红涨绿跌", "绿涨红跌"),
                            selectedIndex = if (state.redUpGreenDown) 0 else 1,
                            onSelect = { vm.onRedUpGreenDownChange(it == 0) },
                        )
                    }
                }

                // 数据
                AppCard {
                    Column {
                        SectionTitle("数据")
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = vm::refreshAll,
                            enabled = !state.refreshingAll,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                        ) {
                            if (state.refreshingAll) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = OnChipDark, strokeWidth = 2.dp)
                            } else {
                                Text("立即刷新全部行情")
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = vm::clearCache, modifier = Modifier.fillMaxWidth()) { Text("清除本地缓存") }
                        Text(
                            "「立即刷新全部行情」会强制后端拉取所有持仓的最新报价与汇率；平时 App 只读缓存与轻量查询，不会频繁请求行情源。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                        )
                    }
                }

                // 关于
                AppCard {
                    Column {
                        SectionTitle("关于")
                        Spacer(Modifier.height(6.dp))
                        InfoRow("版本", BuildConfig.VERSION_NAME)
                        InfoRow("当前服务器", state.savedBaseUrl.ifBlank { "未配置" })
                        InfoRow("Token", if (state.hasToken) "已保存" else "未设置")
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "个人自用工具：健康分由确定性规则计算，不构成投资建议；AI 诊断第一版暂不提供；行情来自公开数据源，可能有延迟。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                        )
                    }
                }
            }
        }
    }
}