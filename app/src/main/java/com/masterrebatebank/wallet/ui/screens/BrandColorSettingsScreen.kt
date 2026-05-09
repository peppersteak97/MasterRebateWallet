/**
 * @file BrandColorSettingsScreen.kt
 * @brief Compose settings UI for payment network brand colors.
 */
package com.masterrebatebank.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.BrandColorManager
import com.masterrebatebank.wallet.data.RidConfigManager
import com.masterrebatebank.wallet.viewmodel.CardViewModel

/**
 * @brief Render the brand color customization screen.
 * @param viewModel ViewModel exposing brand color state and actions.
 * @param onBack Callback invoked when navigating back.
 * @param modifier Optional Compose modifier.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandColorSettingsScreen(
    viewModel: CardViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val allRids by viewModel.allKnownRids.collectAsState()
    val allDynamicBrands by viewModel.allDynamicBrands.collectAsState()
    var editingRid by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.brand_color_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        modifier = modifier
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Description card.
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(
                        text = stringResource(R.string.brand_color_description),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            // Built-in brands.
            item {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.brand_color_known_brands),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            items(allRids) { rid ->
                val isFixed = BrandColorManager.isFixedColor(rid)
                if (!isFixed) {
                    BrandColorItem(
                        rid = rid,
                        brandName = BrandColorManager.getBrandName(rid),
                        defaultColor = RidConfigManager.getColor(rid),
                        onColorClick = { editingRid = rid },
                        onReset = { viewModel.resetBrandColor(rid) }
                    )
                }
            }

            // Dynamically discovered brands.
            if (allDynamicBrands.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.brand_color_dynamic_brands),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                items(allDynamicBrands) { brand ->
                    DynamicBrandColorItem(
                        brand = brand,
                        onColorClick = { editingRid = brand.rid },
                        onReset = { viewModel.resetBrandColor(brand.rid) }
                    )
                }
            }
        }
    }

    // Color picker dialog.
    editingRid?.let { rid ->
        val dynamicBrand = allDynamicBrands.find { it.rid == rid }
        val brandName = dynamicBrand?.name ?: BrandColorManager.getBrandName(rid)
        val currentColor = dynamicBrand?.color ?: RidConfigManager.getColor(rid) ?: "#607D8B"

        ColorPickerDialog(
            brandName = brandName,
            currentColor = currentColor,
            onColorSelected = { color ->
                viewModel.setBrandColor(rid, color)
                editingRid = null
            },
            onDismiss = { editingRid = null }
        )
    }
}

/**
 * @brief Render one configurable built-in brand color row.
 * @param rid RID represented by the row.
 * @param brandName Localized brand name.
 * @param defaultColor Default hex color for the brand.
 * @param onColorClick Callback invoked when selecting the row.
 * @param onReset Callback invoked when resetting the color.
 */
@Composable
private fun BrandColorItem(
    rid: String,
    brandName: String,
    defaultColor: String?,
    onColorClick: () -> Unit,
    onReset: () -> Unit
) {
    val displayColor = defaultColor ?: "#607D8B"
    val colorInt = try {
        Color(android.graphics.Color.parseColor(displayColor))
    } catch (_: Exception) {
        Color(0xFF607D8B)
    }

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onColorClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Color swatch.
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colorInt)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
                Column {
                    Text(
                        text = brandName,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                    Text(
                        text = rid,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Reset button for built-in brands.
            if (defaultColor != null) {
                IconButton(
                    onClick = onReset,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.brand_color_reset),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * @brief Render one configurable dynamically discovered brand color row.
 * @param brand Dynamic brand metadata.
 * @param onColorClick Callback invoked when selecting the row.
 * @param onReset Callback invoked when resetting the color.
 */
@Composable
private fun DynamicBrandColorItem(
    brand: com.masterrebatebank.wallet.data.DynamicBrandManager.DynamicBrand,
    onColorClick: () -> Unit,
    onReset: () -> Unit
) {
    val colorInt = try {
        Color(android.graphics.Color.parseColor(brand.color))
    } catch (_: Exception) {
        Color(0xFF607D8B)
    }

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onColorClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Color swatch.
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colorInt)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
                Column {
                    Text(
                        text = brand.name,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                    Text(
                        text = brand.rid,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (brand.discoveredLabel.isNotBlank()) {
                        Text(
                            text = brand.discoveredLabel,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            }

            // Reset button.
            IconButton(
                onClick = onReset,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.brand_color_reset),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * @brief Render a color picker dialog for a brand.
 * @param brandName Brand name shown in the dialog title.
 * @param currentColor Current hex color value.
 * @param onColorSelected Callback invoked with a valid selected hex color.
 * @param onDismiss Callback invoked when the dialog is dismissed.
 */
@Composable
private fun ColorPickerDialog(
    brandName: String,
    currentColor: String,
    onColorSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Suggested color list.
    val presetColors = listOf(
        "#1A1F71", "#006FCF", "#003087", "#00447C", "#0068B7", "#006CB7",
        "#0B5BA3", "#1B3F8B", "#005498", "#00425A", "#27348F",
        "#EB001B", "#E21836", "#C8102E", "#E31837", "#FF6600", "#FF8C00",
        "#00A650", "#2E8B57", "#004EA2", "#7B2D8E", "#5B2D8E", "#8B8B8B",
    )

    var hexInput by remember { mutableStateOf(currentColor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.brand_color_picker_title, brandName),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Current color preview.
                val previewColor = try {
                    Color(android.graphics.Color.parseColor(hexInput))
                } catch (_: Exception) {
                    Color(0xFF607D8B)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(previewColor)
                    )
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { hexInput = it.uppercase() },
                        label = { Text(stringResource(R.string.brand_color_hex_label)) },
                        singleLine = true,
                        prefix = { Text("#") },
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.brand_color_suggested),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Suggested color grid.
                val rows = presetColors.chunked(6)
                for (row in rows) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (colorHex in row) {
                            val c = try {
                                Color(android.graphics.Color.parseColor(colorHex))
                            } catch (_: Exception) {
                                Color(0xFF607D8B)
                            }
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c)
                                    .clickable { hexInput = colorHex }
                                    .then(
                                        if (hexInput.equals(colorHex, ignoreCase = true))
                                            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                                        else Modifier
                                    )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clean = hexInput.removePrefix("#").trim()
                    if (clean.matches(Regex("[0-9A-Fa-f]{6}"))) {
                        onColorSelected("#$clean")
                    }
                }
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
