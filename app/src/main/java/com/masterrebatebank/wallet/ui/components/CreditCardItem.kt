/**
 * @file CreditCardItem.kt
 * @brief Compose list item for rendering a saved payment card.
 */
package com.masterrebatebank.wallet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.BrandColorManager
import com.masterrebatebank.wallet.data.CreditCard
import com.masterrebatebank.wallet.data.RidConfigManager
import com.masterrebatebank.wallet.nfc.AidDatabase

/**
 * @brief Render a saved card as a tappable gradient card.
 * @param card Card entity to display.
 * @param onClick Callback invoked when the card is tapped.
 * @param modifier Optional Compose modifier.
 */
@Composable
fun CreditCardItem(
    card: CreditCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cardColors = getCardColors(card)
    val displayName = card.cardName.ifBlank { card.cardBrand }
    val hasExpiry = card.aidList.any { it.hasExpiry }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.linearGradient(colors = cardColors)
                )
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                // Header row with card name and pinned indicator.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = displayName,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (card.pinned) {
                        Surface(
                            color = Color.White.copy(alpha = 0.18f),
                            contentColor = Color.White,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = stringResource(R.string.card_pinned_badge),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = stringResource(R.string.card_pinned_badge),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Masked card number.
                Text(
                    text = card.getMaskedCardNumber(),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 2.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Footer row with optional expiry and application labels.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (hasExpiry) {
                        Column {
                            Text(
                                text = stringResource(R.string.card_expiry_label),
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 12.sp
                            )
                            Text(
                                text = card.getFormattedExpiry(),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        val sortedAids = card.aidList.sortedBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
                        sortedAids.forEach { aidInfo ->
                            val isTop = aidInfo == sortedAids.first() && sortedAids.size > 1
                            Text(
                                text = aidInfo.label.ifBlank { stringResource(R.string.unknown) } + if (isTop) " ★" else "",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * @brief Resolve card background colors by RID for single or dual-brand cards.
 * @param card Card whose AID list determines the colors.
 * @return One or two colors used by the card gradient.
 */
private fun getCardColors(card: CreditCard): List<Color> {
    val defaultColor = Color(0xFF607D8B)
    val defaultDark = Color(0xFF455A64)

    val sortedAids = card.aidList.sortedBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
    val ridColorMap = linkedMapOf<String, Color>()
    for (aidInfo in sortedAids) {
        val rid = BrandColorManager.extractRid(aidInfo.aid)
        val brand = AidDatabase.lookupByAid(aidInfo.aid)
        val colorKey = brand?.aidPrefix?.uppercase() ?: rid
        if (colorKey in ridColorMap) continue
        val hexColor = brand?.color ?: RidConfigManager.getColor(rid)
        if (hexColor != null) {
            try {
                ridColorMap[colorKey] = Color(android.graphics.Color.parseColor(hexColor))
            } catch (_: Exception) {}
        }
        if (ridColorMap.size >= 2) break
    }

    return when {
        ridColorMap.isEmpty() -> listOf(defaultColor, defaultDark)
        ridColorMap.size == 1 -> {
            val c = ridColorMap.values.first()
            listOf(c, c)
        }
        else -> ridColorMap.values.toList()
    }
}
