package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.model.AppSettings
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoSegmented
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.launch

@Composable
fun AiSettingsScreen(
    store: LocalStore,
    aiClient: AiClient,
    onSaved: (LocalStoreData) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(store.read().settings) }
    var testingProvider by remember { mutableStateOf("") }

    fun testProvider(provider: String) {
        onSaved(store.updateSettings { settings })
        val p = if (provider == "zhipu") settings.zhipu else settings.deepseek
        testingProvider = provider
        scope.launch {
            runCatching { aiClient.testConnection(p) }
                .onSuccess { ms ->
                    testingProvider = ""
                    onToast("${p.name} 连接成功 (${ms}ms)")
                }
                .onFailure { err ->
                    testingProvider = ""
                    onToast("连接失败：${err.message}")
                }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active AI Provider Routing
        ArcoCard {
            Text("当前默认 AI 教练引擎", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
            Spacer(Modifier.height(4.dp))
            Text("参考 ReadCraft 双模型架构，所有 API Key 100% 仅保存在本机", fontSize = 12.sp, color = arco.text3)
            Spacer(Modifier.height(10.dp))
            ArcoSegmented(
                options = listOf(
                    "deepseek" to "DeepSeek (${settings.deepseek.model})",
                    "zhipu" to "智谱 (${settings.zhipu.model})"
                ),
                selectedKey = settings.activeAiProvider,
                onSelect = { settings = settings.copy(activeAiProvider = it) }
            )
        }

        // DeepSeek Profile
        ArcoCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DeepSeek（主力配置）", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.blue)
                    Text("默认 deepseek-chat，支持切换 deepseek-reasoner", fontSize = 12.sp, color = arco.text3)
                }
                TestBadgeBtn(testing = testingProvider == "deepseek") { testProvider("deepseek") }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.deepseek.baseUrl,
                onValueChange = { settings = settings.copy(deepseek = settings.deepseek.copy(baseUrl = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Base URL") }
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.deepseek.apiKey,
                onValueChange = { settings = settings.copy(deepseek = settings.deepseek.copy(apiKey = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text("DeepSeek API Key（仅存本机）") }
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.deepseek.model,
                onValueChange = { settings = settings.copy(deepseek = settings.deepseek.copy(model = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("分析模型名称") }
            )
        }

        // Zhipu GLM Coding Plan Profile
        ArcoCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("智谱 GLM Coding Plan", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                    Text("默认 Coding Plan 通道，可一键切换标准端点", fontSize = 12.sp, color = arco.text3)
                }
                TestBadgeBtn(testing = testingProvider == "zhipu") { testProvider("zhipu") }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.zhipu.baseUrl,
                onValueChange = { settings = settings.copy(zhipu = settings.zhipu.copy(baseUrl = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Base URL") }
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EndpointChip("Coding Plan 端点") {
                    settings = settings.copy(zhipu = settings.zhipu.copy(baseUrl = "https://open.bigmodel.cn/api/coding/paas/v4"))
                }
                EndpointChip("标准开放平台端点") {
                    settings = settings.copy(zhipu = settings.zhipu.copy(baseUrl = "https://open.bigmodel.cn/api/paas/v4"))
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.zhipu.apiKey,
                onValueChange = { settings = settings.copy(zhipu = settings.zhipu.copy(apiKey = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text("智谱 Coding Plan API Key") }
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.zhipu.model,
                onValueChange = { settings = settings.copy(zhipu = settings.zhipu.copy(model = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("分析模型名称") }
            )
        }

        // OpenDota Source Settings
        ArcoCard {
            Text("OpenDota 战绩数据源", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.openDotaBaseUrl,
                onValueChange = { settings = settings.copy(openDotaBaseUrl = it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("OpenDota Base URL") }
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.openDotaApiKey,
                onValueChange = { settings = settings.copy(openDotaApiKey = it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("OpenDota API Key（可选）") }
            )
        }

        Button(
            onClick = {
                val cleaned: AppSettings = settings.copy(
                    openDotaBaseUrl = settings.openDotaBaseUrl.trim().ifBlank { "https://api.opendota.com/api" },
                    openDotaApiKey = settings.openDotaApiKey.trim()
                )
                onSaved(store.updateSettings { cleaned })
                onToast("全部模型与数据源配置已保存到本机")
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text("保存全部配置", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun TestBadgeBtn(testing: Boolean, onClick: () -> Unit) {
    val arco = LocalArco.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (testing) arco.fill2 else arco.blueBg)
            .clickable(enabled = !testing) { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = if (testing) "测速中..." else "⚡ 测速",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (testing) arco.text3 else arco.blue
        )
    }
}

@Composable
private fun EndpointChip(label: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(arco.fill2)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, fontSize = 12.sp, color = arco.text2)
    }
}
