/**
 * @file HomeScreen.kt
 * @brief Main Compose screen for authentication, card listing, and NFC read status.
 */
package com.masterrebatebank.wallet.ui.screens

import androidx.biometric.BiometricPrompt
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.masterrebatebank.wallet.R
import com.masterrebatebank.wallet.data.AppLanguage
import com.masterrebatebank.wallet.data.CreditCard
import com.masterrebatebank.wallet.ui.components.CardDetailSheet
import com.masterrebatebank.wallet.ui.components.CreditCardItem
import com.masterrebatebank.wallet.viewmodel.CardViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * @brief Render the app home screen and route high-level UI actions.
 * @param viewModel ViewModel providing card, NFC, settings, and auth state.
 * @param modifier Optional Compose modifier for the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: CardViewModel,
    modifier: Modifier = Modifier
) {
    val cards by viewModel.allCards.collectAsState()
    val nfcState by viewModel.nfcReadState.collectAsState()
    val isAuthenticated by viewModel.isAuthenticated.collectAsState()
    val selectedCard by viewModel.selectedCard.collectAsState()
    val isBiometricEnabled by viewModel.isBiometricEnabled.collectAsState()
    val languageCode by viewModel.languageCode.collectAsState()
    var showNfcScanHint by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showBrandColors by remember { mutableStateOf(false) }
    var showErrorDialog by remember { mutableStateOf<String?>(null) }

    val currentLanguage = remember(languageCode) { AppLanguage.fromCode(languageCode) }

    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val bioPromptTitle = stringResource(R.string.home_bio_prompt_title)
    val bioPromptSubtitle = stringResource(R.string.home_bio_prompt_subtitle)
    val bioPromptCancel = stringResource(R.string.home_bio_prompt_cancel)

    LaunchedEffect(isBiometricEnabled) {
        if (!isBiometricEnabled) {
            viewModel.setAuthenticated(true)
        }
    }

    LaunchedEffect(isAuthenticated, isBiometricEnabled) {
        if (!isAuthenticated && isBiometricEnabled && activity != null) {
            showBiometricPrompt(activity, bioPromptTitle, bioPromptSubtitle, bioPromptCancel) { success ->
                viewModel.setAuthenticated(success)
            }
        }
    }

    // Settings and brand color pages replace the home content.
    if (showBrandColors) {
        BrandColorSettingsScreen(
            viewModel = viewModel,
            onBack = { showBrandColors = false }
        )
        return
    }

    if (showSettings) {
        SettingsScreen(
            isBiometricEnabled = isBiometricEnabled,
            onBiometricToggle = { viewModel.setBiometricEnabled(it) },
            currentLanguage = currentLanguage,
            onLanguageChange = { viewModel.setLanguage(it) },
            onClearAllCards = { viewModel.deleteAllCards() },
            onBack = { showSettings = false },
            onBrandColors = { showBrandColors = true }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.home_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.home_settings)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        floatingActionButton = {
            if (isAuthenticated) {
                ExtendedFloatingActionButton(
                    onClick = { showNfcScanHint = true },
                    icon = {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.home_scan_card))
                    },
                    text = {
                        Text(stringResource(R.string.home_scan_new_card))
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        },
        modifier = modifier
    ) { innerPadding ->
        if (!isAuthenticated) {
            // Unauthenticated state, shown only when biometric lock is enabled.
            LockScreen(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            // Authenticated state.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (cards.isEmpty()) {
                    EmptyState(
                        onScanClick = { showNfcScanHint = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CardList(
                        cards = cards,
                        onCardClick = { viewModel.selectCard(it) },
                        onTogglePin = { viewModel.togglePin(it) },
                        onDeleteCard = { viewModel.deleteCard(it) },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // NFC read status.
                nfcState.let { state ->
                    if (state.isReading) {
                        ReadingOverlay()
                    }
                    state.error?.let { error ->
                        showErrorDialog = error
                        viewModel.clearNfcState()
                    }
                    state.lastReadCard?.let { card ->
                        LaunchedEffect(card) {
                            // Automatically show details for the newly read card.
                            viewModel.selectCard(card)
                            viewModel.clearNfcState()
                        }
                    }
                }
            }
        }

        // Error dialog for failed reads.
        showErrorDialog?.let { error ->
            AlertDialog(
                onDismissRequest = { showErrorDialog = null },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.error_dialog_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(text = error)
                },
                confirmButton = {
                    TextButton(onClick = { showErrorDialog = null }) {
                        Text(stringResource(R.string.confirm))
                    }
                }
            )
        }

        // NFC scan hint dialog.
        if (showNfcScanHint) {
            AlertDialog(
                onDismissRequest = { showNfcScanHint = false },
                icon = {
                    Text(
                        text = "💳",
                        fontSize = 48.sp
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.home_scan_new_card),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.home_scan_hint_message),
                        textAlign = TextAlign.Center
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showNfcScanHint = false }) {
                        Text(stringResource(R.string.home_scan_hint_ok))
                    }
                }
            )
        }

        // Card detail sheet.
        selectedCard?.let { card ->
            CardDetailSheet(
                card = card,
                onDismiss = { viewModel.selectCard(null) },
                onDelete = { viewModel.deleteCard(it) },
                onRename = { cardId, name -> viewModel.renameCard(cardId, name) }
            )
        }
    }
}

