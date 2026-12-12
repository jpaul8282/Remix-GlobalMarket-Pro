package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.EnterpriseAiRole
import com.example.ui.theme.*
import com.example.util.CurrencyFormatter
import java.text.SimpleDateFormat
import java.util.*

private data class SqlTableOverview(
    val tableName: String,
    val entityName: String,
    val rowCount: Int,
    val purpose: String
)

@Composable
fun EnterpriseSqlInspectorModal(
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
                .fillMaxHeight(0.92f)
                .testTag("enterprise_sql_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = CleanSurface),
            border = BorderStroke(1.5.dp, CleanBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            EnterpriseSqlInspectorContent(
                viewModel = viewModel,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
fun EnterpriseSqlInspectorContent(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val transactionLogs by viewModel.transactionLogs.collectAsStateWithLifecycle()
    val scannedProducts by viewModel.scannedProducts.collectAsStateWithLifecycle()
    val historyRecords by viewModel.transactionHistoryRecords.collectAsStateWithLifecycle()
    val inventoryProducts by viewModel.inventoryProducts.collectAsStateWithLifecycle()
    val salesTransactions by viewModel.salesTransactions.collectAsStateWithLifecycle()
    val payoutWires by viewModel.payoutWireHistory.collectAsStateWithLifecycle()
    val aiChatCount by viewModel.enterpriseChatTotalCount.collectAsStateWithLifecycle()
    val simulatedPaymentCount by viewModel.simulatedPaymentCount.collectAsStateWithLifecycle()
    val firestoreState by viewModel.firestorePayoutStreamState.collectAsStateWithLifecycle()
    val totalSalesUsd by viewModel.totalSalesInUsd.collectAsStateWithLifecycle()

    var selectedSection by remember { mutableIntStateOf(0) } // 0: Tables, 1: Sales Ledger Rows, 2: Inventory SKUs
    var searchQuery by remember { mutableStateOf("") }

    val tables = remember(
        transactions.size,
        transactionLogs.size,
        scannedProducts.size,
        historyRecords.size,
        inventoryProducts.size,
        salesTransactions.size,
        payoutWires.size,
        aiChatCount,
        simulatedPaymentCount
    ) {
        listOf(
            SqlTableOverview("simulated_payments", "SimulatedPaymentEntity", simulatedPaymentCount, "Payment simulator settlements & FX snapshots"),
            SqlTableOverview("transactions", "TransactionEntity", transactions.size, "Primary multi-currency checkouts & subscriptions"),
            SqlTableOverview("sales_transactions", "SalesTransactionEntity", salesTransactions.size, "Localized gross & USD sales ledger"),
            SqlTableOverview("inventory_products", "InventoryProductEntity", inventoryProducts.size, "Catalog SKUs, barcodes & stock quantities"),
            SqlTableOverview("transaction_logs", "TransactionLogEntity", transactionLogs.size, "POS scans & payment telemetry events"),
            SqlTableOverview("scanned_products", "ScannedProductEntity", scannedProducts.size, "Barcode / QR captured products"),
            SqlTableOverview("transaction_history", "TransactionHistoryEntity", historyRecords.size, "Dated settlement history"),
            SqlTableOverview("payout_wires", "PayoutWireEntity", payoutWires.size, "Bank wire & Stripe payout disbursements"),
            SqlTableOverview("enterprise_chat_messages", "EnterpriseChatMessageEntity", aiChatCount, "Multi-turn Gemini Copilot SQLite memory")
        )
    }

    val totalRowCount = tables.sumOf { it.rowCount }
    val cloudConnected = firestoreState is FirestorePayoutStreamState.Live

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
                                imageVector = Icons.Default.Storage,
                                contentDescription = "Room SQLite Database",
                                tint = CleanPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "SQLite & Cloud Ledger",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = "Room SQLite v8 • $totalRowCount total rows • ${CurrencyFormatter.DEFAULT.format(totalSalesUsd ?: 0.0, "USD")}",
                                fontSize = 11.sp,
                                color = CleanTextSecondary
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("sql_inspector_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close SQL Inspector",
                            tint = CleanTextPrimary
                        )
                    }
                }

                // Cloud Firestore Sync Status Banner
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (cloudConnected) CleanTertiaryContainer else CleanSurfaceVariant,
                    border = BorderStroke(1.dp, if (cloudConnected) CleanTertiary.copy(alpha = 0.4f) else CleanBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (cloudConnected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                contentDescription = "Cloud Sync Status",
                                tint = if (cloudConnected) CleanTertiary else CleanTextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (cloudConnected) {
                                    "Cloud Firestore Sync Active alongside on-device Room SQLite"
                                } else {
                                    "On-device Room SQLite active • Cloud Firestore streams when signed in"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = CleanTextPrimary
                            )
                        }
                    }
                }

                // Section Switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("SQL Tables", "Sales Rows", "Inventory SKUs").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = selectedSection == idx,
                            onClick = { selectedSection = idx },
                            label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("sql_inspector_tab_$idx")
                        )
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter tables, SKU, or customer...", fontSize = 12.sp) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search SQL",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sql_inspector_search_input")
                )
            }
        }

        // Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .testTag("sql_inspector_list"),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (selectedSection) {
                0 -> {
                    val filtered = tables.filter {
                        searchQuery.isBlank() ||
                            it.tableName.contains(searchQuery, ignoreCase = true) ||
                            it.entityName.contains(searchQuery, ignoreCase = true)
                    }
                    items(filtered, key = { it.tableName }) { tbl ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = CleanSurfaceVariant,
                            border = BorderStroke(1.dp, CleanBorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = tbl.tableName,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = CleanPrimary
                                    )
                                    Text(
                                        text = tbl.purpose,
                                        fontSize = 11.sp,
                                        color = CleanTextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CleanPrimaryContainer
                                ) {
                                    Text(
                                        text = "${tbl.rowCount} rows",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanOnPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                1 -> {
                    val dateFormat = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
                    val filteredSales = salesTransactions.filter {
                        searchQuery.isBlank() ||
                            it.customerName.contains(searchQuery, ignoreCase = true) ||
                            it.currency.contains(searchQuery, ignoreCase = true) ||
                            it.transactionReference.contains(searchQuery, ignoreCase = true)
                    }
                    if (filteredSales.isEmpty()) {
                        item {
                            Text(
                                text = "No sales rows recorded yet. Run a terminal checkout or seed sample sales.",
                                fontSize = 12.sp,
                                color = CleanTextSecondary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        items(filteredSales, key = { it.id }) { row ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = CleanSurfaceVariant,
                                border = BorderStroke(1.dp, CleanBorderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${row.customerName} • ${row.paymentMethod}",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanTextPrimary
                                        )
                                        Text(
                                            text = "${row.transactionReference} • ${dateFormat.format(Date(row.timestamp))}",
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = CleanTextSecondary
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = CurrencyFormatter.DEFAULT.format(row.totalAmount, row.currency),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanPrimary
                                        )
                                        Text(
                                            text = row.paymentStatus,
                                            fontSize = 10.sp,
                                            color = CleanTertiary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val filteredSkus = inventoryProducts.filter {
                        searchQuery.isBlank() ||
                            it.sku.contains(searchQuery, ignoreCase = true) ||
                            it.name.contains(searchQuery, ignoreCase = true)
                    }
                    items(filteredSkus, key = { it.id }) { prod ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = CleanSurfaceVariant,
                            border = BorderStroke(1.dp, CleanBorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prod.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanTextPrimary
                                    )
                                    Text(
                                        text = "SKU ${prod.sku} • ${prod.category}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = CleanTextSecondary
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = CurrencyFormatter.DEFAULT.format(prod.price, prod.currency),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanPrimary
                                    )
                                    Text(
                                        text = "Stock: ${prod.stockQuantity}",
                                        fontSize = 11.sp,
                                        color = CleanTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Footer CTA: Audit SQL Ledger with Gemini 4 Argon Risk Auditor
        Surface(
            color = CleanSurfaceSecondary,
            border = BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.selectEnterpriseAiRole(EnterpriseAiRole.RISK_COMPLIANCE_AUDITOR)
                        onDismiss()
                        viewModel.openEnterpriseAiChat()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CleanPrimary,
                        contentColor = CleanOnPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sql_inspector_audit_with_ai_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Audit SQL & Firestore Posture with Gemini",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
