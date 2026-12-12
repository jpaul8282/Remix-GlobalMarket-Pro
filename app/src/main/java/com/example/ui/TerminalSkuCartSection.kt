package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.InventoryProductEntity
import com.example.data.ProductSkuQrResolver
import com.example.data.TerminalCartItem
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderLight
import com.example.ui.theme.CleanDanger
import com.example.ui.theme.CleanOnPrimary
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSecondary
import com.example.ui.theme.CleanSecondaryContainer
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSuccessContainer
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceSecondary
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.example.util.CurrencyFormatter
import com.example.util.QrCodeGenerator
import java.util.Locale

/**
 * Interactive Sales Terminal SKU Cart & Quick QR Scanner Strip.
 * Displays scanned product SKUs, live quantity steppers, localized unit pricing,
 * and a direct CameraX + ML Kit QR Code Scanner trigger.
 */
@Composable
fun TerminalSkuCartSection(
    cartItems: List<TerminalCartItem>,
    inventoryProducts: List<InventoryProductEntity>,
    selectedCurrencyCode: String,
    exchangeRate: Double,
    onScanQrSkuClick: () -> Unit,
    onQuickAddInventoryProduct: (InventoryProductEntity) -> Unit,
    onUpdateQuantity: (sku: String, newQuantity: Int) -> Unit,
    onRemoveItem: (sku: String) -> Unit,
    onClearCart: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalItemCount = cartItems.sumOf { it.quantity }
    val subtotalUsd = cartItems.sumOf { it.lineSubtotalUsd }
    val localizedSubtotal = CurrencyFormatter.DEFAULT.format(subtotalUsd * exchangeRate, selectedCurrencyCode)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("terminal_sku_cart_section"),
        shape = RoundedCornerShape(18.dp),
        color = CleanSurfaceVariant,
        border = BorderStroke(1.dp, CleanBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(CleanPrimaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ShoppingCart,
                            contentDescription = "Sales Terminal SKU Cart",
                            tint = CleanPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (totalItemCount > 0) {
                                "Terminal SKU Cart ($totalItemCount)"
                            } else {
                                "Quick-Add Product SKUs"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextPrimary
                        )
                        Text(
                            text = if (totalItemCount > 0) {
                                "$${String.format(Locale.US, "%.2f", subtotalUsd)} USD • $localizedSubtotal"
                            } else {
                                "Scan QR codes with CameraX & ML Kit"
                            },
                            fontSize = 11.sp,
                            color = if (totalItemCount > 0) CleanPrimary else CleanTextSecondary,
                            fontWeight = if (totalItemCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Button(
                    onClick = onScanQrSkuClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CleanPrimary,
                        contentColor = CleanOnPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_scan_sku_qr_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = "Scan SKU QR Code",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Scan SKU QR",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (cartItems.isEmpty()) {
                if (inventoryProducts.isNotEmpty()) {
                    Text(
                        text = "Tap a catalog SKU or scan its QR label:",
                        fontSize = 11.sp,
                        color = CleanTextSecondary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        inventoryProducts.take(5).forEach { product ->
                            Surface(
                                onClick = { onQuickAddInventoryProduct(product) },
                                shape = RoundedCornerShape(12.dp),
                                color = CleanSurface,
                                border = BorderStroke(1.dp, CleanBorderLight),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("terminal_quick_sku_${product.sku}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Add ${product.sku}",
                                        tint = CleanPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Column {
                                        Text(
                                            text = product.sku,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanTextPrimary
                                        )
                                        Text(
                                            text = "$${String.format(Locale.US, "%.2f", product.price)} • ${product.stockQuantity} left",
                                            fontSize = 10.sp,
                                            color = CleanTextMuted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cartItems.forEach { item ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = CleanSurface,
                            border = BorderStroke(1.dp, CleanBorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("terminal_cart_item_${item.sku}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = CleanPrimaryContainer
                                        ) {
                                            Text(
                                                text = item.sku,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = CleanPrimary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (item.isCatalogMatch) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = CleanSuccessContainer
                                            ) {
                                                Text(
                                                    text = "IN STOCK",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanSuccess,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }

                                    Text(
                                        text = item.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CleanTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Text(
                                        text = "$${String.format(Locale.US, "%.2f", item.unitPriceUsd)} ea • Line $${String.format(Locale.US, "%.2f", item.lineSubtotalUsd)}",
                                        fontSize = 11.sp,
                                        color = CleanTextSecondary
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = { onUpdateQuantity(item.sku, item.quantity - 1) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("terminal_cart_dec_${item.sku}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Remove,
                                            contentDescription = "Decrease ${item.sku} quantity",
                                            tint = CleanTextPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }

                                    Text(
                                        text = "${item.quantity}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = CleanTextPrimary,
                                        modifier = Modifier.testTag("terminal_cart_qty_${item.sku}")
                                    )

                                    IconButton(
                                        onClick = { onUpdateQuantity(item.sku, item.quantity + 1) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("terminal_cart_inc_${item.sku}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "Increase ${item.sku} quantity",
                                            tint = CleanPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { onRemoveItem(item.sku) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("terminal_cart_remove_${item.sku}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Remove ${item.sku}",
                                            tint = CleanDanger,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Synced to Terminal Subtotal",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CleanSecondary
                        )
                        TextButton(
                            onClick = onClearCart,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("terminal_cart_clear_button")
                        ) {
                            Text(
                                text = "Clear SKUs",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanDanger
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Displays a scannable ZXing QR Code label for an inventory SKU so merchants can
 * verify or print product QR tags compatible with the CameraX + ML Kit scanner.
 */
@Composable
fun SkuQrPreviewDialog(
    product: InventoryProductEntity,
    onAddToTerminal: (InventoryProductEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val qrPayload = remember(product.sku) { ProductSkuQrResolver.buildSkuQrPayload(product.sku) }
    val qrBitmap: Bitmap? = remember(qrPayload) {
        QrCodeGenerator.generateQrBitmap(qrPayload, size = 480)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = CleanSurface,
            border = BorderStroke(1.dp, CleanBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sku_qr_preview_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = null,
                            tint = CleanPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Product SKU QR Label",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextPrimary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close SKU QR Preview",
                            tint = CleanTextSecondary
                        )
                    }
                }

                if (qrBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CleanSurfaceSecondary,
                        border = BorderStroke(1.dp, CleanBorder)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR Code for SKU ${product.sku}",
                            modifier = Modifier
                                .padding(14.dp)
                                .size(190.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CleanPrimaryContainer
                ) {
                    Text(
                        text = qrPayload,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = CleanPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Text(
                    text = product.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = CleanTextPrimary
                )
                Text(
                    text = "SKU: ${product.sku} • $${String.format(Locale.US, "%.2f", product.price)} USD • ${product.stockQuantity} in stock",
                    fontSize = 12.sp,
                    color = CleanTextSecondary
                )

                Button(
                    onClick = {
                        onAddToTerminal(product)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Inventory2,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add SKU to Sales Terminal", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}