/**
 * @brief Render the biometric lock placeholder screen.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun LockScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_bio_title),
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_bio_subtitle),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * @brief Render the empty card list state with a scan call-to-action.
 * @param onScanClick Callback invoked when the scan button is tapped.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun EmptyState(
    onScanClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "💳",
            fontSize = 64.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_empty_title),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_empty_message),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onScanClick) {
            Text(stringResource(R.string.home_empty_cta))
        }
    }
}

/**
 * @brief Render the saved card list with swipe-to-delete behavior.
 * @param cards Cards to display.
 * @param onCardClick Callback invoked when a card is selected.
 * @param onTogglePin Callback invoked when a card's pinned state changes.
 * @param onDeleteCard Callback invoked when a card is deleted by swipe.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun CardList(
    cards: List<CreditCard>,
    onCardClick: (CreditCard) -> Unit,
    onTogglePin: (CreditCard) -> Unit,
    onDeleteCard: (CreditCard) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(cards, key = { it.id }) { card ->
            SwipeActionCard(
                card = card,
                onTogglePin = { onTogglePin(card) },
                onDelete = { onDeleteCard(card) }
            ) {
                CreditCardItem(
                    card = card,
                    onClick = { onCardClick(card) }
                )
            }
        }
    }
}

/**
 * @brief Render a horizontally draggable card action wrapper.
 * @param card Card whose pinned state controls the right-swipe label.
 * @param onTogglePin Callback invoked after a confirmed right swipe.
 * @param onDelete Callback invoked after a confirmed left swipe.
 * @param content Card content rendered above the action background.
 */
@Composable
private fun SwipeActionCard(
    card: CreditCard,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val thresholdPx = with(density) { 88.dp.toPx() }
    val maxDragPx = with(density) { 132.dp.toPx() }
    var offsetX by remember(card.id) { mutableFloatStateOf(0f) }
    var actionSignaled by remember(card.id) { mutableStateOf(false) }
    var widthPx by remember(card.id) { mutableIntStateOf(0) }
    val cardShape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .clip(cardShape)
    ) {
        Row(
            modifier = Modifier
                .matchParentSize()
                .clip(cardShape)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(start = 20.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                SwipeActionLabel(
                    icon = Icons.Default.PushPin,
                    text = stringResource(if (card.pinned) R.string.home_unpin else R.string.home_pin),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(end = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                SwipeActionLabel(
                    icon = Icons.Default.Delete,
                    text = stringResource(R.string.delete),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .pointerInput(card.id, card.pinned) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            actionSignaled = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            offsetX = (offsetX + dragAmount).coerceIn(-maxDragPx, maxDragPx)
                            val isPastThreshold = offsetX >= thresholdPx || offsetX <= -thresholdPx
                            if (isPastThreshold && !actionSignaled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                actionSignaled = true
                            } else if (!isPastThreshold) {
                                actionSignaled = false
                            }
                        },
                        onDragEnd = {
                            val releaseOffset = offsetX
                            actionSignaled = false
                            when {
                                releaseOffset >= thresholdPx -> {
                                    onTogglePin()
                                    scope.launch {
                                        animate(releaseOffset, 0f, animationSpec = tween(180)) { value, _ ->
                                            offsetX = value
                                        }
                                    }
                                }
                                releaseOffset <= -thresholdPx -> {
                                    val target = if (widthPx > 0) -widthPx.toFloat() else -maxDragPx
                                    scope.launch {
                                        animate(releaseOffset, target, animationSpec = tween(160)) { value, _ ->
                                            offsetX = value
                                        }
                                        onDelete()
                                    }
                                }
                                else -> {
                                    scope.launch {
                                        animate(releaseOffset, 0f, animationSpec = tween(180)) { value, _ ->
                                            offsetX = value
                                        }
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            val releaseOffset = offsetX
                            actionSignaled = false
                            scope.launch {
                                animate(releaseOffset, 0f, animationSpec = tween(180)) { value, _ ->
                                    offsetX = value
                                }
                            }
                        }
                    )
                }
        ) {
            content()
        }
    }
}

/**
 * @brief Render a swipe action icon and label.
 * @param icon Icon representing the action.
 * @param text Label shown below the icon.
 * @param color Content color for icon and text.
 */
@Composable
private fun SwipeActionLabel(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    color: androidx.compose.ui.graphics.Color
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color
        )
        Text(
            text = text,
            fontSize = 12.sp,
            color = color
        )
    }
}

/**
 * @brief Render a centered progress overlay during NFC reads.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun ReadingOverlay(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.home_reading),
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * @brief Render an error snackbar.
 * @param error Error text to display.
 * @param onDismiss Callback invoked when the action is tapped.
 * @param modifier Optional Compose modifier.
 */
@Composable
private fun ErrorSnackbar(
    error: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Snackbar(
        modifier = modifier.padding(16.dp),
        action = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.confirm))
            }
        }
    ) {
        Text(error)
    }
}

/**
 * @brief Show the Android biometric prompt and report authentication result.
 * @param activity FragmentActivity required by BiometricPrompt.
 * @param title Prompt title.
 * @param subtitle Prompt subtitle.
 * @param negativeButtonText Text for the cancel button.
 * @param onResult Callback receiving true on successful authentication.
 */
private fun showBiometricPrompt(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    negativeButtonText: String,
    onResult: (Boolean) -> Unit
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val biometricPrompt = BiometricPrompt(activity, executor,
        object : BiometricPrompt.AuthenticationCallback() {
            /**
             * @brief Report successful biometric authentication.
             * @param result Authentication result from AndroidX biometric APIs.
             */
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onResult(true)
            }

            /**
             * @brief Report a biometric authentication error.
             * @param errorCode Platform biometric error code.
             * @param errString Platform biometric error message.
             */
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onResult(false)
            }

            /**
             * @brief Report an unsuccessful biometric attempt.
             */
            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                onResult(false)
            }
        })

    val promptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButtonText(negativeButtonText)
        .build()

    biometricPrompt.authenticate(promptInfo)
}
