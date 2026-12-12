package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DepartmentAnalysisUiState
import com.example.data.DepartmentAssessmentResult
import com.example.data.DepartmentWorkflowType
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun DepartmentWorkflowsModal(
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
                .testTag("department_workflows_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = CleanSurface),
            border = BorderStroke(1.5.dp, CleanBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            DepartmentWorkflowsContent(
                viewModel = viewModel,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
fun DepartmentWorkflowsContent(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedDept by viewModel.selectedDepartment.collectAsStateWithLifecycle()
    val uiState by viewModel.departmentAnalysisUiState.collectAsStateWithLifecycle()
    val history by viewModel.departmentHistory.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var intakeText by remember(selectedDept) { mutableStateOf("") }
    var showKnowledgeBase by remember(selectedDept) { mutableStateOf(false) }

    val filteredDepartments = remember(searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) {
            DepartmentWorkflowType.values().toList()
        } else {
            DepartmentWorkflowType.values().filter { dept ->
                dept.title.lowercase(Locale.getDefault()).contains(q) ||
                    dept.taskDescription.lowercase(Locale.getDefault()).contains(q) ||
                    dept.badgeLabel.lowercase(Locale.getDefault()).contains(q)
            }
        }
    }

    val isLoading = uiState is DepartmentAnalysisUiState.Loading

    Column(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        // Header
        Surface(
            color = CleanSurfaceSecondary,
            border = BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                                imageVector = Icons.Default.Hub,
                                contentDescription = "Afdelingswerkstromen",
                                tint = CleanPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Afdelingswerkstromen (12 AI-modules)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Firebase AI Logic • Gestructureerde JSON-beoordeling",
                                fontSize = 11.sp,
                                color = CleanTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("dept_modal_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Sluit afdelingswerkstromen",
                            tint = CleanTextPrimary
                        )
                    }
                }

                // Filter bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text("Zoek afdeling (bijv. IT, HR, Financiën, Claims...)", fontSize = 12.sp)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = CleanTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Wis zoekopdracht",
                                    tint = CleanTextSecondary
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dept_search_input")
                )

                // 12-department switcher
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("dept_selector_row")
                ) {
                    items(filteredDepartments, key = { it.departmentId }) { dept ->
                        val isSelected = dept == selectedDept
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.selectDepartment(dept) },
                            leadingIcon = {
                                Icon(
                                    imageVector = departmentIcon(dept),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = dept.title,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("dept_chip_${dept.departmentId}")
                        )
                    }
                }
            }
        }

        // Main Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Selected Department Card + Knowledge Base Toggle
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CleanPrimaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, CleanPrimary.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dept_active_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = departmentIcon(selectedDept),
                                    contentDescription = null,
                                    tint = CleanPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = selectedDept.title,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanOnPrimaryContainer
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = CleanPrimary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "${selectedDept.badgeLabel} • ${selectedDept.modelTierLabel}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = selectedDept.taskDescription,
                            fontSize = 13.sp,
                            color = CleanTextPrimary,
                            fontWeight = FontWeight.Medium
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { showKnowledgeBase = !showKnowledgeBase },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("dept_kb_toggle")
                            ) {
                                Icon(
                                    imageVector = if (showKnowledgeBase) Icons.Default.ExpandLess else Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (showKnowledgeBase) "Verberg regels & handboek" else "Toon ${selectedDept.knowledgeBaseTitle}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        AnimatedVisibility(visible = showKnowledgeBase) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CleanSurface,
                                border = BorderStroke(1.dp, CleanBorderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dept_kb_panel")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = selectedDept.knowledgeBaseTitle,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanPrimary
                                    )
                                    Text(
                                        text = selectedDept.knowledgeBaseRules,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        color = CleanTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sample Cases
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Voorbeeldcases (klik om in te vullen)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CleanTextSecondary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(selectedDept.sampleCases) { index, sample ->
                            AssistChip(
                                onClick = { intakeText = sample.content },
                                label = {
                                    Text(
                                        text = sample.label,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("dept_sample_${selectedDept.departmentId}_$index")
                            )
                        }
                    }
                }
            }

            // Intake Input + Action Button
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = intakeText,
                        onValueChange = { intakeText = it },
                        label = { Text("Invoer voor ${selectedDept.title}") },
                        placeholder = { Text(selectedDept.inputPlaceholder, fontSize = 12.sp) },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dept_intake_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.analyzeDepartmentCase(intakeText) },
                            enabled = !isLoading,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CleanPrimary,
                                contentColor = CleanOnPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("dept_analyze_button")
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = CleanOnPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Analyseren...", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Beoordeel met Gemini AI",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.continueDepartmentInCopilot(
                                    department = selectedDept,
                                    followUpContext = intakeText.takeIf { it.isNotBlank() }
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, CleanBorder),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("dept_open_chat_direct_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Chat,
                                contentDescription = "Open chat",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Chat", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Error Banner
            if (uiState is DepartmentAnalysisUiState.Error) {
                item {
                    val errorMsg = (uiState as DepartmentAnalysisUiState.Error).message
                    Surface(
                        color = CleanDangerContainer,
                        border = BorderStroke(1.dp, CleanDanger.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dept_error_banner")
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
                                contentDescription = "Foutmelding",
                                tint = CleanDanger
                            )
                            Text(
                                text = errorMsg,
                                fontSize = 12.sp,
                                color = CleanDanger,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.dismissDepartmentError() },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Sluiten", color = CleanDanger, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Structured Result Card
            if (uiState is DepartmentAnalysisUiState.Success) {
                val result = (uiState as DepartmentAnalysisUiState.Success).result
                item {
                    DepartmentAssessmentResultCard(
                        result = result,
                        onContinueInCopilot = {
                            val summaryPrompt = "Vervolgvraag over ${result.departmentTitle} (${result.statusBeoordeling}): " +
                                "${result.samenvatting}\nOorspronkelijke invoer: ${result.rawInput}"
                            viewModel.continueDepartmentInCopilot(selectedDept, summaryPrompt)
                        }
                    )
                }
            }

            // Recent Evaluations History
            if (history.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .testTag("dept_history_section"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Recente beoordelingen (${history.size})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextPrimary
                        )
                        history.take(5).forEach { entry ->
                            DepartmentHistoryRow(
                                entry = entry,
                                onSelect = {
                                    val matchingDept = DepartmentWorkflowType.values()
                                        .firstOrNull { it.departmentId == entry.departmentId }
                                    if (matchingDept != null) {
                                        viewModel.selectDepartment(matchingDept)
                                        intakeText = entry.rawInput
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DepartmentAssessmentResultCard(
    result: DepartmentAssessmentResult,
    onContinueInCopilot: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CleanSurfaceVariant,
        border = BorderStroke(1.5.dp, CleanPrimary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dept_result_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "AI-beoordeling: ${result.departmentTitle}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = CleanTextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CleanTertiary.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = result.statusBeoordeling,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CleanTertiary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Category & Priority pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CleanPrimaryContainer
                ) {
                    Text(
                        text = "Categorie: ${result.categorie}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CleanOnPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFFFF3E0)
                ) {
                    Text(
                        text = "Prioriteit: ${result.prioriteitOfUrgentie}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE65100),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = result.samenvatting,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = CleanTextPrimary
            )

            if (result.ontbrekendeGegevens.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CleanDangerContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, CleanDanger.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dept_missing_fields_box")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Ontbrekende gegevens / aandachtspunten",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanDanger
                        )
                        result.ontbrekendeGegevens.forEach { missing ->
                            Text(
                                text = "• $missing",
                                fontSize = 12.sp,
                                color = CleanTextPrimary
                            )
                        }
                    }
                }
            }

            if (result.aanbevolenActies.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Aanbevolen vervolgstappen & middelen",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = CleanPrimary
                    )
                    result.aanbevolenActies.forEachIndexed { idx, step ->
                        Text(
                            text = "${idx + 1}. $step",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = CleanTextPrimary
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = CleanSurface,
                border = BorderStroke(1.dp, CleanBorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Policy,
                        contentDescription = null,
                        tint = CleanSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Referentie: ${result.beleidsReferentie}",
                        fontSize = 11.sp,
                        color = CleanTextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedButton(
                onClick = onContinueInCopilot,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CleanPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("dept_continue_in_copilot_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Chat,
                    contentDescription = null,
                    tint = CleanPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Verder chatten in Gemini Copilot",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CleanPrimary
                )
            }
        }
    }
}

@Composable
private fun DepartmentHistoryRow(
    entry: DepartmentAssessmentResult,
    onSelect: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(12.dp),
        color = CleanSurface,
        border = BorderStroke(1.dp, CleanBorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${entry.departmentTitle} • ${entry.categorie}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CleanTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${entry.prioriteitOfUrgentie} | ${entry.statusBeoordeling}",
                    fontSize = 11.sp,
                    color = CleanTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = formatter.format(Date(entry.timestampMs)),
                fontSize = 11.sp,
                color = CleanTextMuted
            )
        }
    }
}

private fun departmentIcon(dept: DepartmentWorkflowType): ImageVector = when (dept) {
    DepartmentWorkflowType.IT_SUPPORT -> Icons.Default.SupportAgent
    DepartmentWorkflowType.HR_ONBOARDING -> Icons.Default.Badge
    DepartmentWorkflowType.FINANCE_PURCHASING -> Icons.Default.AccountBalanceWallet
    DepartmentWorkflowType.SALES_QUOTES -> Icons.Default.Storefront
    DepartmentWorkflowType.CUSTOMER_SERVICE -> Icons.Default.HeadsetMic
    DepartmentWorkflowType.OPERATIONAL_CONTROL -> Icons.AutoMirrored.Filled.FactCheck
    DepartmentWorkflowType.LEGAL_COMPLIANCE -> Icons.Default.Gavel
    DepartmentWorkflowType.EDUCATION_TRAINING -> Icons.Default.School
    DepartmentWorkflowType.MARKETING_CAMPAIGNS -> Icons.Default.Campaign
    DepartmentWorkflowType.FACILITIES_MAINTENANCE -> Icons.Default.Build
    DepartmentWorkflowType.INSURANCE_CLAIMS -> Icons.Default.Shield
    DepartmentWorkflowType.PROJECT_MANAGEMENT -> Icons.Default.Assignment
}
