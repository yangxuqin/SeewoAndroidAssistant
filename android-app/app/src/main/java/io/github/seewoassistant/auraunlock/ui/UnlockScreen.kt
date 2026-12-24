package io.github.seewoassistant.auraunlock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.seewoassistant.auraunlock.net.DiscoveredBridge
import io.github.seewoassistant.auraunlock.ui.theme.AuraAmber
import io.github.seewoassistant.auraunlock.ui.theme.AuraBackground
import io.github.seewoassistant.auraunlock.ui.theme.AuraBlue
import io.github.seewoassistant.auraunlock.ui.theme.AuraGreen
import io.github.seewoassistant.auraunlock.ui.theme.AuraMuted
import io.github.seewoassistant.auraunlock.ui.theme.AuraOnSurface
import io.github.seewoassistant.auraunlock.ui.theme.AuraOutline
import io.github.seewoassistant.auraunlock.ui.theme.AuraRed
import io.github.seewoassistant.auraunlock.ui.theme.AuraSurface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ClockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockApp(vm: UnlockViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.notice, state.error) {
        val message = state.error ?: state.notice
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            vm.consumeMessages()
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            icon = { Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = AuraGreen) },
            title = { Text("确认远程解锁？") },
            text = {
                Text(
                    "将向 ${state.host}:${state.port} 发送解锁指令。\n" +
                        "请确认这是你自己的电脑。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    vm.unlock()
                }) {
                    Text("解锁", color = AuraGreen, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("取消") }
            },
            containerColor = AuraSurface,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF08101D), AuraBackground, Color(0xFF0E1A2C))
                )
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Aura 解锁",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Windows · 局域网遥控",
                                style = MaterialTheme.typography.labelMedium,
                                color = AuraMuted,
                            )
                        }
                    },
                    actions = {
                        StatusBadge(state.online, state.connecting)
                        Spacer(Modifier.width(12.dp))
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
            ) {
                item { HeroCard() }
                if (state.scanning) {
                    item { ScanningCard() }
                }
                if (state.discoveries.isNotEmpty()) {
                    item {
                        DiscoveryCard(
                            discoveries = state.discoveries,
                            onUse = vm::useDiscovery,
                            onDismiss = vm::dismissDiscoveries,
                        )
                    }
                }
                item { ConnectionCard(state, vm) }
                item { UnlockCard(state, onRequestUnlock = { showConfirm = true }, onRefresh = { vm.testConnection() }) }
                if (state.history.isNotEmpty()) {
                    item { HistoryCard(state.history, vm::clearHistory) }
                }
                item { FooterCard(state) }
            }
        }
    }
}

@Composable
private fun StatusBadge(online: Boolean?, connecting: Boolean) {
    val (label, color) = when {
        connecting -> "连接中" to AuraAmber
        online == true -> "在线" to AuraGreen
        online == false -> "离线" to AuraRed
        else -> "未连接" to AuraMuted
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun HeroCard() {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = AuraSurface.copy(alpha = 0.88f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(AuraGreen.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = AuraGreen)
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    text = "远程解锁希沃管家",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "通过 HugoAura-Enhanced 的本地锁屏控制器直接解锁，无需输入密码或激活码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = AuraMuted,
                )
            }
        }
    }
}

