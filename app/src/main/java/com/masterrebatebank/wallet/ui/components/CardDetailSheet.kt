/**
 * @file CardDetailSheet.kt
 * @brief Bottom sheet UI for displaying and editing saved card details.
 */
package com.masterrebatebank.wallet.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.AidInfo
import com.masterrebatebank.wallet.data.BrandColorManager
import com.masterrebatebank.wallet.data.CreditCard

/**
 * @brief Render the card detail bottom sheet.
 * @param card Card entity to display.
 * @param onDismiss Callback invoked when the sheet should close.
 * @param onDelete Optional callback invoked when the card is deleted.
 * @param onRename Optional callback invoked when the card is renamed.
 * @param modifier Optional Compose modifier.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardDetailSheet(
    card: CreditCard,
    onDismiss: () -> Unit,
    onDelete: ((CreditCard) -> Unit)? = null,
    onRename: ((Long, String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val sheetState = remember(density) {
        SheetState(
            skipPartiallyExpanded = false,
            positionalThreshold = { with(density) { 96.dp.toPx() } },
            velocityThreshold = { with(density) { 650.dp.toPx() } },
            initialValue = SheetValue.Hidden
        )
    }
    val scrollState = rememberScrollState()

    val sortedAids = remember(card.aidList) {
        card.aidList.sortedBy { if (it.priority == 0) Int.MAX_VALUE else it.priority }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
        ) {
            // Header row.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.card_detail_title),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp)
            ) {
                // Card summary information.
                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        // Editable name row.
                        if (onRename != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                InfoItem(
                                    label = stringResource(R.string.name),
                                    value = card.cardName.ifBlank { card.cardBrand.replace(",", " / ") },
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { showRenameDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.card_detail_rename),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        } else {
                            InfoItem(
                                label = stringResource(R.string.name),
                                value = card.cardName.ifBlank { card.cardBrand.replace(",", " / ") }
                            )
                        }
                        InfoItem(label = stringResource(R.string.card_detail_brand), value = card.cardBrand.replace(",", " / "))
                        InfoItem(label = stringResource(R.string.card_detail_card_number), value = card.cardNumber, fontFamily = FontFamily.Monospace)
                        // Show expiry only if at least one app has expiry.
                        if (card.aidList.any { it.hasExpiry }) {
                            InfoItem(label = stringResource(R.string.card_detail_expiry), value = card.getFormattedExpiry())
                        }
                        if (card.holderName.isNotEmpty()) {
                            InfoItem(label = stringResource(R.string.card_detail_holder), value = card.holderName)
                        }
                        InfoItem(label = stringResource(R.string.card_detail_app_count), value = "${card.aidList.size}${stringResource(R.string.card_detail_app_count_unit)}")
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Application list title.
                Text(
                    text = stringResource(R.string.card_detail_apps_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    sortedAids.forEachIndexed { index, aidInfo ->
                        ApplicationCard(
                            index = index + 1,
                            aidInfo = aidInfo,
                            brandName = BrandColorManager.getBrandNameByAid(aidInfo.aid),
                            mainCardNumber = card.cardNumber
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            // Delete button.
            if (onDelete != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.card_detail_delete_card))
                    }
                }
            } else {
                Spacer(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .height(16.dp)
                )
            }
        }
    }

    // Delete confirmation dialog.
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.card_detail_delete_card),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.card_detail_delete_confirm_message),
                    textAlign = TextAlign.Center
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete?.invoke(card)
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // Rename dialog.
    if (showRenameDialog) {
        RenameCardDialog(
            currentName = card.cardName.ifBlank { card.cardBrand.replace(",", " / ") },
            onConfirm = { newName ->
                showRenameDialog = false
                onRename?.invoke(card.id, newName)
            },
            onDismiss = { showRenameDialog = false }
        )
    }
}

/**
 * @brief Render a dialog for editing the saved card name.
 * @param currentName Current card name shown as the initial value.
 * @param onConfirm Callback invoked with the trimmed new name.
 * @param onDismiss Callback invoked when the dialog closes without saving.
 */
@Composable
private fun RenameCardDialog(
    currentName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.card_detail_rename_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.card_detail_rename_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/**
 * @brief Render details for one payment application on a card.
 * @param index Display index in the application list.
 * @param aidInfo Stored AID metadata.
 * @param brandName Display name for the payment network.
 * @param mainCardNumber Primary card number for comparison.
 */
@Composable
private fun ApplicationCard(
    index: Int,
    aidInfo: AidInfo,
    brandName: String,
    mainCardNumber: String = ""
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            // Header row with index, application name, and priority badge.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Index circle.
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Text(
                                text = "$index",
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    // Application name.
                    Text(
                        text = aidInfo.label.ifBlank { stringResource(R.string.unknown) },
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                // Priority badge.
                if (aidInfo.priority > 0) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (aidInfo.priority == 1)
                            MaterialTheme.colorScheme.primaryContainer
                        else
                            MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = if (aidInfo.priority == 1) stringResource(R.string.card_detail_priority_top) else stringResource(R.string.card_detail_priority_format, aidInfo.priority),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (aidInfo.priority == 1)
                                MaterialTheme.colorScheme.onPrimaryContainer
                            else
                                MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))

            // Detail rows.
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // AID
                Column {
                    Text(
                        text = stringResource(R.string.card_detail_aid),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = aidInfo.aid,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Payment network.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.card_detail_brand),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = brandName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Application card number, shown only when it differs from the primary card.
                if (aidInfo.cardNumber.isNotBlank() && aidInfo.cardNumber != mainCardNumber) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.card_detail_app_card_number),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = aidInfo.cardNumber,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else if (aidInfo.cardNumber.isBlank() && aidInfo.transactionCount < 0) {
                    // For non-EMV apps without a card number, show the application label.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.card_detail_app_label),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = aidInfo.label.ifBlank { brandName },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Detailed priority.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.card_detail_priority),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (aidInfo.priority > 0)
                            stringResource(R.string.card_detail_priority_format_detail, aidInfo.priority, stringResource(if (aidInfo.priority == 1) R.string.card_detail_priority_highest else R.string.card_detail_priority_lower))
                        else
                            stringResource(R.string.card_detail_priority_unspecified),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Application transaction counter.
                if (aidInfo.transactionCount >= 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.card_detail_atc),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${aidInfo.transactionCount}${stringResource(R.string.card_detail_atc_unit)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

/**
 * @brief Render one label/value row in the card details.
 * @param label Field label.
 * @param value Field value.
 * @param fontFamily Optional font family for the value.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun InfoItem(
    label: String,
    value: String,
    fontFamily: FontFamily? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 16.sp,
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium
        )
    }
}
