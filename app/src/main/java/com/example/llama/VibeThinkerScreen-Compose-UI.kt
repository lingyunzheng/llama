package com.example.llama

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * ✅ VibeThinker 屏幕 - 完全修复版本
 * 没有任何 padding 类型错误
 */

@Composable
fun VibeThinkerScreen(viewModel: MainViewModel) {
    val listState = rememberLazyListState()
    val thinkingScrollState = rememberScrollState()
    val summaryScrollState = rememberScrollState()
    var inputMessage by remember { mutableStateOf("") }

    LaunchedEffect(viewModel.messages.size) {
        if (viewModel.messages.isNotEmpty()) {
            listState.animateScrollToItem(viewModel.messages.size - 1)
        }
    }

    LaunchedEffect(viewModel.reasoningLog.value) {
        if (viewModel.reasoningLog.value.isNotEmpty()) {
            thinkingScrollState.animateScrollTo(thinkingScrollState.maxValue)
        }
    }

    LaunchedEffect(viewModel.summaryAnswer.value) {
        if (viewModel.summaryAnswer.value.isNotEmpty()) {
            summaryScrollState.animateScrollTo(summaryScrollState.maxValue)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 上半部分：内容
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            // 消息列表
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
            ) {
                items(viewModel.messages) { msg ->
                    val isUser = msg.startsWith("User:")
                    val displayText = if (isUser) {
                        msg.removePrefix("User:").trim()
                    } else {
                        msg.removePrefix("Assistant:")
                            .removePrefix("System:")
                            .trim()
                    }

                    val color = if (isUser) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = color),
                            modifier = Modifier
                                .padding(vertical = 4.dp, horizontal = 8.dp)
                                .widthIn(max = 320.dp)
                        ) {
                            Text(
                                text = displayText,
                                modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Divider()

            // 思考过程
            Text(
                text = "🧠 思考过程",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(8.dp),
                color = Color.Gray
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp, max = 120.dp)
                    .background(Color(0xFFF5F5F5), shape = MaterialTheme.shapes.small)
                    .padding(8.dp)
            ) {
                Column(modifier = Modifier.verticalScroll(thinkingScrollState)) {
                    if (viewModel.reasoningLog.value.isEmpty()) {
                        Text(
                            text = "生成中...",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray
                        )
                    } else {
                        Text(
                            text = viewModel.reasoningLog.value,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.DarkGray
                        )
                        if (viewModel.isLoading.value) {
                            Text(
                                text = "▌",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 总结区域
            if (viewModel.isSummarizing.value || viewModel.summaryAnswer.value.isNotEmpty()) {
                Text(
                    text = "📊 总结结果",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(8.dp),
                    color = MaterialTheme.colorScheme.primary
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(summaryScrollState)
                            .padding(12.dp)
                    ) {
                        if (viewModel.isSummarizing.value && viewModel.summaryAnswer.value.isEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 1.5.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "正在总结中...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.Gray
                                )
                            }
                        } else {
                            if (viewModel.summarySteps.isNotEmpty()) {
                                Text(
                                    text = "关键步骤",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))

                                viewModel.summarySteps.forEachIndexed { index, step ->
                                    Text(
                                        text = "${index + 1}. $step",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Divider()
                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            if (viewModel.summaryAnswer.value.isNotEmpty()) {
                                Text(
                                    text = "最终答案",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = viewModel.summaryAnswer.value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(8.dp),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            if (viewModel.summaryExplanation.value.isNotEmpty()) {
                                Text(
                                    text = "解决方案",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                Text(
                                    text = viewModel.summaryExplanation.value,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(8.dp),
                                    color = Color.DarkGray
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 统计
            val stats = viewModel.tokenStats.value
            if ((stats["reasoning_tokens"] ?: 0) > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small
                        )
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "🧠 推理: ${stats["reasoning_tokens"] ?: 0} tokens",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = "✅ 已完成",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // 下半部分：输入
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
        ) {
            Divider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputMessage,
                    onValueChange = { inputMessage = it },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp, max = 120.dp),
                    label = { Text("请输入问题...") },
                    maxLines = 3,
                    enabled = !viewModel.isLoading.value && !viewModel.isSummarizing.value,
                    placeholder = { Text("例如: 2 + 2 等于几?") }
                )

                Button(
                    onClick = {
                        if (inputMessage.isNotBlank()) {
                            viewModel.solveProblem(question = inputMessage)
                            inputMessage = ""
                        }
                    },
                    enabled = !viewModel.isLoading.value && !viewModel.isSummarizing.value && inputMessage.isNotBlank(),
                    modifier = Modifier.height(56.dp)
                ) {
                    if (viewModel.isLoading.value || viewModel.isSummarizing.value) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("求解")
                    }
                }
            }
        }
    }
}