@Composable
private fun ScanningCard() {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = AuraSurface.copy(alpha = 0.88f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = AuraGreen,
            )
            Spacer(Modifier.width(12.dp))
            Text("正在扫描局域网…", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DiscoveryCard(
    discoveries: List<DiscoveredBridge>,
    onUse: (DiscoveredBridge) -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AuraSurface.copy(alpha = 0.92f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Computer, contentDescription = null, tint = AuraBlue)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "发现设备",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
            discoveries.forEach { device ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onUse(device) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${device.host}:${device.port}" +
                                if (device.version.isNotBlank()) " · ${device.version}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = AuraMuted,
                        )
                    }
                    Text("使用", color = AuraGreen, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(state: UiState, vm: UnlockViewModel) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AuraSurface.copy(alpha = 0.92f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, contentDescription = null, tint = AuraBlue)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "连接设置",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.host,
                    onValueChange = vm::updateHost,
                    label = { Text("电脑 IP / 主机名") },
                    placeholder = { Text("192.168.1.100") },
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Rounded.Computer, contentDescription = null, tint = AuraMuted)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = state.port,
                    onValueChange = vm::updatePort,
                    label = { Text("端口") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.width(104.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = state.token,
                onValueChange = vm::updateToken,
                label = { Text("访问令牌（可留空）") },
                placeholder = { Text("留空 = 桥未启用鉴权") },
                singleLine = true,
                visualTransformation = if (state.showToken) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = vm::toggleTokenVisible) {
                        Icon(
                            imageVector = if (state.showToken) {
                                Icons.Rounded.VisibilityOff
                            } else {
                                Icons.Rounded.Visibility
                            },
                            contentDescription = if (state.showToken) "隐藏令牌" else "显示令牌",
                            tint = AuraMuted,
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(4.dp))
            Text(
                text = "桥的 lanBridge.json 里 auth=false 时可留空；默认 auth=true 需要令牌。",
                style = MaterialTheme.typography.labelSmall,
                color = AuraMuted,
            )

            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = vm::saveAndTest,
                    enabled = !state.connecting,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AuraGreen,
                        contentColor = Color(0xFF00382B),
                    ),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    if (state.connecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF00382B),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("连接中…")
                    } else {
                        Text("保存并测试", fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = vm::scanLan,
                    enabled = !state.scanning,
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("扫描")
                }
            }

            if (state.online == true) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = AuraOutline.copy(alpha = 0.45f))
                Spacer(Modifier.height(8.dp))
                InfoRow("电脑", state.deviceName ?: "未知")
                InfoRow("桥版本", state.bridgeVersion ?: "v0.1.0")
                InfoRow(
                    label = "鉴权",
                    value = when (state.authEnabled) {
                        true -> "已启用"
                        false -> "未启用"
                        null -> "未知"
                    },
                    valueColor = when (state.authEnabled) {
                        true -> AuraGreen
                        false -> AuraAmber
                        null -> AuraMuted
                    },
                )
                InfoRow(
                    label = "锁屏控制器",
                    value = when (state.controllerReady) {
                        true -> "已就绪"
                        false -> "未就绪"
                        null -> "未知"
                    },
                    valueColor = when (state.controllerReady) {
                        true -> AuraGreen
                        false -> AuraAmber
                        null -> AuraMuted
                    },
                )
                InfoRow(
                    label = "当前锁屏",
                    value = when (state.locked) {
                        true -> "已锁屏"
                        false -> "未锁屏"
                        null -> "未知"
                    },
                    valueColor = when (state.locked) {
                        true -> AuraAmber
                        false -> AuraMuted
                        null -> AuraMuted
                    },
                )
            }
        }
    }
}

@Composable
private fun UnlockCard(
    state: UiState,
    onRequestUnlock: () -> Unit,
    onRefresh: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF10251F)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = AuraGreen)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "解锁",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRefresh, enabled = !state.connecting) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新状态")
                }
            }
            Spacer(Modifier.height(10.dp))

            Button(
                onClick = onRequestUnlock,
                enabled = state.online == true && !state.unlocking && !state.connecting,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AuraGreen,
                    contentColor = Color(0xFF00382B),
                    disabledContainerColor = AuraGreen.copy(alpha = 0.18f),
                    disabledContentColor = AuraGreen.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth().height(64.dp),
            ) {
                if (state.unlocking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF00382B),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("正在解锁…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("远程解锁", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(10.dp))
            LockStatusLine(state)
        }
    }
}

@Composable
private fun LockStatusLine(state: UiState) {
    val (text, color) = when {
        state.online == null -> "尚未连接电脑" to AuraMuted
        state.online == false -> "连接断开，请检查桥是否运行" to AuraRed
        state.controllerReady == false -> "桥已连接，但未找到锁屏控制器" to AuraAmber
        state.locked == true -> "检测到锁屏，可以远程解锁" to AuraGreen
        state.locked == false -> "当前未锁屏（无需解锁）" to AuraMuted
        else -> "状态未知" to AuraMuted
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(7.dp))
        Text(text, color = color, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun HistoryCard(history: List<HistoryItem>, onClear: () -> Unit) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AuraSurface.copy(alpha = 0.92f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = AuraBlue)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "最近操作",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) { Text("清空") }
            }
            Spacer(Modifier.height(4.dp))
            history.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (item.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = if (item.success) AuraGreen else AuraRed,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = ClockFormat.format(Date(item.time)),
                        style = MaterialTheme.typography.labelSmall,
                        color = AuraMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun FooterCard(state: UiState) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Security, contentDescription = null, tint = AuraMuted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "v0.1 · 仅解锁 · 需配合 HugoAura-Enhanced",
                style = MaterialTheme.typography.labelSmall,
                color = AuraMuted,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "令牌仅保存在本机；明文 HTTP 仅限可信局域网。",
            style = MaterialTheme.typography.labelSmall,
            color = AuraMuted,
            textAlign = TextAlign.Center,
        )
        if (state.online == null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "首次使用请先在电脑上运行 windows-bridge/install.ps1",
                style = MaterialTheme.typography.labelSmall,
                color = AuraMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: Color = AuraOnSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = AuraMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = valueColor,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(2f),
        )
    }
}
