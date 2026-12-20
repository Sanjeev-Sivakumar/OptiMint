package com.optimint.sandbox.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.optimint.sandbox.R
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.ContactEntity
import com.optimint.sandbox.data.DueBillEntity
import com.optimint.sandbox.ml.ChartPoint
import com.optimint.sandbox.ml.MultiScenarioPoint
import com.optimint.sandbox.ml.PredictionPoint
import com.optimint.sandbox.ml.RankedInvestmentOption
import com.optimint.sandbox.optibeam.OptiBeamCodec
import com.optimint.sandbox.optibeam.OptiBeamLatticeFrame
import com.optimint.sandbox.optibeam.OptiBeamReceiveIdentity
import com.optimint.sandbox.optibeam.OptiBeamReceiverAnalyzer
import com.optimint.sandbox.voice.SUPPORTED_LANGUAGES
import com.optimint.sandbox.voice.VoiceNluClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
private fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    maxLines: Int = Int.MAX_VALUE,
    softWrap: Boolean = true
) {
    androidx.compose.material3.Text(
        text = text.toUiSentenceCase(),
        modifier = modifier,
        color = color,
        style = style,
        fontWeight = fontWeight,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        softWrap = softWrap
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptiMintAppRoot(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    initialTab: Int = 0,
    initialOptiBeamAmount: Int? = null
) {
    var showSplash by remember { mutableStateOf(true) }
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var paySubMode by remember { mutableIntStateOf(0) } // 0 = Send/Scan, 1 = Receive QR
    var selectedContact by remember { mutableStateOf<ContactEntity?>(null) }
    var voiceAutoListenTrigger by remember { mutableIntStateOf(0) }
    var showLoadVaultDialog by remember { mutableStateOf(false) }
    var showSetAsideDialog by remember { mutableStateOf(false) }
    var showAddBillDialog by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showBalancePopup by remember { mutableStateOf(false) }

    val activity = LocalContext.current as? FragmentActivity
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(state.voiceNavSubMode) {
        state.voiceNavSubMode?.let { targetSub ->
            paySubMode = targetSub
            viewModel.consumeVoiceNavSubMode()
        }
    }

    LaunchedEffect(state.pendingVoiceSweepRequest) {
        val req = state.pendingVoiceSweepRequest ?: return@LaunchedEffect
        viewModel.consumePendingVoiceSweepRequest()
        val chosen = req.selectedOption
            ?: state.forecast.rankedOptions.firstOrNull { it.principalProtected }
            ?: state.forecast.rankedOptions.firstOrNull()
            ?: return@LaunchedEffect
        activity?.let { act ->
            viewModel.investWithConsent(
                activity = act,
                option = chosen,
                protectedFloor = req.floorInr,
                proposedAmountInr = req.amountInr,
                liquidityPref = req.liquidityPreference,
                payoutPref = req.payoutPreference
            )
        }
    }

    LaunchedEffect(Unit) {
        delay(1250L)
        showSplash = false
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        )
    }

    AnimatedVisibility(
        visible = showSplash,
        enter = fadeIn(),
        exit = fadeOut(animationSpec = tween(350))
    ) {
        OptiMintSplashScreen()
    }

    val openVoiceTab: () -> Unit = {
        viewModel.openVoiceChat()
        voiceAutoListenTrigger++
    }

    if (!showSplash) {
        Scaffold(
            containerColor = Color(0xFFFFFFFF),
            floatingActionButton = {
                if (!state.isVoiceChatOpen) {
                    FloatingActionButton(
                        onClick = openVoiceTab,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        shape = CircleShape
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Mic,
                            contentDescription = "Voice assistant"
                        )
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    val navItems = listOf(
                        "Home" to Icons.Outlined.Home,
                        "Payments" to Icons.Outlined.QrCodeScanner,
                        "Investments" to Icons.AutoMirrored.Outlined.TrendingUp,
                        "Vault" to Icons.Outlined.AccountBalanceWallet,
                        "Profile" to Icons.Outlined.AccountCircle
                    )
                    navItems.forEachIndexed { idx, (label, icon) ->
                        NavigationBarItem(
                            selected = !state.isVoiceChatOpen && selectedTab == idx,
                            onClick = {
                                viewModel.closeVoiceChat()
                                selectedTab = idx
                            },
                            icon = { Icon(imageVector = icon, contentDescription = label) },
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (state.isVoiceChatOpen) {
                    VoiceConversationTab(
                        state = state,
                        viewModel = viewModel,
                        autoListenTrigger = voiceAutoListenTrigger,
                        onNavigateTab = { tab ->
                            viewModel.closeVoiceChat()
                            selectedTab = tab
                        },
                        onBack = { viewModel.closeVoiceChat() }
                    )
                } else {
                    when (selectedTab) {
                        0 -> HomeScreen(
                            state = state,
                            onSendMoney = {
                                viewModel.stopP2PSend()
                                paySubMode = 0
                                selectedTab = 1
                            },
                            onReceiveMoney = {
                                viewModel.stopP2PSend()
                                paySubMode = 1
                                selectedTab = 1
                            },
                            onScanQr = {
                                viewModel.stopP2PSend()
                                paySubMode = 0
                                selectedTab = 1
                            },
                            onCheckBalance = { showBalancePopup = true },
                            onOpenHistory = { showHistorySheet = true },
                            onSelectContact = { contact ->
                                viewModel.stopP2PSend()
                                selectedContact = contact
                                paySubMode = 0
                                selectedTab = 1
                            },
                            onOpenVoice = openVoiceTab,
                            onConfirmWeeklyPlan = {
                                activity?.let { viewModel.confirmDashboardWeeklyPlan(it) }
                            },
                            onDeclineWeeklyPlan = { viewModel.dismissDashboardWeeklyPlan() },
                            onRestoreWeeklyPlan = { viewModel.restoreDashboardWeeklyPlan() }
                        )
                        1 -> PaymentsScreen(
                            state = state,
                            viewModel = viewModel,
                            subMode = paySubMode,
                            onSubModeChange = { paySubMode = it },
                            preselectedContact = selectedContact,
                            onClearContact = { selectedContact = null },
                            initialAmount = initialOptiBeamAmount?.toString().orEmpty(),
                            onOpenHistory = { showHistorySheet = true }
                        )
                        2 -> InvestmentsScreen(
                            state = state,
                            viewModel = viewModel,
                            onOpenVoice = openVoiceTab
                        )
                        3 -> VaultScreen(
                            state = state,
                            viewModel = viewModel,
                            onOpenLoadVault = { showLoadVaultDialog = true },
                            onOpenSetAside = { showSetAsideDialog = true },
                            onOpenAddBill = { showAddBillDialog = true },
                            onOpenVoice = openVoiceTab
                        )
                        4 -> ProfileScreen(
                            state = state,
                            viewModel = viewModel,
                            onOpenHistory = { showHistorySheet = true },
                            onOpenVoice = openVoiceTab,
                            onCheckBalance = { showBalancePopup = true }
                        )
                    }
                }
            }
        }
    }

    // Payment / Bill / Investment success screen
    state.lastPaymentReceipt?.let { receipt ->
        PaymentSuccessDialog(
            receipt = receipt,
            hasTransferCode = state.optiBeamFrames.isNotEmpty() && receipt.statusLabel.contains("sent", ignoreCase = true),
            onDone = { viewModel.clearPaymentReceipt() }
        )
    }

    // Transaction history sheet
    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = Color.White
        ) {
            TransactionHistorySheetContent(state = state)
        }
    }

    if (showBalancePopup) {
        AlertDialog(
            onDismissRequest = { showBalancePopup = false },
            title = { Text("Account balance") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Available balance: ₹${state.unspentLeafCount}", style = MaterialTheme.typography.titleMedium)
                    Text("Set aside for bills: ₹${state.metrics.setAsideForBillsInr}", style = MaterialTheme.typography.bodyMedium)
                    Text("UPI ID: ${state.personalUpiId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = { showBalancePopup = false }) { Text("Done") }
            }
        )
    }

    if (showLoadVaultDialog) {
        AmountInputDialog(
            title = "Add money to vault",
            subtitle = "Available vault balance: ₹${state.unspentLeafCount}",
            label = "Amount (₹1 to ₹50,000)",
            confirmLabel = "Add money",
            onDismiss = { showLoadVaultDialog = false },
            onConfirm = { amt ->
                viewModel.loadVaultCash(amt)
                showLoadVaultDialog = false
            }
        )
    }

    if (showSetAsideDialog) {
        AmountInputDialog(
            title = "Set aside for upcoming bills",
            subtitle = "Available balance: ₹${state.unspentLeafCount}",
            label = "Reserve amount (₹)",
            confirmLabel = "Save reserve",
            onDismiss = { showSetAsideDialog = false },
            onConfirm = { amt ->
                viewModel.setAsideForBills(amt)
                showSetAsideDialog = false
            }
        )
    }

    if (showAddBillDialog) {
        AddBillDialog(
            onDismiss = { showAddBillDialog = false },
            onCreate = { title, amt, due, tag ->
                viewModel.createDueBill(title, amt, due, tag)
                showAddBillDialog = false
            }
        )
    }
}

@Composable
private fun OptiMintSplashScreen() {
    val scale = remember { Animatable(0.82f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        alpha.animateTo(1f, animationSpec = tween(420))
        scale.animateTo(1f, animationSpec = tween(550, easing = FastOutSlowInEasing))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .scale(scale.value)
                .alpha(alpha.value)
        ) {
            Image(
                painter = painterResource(id = R.drawable.optimint_logo),
                contentDescription = "Optimint logo",
                modifier = Modifier
                    .size(116.dp)
                    .clip(RoundedCornerShape(28.dp)),
                contentScale = ContentScale.Crop
            )
            Text(
                text = "Optimint",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF1F2937)
            )
            Text(
                text = "Simple payments and smart savings",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF64748B)
            )
            LinearProgressIndicator(
                modifier = Modifier
                    .width(120.dp)
                    .clip(RoundedCornerShape(6.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color(0xFFE2E8F0)
            )
        }
    }
}

@Composable
private fun HomeScreen(
    state: OptiMintUiState,
    onSendMoney: () -> Unit,
    onReceiveMoney: () -> Unit,
    onScanQr: () -> Unit,
    onCheckBalance: () -> Unit,
    onOpenHistory: () -> Unit,
    onSelectContact: (ContactEntity) -> Unit,
    onOpenVoice: () -> Unit,
    onConfirmWeeklyPlan: () -> Unit,
    onDeclineWeeklyPlan: () -> Unit,
    onRestoreWeeklyPlan: () -> Unit
) {
    var hideBalance by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.optimint_logo),
                    contentDescription = "Optimint",
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop
                )
                Column {
                    Text("Optimint", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (state.isOnline) "Connected" else "Offline ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isOnline) Color(0xFF1E8E3E) else Color(0xFFB45309)
                    )
                }
            }
            OutlinedButton(
                onClick = onOpenVoice,
                border = fintechGradientBorder(accent = true)
            ) {
                Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Voice")
            }
        }

        // Elder-friendly weekly capital-protected plan at top of first page
        if (!state.dashboardPlanDismissed) {
            OptiMintGradientCard(
                accent = true,
                containerColor = Color(0xFFF0FDF4)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Weekly capital-protected plan".toUiSentenceCase(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Surface(
                            color = Color(0xFFDCFCE7),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "0 risk to capital".toUiSentenceCase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF166534),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (state.dashboardWeeklyPlanAmountInr > 0) {
                        Text(
                            text = "Investing ₹${state.dashboardWeeklyPlanAmountInr} gives +₹${state.dashboardWeeklyPlanReturnInr}/week (₹${state.dashboardMonthlyPlanReturnInr}/month) with 0 risk to your principal.".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF0F172A)
                        )
                        Text(
                            text = "Your capital never decreases — only grows with lower risk and steady weekly return. Floor ₹${state.metrics.protectedPrincipalFloorInr} stays untouched.".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onConfirmWeeklyPlan,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Confirm".toUiSentenceCase(), fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onDeclineWeeklyPlan,
                                border = fintechGradientBorder(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("No".toUiSentenceCase(), fontWeight = FontWeight.Medium)
                            }
                        }
                    } else {
                        Text(
                            text = "All ₹${state.unspentLeafCount} in your vault is protected at ₹${state.metrics.protectedPrincipalFloorInr} floor with zero principal reduction.".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF166534)
                        )
                    }
                }
            }
        } else {
            OptiMintGradientCard(containerColor = Color(0xFFF8FAFC)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Weekly capital-protected plan paused".toUiSentenceCase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = onRestoreWeeklyPlan) {
                        Text("Show".toUiSentenceCase(), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Clean GPay-inspired wallet hero card
        Card(
            shape = RoundedCornerShape(22.dp),
            border = fintechGradientBorder(accent = true),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(Color(0xFF1A73E8), Color(0xFF4338CA))))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Account balance",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.88f)
                        )
                        IconButton(
                            onClick = { hideBalance = !hideBalance },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = if (hideBalance) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle balance",
                                tint = Color.White
                            )
                        }
                    }
                    Text(
                        text = if (hideBalance) "₹••••" else "₹${state.unspentLeafCount}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White
                    )
                    Text(
                        text = "UPI ID: ${state.personalUpiId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
        }

        // Five primary options with dedicated PNG icons
        OptiMintGradientCard {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Quick actions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ActionIconTile("Send money", R.drawable.ic_action_scan, Modifier.weight(1f), onSendMoney)
                    ActionIconTile("Receive money", R.drawable.ic_action_receive, Modifier.weight(1f), onReceiveMoney)
                    ActionIconTile("Scan QR", R.drawable.ic_action_scan, Modifier.weight(1f), onScanQr)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ActionIconTile("Check balance", R.drawable.ic_action_balance, Modifier.weight(1f), onCheckBalance)
                    ActionIconTile("Transaction history", R.drawable.ic_action_history, Modifier.weight(1f), onOpenHistory)
                    ActionIconTile("Voice help", R.drawable.ic_voice_mic, Modifier.weight(1f), onOpenVoice)
                }
            }
        }

        // Contacts row
        OptiMintGradientCard {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("People", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    state.contacts.forEach { contact ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectContact(contact) }
                                .padding(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .border(1.5.dp, Brush.linearGradient(FintechAccentGradient), CircleShape)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(Color(contact.colorHex)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = contact.name.take(1),
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Text(contact.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Recent transactions
        OptiMintGradientCard {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent transactions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    TextButton(onClick = onOpenHistory) { Text("See all") }
                }
                state.ledger.take(4).forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider(color = Color(0xFFE2E8F0))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.note, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = "Balance ₹${entry.balanceAfterInr}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val sign = if (entry.deltaInr >= 0) "+₹" else "-₹"
                        val color = if (entry.deltaInr >= 0) Color(0xFF1E8E3E) else Color(0xFF1F2937)
                        Text("$sign${abs(entry.deltaInr)}", style = MaterialTheme.typography.titleSmall, color = color)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentsScreen(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    subMode: Int,
    onSubModeChange: (Int) -> Unit,
    preselectedContact: ContactEntity?,
    onClearContact: () -> Unit,
    initialAmount: String,
    onOpenHistory: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var recipientInput by remember(preselectedContact) {
        mutableStateOf(preselectedContact?.upiId ?: "")
    }
    var recipientName by remember(preselectedContact) {
        mutableStateOf(preselectedContact?.name ?: "")
    }
    var hopLabelInput by remember(preselectedContact) {
        mutableStateOf(preselectedContact?.name ?: "Nearby contact")
    }
    var amountInput by remember(initialAmount) { mutableStateOf(initialAmount) }
    var pendingConfirmation by remember { mutableStateOf<Triple<String, String, Int>?>(null) }
    var scannedPayTarget by remember { mutableStateOf<OptiBeamReceiveIdentity?>(null) }
    var scannedPayAmount by remember { mutableStateOf("") }
    var claimPaymentMode by remember { mutableStateOf(false) }

    val parsedHops = remember(hopLabelInput) {
        hopLabelInput.split("->", ",", ">").map { it.trim() }.filter { it.isNotEmpty() }
    }
    val effectiveHopCount = 1 + parsedHops.size
    val hopLimitExceeded = effectiveHopCount > TeeKeystoreVault.MAX_HOP_LIMIT

    val hasCameraPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    val analyzer = remember {
        OptiBeamReceiverAnalyzer(
            scope = scope,
            onTelemetry = { telemetry -> viewModel.updateScanTelemetry(telemetry) },
            onReceiveIdentityScanned = { identity ->
                if (!claimPaymentMode && scannedPayTarget == null) {
                    scannedPayAmount = amountInput
                    scannedPayTarget = identity
                }
            },
            onPacketDecoded = { packet, elapsedMs ->
                claimPaymentMode = false
                viewModel.ingestDecodedTransferPacket(packet, elapsedMs, "QR scan")
            }
        )
    }

    LaunchedEffect(subMode, claimPaymentMode) {
        if (subMode == 0) {
            analyzer.reset()
        } else {
            claimPaymentMode = false
        }
    }

    LaunchedEffect(scannedPayTarget, pendingConfirmation, state.lastPaymentReceipt) {
        analyzer.setPaused(
            scannedPayTarget != null ||
                pendingConfirmation != null ||
                state.lastPaymentReceipt != null
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Four icon-based payment options
        OptiMintGradientCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ActionIconTile("Scan QR", R.drawable.ic_action_scan, Modifier.weight(1f)) {
                    viewModel.stopP2PSend()
                    onSubModeChange(0)
                }
                ActionIconTile("Receive QR", R.drawable.ic_action_receive, Modifier.weight(1f)) {
                    viewModel.stopP2PSend()
                    onSubModeChange(1)
                }
                ActionIconTile("Contacts", R.drawable.ic_action_balance, Modifier.weight(1f)) { onSubModeChange(0) }
                ActionIconTile("History", R.drawable.ic_action_history, Modifier.weight(1f), onOpenHistory)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModeTabButton("Send money", subMode == 0, Modifier.weight(1f)) { onSubModeChange(0) }
            ModeTabButton("Receive money", subMode == 1, Modifier.weight(1f)) {
                viewModel.stopP2PSend()
                onSubModeChange(1)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.transportMode == P2PTransportMode.OPTIBEAM_OPTICAL,
                onClick = { viewModel.setTransportMode(P2PTransportMode.OPTIBEAM_OPTICAL) },
                label = { Text("Optibeam optical") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = state.transportMode == P2PTransportMode.BLE_GATT,
                onClick = {
                    viewModel.setTransportMode(P2PTransportMode.BLE_GATT)
                    if (subMode == 0) viewModel.startBleReceiveScan()
                },
                label = { Text("Ble gatt") },
                modifier = Modifier.weight(1f)
            )
        }

        if (state.statusMessage.contains("Sent", ignoreCase = true) ||
            state.statusMessage.contains("Received", ignoreCase = true) ||
            state.statusMessage.contains("failed", ignoreCase = true) ||
            state.statusMessage.contains("blocked", ignoreCase = true)
        ) {
            val isErr = state.statusMessage.contains("failed", ignoreCase = true) ||
                state.statusMessage.contains("blocked", ignoreCase = true)
            Surface(
                color = if (isErr) Color(0xFFFEF2F2) else Color(0xFFDCFCE7),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (isErr) Color(0xFFFECACA) else Color(0xFF86EFAC)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.statusMessage.toUiSentenceCase(),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (isErr) Color(0xFF991B1B) else Color(0xFF166534),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        if (subMode == 0) {
            if (claimPaymentMode) {
                Surface(
                    color = Color(0xFFEFF6FF),
                    shape = RoundedCornerShape(12.dp),
                    border = fintechGradientBorder(accent = true),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Claiming payment — hold camera at sender's optibeam grid".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF1E40AF),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { claimPaymentMode = false }) {
                            Text("Exit".toUiSentenceCase())
                        }
                    }
                }
            }
            // Direct CameraX QR scanner matching GPay scanner UI
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.6.dp, Brush.linearGradient(FintechAccentGradient), RoundedCornerShape(20.dp))
                    .background(Color(0xFF0B1F3A))
            ) {
                if (hasCameraPermission) {
                    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
                    DisposableEffect(Unit) {
                        onDispose { analysisExecutor.shutdown() }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener({
                                val cameraProvider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val imageAnalysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                    .also {
                                        it.setAnalyzer(analysisExecutor, analyzer)
                                    }
                                cameraProvider.unbindAll()
                                cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageAnalysis
                                )
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )
                }
                ScannerOverlayFrame(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(165.dp)
                )
                Text(
                    text = if (hasCameraPermission) "Scan any payment QR code" else "Allow camera to scan QR codes",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                )
            }

            OptiMintGradientCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.transportMode == P2PTransportMode.BLE_GATT) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(state.bleTelemetry.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = "Settlement time: ${state.lastSettlementMs?.let { "%.1f ms".format(it) } ?: "—"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                viewModel.stopBleReceiveScan()
                                viewModel.setTransportMode(P2PTransportMode.OPTIBEAM_OPTICAL)
                            }) { Text("Stop") }
                        }
                    } else {
                        val hasFrames = state.scanTelemetry.framesAnalyzed > 0
                        val fpsVal = if (hasFrames) "%.1f".format(state.scanTelemetry.decodeFps) else "—"
                        val gainVal = if (hasFrames) state.scanTelemetry.rgbwGainLabel else "—"
                        val crcVal = if (hasFrames) state.scanTelemetry.crcStatus else "—"
                        val ecdsaVal = if (hasFrames) state.scanTelemetry.ecdsaStatus else "—"
                        val settleVal = state.lastSettlementMs?.let { "%.1f ms".format(it) } ?: "—"
                        Text("Live receiver telemetry", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Camera fps: $fpsVal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Crc-16: $crcVal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Ecdsa p-256: $ecdsaVal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Settlement time: $settleVal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = "Slices: ${state.scanTelemetry.collectedSlices}/${state.scanTelemetry.expectedSlices} · ${state.scanTelemetry.calibrationStatus}".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Rgbw gain: $gainVal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Pay via mobile number, contact, or UPI ID
            OptiMintGradientCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Pay mobile number, contact or UPI ID", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.contacts.forEach { c ->
                            SmallPillButton(c.name, recipientInput == c.upiId) {
                                recipientInput = c.upiId
                                recipientName = c.name
                                hopLabelInput = c.name
                            }
                        }
                    }
                    OutlinedTextField(
                        value = recipientInput,
                        onValueChange = {
                            recipientInput = it
                            recipientName = state.contacts.firstOrNull { c ->
                                c.upiId == it || c.phoneNumber == it
                            }?.name ?: it
                        },
                        label = { Text("Mobile number or upi id") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hopLabelInput,
                        onValueChange = { hopLabelInput = it },
                        label = { Text("Hop label (max ${TeeKeystoreVault.MAX_HOP_LIMIT} hops)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = if (hopLimitExceeded) {
                                "Hop limit exceeded: max ${TeeKeystoreVault.MAX_HOP_LIMIT} hops"
                            } else {
                                "Hops: $effectiveHopCount of ${TeeKeystoreVault.MAX_HOP_LIMIT}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hopLimitExceeded) Color(0xFF991B1B) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Blocked replays: ${state.metrics.blockedReplayCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Enter amount (₹)".toUiSentenceCase()) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (state.lastReplayGuardResult.isNotBlank()) {
                        Surface(
                            color = Color(0xFFFEF2F2),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFFECACA)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Replay blocked | Blocked replays: ${state.metrics.blockedReplayCount}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF991B1B),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !hopLimitExceeded && (recipientInput.isNotBlank() || hopLabelInput.isNotBlank()) && (amountInput.toIntOrNull() ?: 0) > 0,
                            onClick = {
                                val amt = amountInput.toIntOrNull() ?: 0
                                val targetHandle = hopLabelInput.ifBlank { recipientInput }
                                pendingConfirmation = Triple(
                                    recipientName.ifBlank { targetHandle },
                                    targetHandle,
                                    amt
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Proceed to pay")
                        }
                        OutlinedButton(
                            onClick = { viewModel.testReplayGuard() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Test replay guard")
                        }
                    }
                }
            }
        } else {
            // Receive money / active optical or Bluetooth share display
            OptiMintGradientCard(accent = true, cornerRadius = 20.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.optiBeamFrames.isNotEmpty() && state.transportMode == P2PTransportMode.OPTIBEAM_OPTICAL) {
                        val transferTitle = if (state.activeTransferAmountInr > 0) {
                            "Optibeam colour transfer · ₹${state.activeTransferAmountInr}"
                        } else {
                            "Optibeam colour transfer"
                        }
                        Text(transferTitle.toUiSentenceCase(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        if (state.statusMessage.startsWith("Paid", ignoreCase = true)) {
                            Surface(
                                color = Color(0xFFDCFCE7),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.statusMessage.toUiSentenceCase(),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF166534),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        OptiBeamRgbLatticeCanvas(
                            frames = state.optiBeamFrames,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(onClick = { viewModel.stopP2PSend() }) {
                            Text("Done")
                        }
                    } else if (state.transportMode == P2PTransportMode.BLE_GATT) {
                        Text("Bluetooth transfer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = state.bleTelemetry.status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(onClick = {
                            viewModel.stopP2PSend()
                            viewModel.setTransportMode(P2PTransportMode.OPTIBEAM_OPTICAL)
                        }) {
                            Text("Stop Bluetooth")
                        }
                    } else {
                        val receiveFrames = remember(state.personalUpiId, state.holderId) {
                            OptiBeamCodec.encodeReceiveIdentityFrames(state.personalUpiId, state.holderId)
                        }
                        Text("Your receive QR code".toUiSentenceCase(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = "UPI ID: ${state.personalUpiId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OptiBeamRgbLatticeCanvas(
                            frames = receiveFrames,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Have the sender scan this code in airplane mode to enter amount and pay. Then tap claim payment below (or turn Bluetooth on to receive automatically).".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    claimPaymentMode = true
                                    onSubModeChange(0)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Claim payment".toUiSentenceCase(), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.setTransportMode(P2PTransportMode.BLE_GATT)
                                    viewModel.startBleReceiveScan()
                                },
                                border = fintechGradientBorder(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Bluetooth listen".toUiSentenceCase(), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    scannedPayTarget?.let { target ->
        val enteredAmt = scannedPayAmount.toIntOrNull() ?: 0
        val canPay = enteredAmt in 1..state.unspentLeafCount
        AlertDialog(
            onDismissRequest = { scannedPayTarget = null },
            title = { Text("Pay scanned recipient".toUiSentenceCase()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paying ${target.upiId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    Text(
                        text = "Available balance: ₹${state.unspentLeafCount}".toUiSentenceCase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = scannedPayAmount,
                        onValueChange = { scannedPayAmount = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Enter amount (₹)".toUiSentenceCase()) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(50, 100, 200, 500).forEach { quickAmt ->
                            SmallPillButton("₹$quickAmt", enteredAmt == quickAmt, Modifier.weight(1f)) {
                                scannedPayAmount = quickAmt.toString()
                            }
                        }
                    }
                    if (enteredAmt > state.unspentLeafCount) {
                        Text(
                            text = "Amount exceeds available balance ₹${state.unspentLeafCount}".toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF991B1B)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = canPay,
                    onClick = {
                        recipientInput = target.upiId
                        recipientName = target.holderId
                        hopLabelInput = target.holderId
                        amountInput = enteredAmt.toString()
                        viewModel.sendToContactOrUpi(target.upiId, target.holderId, enteredAmt, showReceiptDialog = true)
                        Toast.makeText(context, "Sending ₹$enteredAmt to ${target.upiId}".toUiSentenceCase(), Toast.LENGTH_SHORT).show()
                        scannedPayTarget = null
                    }
                ) {
                    Text("Pay ₹${if (enteredAmt > 0) enteredAmt else 0}".toUiSentenceCase())
                }
            },
            dismissButton = {
                TextButton(onClick = { scannedPayTarget = null }) {
                    Text("Cancel".toUiSentenceCase())
                }
            }
        )
    }

    pendingConfirmation?.let { (name, handle, amt) ->
        AlertDialog(
            onDismissRequest = { pendingConfirmation = null },
            title = { Text("Confirm payment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Paying $name", style = MaterialTheme.typography.titleSmall)
                    Text("ID: $handle", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Amount: ₹$amt", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.sendToContactOrUpi(name, handle, amt)
                    pendingConfirmation = null
                    onClearContact()
                }) {
                    Text("Pay ₹$amt")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmation = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun OptiBeamRgbLatticeCanvas(
    frames: List<OptiBeamLatticeFrame>,
    modifier: Modifier = Modifier
) {
    if (frames.isEmpty()) return
    val context = LocalContext.current
    var frameIdx by remember(frames) { mutableIntStateOf(0) }

    // Maintain full screen brightness while the optical RGB lattice is visible.
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        val originalBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null) {
            val attrs = window.attributes
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            window.attributes = attrs
        }
        onDispose {
            if (window != null) {
                val attrs = window.attributes
                attrs.screenBrightness = originalBrightness
                window.attributes = attrs
            }
        }
    }

    // Animate at ~4.1 FPS (240ms/frame) so 5 frames complete in 1.2s without camera exposure tearing.
    LaunchedEffect(frames) {
        frameIdx = 0
        if (frames.size > 1) {
            while (true) {
                delay(240L)
                frameIdx = (frameIdx + 1) % frames.size
            }
        }
    }

    val safeIndex = frameIdx.coerceIn(0, frames.lastIndex)
    val activeFrame = frames[safeIndex]

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = if (frames.size == 1) {
                "Optibeam receive qr ready".toUiSentenceCase()
            } else {
                "Optibeam rgb frame ${safeIndex + 1} of ${frames.size}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Canvas(
            modifier = Modifier
                .size(246.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.5.dp, Brush.linearGradient(FintechAccentGradient), RoundedCornerShape(14.dp))
                .background(Color.White)
        ) {
            val quiet = 16.dp.toPx()
            val stripGap = 10.dp.toPx()
            val stripHeight = 14.dp.toPx()

            val gridSize = minOf(size.width - quiet * 2f, size.height - quiet * 2f - stripGap - stripHeight)
            val gridLeft = (size.width - gridSize) / 2f
            val gridTop = quiet

            // Clean white quiet zone framing the 8x8 border (corners live inside [0][0],[0][7],[7][0],[7][7])
            drawRect(color = Color.White, topLeft = Offset.Zero, size = size)

            // Inner NxN saturated RGB/CMYWK grid from active OptiBeam frame
            val gridN = activeFrame.cellsRgb.size
            val cellW = gridSize / gridN.toFloat()
            val cellH = gridSize / gridN.toFloat()
            for (r in 0 until gridN) {
                for (c in 0 until gridN) {
                    drawRect(
                        color = Color(activeFrame.cellsRgb[r][c] or (0xFF shl 24)),
                        topLeft = Offset(gridLeft + c * cellW, gridTop + r * cellH),
                        size = Size(cellW, cellH)
                    )
                }
            }
            drawRect(
                color = Color(0xFF0F172A),
                topLeft = Offset(gridLeft, gridTop),
                size = Size(gridSize, gridSize),
                style = Stroke(width = 4.dp.toPx())
            )

            // Dedicated bottom RGBW lighting-calibration strip (Red, Green, Blue, White)
            val stripTop = gridTop + gridSize + stripGap
            val patchW = gridSize / 4f
            val rgbwPatches = listOf(
                Color(0xFFFF0000),
                Color(0xFF00FF00),
                Color(0xFF0000FF),
                Color(0xFFFFFFFF)
            )
            rgbwPatches.forEachIndexed { idx, patchColor ->
                drawRect(
                    color = patchColor,
                    topLeft = Offset(gridLeft + idx * patchW, stripTop),
                    size = Size(patchW, stripHeight)
                )
            }
            drawRect(
                color = Color(0xFF0F172A),
                topLeft = Offset(gridLeft, stripTop),
                size = Size(gridSize, stripHeight),
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}

@Composable
private fun PersonalQrMatrixCanvas(payload: String, modifier: Modifier = Modifier) {
    val hashHex = remember(payload) { TeeKeystoreVault.sha256Hex(payload) }
    Canvas(modifier = modifier) {
        val grid = 21
        val cell = size.width / grid

        fun drawFinder(startR: Int, startC: Int) {
            for (r in 0 until 7) {
                for (c in 0 until 7) {
                    val border = r == 0 || r == 6 || c == 0 || c == 6
                    val inner = r in 2..4 && c in 2..4
                    if (border || inner) {
                        drawRect(
                            color = Color(0xFF0F172A),
                            topLeft = Offset((startC + c) * cell, (startR + r) * cell),
                            size = Size(cell, cell)
                        )
                    }
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, grid - 7)
        drawFinder(grid - 7, 0)

        var bitCursor = 0
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                val inTopLeft = r < 8 && c < 8
                val inTopRight = r < 8 && c >= grid - 8
                val inBotLeft = r >= grid - 8 && c < 8
                if (inTopLeft || inTopRight || inBotLeft) continue

                val hexChar = hashHex[bitCursor % hashHex.length]
                val nibble = hexChar.digitToInt(16)
                val on = ((nibble ushr (bitCursor % 4)) and 1) == 1
                bitCursor++
                if (on) {
                    drawRect(
                        color = Color(0xFF0F172A),
                        topLeft = Offset(c * cell, r * cell),
                        size = Size(cell, cell)
                    )
                }
            }
        }
    }
}

@Composable
private fun InvestmentsScreen(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    onOpenVoice: () -> Unit
) {
    val activity = LocalContext.current as? FragmentActivity
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    var amountText by remember { mutableStateOf(state.investmentAmountInr.toString()) }
    var durationText by remember { mutableStateOf(state.investmentDurationMonths.toString()) }
    var goalText by remember { mutableStateOf(state.financialGoal) }
    var floorText by remember { mutableStateOf(state.metrics.protectedPrincipalFloorInr.toString()) }
    var activeCategory by remember { mutableStateOf<String?>(null) }
    var graphsOffsetPx by remember { mutableIntStateOf(0) }
    var pendingInvestment by remember { mutableStateOf<RankedInvestmentOption?>(null) }

    LaunchedEffect(state.investmentAmountInr) {
        if (amountText.toIntOrNull() != state.investmentAmountInr) {
            amountText = state.investmentAmountInr.toString()
        }
    }
    LaunchedEffect(state.investmentDurationMonths) {
        if (durationText.toIntOrNull() != state.investmentDurationMonths) {
            durationText = state.investmentDurationMonths.toString()
        }
    }
    LaunchedEffect(state.financialGoal) {
        if (goalText != state.financialGoal) {
            goalText = state.financialGoal
        }
    }
    LaunchedEffect(state.metrics.protectedPrincipalFloorInr) {
        if (floorText.toIntOrNull() != state.metrics.protectedPrincipalFloorInr) {
            floorText = state.metrics.protectedPrincipalFloorInr.toString()
        }
    }

    val forecast = state.forecast
    val selectedOptionId = state.selectedInvestmentOptionId
    val selectedPlan = forecast.rankedOptions.firstOrNull { it.id == selectedOptionId } ?: forecast.rankedOptions.first()
    val parsedAmount = amountText.toIntOrNull() ?: state.investmentAmountInr
    val parsedDuration = durationText.toIntOrNull() ?: state.investmentDurationMonths
    val protectedFloor = floorText.toIntOrNull() ?: state.metrics.protectedPrincipalFloorInr
    val investableSurplus = maxOf(0, state.unspentLeafCount - protectedFloor)
    val dipsBelowFloor = parsedAmount > investableSurplus

    val banners = listOf(
        Triple(
            "Capital-protected savings",
            "Keep your principal untouched with steady fixed-income returns",
            Brush.linearGradient(listOf(Color(0xFF0D9488), Color(0xFF0369A1)))
        ),
        Triple(
            "Gold price 10-month ML outlook",
            "Projected month 10 rate: ₹${forecast.projectedGoldMonth10Price}/g",
            Brush.linearGradient(listOf(Color(0xFFD97706), Color(0xFFB45309)))
        ),
        Triple(
            "Voice-guided investing",
            "Speak your goal in Tamil, Hindi, Telugu, Kannada, Malayalam or English",
            Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF7C3AED)))
        )
    )
    val pagerState = rememberPagerState(pageCount = { banners.size })

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Investments", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)

        // Sliding promotional banners
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
        ) { page ->
            val (title, sub, brush) = banners[page]
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(
                        1.2.dp,
                        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.75f), Color(0xFF93C5FD))),
                        RoundedCornerShape(18.dp)
                    )
                    .background(brush)
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f))
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            repeat(banners.size) { idx ->
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(if (pagerState.currentPage == idx) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (pagerState.currentPage == idx) MaterialTheme.colorScheme.primary else Color(0xFFCBD5E1))
                )
            }
        }

        // Four investment options with individual icons (interactive panels open on tap)
        OptiMintGradientCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ActionIconTile("Gold", R.drawable.ic_invest_gold, Modifier.weight(1f)) {
                    activeCategory = if (activeCategory == "gold") null else "gold"
                    viewModel.selectInvestmentCategory("gold")
                }
                ActionIconTile("Mutual funds", R.drawable.ic_invest_mutual, Modifier.weight(1f)) {
                    activeCategory = if (activeCategory == "mutual") null else "mutual"
                    viewModel.selectInvestmentCategory("mutual")
                }
                ActionIconTile("Fixed income", R.drawable.ic_invest_safe, Modifier.weight(1f)) {
                    activeCategory = if (activeCategory == "fixed") null else "fixed"
                    viewModel.selectInvestmentCategory("fixed")
                }
                ActionIconTile("Explore", R.drawable.ic_invest_explore, Modifier.weight(1f)) {
                    activeCategory = if (activeCategory == "explore") null else "explore"
                    viewModel.selectInvestmentCategory("explore")
                }
            }
        }

        // Dedicated interactive drawer when user taps Gold, Mutual funds, Fixed income, or Explore
        activeCategory?.let { cat ->
            val catOption = when (cat) {
                "gold" -> forecast.rankedOptions.firstOrNull { it.id == "gold_jewellery_reserve" } ?: selectedPlan
                "mutual" -> forecast.rankedOptions.firstOrNull { it.id == "balanced_hybrid_fund" } ?: selectedPlan
                "fixed" -> forecast.rankedOptions.firstOrNull { it.id == "fixed_income_treasury" } ?: selectedPlan
                else -> selectedPlan
            }
            OptiMintGradientCard(accent = true, containerColor = Color(0xFFF8FAFF)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (cat) {
                                "gold" -> "Gold and jewellery outlook".toUiSentenceCase()
                                "mutual" -> "Mutual funds overview".toUiSentenceCase()
                                "fixed" -> "Fixed-income weekly shield".toUiSentenceCase()
                                else -> "Explore all investments".toUiSentenceCase()
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(onClick = { activeCategory = null }) {
                            Text("Close".toUiSentenceCase())
                        }
                    }

                    if (cat == "explore") {
                        forecast.rankedOptions.forEach { opt ->
                            val isChosen = opt.id == selectedOptionId
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isChosen) MaterialTheme.colorScheme.primaryContainer else Color.White,
                                border = fintechGradientBorder(accent = isChosen),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.selectInvestmentOption(opt.id) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(opt.title.toUiSentenceCase(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text("${opt.riskTier} · +₹${opt.weeklyReturnInr}/wk · +₹${opt.monthlyReturnInr}/mo".toUiSentenceCase(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(
                                        text = "${"%.1f".format(opt.expectedAnnualRatePct)}% p.a.",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (opt.principalProtected) Color(0xFF1E8E3E) else Color(0xFFB45309)
                                    )
                                }
                            }
                        }
                    } else {
                        Text(catOption.title.toUiSentenceCase(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (cat == "gold") {
                                "10-month ML gold forecast: ₹${forecast.projectedGoldMonth10Price}/g · Projected +₹${catOption.weeklyReturnInr}/wk (₹${catOption.monthlyReturnInr}/mo) on ₹$parsedAmount."
                            } else {
                                "${catOption.subtitle} · +₹${catOption.weeklyReturnInr}/wk (₹${catOption.monthlyReturnInr}/mo) on ₹$parsedAmount."
                            }.toUiSentenceCase(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                viewModel.selectInvestmentOption(catOption.id)
                                if (graphsOffsetPx > 0) {
                                    scope.launch { scrollState.animateScrollTo(graphsOffsetPx) }
                                }
                            },
                            border = fintechGradientBorder(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("View graph".toUiSentenceCase())
                        }
                        Button(
                            enabled = activity != null && parsedAmount > 0 && !dipsBelowFloor,
                            onClick = {
                                viewModel.selectInvestmentOption(catOption.id)
                                pendingInvestment = catOption
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Proceed".toUiSentenceCase())
                        }
                    }
                }
            }
        }

        // Prominent voice assistant option (Mobile vs Smartwatch)
        OptiMintGradientCard(accent = true, containerColor = Color(0xFFF5F8FF)) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Voice investment assistant", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    "Choose mobile or smartwatch to speak your goal, amount and risk comfort.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallPillButton("Use mobile", !state.useWatchAudio, Modifier.weight(1f)) {
                        viewModel.setWatchAudioEnabled(false)
                        onOpenVoice()
                    }
                    SmallPillButton("Use smartwatch", state.useWatchAudio, Modifier.weight(1f)) {
                        viewModel.setWatchAudioEnabled(true)
                        onOpenVoice()
                    }
                }
            }
        }

        // Idle balance and sovereign-backed capital preservation
        OptiMintGradientCard(accent = true) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Sovereign-backed capital preservation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Idle balance: ₹${state.idleAnalysis.cachedBalanceInr}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Untouched: ${state.idleAnalysis.idleDays} day(s) (${state.idleAnalysis.untouchedDurationHours} hr)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Protected principal floor: ₹$protectedFloor", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Investable surplus: ₹$investableSurplus",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (investableSurplus > 0) Color(0xFF1E8E3E) else Color(0xFFB45309)
                    )
                }
                if (dipsBelowFloor) {
                    Text(
                        text = "Proposed amount ₹${state.investmentAmountInr} exceeds surplus ₹$investableSurplus above protected floor",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF991B1B)
                    )
                }
            }
        }

        // Dynamic investment inputs (updating all graphs dynamically)
        OptiMintGradientCard {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Your investment preferences", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = {
                            val clean = it.filter { ch -> ch.isDigit() }
                            amountText = clean
                            clean.toIntOrNull()?.let { amt ->
                                viewModel.updateInvestmentInputs(amt, state.investmentDurationMonths, goalText, state.riskPreference)
                            }
                        },
                        label = { Text("Amount (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = durationText,
                        onValueChange = {
                            val clean = it.filter { ch -> ch.isDigit() }
                            durationText = clean
                            clean.toIntOrNull()?.let { dur ->
                                viewModel.updateInvestmentInputs(state.investmentAmountInr, dur, goalText, state.riskPreference)
                            }
                        },
                        label = { Text("Months") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = goalText,
                    onValueChange = {
                        goalText = it
                        viewModel.updateInvestmentInputs(state.investmentAmountInr, state.investmentDurationMonths, it, state.riskPreference)
                    },
                    label = { Text("Financial goal") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = floorText,
                    onValueChange = {
                        val clean = it.filter { ch -> ch.isDigit() }
                        floorText = clean
                        clean.toIntOrNull()?.let { fv -> viewModel.updateProtectedPrincipalFloor(fv) }
                    },
                    label = { Text("Protected principal floor (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("Lower risk", "Moderate risk", "Higher risk").forEach { tier ->
                        SmallPillButton(tier, state.riskPreference == tier, Modifier.weight(1f)) {
                            viewModel.updateInvestmentInputs(state.investmentAmountInr, state.investmentDurationMonths, goalText, tier)
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    listOf("Instant withdrawal", "30-day notice", "90-day lock").forEach { liq ->
                        FilterChip(
                            selected = state.liquidityPreference.equals(liq, ignoreCase = true),
                            onClick = { viewModel.updateLiquidityPreference(liq) },
                            label = { Text(liq, maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    listOf("Weekly payout", "Monthly payout", "Quarterly payout", "At maturity").forEach { pay ->
                        FilterChip(
                            selected = state.payoutPreference.equals(pay, ignoreCase = true),
                            onClick = { viewModel.updatePayoutPreference(pay) },
                            label = { Text(pay.toUiSentenceCase(), maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = {
                            val amt = amountText.toIntOrNull()?.coerceAtLeast(1) ?: state.investmentAmountInr
                            val dur = durationText.toIntOrNull()?.coerceIn(1, 60) ?: state.investmentDurationMonths
                            val fl = floorText.toIntOrNull()?.coerceAtLeast(0) ?: state.metrics.protectedPrincipalFloorInr
                            viewModel.updateProtectedPrincipalFloor(fl)
                            viewModel.updateInvestmentInputs(amt, dur, goalText, state.riskPreference)
                            if (graphsOffsetPx > 0) {
                                scope.launch { scrollState.animateScrollTo(graphsOffsetPx) }
                            }
                        },
                        border = fintechGradientBorder(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Update graphs".toUiSentenceCase(), maxLines = 1)
                    }
                    Button(
                        enabled = activity != null && parsedAmount > 0 && !dipsBelowFloor,
                        onClick = {
                            val amt = amountText.toIntOrNull()?.coerceAtLeast(1) ?: state.investmentAmountInr
                            val dur = durationText.toIntOrNull()?.coerceIn(1, 60) ?: state.investmentDurationMonths
                            val fl = floorText.toIntOrNull()?.coerceAtLeast(0) ?: state.metrics.protectedPrincipalFloorInr
                            viewModel.updateProtectedPrincipalFloor(fl)
                            viewModel.updateInvestmentInputs(amt, dur, goalText, state.riskPreference)
                            pendingInvestment = selectedPlan
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Proceed".toUiSentenceCase(), maxLines = 1)
                    }
                }
            }
        }

        // Graph 1: Risk comparison graph
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    graphsOffsetPx = coords.positionInParent().y.toInt()
                }
        ) {
            SimpleLineGraphCard(
                title = "1. Risk comparison graph",
                subtitle = "Projected ₹ return on ₹${maxOf(parsedAmount, 500)} over ${parsedDuration.coerceIn(1, 60)}m across options",
                points = forecast.riskComparisonPoints,
                lineColor = Color(0xFF1A73E8),
                valuePrefix = "₹"
            )
        }

        // Graph 2: 10-month Gold/Jewellery prediction (actual solid vs ML predicted dashed + uncertainty range)
        GoldPredictionGraphCard(
            series = forecast.goldPriceSeries,
            projectedMonth10 = forecast.projectedGoldMonth10Price
        )

        // Graph 3: Expected return graph (Conservative, Expected, Optimistic)
        ScenarioReturnGraphCard(
            planTitle = forecast.selectedPlanTitle,
            series = forecast.scenarioReturnSeries,
            amountInr = parsedAmount,
            durationMonths = parsedDuration.coerceIn(1, 60),
            expectedEndInr = forecast.projectedExpectedEndInr
        )

        // Risk disclosure
        Surface(
            color = Color(0xFFFFF7ED),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color(0xFFFED7AA)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Capital-protected fixed-income options are prioritised when protecting principal. Market-linked mutual funds and gold can lose value.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9A3412),
                modifier = Modifier.padding(12.dp)
            )
        }

        // Separated by Lower risk, Moderate risk, Higher risk
        listOf("Lower risk", "Moderate risk", "Higher risk").forEach { tier ->
            val group = forecast.rankedOptions.filter { it.riskTier == tier }
            if (group.isNotEmpty()) {
                InvestmentGroupSection(
                    heading = tier,
                    options = group,
                    selectedId = selectedOptionId,
                    canProceed = activity != null && parsedAmount > 0 && !dipsBelowFloor,
                    onSelect = { viewModel.selectInvestmentOption(it.id) },
                    onProceed = {
                        viewModel.selectInvestmentOption(it.id)
                        pendingInvestment = it
                    }
                )
            }
        }

        Button(
            enabled = activity != null && parsedAmount > 0 && !dipsBelowFloor,
            onClick = { pendingInvestment = selectedPlan },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (dipsBelowFloor) {
                    "Protected floor blocks ₹$parsedAmount (max surplus ₹$investableSurplus)"
                } else {
                    "Proceed to invest ₹$parsedAmount"
                }.toUiSentenceCase()
            )
        }
    }

    pendingInvestment?.let { option ->
        AlertDialog(
            onDismissRequest = { pendingInvestment = null },
            title = { Text("Confirm investment permission") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Plan: ${option.title}", style = MaterialTheme.typography.titleSmall)
                    Text("Risk tier: ${option.riskTier}", style = MaterialTheme.typography.bodySmall)
                    Text("Amount: ₹$parsedAmount for ${parsedDuration.coerceIn(1, 60)} months", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (option.principalProtected) "Principal stays protected — capital never decreases."
                        else "Note: market-linked investments can lose value.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val floor = floorText.toIntOrNull() ?: 0
                    activity?.let {
                        viewModel.investWithConsent(
                            activity = it,
                            option = option,
                            protectedFloor = floor,
                            proposedAmountInr = parsedAmount,
                            liquidityPref = state.liquidityPreference,
                            payoutPref = state.payoutPreference
                        )
                    }
                    pendingInvestment = null
                }) {
                    Text("Proceed".toUiSentenceCase())
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingInvestment = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun VaultScreen(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    onOpenLoadVault: () -> Unit,
    onOpenSetAside: () -> Unit,
    onOpenAddBill: () -> Unit,
    onOpenVoice: () -> Unit
) {
    val activity = LocalContext.current as? FragmentActivity
    val upcomingBills = state.dueBills.filter { !it.status.equals("Paid", ignoreCase = true) }
    val completedBills = state.dueBills.filter { it.status.equals("Paid", ignoreCase = true) }
    val dueTotal = upcomingBills.sumOf { it.amountInr }
    val approvedCount = upcomingBills.count { it.status.equals("Due", ignoreCase = true) && it.autoPayEnabled }
    var editingBill by remember { mutableStateOf<DueBillEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Vault and automatic dues", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)

        if (state.lowBalanceWarning.isNotBlank()) {
            Surface(
                color = Color(0xFFFEF2F2),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFFFECACA)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.lowBalanceWarning,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF991B1B),
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Vault summary card
        OptiMintGradientCard(accent = true) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Available vault", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹${state.unspentLeafCount}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Set aside", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹${state.metrics.setAsideForBillsInr}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Upcoming dues", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹$dueTotal", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val compactPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    OutlinedButton(
                        onClick = { viewModel.loadVaultCash(500) },
                        modifier = Modifier.weight(1f),
                        contentPadding = compactPadding
                    ) { Text("+₹500", maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { viewModel.loadVaultCash(1000) },
                        modifier = Modifier.weight(1f),
                        contentPadding = compactPadding
                    ) { Text("+₹1,000", maxLines = 1, softWrap = false) }
                    Button(
                        onClick = onOpenLoadVault,
                        modifier = Modifier.weight(1f),
                        contentPadding = compactPadding
                    ) { Text("Add money", maxLines = 1, softWrap = false) }
                }
            }
        }

        // Four icon-based options inside Vault
        OptiMintGradientCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ActionIconTile("Add money", R.drawable.ic_action_vault, Modifier.weight(1f), onOpenLoadVault)
                ActionIconTile("Set aside", R.drawable.ic_action_balance, Modifier.weight(1f), onOpenSetAside)
                ActionIconTile("Add bill", R.drawable.ic_action_bills, Modifier.weight(1f), onOpenAddBill)
                ActionIconTile("Watch alert", R.drawable.ic_action_autopay, Modifier.weight(1f)) {
                    viewModel.postWatchAlertsForDueBills()
                }
            }
        }

        // Upcoming recurring bills & permissions
        OptiMintGradientCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Upcoming due bills", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    TextButton(onClick = onOpenVoice) { Text("Add by voice") }
                }

                if (upcomingBills.isEmpty()) {
                    Text("No upcoming dues.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    upcomingBills.forEach { bill ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFFF8FAFC),
                            border = fintechGradientBorder(accent = bill.autoPayEnabled),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(bill.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            text = "${bill.billerTag} | ₹${bill.amountInr} | Due ${bill.dueDate} | ${bill.status}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = bill.autoPayEnabled,
                                        onCheckedChange = { viewModel.toggleBillAutoPay(bill, it) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = { editingBill = bill }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Outlined.Edit, contentDescription = "Modify bill", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { viewModel.cancelRecurringBill(bill) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Cancel bill", modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    TextButton(onClick = { viewModel.payBillWithProviderConfirmation(bill, "DASHBOARD") }) {
                                        Text("Pay now")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Button(
            enabled = activity != null && approvedCount > 0,
            onClick = { activity?.let { viewModel.runApprovedAutoPay(it) } },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Authorise auto-pay for $approvedCount bill(s)")
        }

        // Completed payments card
        OptiMintGradientCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Completed payments (${completedBills.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                if (completedBills.isEmpty()) {
                    Text(
                        "Payments appear here once confirmed by the payment provider.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    completedBills.forEach { bill ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(bill.title, style = MaterialTheme.typography.bodySmall)
                            Text("₹${bill.amountInr} Paid", style = MaterialTheme.typography.bodySmall, color = Color(0xFF1E8E3E))
                        }
                    }
                }
            }
        }
    }

    editingBill?.let { bill ->
        ModifyBillDialog(
            bill = bill,
            onDismiss = { editingBill = null },
            onSave = { amt, due ->
                viewModel.modifyBillTerms(bill, amt, due)
                editingBill = null
            }
        )
    }
}

@Composable
private fun ProfileScreen(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    onOpenHistory: () -> Unit,
    onOpenVoice: () -> Unit,
    onCheckBalance: () -> Unit
) {
    var apiUrl by remember(state.apiBaseUrl) { mutableStateOf(state.apiBaseUrl) }
    var holder by remember(state.holderId) { mutableStateOf(state.holderId) }
    var nluUrl by remember(state.nluEndpoint) {
        mutableStateOf(if (state.nluEndpoint.isNotBlank()) "Configured ••••" else "")
    }
    var nluKey by remember(state.nluToken) {
        mutableStateOf(if (state.nluToken.isNotBlank()) "Configured ••••" else "")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Profile", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)

        OptiMintGradientCard(accent = true) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .border(1.5.dp, Brush.linearGradient(FintechAccentGradient), CircleShape)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.holderId.takeLast(2),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Column {
                    Text("Optimint account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text("UPI ID: ${state.personalUpiId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = if (state.isOnline) "Connected" else "Offline mode",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isOnline) Color(0xFF1E8E3E) else Color(0xFFB45309)
                    )
                }
            }
        }

        // Four icon-based options in Profile
        OptiMintGradientCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ActionIconTile("Balance", R.drawable.ic_action_balance, Modifier.weight(1f), onCheckBalance)
                ActionIconTile("History", R.drawable.ic_action_history, Modifier.weight(1f), onOpenHistory)
                ActionIconTile("Voice", R.drawable.ic_voice_mic, Modifier.weight(1f), onOpenVoice)
                ActionIconTile("Sync now", R.drawable.ic_invest_safe, Modifier.weight(1f)) {
                    viewModel.triggerSyncNow()
                }
            }
        }

        // Ready for real API connections
        OptiMintGradientCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Connected services", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = apiUrl,
                    onValueChange = { apiUrl = it },
                    label = { Text("Payment server address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = holder,
                    onValueChange = { holder = it },
                    label = { Text("Account identifier") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = nluUrl,
                    onValueChange = { nluUrl = it },
                    label = { Text("Voice language service URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = nluKey,
                    onValueChange = { nluKey = it },
                    label = { Text("Voice language access token") },
                    singleLine = true,
                    visualTransformation = if (nluKey.startsWith("Configured")) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { viewModel.updateSettings(apiUrl, holder, nluUrl, nluKey) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save settings")
                }
            }
        }
    }
}

@Composable
private fun VoiceConversationTab(
    state: OptiMintUiState,
    viewModel: OptiMintViewModel,
    autoListenTrigger: Int,
    onNavigateTab: (Int) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var typedPhrase by remember { mutableStateOf("") }
    var launchListening: () -> Unit = {}

    val voicePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            launchListening()
        }
    }

    val speechFallbackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val spoken = res.data
            ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotBlank()) {
            viewModel.submitFallbackVoiceTranscript(spoken, onNavigateTab)
        }
    }

    launchListening = {
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val needsBt = state.useWatchAudio &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        if (!hasAudio || needsBt) {
            val reqs = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (state.useWatchAudio && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                reqs.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            voicePermissionLauncher.launch(reqs.toTypedArray())
        } else {
            viewModel.startVoiceCommand(
                onNavigateTab = onNavigateTab,
                onRequestPermissions = { perms -> voicePermissionLauncher.launch(perms) },
                onFallbackIntent = { intent -> speechFallbackLauncher.launch(intent) }
            )
        }
    }

    // Start listening automatically when opened via any mic trigger, and stop cleanly when closing the tab.
    LaunchedEffect(autoListenTrigger) {
        if (autoListenTrigger > 0) {
            launchListening()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.stopVoiceListening()
        }
    }

    val strings = remember(state.selectedLanguage) {
        VoiceNluClient.localizedTabStrings(state.selectedLanguage)
    }

    // Auto-scroll to latest message, live spoken partial bubble, or processing reply bubble.
    LaunchedEffect(
        state.voiceChatMessages.size,
        state.activePartialTranscript,
        state.isVoiceListening,
        state.isVoiceProcessing
    ) {
        val totalRows = state.voiceChatMessages.size +
            (if (state.isVoiceListening || state.activePartialTranscript.isNotBlank()) 1 else 0) +
            (if (state.isVoiceProcessing) 1 else 0)
        if (totalRows > 0) {
            listState.animateScrollToItem(totalRows - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF3F6FA))
    ) {
        // WhatsApp-style top conversation header
        Surface(color = Color.White, shadowElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                        Image(
                            painter = painterResource(id = R.drawable.optimint_logo),
                            contentDescription = "Optimint",
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                        Column {
                            Text(strings.headerTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = when {
                                    state.isVoiceListening -> strings.listeningLabel
                                    state.isVoiceProcessing -> strings.processingLabel
                                    else -> "${state.selectedLanguage.nativeLabel} | ${if (state.useWatchAudio) strings.watchLabel else strings.mobileLabel}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.isVoiceListening) Color(0xFF1E8E3E) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallPillButton(strings.mobileLabel, !state.useWatchAudio) { viewModel.setWatchAudioEnabled(false) }
                        SmallPillButton(strings.watchLabel, state.useWatchAudio) { viewModel.setWatchAudioEnabled(true) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SUPPORTED_LANGUAGES.forEach { lang ->
                        val selected = state.selectedLanguage.bcp47 == lang.bcp47
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color(0xFFF8FAFC),
                            border = fintechGradientBorder(accent = selected),
                            modifier = Modifier.clickable {
                                val wasListening = state.isVoiceListening
                                viewModel.selectLanguage(lang)
                                if (wasListening) {
                                    viewModel.stopVoiceListening()
                                    launchListening()
                                }
                            }
                        ) {
                            Text(
                                text = lang.nativeLabel,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Conversation feed: spoken voice on LEFT, native-language operation reply on RIGHT
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.voiceChatMessages.isEmpty() && !state.isVoiceListening && !state.isVoiceProcessing) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = fintechGradientBorder(accent = false),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = strings.welcomePrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            items(state.voiceChatMessages, key = { it.id }) { msg ->
                if (msg.isUser) {
                    // LEFT bubble: what was spoken
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
                            color = Color.White,
                            border = fintechGradientBorder(accent = false),
                            shadowElevation = 1.dp,
                            modifier = Modifier.widthIn(max = 290.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF0F172A))
                                Text(
                                    text = "${msg.languageLabel} • ${msg.timestampLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    // RIGHT bubble: reply strictly in that language after executing the operation
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
                            color = Color(0xFFE6F4EA),
                            border = fintechGradientBorder(accent = true),
                            shadowElevation = 1.dp,
                            modifier = Modifier.widthIn(max = 295.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                                if (msg.hasPendingConfirmation) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { viewModel.confirmPendingVoiceOperation(onNavigateTab) },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(strings.proceedLabel)
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.cancelPendingVoiceOperation(onNavigateTab) },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(strings.cancelLabel)
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${msg.languageLabel} • ${msg.timestampLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF475569)
                                    )
                                    msg.targetTab?.let { target ->
                                        val tabLabel = when (target) {
                                            1 -> strings.openPaymentsLabel
                                            2 -> strings.openInvestmentsLabel
                                            3 -> strings.openVaultLabel
                                            else -> strings.openDefaultLabel
                                        }
                                        TextButton(
                                            onClick = { onNavigateTab(target) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) {
                                            Text(tabLabel)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.isVoiceListening || state.activePartialTranscript.isNotBlank()) {
                item("live_speaking_left") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
                            color = Color.White,
                            border = fintechGradientBorder(accent = true),
                            modifier = Modifier.widthIn(max = 285.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = state.activePartialTranscript.ifBlank { strings.listeningLabel },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF0F172A)
                                )
                                Text(strings.speakingNowLabel, style = MaterialTheme.typography.labelSmall, color = Color(0xFF1E8E3E))
                            }
                        }
                    }
                }
            }

            if (state.isVoiceProcessing) {
                item("live_processing_right") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
                            color = Color(0xFFE6F4EA),
                            border = fintechGradientBorder(accent = false),
                            modifier = Modifier.widthIn(max = 240.dp)
                        ) {
                            Text(
                                text = strings.performingActionLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF334155),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bottom WhatsApp-style composer + Mic action button
        Surface(color = Color.White, shadowElevation = 4.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = typedPhrase,
                    onValueChange = { typedPhrase = it },
                    placeholder = { Text(strings.typeHint) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f)
                )
                if (typedPhrase.isNotBlank()) {
                    IconButton(
                        onClick = {
                            viewModel.submitTypedVoicePhrase(typedPhrase, onNavigateTab)
                            typedPhrase = ""
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send", tint = Color.White)
                    }
                }
                IconButton(
                    onClick = {
                        if (state.isVoiceListening) {
                            viewModel.stopVoiceListening()
                        } else {
                            launchListening()
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (state.isVoiceListening) Color(0xFF1E8E3E) else MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = "Tap to speak", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun TransactionHistorySheetContent(state: OptiMintUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Transaction history", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        if (state.ledger.isEmpty()) {
            Text("No transactions recorded yet.", style = MaterialTheme.typography.bodyMedium)
        } else {
            state.ledger.forEachIndexed { idx, entry ->
                if (idx > 0) HorizontalDivider(color = Color(0xFFE2E8F0))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.note, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("Balance ₹${entry.balanceAfterInr}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val sign = if (entry.deltaInr >= 0) "+₹" else "-₹"
                    val color = if (entry.deltaInr >= 0) Color(0xFF1E8E3E) else Color(0xFF1F2937)
                    Text("$sign${abs(entry.deltaInr)}", style = MaterialTheme.typography.titleSmall, color = color)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun PaymentSuccessDialog(
    receipt: PaymentReceipt,
    hasTransferCode: Boolean = false,
    onDone: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = Color.White,
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE6F4EA)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Success",
                        tint = Color(0xFF1E8E3E),
                        modifier = Modifier.size(30.dp)
                    )
                }
                Text(receipt.statusLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("₹${receipt.amountInr}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
                Text("To ${receipt.recipientName}", style = MaterialTheme.typography.bodyMedium)
                if (receipt.recipientHandle.isNotBlank()) {
                    Text(receipt.recipientHandle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Reference: ${receipt.transactionId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(receipt.timestampIso, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text(if (hasTransferCode) "Show ₹${receipt.amountInr} qr for receiver".toUiSentenceCase() else "Done")
            }
        }
    )
}

@Composable
private fun SimpleLineGraphCard(
    title: String,
    subtitle: String,
    points: List<ChartPoint>,
    lineColor: Color,
    valuePrefix: String = "",
    valueSuffix: String = ""
) {
    OptiMintGradientCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (points.size >= 2) {
                val minV = points.minOf { it.value }
                val maxV = points.maxOf { it.value }
                val span = (maxV - minV).takeIf { it > 0.001f } ?: 1f

                Canvas(modifier = Modifier.fillMaxWidth().height(115.dp)) {
                    val padX = 12.dp.toPx()
                    val padY = 10.dp.toPx()
                    val w = size.width - padX * 2
                    val h = size.height - padY * 2
                    for (g in 0..2) {
                        val y = padY + (h * g / 2f)
                        drawLine(Color(0xFFE2E8F0), Offset(padX, y), Offset(size.width - padX, y), 1.dp.toPx())
                    }
                    val coords = points.mapIndexed { idx, pt ->
                        Offset(padX + (w * idx / (points.size - 1)), padY + h - ((pt.value - minV) / span) * h)
                    }
                    val linePath = Path().apply {
                        moveTo(coords.first().x, coords.first().y)
                        for (i in 1 until coords.size) lineTo(coords[i].x, coords[i].y)
                    }
                    drawPath(linePath, lineColor, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    coords.forEach { pt ->
                        drawCircle(Color.White, 4.dp.toPx(), pt)
                        drawCircle(lineColor, 2.5.dp.toPx(), pt)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${points.first().label}: $valuePrefix${"%.1f".format(points.first().value)}$valueSuffix", style = MaterialTheme.typography.labelSmall)
                    Text("${points.last().label}: $valuePrefix${"%.1f".format(points.last().value)}$valueSuffix", style = MaterialTheme.typography.labelSmall, color = lineColor)
                }
            }
        }
    }
}

@Composable
private fun GoldPredictionGraphCard(series: List<PredictionPoint>, projectedMonth10: Int) {
    OptiMintGradientCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("2. Gold and jewellery 10-month ML forecast", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(
                text = "Solid: actual past rates | Dashed: ML forecast (Month 10 est. ₹$projectedMonth10/g) with uncertainty band",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (series.size >= 2) {
                val minV = series.minOf { it.lowerBound }
                val maxV = series.maxOf { it.upperBound }
                val span = (maxV - minV).takeIf { it > 0.001f } ?: 1f

                Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
                    val padX = 12.dp.toPx()
                    val padY = 10.dp.toPx()
                    val w = size.width - padX * 2
                    val h = size.height - padY * 2
                    for (g in 0..2) {
                        val y = padY + (h * g / 2f)
                        drawLine(Color(0xFFE2E8F0), Offset(padX, y), Offset(size.width - padX, y), 1.dp.toPx())
                    }

                    fun toOffset(idx: Int, v: Float): Offset =
                        Offset(padX + (w * idx / (series.size - 1)), padY + h - ((v - minV) / span) * h)

                    val predStart = series.indexOfFirst { it.isPrediction }.coerceAtLeast(1)
                    // Shaded uncertainty range for ML predictions
                    val bandPath = Path().apply {
                        val firstPt = toOffset(predStart - 1, series[predStart - 1].value)
                        moveTo(firstPt.x, firstPt.y)
                        for (i in predStart until series.size) {
                            val u = toOffset(i, series[i].upperBound)
                            lineTo(u.x, u.y)
                        }
                        for (i in series.size - 1 downTo predStart) {
                            val l = toOffset(i, series[i].lowerBound)
                            lineTo(l.x, l.y)
                        }
                        close()
                    }
                    drawPath(bandPath, Color(0xFFD97706).copy(alpha = 0.16f))

                    // Solid historical actual prices
                    val actualPath = Path().apply {
                        val s0 = toOffset(0, series[0].value)
                        moveTo(s0.x, s0.y)
                        for (i in 1 until predStart) {
                            val pt = toOffset(i, series[i].value)
                            lineTo(pt.x, pt.y)
                        }
                    }
                    drawPath(actualPath, Color(0xFF0F172A), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))

                    // Dashed ML predictions
                    val predPath = Path().apply {
                        val anchor = toOffset(predStart - 1, series[predStart - 1].value)
                        moveTo(anchor.x, anchor.y)
                        for (i in predStart until series.size) {
                            val pt = toOffset(i, series[i].value)
                            lineTo(pt.x, pt.y)
                        }
                    }
                    drawPath(
                        predPath,
                        Color(0xFFD97706),
                        style = Stroke(
                            width = 3.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                        )
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Actual: ₹${series.first().value.roundToInt()}/g", style = MaterialTheme.typography.labelSmall)
                    val last = series.last()
                    Text(
                        text = "M10: ₹${last.value.roundToInt()}/g (±₹${((last.upperBound - last.lowerBound) / 2f).roundToInt()})",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFD97706)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScenarioReturnGraphCard(
    planTitle: String,
    series: List<MultiScenarioPoint>,
    amountInr: Int,
    durationMonths: Int,
    expectedEndInr: Int
) {
    OptiMintGradientCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("3. Expected investment return graph", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(
                text = "${planTitle.toUiSentenceCase()}: ₹${maxOf(amountInr, 500)} over $durationMonths months | Expected value: ₹$expectedEndInr",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (series.size >= 2) {
                val minV = series.minOf { minOf(it.conservative, minOf(it.expected, it.optimistic)) }
                val maxV = series.maxOf { maxOf(it.conservative, maxOf(it.expected, it.optimistic)) }
                val span = (maxV - minV).takeIf { it > 0.001f } ?: 1f

                Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
                    val padX = 12.dp.toPx()
                    val padY = 10.dp.toPx()
                    val w = size.width - padX * 2
                    val h = size.height - padY * 2
                    for (g in 0..2) {
                        val y = padY + (h * g / 2f)
                        drawLine(Color(0xFFE2E8F0), Offset(padX, y), Offset(size.width - padX, y), 1.dp.toPx())
                    }

                    fun drawScenario(color: Color, selector: (MultiScenarioPoint) -> Float) {
                        val path = Path().apply {
                            series.forEachIndexed { idx, pt ->
                                val x = padX + (w * idx / (series.size - 1))
                                val y = padY + h - ((selector(pt) - minV) / span) * h
                                if (idx == 0) moveTo(x, y) else lineTo(x, y)
                            }
                        }
                        drawPath(path, color, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
                    }

                    drawScenario(Color(0xFF64748B)) { it.conservative }
                    drawScenario(Color(0xFF1A73E8)) { it.expected }
                    drawScenario(Color(0xFF1E8E3E)) { it.optimistic }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Conservative: ₹${series.last().conservative.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                    Text("Expected: ₹${series.last().expected.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF1A73E8))
                    Text("Optimistic: ₹${series.last().optimistic.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF1E8E3E))
                }
            }
        }
    }
}

@Composable
private fun InvestmentGroupSection(
    heading: String,
    options: List<RankedInvestmentOption>,
    selectedId: String,
    canProceed: Boolean,
    onSelect: (RankedInvestmentOption) -> Unit,
    onProceed: (RankedInvestmentOption) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        options.forEach { opt ->
            val selected = opt.id == selectedId
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.White
                ),
                border = fintechGradientBorder(accent = selected),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(opt) }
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
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(opt.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(opt.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${"%.1f".format(opt.expectedAnnualRatePct)}% p.a.",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (opt.principalProtected) Color(0xFF1E8E3E) else Color(0xFFB45309)
                            )
                            Text(
                                text = "+₹${opt.weeklyReturnInr}/wk · +₹${opt.monthlyReturnInr}/mo",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (selected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(
                                enabled = canProceed,
                                onClick = { onProceed(opt) }
                            ) {
                                Text("Proceed".toUiSentenceCase())
                            }
                        }
                    }
                }
            }
        }
    }
}

private val FintechSubtleGradient = listOf(Color(0xFF93C5FD), Color(0xFFA5B4FC), Color(0xFF6EE7B7))
private val FintechAccentGradient = listOf(Color(0xFF2563EB), Color(0xFF6366F1), Color(0xFF10B981))

private fun fintechGradientBorder(accent: Boolean = false): BorderStroke = BorderStroke(
    width = if (accent) 1.5.dp else 1.1.dp,
    brush = Brush.linearGradient(if (accent) FintechAccentGradient else FintechSubtleGradient)
)

@Composable
private fun OptiMintGradientCard(
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    cornerRadius: Dp = 18.dp,
    containerColor: Color = Color.White,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(cornerRadius),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = fintechGradientBorder(accent),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = if (accent) 3.dp else 2.dp),
        modifier = modifier.fillMaxWidth(),
        content = content
    )
}

@Composable
private fun ActionIconTile(
    label: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Image(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.1.dp, Brush.linearGradient(FintechSubtleGradient), RoundedCornerShape(16.dp)),
            contentScale = ContentScale.Crop
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ScannerOverlayFrame(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val corner = 28.dp.toPx()
        val stroke = 3.5.dp.toPx()
        val w = size.width
        val h = size.height
        val color = Color.White

        drawLine(color, Offset(0f, 0f), Offset(corner, 0f), stroke, StrokeCap.Round)
        drawLine(color, Offset(0f, 0f), Offset(0f, corner), stroke, StrokeCap.Round)
        drawLine(color, Offset(w - corner, 0f), Offset(w, 0f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(w, corner), stroke, StrokeCap.Round)
        drawLine(color, Offset(0f, h), Offset(corner, h), stroke, StrokeCap.Round)
        drawLine(color, Offset(0f, h - corner), Offset(0f, h), stroke, StrokeCap.Round)
        drawLine(color, Offset(w - corner, h), Offset(w, h), stroke, StrokeCap.Round)
        drawLine(color, Offset(w, h - corner), Offset(w, h), stroke, StrokeCap.Round)
        drawLine(
            color = Color(0xFF38BDF8).copy(alpha = 0.8f),
            start = Offset(10.dp.toPx(), h / 2f),
            end = Offset(w - 10.dp.toPx(), h / 2f),
            strokeWidth = 2.dp.toPx()
        )
    }
}

@Composable
private fun ModeTabButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
            modifier = modifier
        ) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SmallPillButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.White,
        border = fintechGradientBorder(accent = selected),
        modifier = modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)
        )
    }
}

@Composable
private fun AmountInputDialog(
    title: String,
    subtitle: String,
    label: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var amtInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = amtInput,
                    onValueChange = { amtInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text(label) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(amtInput.toIntOrNull() ?: 0) }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddBillDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Int, String, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var due by remember { mutableStateOf(LocalDate.now().plusDays(3).toString()) }
    var tag by remember { mutableStateOf("Electricity") }
    val categories = listOf("Electricity", "Water", "Mobile", "Internet", "Loan", "Other")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add recurring bill") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        SmallPillButton(cat, tag == cat) {
                            tag = cat
                            if (title.isBlank()) title = "$cat bill"
                        }
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Bill name") }, singleLine = true)
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(value = due, onValueChange = { due = it }, label = { Text("Due date") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onCreate(title, amount.toIntOrNull() ?: 0, due, tag) }) { Text("Add bill") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ModifyBillDialog(
    bill: DueBillEntity,
    onDismiss: () -> Unit,
    onSave: (Int, String) -> Unit
) {
    var amount by remember(bill) { mutableStateOf(bill.amountInr.toString()) }
    var due by remember(bill) { mutableStateOf(bill.dueDate) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modify ${bill.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(value = due, onValueChange = { due = it }, label = { Text("Due date") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(amount.toIntOrNull() ?: bill.amountInr, due) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
