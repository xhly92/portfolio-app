package com.pfapp.portfolio.feature.portfolio

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.OnChipDark

@Composable
fun PortfolioManageScreen(
    onBack: () -> Unit,
    onDone: (message: String) -> Unit,
    onDeleted: (message: String) -> Unit,
    vm: PortfolioViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showDelete by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(snackbarHost = { AppSnackbarHost(snackbarHostState) }, containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            PageHeader(title = if (vm.isEdit) "编辑组合" else "新建组合", onBack = onBack)
            if (state.loading) {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    AppCard {
                        Column {
                            OutlinedTextField(
                                value = state.name,
                                onValueChange = vm::onNameChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("组合名称（1–64 个字符）") },
                                placeholder = { Text("例如：美股长持 / A股红利") },
                                singleLine = true,
                                isError = state.error != null,
                                shape = RoundedCornerShape(14.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            Text("基准币种", fontSize = 13.sp, color = TextSecondary)
                            Spacer(Modifier.height(6.dp))
                            SegmentedTabs(
                                options = listOf("CNY 人民币", "USD 美元"),
                                selectedIndex = if (state.baseCurrency == "CNY") 0 else 1,
                                onSelect = { vm.onBaseCurrencyChange(if (it == 0) "CNY" else "USD") },
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "基准币种用于该组合的汇总与每日快照计价，不会改变持仓本身的价格币种；全局展示币种在「设置」里切换。",
                                fontSize = 12.sp,
                                color = TextTertiary,
                            )
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                    val err = state.error
                    if (err != null) {
                        Spacer(Modifier.height(10.dp))
                        Text(err, fontSize = 13.sp, color = ErrorRed)
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { vm.save(onDone) },
                        enabled = !state.saving && state.name.trim().isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                    ) {
                        if (state.saving) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = OnChipDark, strokeWidth = 2.dp)
                        } else {
                            Text(if (vm.isEdit) "保存修改" else "创建组合", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (vm.isEdit) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = { showDelete = true },
                            enabled = !state.saving,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("删除该组合", color = ErrorRed) }
                    }
                }
            }
        }
    }

    if (showDelete) {
        ConfirmDialog(
            title = "删除组合",
            text = "将同时删除该组合的全部持仓与历史快照，且不可恢复。确定删除吗？",
            confirmText = "删除",
            onConfirm = {
                showDelete = false
                vm.delete(onDeleted)
            },
            onDismiss = { showDelete = false },
        )
    }
}
