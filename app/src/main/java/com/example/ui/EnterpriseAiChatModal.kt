package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.EnterpriseChatUiState
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun EnterpriseAiChatModal(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.93f)
                .testTag("enterprise_ai_chat_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = CleanSurface),
            border = BorderStroke(1.5.dp, CleanBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            EnterpriseAiChatContent(
                viewModel = viewModel,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
fun EnterpriseAiChatContent(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedRole by viewModel.selectedAiRole.collectAsStateWithLifecycle()
    val messages by viewModel.enterpriseChatMessages.collectAsStateWithLifecycle()
    val uiState by viewModel.enterpriseChatUiState.collectAsStateWithLifecycle()
    val selectedCurrency by viewModel.selectedCurrency.collectAsStateWithLifecycle()
    val selectedRail by viewModel.selectedPaymentRail.collectAsStateWithLifecycle()
    val cartItems by viewModel.terminalCartItems.collectAsStateWithLifecycle()
    val totalSalesCount by viewModel.totalSalesCount.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val isBusy = uiState is EnterpriseChatUiState.Loading || uiState is EnterpriseChatUiState.Streaming

    LaunchedEffect(messages.size, uiState) {
        val totalItems = messages.size + if (uiState is EnterpriseChatUiState.Streaming) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem((totalItems - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Header
        Surface(
            color = CleanSurfaceSecondary,
            border = BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(CleanPrimaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Gemini Enterprise Copilot",
                                tint = CleanPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Gemini Enterprise Copilot",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = CleanPrimaryContainer
                                ) {
                                    Text(
                                        text = selectedRole.modelTierLabel,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = "Firebase App Check Protected",
                                    tint = CleanTertiary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "App Check • SQLite Memory",
                                    fontSize = 10.sp,
                                    color = CleanTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                viewModel.closeEnterpriseAiChat()
                                viewModel.openDepartmentWorkflows()
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("ai_open_department_hub_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Hub,
                                contentDescription = "Afdelingswerkstromen",
                                tint = CleanPrimary
                            )
                        }
                        IconButton(
                            onClick = { viewModel.clearEnterpriseAiRoleHistory() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("ai_chat_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Clear Thread",
                                tint = CleanTextSecondary
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("ai_chat_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Copilot",
                                tint = CleanTextPrimary
                            )
                        }
                    }
                }

                // Role / Model Switcher
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(EnterpriseAiRole.values()) { role ->
                        val isSelected = role == selectedRole
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.selectEnterpriseAiRole(role) },
                            label = {
                                Text(
                                    text = "${role.displayTitle} (${role.badgeLabel})",
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("ai_role_chip_${role.roleKey}")
                        )
                    }
                }

                // Live Telemetry Grounding Strip
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CleanSurfaceVariant,
                    border = BorderStroke(1.dp, CleanBorderSubtle)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null,
                            tint = CleanSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Live Context: ${selectedCurrency.code} • ${selectedRail?.name ?: "Card"} • ${cartItems.sumOf { it.quantity }} SKU(s) in cart • $totalSalesCount SQL sales",
                            fontSize = 11.sp,
                            color = CleanTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Error Banner (surfaces real Firebase AI Logic / App Check errors)
        if (uiState is EnterpriseChatUiState.Error) {
            val errorMsg = (uiState as EnterpriseChatUiState.Error).message
            Surface(
                color = CleanDangerContainer,
                border = BorderStroke(1.dp, CleanDanger.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("ai_chat_error_banner"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = "AI Error",
                        tint = CleanDanger,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = errorMsg,
                        fontSize = 12.sp,
                        color = CleanDanger,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { viewModel.dismissEnterpriseAiError() },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Dismiss", color = CleanDanger, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Scrollable Multi-Turn Conversation Thread
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && uiState !is EnterpriseChatUiState.Streaming && uiState !is EnterpriseChatUiState.Loading) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CleanPrimaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, CleanPrimary.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = selectedRole.displayTitle,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanOnPrimaryContainer
                            )
                            Text(
                                text = "Multi-turn history is stored locally in Room SQLite and grounded in real-time GlobalMarket Pro currency, SKU cart, and ledger telemetry.",
                                fontSize = 12.sp,
                                color = CleanTextSecondary
                            )
                            Text(
                                text = "Quick Enterprise Prompts",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanPrimary,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }

                itemsIndexed(selectedRole.starterPrompts) { index, promptText ->
                    OutlinedButton(
                        onClick = { viewModel.sendEnterpriseAiPrompt(promptText) },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, CleanBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ai_starter_prompt_$index")
                    ) {
                        Text(
                            text = promptText,
                            fontSize = 12.sp,
                            color = CleanTextPrimary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                EnterpriseChatBubble(message = msg)
            }

            if (uiState is EnterpriseChatUiState.Loading) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CleanSurfaceVariant,
                            border = BorderStroke(1.dp, CleanBorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = CleanPrimary
                                )
                                Text(
                                    text = "Connecting to ${selectedRole.modelTierLabel}...",
                                    fontSize = 12.sp,
                                    color = CleanTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            if (uiState is EnterpriseChatUiState.Streaming) {
                val streamingText = (uiState as EnterpriseChatUiState.Streaming).partialText
                item {
                    EnterpriseChatBubble(
                        message = EnterpriseChatMessageEntity(
                            id = -999L,
                            roleKey = selectedRole.roleKey,
                            senderRole = "model",
                            modelName = selectedRole.modelId,
                            messageText = streamingText
                        ),
                        isStreaming = true
                    )
                }
            }
        }

        // Composer Footer
        Surface(
            color = CleanSurfaceSecondary,
            border = BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = "Ask ${selectedRole.displayTitle}...",
                            fontSize = 13.sp
                        )
                    },
                    maxLines = 3,
                    singleLine = false,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputText.isNotBlank() && !isBusy) {
                                val toSend = inputText
                                inputText = ""
                                viewModel.sendEnterpriseAiPrompt(toSend)
                            }
                        }
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_chat_input")
                )

                FilledIconButton(
                    onClick = {
                        if (inputText.isNotBlank() && !isBusy) {
                            val toSend = inputText
                            inputText = ""
                            viewModel.sendEnterpriseAiPrompt(toSend)
                        }
                    },
                    enabled = inputText.isNotBlank() && !isBusy,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = CleanPrimary,
                        contentColor = CleanOnPrimary
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("ai_chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send Prompt"
                    )
                }
            }
        }
    }
}

@Composable
private fun EnterpriseChatBubble(
    message: EnterpriseChatMessageEntity,
    isStreaming: Boolean = false
) {
    val isUser = message.senderRole == "user"
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 310.dp),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = if (isUser) CleanPrimary else CleanSurfaceVariant,
            border = if (isUser) null else BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isUser) "Merchant Operator" else message.modelName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = if (isUser) FontFamily.Default else FontFamily.Monospace,
                        color = if (isUser) CleanOnPrimary.copy(alpha = 0.85f) else CleanPrimary
                    )
                    if (isStreaming) {
                        Text(
                            text = "• Streaming",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTertiary
                        )
                    } else {
                        Text(
                            text = timeFormatter.format(Date(message.timestampMs)),
                            fontSize = 10.sp,
                            color = if (isUser) CleanOnPrimary.copy(alpha = 0.7f) else CleanTextMuted
                        )
                    }
                }
                Text(
                    text = message.messageText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = if (isUser) CleanOnPrimary else CleanTextPrimary
                )
            }
        }
    }
}
