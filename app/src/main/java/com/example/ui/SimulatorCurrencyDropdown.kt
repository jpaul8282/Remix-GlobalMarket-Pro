package com.example.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Currency
import com.example.data.CurrencyRepository
import com.example.data.StripeCurrencyRepository
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderSubtle
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.example.ui.theme.StripeIndigo
import com.example.ui.theme.StripeIndigoContainer
import com.example.util.CurrencyFormatter
import java.util.Locale

/**
 * Main-screen Dropdown UI component backed by [CurrencyRepository] allowing users
 * to pick any supported Stripe currency (code + symbol) for simulated transactions.
 */
@Composable
fun SimulatorCurrencyDropdownCard(
    selectedCurrencyCode: String,
    liveRates: Map<String, Double>,
    baseAmountUsd: Double,
    onSelectCurrency: (Currency) -> Unit,
    modifier: Modifier = Modifier,
    currencyRepository: CurrencyRepository = StripeCurrencyRepository.DEFAULT,
    currencies: List<Currency> = currencyRepository.getSupportedStripeCurrencies()
) {
    var isExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val activeCurrency = remember(selectedCurrencyCode, currencies) {
        currencies.firstOrNull { it.code.equals(selectedCurrencyCode, ignoreCase = true) }
            ?: currencies.firstOrNull()
            ?: Currency(code = "EUR", symbol = "€", name = "Euro")
    }

    val filteredCurrencies = remember(searchQuery, currencies) {
        val clean = searchQuery.trim().lowercase(Locale.US)
        if (clean.isBlank()) {
            currencies
        } else {
            currencies.filter { c ->
                c.code.lowercase(Locale.US).contains(clean) ||
                    c.symbol.lowercase(Locale.US).contains(clean) ||
                    c.name.lowercase(Locale.US).contains(clean) ||
                    c.defaultCountry.lowercase(Locale.US).contains(clean)
            }
        }
    }

    val activeRate = liveRates[activeCurrency.code] ?: activeCurrency.exchangeRate
    val convertedSample = baseAmountUsd * activeRate
    val formattedSample = remember(convertedSample, activeCurrency.code) {
        CurrencyFormatter.DEFAULT.format(convertedSample, activeCurrency.code)
    }
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        label = "dropdownArrowRotation"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("main_simulator_currency_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CleanSurface),
        border = BorderStroke(1.dp, CleanBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SIMULATED TRANSACTION CURRENCY",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = CleanTextMuted,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = "1 USD = ${String.format(Locale.US, "%.4f", activeRate)} ${activeCurrency.code} • Est: $formattedSample",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CleanSuccess,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("main_simulator_currency_rate_preview")
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = StripeIndigoContainer,
                    border = BorderStroke(1.dp, StripeIndigo.copy(alpha = 0.3f))
                ) {
                    Text(
                        text = "${currencies.size} Currencies",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = StripeIndigo,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    onClick = { isExpanded = true },
                    shape = RoundedCornerShape(16.dp),
                    color = CleanSurfaceVariant,
                    border = BorderStroke(
                        width = if (isExpanded) 1.5.dp else 1.dp,
                        color = if (isExpanded) CleanPrimary else CleanBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 54.dp)
                        .testTag("main_simulator_currency_dropdown")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CurrencyCoinEmblem(
                                currencyCode = activeCurrency.code,
                                size = 32.dp,
                                selected = true
                            )
                            Text(
                                text = activeCurrency.flagEmoji,
                                fontSize = 18.sp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${activeCurrency.code} (${activeCurrency.symbol})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanTextPrimary,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${activeCurrency.name} • ${activeCurrency.defaultCountry}",
                                    fontSize = 11.sp,
                                    color = CleanTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select simulated transaction currency",
                            tint = CleanPrimary,
                            modifier = Modifier
                                .size(24.dp)
                                .rotate(arrowRotation)
                        )
                    }
                }

                DropdownMenu(
                    expanded = isExpanded,
                    onDismissRequest = { isExpanded = false },
                    modifier = Modifier
                        .width(320.dp)
                        .background(CleanSurface)
                        .testTag("main_currency_dropdown_menu")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    text = "Search code, symbol, or country...",
                                    fontSize = 12.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "Search currencies",
                                    tint = CleanPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear search",
                                            tint = CleanTextMuted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("main_currency_dropdown_search"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = CleanPrimary,
                                unfocusedBorderColor = CleanBorder,
                                focusedContainerColor = CleanSurfaceVariant,
                                unfocusedContainerColor = CleanSurfaceVariant
                            )
                        )
                    }

                    HorizontalDivider(color = CleanBorderSubtle)

                    if (filteredCurrencies.isEmpty()) {
                        Text(
                            text = "No Stripe currency matched \"$searchQuery\".",
                            fontSize = 12.sp,
                            color = CleanTextSecondary,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .testTag("main_currency_dropdown_list")
                            ) {
                                filteredCurrencies.forEach { currency ->
                                    val isSelected = currency.code.equals(activeCurrency.code, ignoreCase = true)
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "${currency.flagEmoji} ${currency.code} (${currency.symbol})",
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                                        color = if (isSelected) CleanPrimary else CleanTextPrimary,
                                                        maxLines = 1
                                                    )
                                                    Text(
                                                        text = currency.name,
                                                        fontSize = 11.sp,
                                                        color = CleanTextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        },
                                        leadingIcon = {
                                            CurrencyCoinEmblem(
                                                currencyCode = currency.code,
                                                size = 26.dp,
                                                selected = isSelected
                                            )
                                        },
                                        trailingIcon = {
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = "Selected currency",
                                                    tint = CleanPrimary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            } else {
                                                Text(
                                                    text = currency.symbol,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanTextMuted
                                                )
                                            }
                                        },
                                        onClick = {
                                            onSelectCurrency(currency)
                                            searchQuery = ""
                                            isExpanded = false
                                        },
                                        modifier = Modifier
                                            .background(
                                                if (isSelected) CleanPrimaryContainer.copy(alpha = 0.35f)
                                                else CleanSurface
                                            )
                                            .testTag("main_currency_dropdown_item_${currency.code}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
