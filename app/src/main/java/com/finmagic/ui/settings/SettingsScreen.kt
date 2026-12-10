package com.finmagic.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.finmagic.data.backup.BackupManager
import com.finmagic.data.backup.SavedCsvBackup
import com.finmagic.data.local.AppThemeMode
import com.finmagic.data.local.BillingCycle
import com.finmagic.data.sms.parsers.TxnCategory
import com.finmagic.data.update.UpdateCheckState
import com.finmagic.data.update.UpdateInstallState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.finmagic.ui.theme.StatusSafe
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onNavigateToCategories: () -> Unit = {},
    onNavigateToSmsReview: () -> Unit = {},
    onNavigateToArchivedAccounts: () -> Unit = {},
    onNavigateToBackupRestore: () -> Unit = {}
) {
    val notificationsEnabled by viewModel.notificationsEnabled.collectAsStateWithLifecycle()
    val alertRules by viewModel.alertRules.collectAsStateWithLifecycle()
    val alertTime by viewModel.alertTime.collectAsStateWithLifecycle()
    val largeDebitAlerts by viewModel.largeDebitAlerts.collectAsStateWithLifecycle()
    val largeDebitThreshold by viewModel.largeDebitThreshold.collectAsStateWithLifecycle()
    val cashExpenseCategories by viewModel.cashExpenseCategories.collectAsStateWithLifecycle()
    val cashIncomeCategories by viewModel.cashIncomeCategories.collectAsStateWithLifecycle()
    val startOfMonthDay by viewModel.startOfMonthDay.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val webServerState by viewModel.webServerState.collectAsStateWithLifecycle()
    val webPortalPort by viewModel.webPortalPort.collectAsStateWithLifecycle()
    val webPortalAutoStart by viewModel.webPortalAutoStart.collectAsStateWithLifecycle()
    val updateCheckState by viewModel.updateCheckState.collectAsStateWithLifecycle()
    val updateInstallState by viewModel.updateInstallState.collectAsStateWithLifecycle()
    val autoUpdateEnabled by viewModel.autoUpdateCheckEnabled.collectAsStateWithLifecycle()
    val persistentBackupEnabled by viewModel.persistentBackupEnabled.collectAsStateWithLifecycle()
    val lastBackupAt by viewModel.lastBackupAt.collectAsStateWithLifecycle()
    val lastBackupLabel by viewModel.lastBackupLabel.collectAsStateWithLifecycle()
    val archivedAccountCount by viewModel.archivedAccountCount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(updateInstallState) {
        val ready = updateInstallState as? UpdateInstallState.ReadyToInstall ?: return@LaunchedEffect
        runCatching { context.startActivity(ready.intent) }
    }

    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasSmsPermission = isGranted
        if (isGranted) viewModel.triggerRescan()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val quickStatusText = when {
                !hasSmsPermission -> "Action required"
                notificationsEnabled -> "Ready to monitor"
                else -> "Monitoring idle"
            }
            val summaryTone = if (hasSmsPermission) StatusSafe else MaterialTheme.colorScheme.error
            val biometricLock by viewModel.biometricLockEnabled.collectAsStateWithLifecycle()

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "FinMagic status",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                            Text(
                                text = quickStatusText,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = summaryTone,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StatusMiniTile(
                            label = "SMS",
                            value = if (hasSmsPermission) "On" else "Off",
                            tint = if (hasSmsPermission) StatusSafe else MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        StatusMiniTile(
                            label = "Alerts",
                            value = if (notificationsEnabled) "On" else "Off",
                            tint = if (notificationsEnabled) StatusSafe else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        StatusMiniTile(
                            label = "Backup",
                            value = if (persistentBackupEnabled) "Auto" else "Manual",
                            tint = if (persistentBackupEnabled) StatusSafe else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        StatusMiniTile(
                            label = "Portal",
                            value = if (webServerState.isRunning) "Live" else "Off",
                            tint = if (webServerState.isRunning) StatusSafe else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 1. General & Security
            SettingsGroup(
                title = "General & Security",
                collapsible = true,
                summary = "${themeMode.label}${if (biometricLock) " • Locked" else ""}"
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = Icons.Default.Brightness6,
                                    contentDescription = "Theme",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Theme",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Current: ${themeMode.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        AppThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = AppThemeMode.entries.size
                                ),
                                modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                            ) {
                                Text(mode.label)
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.Fingerprint,
                    title = "Biometric Lock",
                    description = "Require fingerprint or face unlock before opening the app",
                    onClick = { viewModel.setBiometricLockEnabled(!biometricLock) },
                    trailing = {
                        Switch(
                            checked = biometricLock,
                            onCheckedChange = { viewModel.setBiometricLockEnabled(it) },
                            modifier = Modifier.testTag("biometric_lock_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )
            }

            // 2. Accounts & Categories
            var showStartOfMonthDialog by remember { mutableStateOf(false) }
            SettingsGroup(
                title = "Accounts & Categories",
                collapsible = true,
                summary = "Day $startOfMonthDay cycle • ${cashExpenseCategories.size + cashIncomeCategories.size} categories" +
                    if (archivedAccountCount > 0) " • $archivedAccountCount archived" else ""
            ) {
                val (activeCycleY, activeCycleM) = remember(startOfMonthDay) {
                    BillingCycle.monthForTimestamp(System.currentTimeMillis(), startOfMonthDay)
                }
                val activeCycleLabel = remember(activeCycleY, activeCycleM) {
                    BillingCycle.formatMonthLabel(activeCycleY, activeCycleM)
                }
                val activeCycleSpan = remember(activeCycleY, activeCycleM, startOfMonthDay) {
                    BillingCycle.formatCycleSpan(activeCycleY, activeCycleM, startOfMonthDay)
                }
                SettingsItem(
                    icon = Icons.Default.EventNote,
                    title = "Start of Month Day",
                    description = if (startOfMonthDay == BillingCycle.DEFAULT_START_DAY) {
                        "Day 1 • Standard calendar month (1st – last day)"
                    } else {
                        val ruleHint = if (startOfMonthDay >= BillingCycle.NEXT_MONTH_RULE_THRESHOLD) {
                            "≥15 counts in next month"
                        } else {
                            "counts in same month"
                        }
                        "Day $startOfMonthDay ($ruleHint) • $activeCycleLabel: $activeCycleSpan"
                    },
                    onClick = { showStartOfMonthDialog = true },
                    modifier = Modifier.testTag("settings_start_of_month_day_item"),
                    trailing = {
                        Text(
                            text = "Day $startOfMonthDay",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                )

                if (showStartOfMonthDialog) {
                    StartOfMonthDayDialog(
                        currentDay = startOfMonthDay,
                        onDismiss = { showStartOfMonthDialog = false },
                        onSave = { chosen ->
                            viewModel.setStartOfMonthDay(chosen)
                            showStartOfMonthDialog = false
                        }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Filled.Inventory2,
                    title = "Archived Accounts",
                    description = if (archivedAccountCount > 0) {
                        "$archivedAccountCount archived account${if (archivedAccountCount == 1) "" else "s"} • Manage SMS, restore, or delete"
                    } else {
                        "Restore or permanently delete archived accounts"
                    },
                    onClick = onNavigateToArchivedAccounts,
                    modifier = Modifier.testTag("settings_archived_accounts_item"),
                    trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                )

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Filled.Label,
                    title = "Categories & Nicknames",
                    description = "Drag to reorder cash categories and set SMS display nicknames",
                    onClick = onNavigateToCategories,
                    modifier = Modifier.testTag("settings_categories_item"),
                    trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                )
            }

            // 3. SMS & Recognition
            SettingsGroup(
                title = "SMS & Recognition",
                collapsible = true,
                summary = if (hasSmsPermission) "Active" else "Permission needed"
            ) {
                SettingsItem(
                    icon = Icons.Default.Sms,
                    title = "SMS Permission",
                    description = if (hasSmsPermission) "Permission granted" else "Required to detect transactions and bills",
                    trailing = {
                        if (!hasSmsPermission) {
                            TextButton(onClick = { permissionLauncher.launch(Manifest.permission.READ_SMS) }) {
                                Text("Grant")
                            }
                        } else {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Granted", tint = StatusSafe)
                        }
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.Refresh,
                    title = "Rescan SMS Inbox",
                    description = "Search entire inbox for missed transactions and bills",
                    onClick = {
                        if (hasSmsPermission) viewModel.triggerRescan()
                        else permissionLauncher.launch(Manifest.permission.READ_SMS)
                    },
                    modifier = Modifier.testTag("settings_rescan_sms_item")
                )

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.Rule,
                    title = "SMS Review & Teaching",
                    description = "Teach unparsed SMS messages and manage learned rules",
                    onClick = onNavigateToSmsReview,
                    modifier = Modifier.testTag("settings_sms_review_item"),
                    trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                )
            }

            // 4. Notifications & Alerts
            SettingsGroup(
                title = "Notifications & Alerts",
                collapsible = true,
                summary = if (notificationsEnabled) "Daily at $alertTime" else "Disabled"
            ) {
                SettingsItem(
                    icon = Icons.Default.Notifications,
                    title = "Due Date Notifications",
                    description = "Get alerts for upcoming bills",
                    onClick = { viewModel.toggleNotifications(!notificationsEnabled) },
                    trailing = {
                        Switch(
                            checked = notificationsEnabled,
                            onCheckedChange = { viewModel.toggleNotifications(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )

                if (notificationsEnabled) {
                    HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                    var showTimePicker by remember { mutableStateOf(false) }

                    SettingsItem(
                        icon = Icons.Default.AccessTime,
                        title = "Alert Time",
                        description = "Notify me daily at $alertTime",
                        onClick = { showTimePicker = true },
                        trailing = {
                            Text(
                                text = alertTime,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                    )

                    if (showTimePicker) {
                        NotificationTimePickerDialog(
                            initialTime = alertTime,
                            onDismiss = { showTimePicker = false },
                            onConfirm = { hour, minute ->
                                viewModel.setAlertTime("%02d:%02d".format(hour, minute))
                                showTimePicker = false
                            }
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                    var showAlertRules by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.EventNote,
                        title = "Alert Rules",
                        description = "${alertRules.size} active reminder rule${if (alertRules.size == 1) "" else "s"}",
                        onClick = { showAlertRules = true },
                        trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                    )

                    if (showAlertRules) {
                        AlertRulesModal(
                            activeRules = alertRules,
                            onDismiss = { showAlertRules = false },
                            onToggle = { viewModel.toggleAlertRule(it) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.NotificationsActive,
                    title = "Large Debit Alerts",
                    description = "Notify on account debits over ৳%,.0f".format(largeDebitThreshold),
                    onClick = { viewModel.toggleLargeDebitAlerts(!largeDebitAlerts) },
                    trailing = {
                        Switch(
                            checked = largeDebitAlerts,
                            onCheckedChange = { viewModel.toggleLargeDebitAlerts(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )

                if (largeDebitAlerts) {
                    HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                    var showThresholdDialog by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.AttachMoney,
                        title = "Large Debit Threshold",
                        description = "Alert threshold amount for account debits",
                        onClick = { showThresholdDialog = true },
                        trailing = {
                            Text(
                                text = "৳%,.0f".format(largeDebitThreshold),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                    )

                    if (showThresholdDialog) {
                        ThresholdDialog(
                            initial = largeDebitThreshold,
                            onDismiss = { showThresholdDialog = false },
                            onConfirm = { value ->
                                viewModel.setLargeDebitThreshold(value)
                                showThresholdDialog = false
                            }
                        )
                    }
                }
            }

            // 5. Backup & Restore
            SettingsGroup(
                title = "Backup & Restore",
                collapsible = true,
                summary = if (persistentBackupEnabled) "Auto-sync on" else "Manual"
            ) {
                val backupNavDesc = remember(persistentBackupEnabled, lastBackupAt, lastBackupLabel) {
                    if (lastBackupAt > 0L) {
                        val fmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US)
                        val dest = lastBackupLabel ?: BackupManager.PERSISTENT_RELATIVE_DIR
                        "Last saved ${fmt.format(Date(lastBackupAt))} ($dest)"
                    } else if (persistentBackupEnabled) {
                        "Auto-backup enabled • JSON persistent backup & CSV export/restore"
                    } else {
                        "Manage JSON backups, custom sync file, and CSV export/restore"
                    }
                }
                SettingsItem(
                    icon = Icons.Default.Backup,
                    title = "Backup & Restore",
                    description = backupNavDesc,
                    onClick = onNavigateToBackupRestore,
                    modifier = Modifier.testTag("settings_backup_restore_item"),
                    trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                )
            }

            // 6. Web Portal (Wi-Fi / Hotspot)
            SettingsGroup(
                title = "Web Portal (Wi-Fi / Hotspot)",
                collapsible = true,
                summary = if (webServerState.isRunning) "Running :${webServerState.port}" else "Off"
            ) {
                SettingsItem(
                    icon = Icons.Default.Wifi,
                    title = "Enable Web Portal",
                    description = if (webServerState.isRunning) {
                        "Serving on port ${webServerState.port}. Open URL from same Wi-Fi or hotspot"
                    } else {
                        "View, add, and edit accounts, bills, and transactions from a browser"
                    },
                    trailing = {
                        Switch(
                            checked = webServerState.isRunning,
                            onCheckedChange = { viewModel.toggleWebServer(it) },
                            modifier = Modifier.testTag("web_portal_toggle"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )

                if (webServerState.error != null) {
                    Text(
                        text = webServerState.error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 10.dp)
                    )
                }

                if (webServerState.isRunning) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (webServerState.urls.isEmpty()) {
                            Text(
                                text = "No Wi-Fi or Hotspot IPv4 address found. Turn on Wi-Fi or Hotspot and tap Refresh IPs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            webServerState.urls.forEach { url ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Language,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = url,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(url))
                                                Toast.makeText(context, "Copied $url", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                                }
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Default.OpenInBrowser, contentDescription = "Open in Browser", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                        TextButton(
                            onClick = { viewModel.refreshWebPortalUrls() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Refresh Network IPs")
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                var showPortDialog by remember { mutableStateOf(false) }
                SettingsItem(
                    icon = Icons.Default.Language,
                    title = "Portal Port",
                    description = "Current port: $webPortalPort",
                    onClick = { showPortDialog = true },
                    trailing = {
                        Text(
                            text = "$webPortalPort",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )

                if (showPortDialog) {
                    var portText by remember { mutableStateOf(webPortalPort.toString()) }
                    val parsedPort = portText.toIntOrNull()
                    AlertDialog(
                        onDismissRequest = { showPortDialog = false },
                        title = { Text("Web Portal Port") },
                        text = {
                            OutlinedTextField(
                                value = portText,
                                onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                                label = { Text("Port (1024 - 65535)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = {
                            TextButton(
                                enabled = parsedPort != null && parsedPort in 1024..65535,
                                onClick = {
                                    viewModel.setWebPortalPort(parsedPort!!)
                                    showPortDialog = false
                                }
                            ) { Text("Save") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showPortDialog = false }) { Text("Cancel") }
                        }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.PowerSettingsNew,
                    title = "Auto-Start Portal",
                    description = "Start Wi-Fi / Hotspot server automatically when app opens",
                    onClick = { viewModel.setWebPortalAutoStart(!webPortalAutoStart) },
                    trailing = {
                        Switch(
                            checked = webPortalAutoStart,
                            onCheckedChange = { viewModel.setWebPortalAutoStart(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )
            }

            // 7. App Updates (GitHub)
            SettingsGroup(
                title = "App Updates (GitHub)",
                collapsible = true,
                summary = "v${viewModel.installedVersionName}"
            ) {
                SettingsItem(
                    icon = Icons.Default.SystemUpdate,
                    title = "Auto-Check Updates",
                    description = "Check nazimunaeem/FinMagic releases on startup",
                    onClick = { viewModel.setAutoUpdateCheckEnabled(!autoUpdateEnabled) },
                    trailing = {
                        Switch(
                            checked = autoUpdateEnabled,
                            onCheckedChange = { viewModel.setAutoUpdateCheckEnabled(it) },
                            modifier = Modifier.testTag("auto_update_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = StatusSafe
                            )
                        )
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))

                SettingsItem(
                    icon = Icons.Default.Refresh,
                    title = "Check for Updates",
                    description = when (val st = updateCheckState) {
                        is UpdateCheckState.Checking -> "Checking GitHub releases..."
                        is UpdateCheckState.UpdateAvailable -> "New version ${st.release.tagName} available"
                        is UpdateCheckState.UpToDate -> "Up to date (v${st.currentVersion})"
                        is UpdateCheckState.Error -> st.message
                        UpdateCheckState.Idle -> "Current version: v${viewModel.installedVersionName}"
                    },
                    onClick = {
                        if (updateCheckState !is UpdateCheckState.Checking) {
                            viewModel.checkForUpdatesManual()
                        }
                    },
                    trailing = {
                        if (updateCheckState is UpdateCheckState.Checking) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        } else {
                            TextButton(
                                onClick = { viewModel.checkForUpdatesManual() },
                                modifier = Modifier.testTag("check_updates_button")
                            ) { Text("Check") }
                        }
                    }
                )

                if (updateCheckState is UpdateCheckState.UpdateAvailable) {
                    val release = (updateCheckState as UpdateCheckState.UpdateAvailable).release
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 68.dp, end = 16.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (release.releaseNotes.isNotBlank()) {
                            Text(
                                text = release.releaseNotes.take(240),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        when (val iState = updateInstallState) {
                            is UpdateInstallState.Downloading -> {
                                LinearProgressIndicator(
                                    progress = { (iState.progress / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Downloading ${release.tagName} (${iState.progress}%)...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            is UpdateInstallState.NeedsInstallPermission -> {
                                Text(
                                    text = "Allow \"Install unknown apps\" for FinMagic, then tap Update Now again.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Button(
                                    onClick = {
                                        runCatching { context.startActivity(iState.settingsIntent) }
                                        viewModel.resetUpdateInstallState()
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("grant_install_permission_button")
                                ) {
                                    Text("Grant Install Permission")
                                }
                            }
                            is UpdateInstallState.SignatureConflict -> {
                                Text(
                                    text = "Signing certificate differs from installed app (${iState.installedSha256.take(11)} vs ${iState.downloadedSha256.take(11)}). Android may reject in-place update — back up data first or install from GitHub.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl.ifBlank { release.apkDownloadUrl }))
                                            )
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_release_page_button")
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Open Release Page")
                                }
                            }
                            is UpdateInstallState.Error -> {
                                Text(
                                    text = iState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Button(
                                    onClick = { viewModel.startUpdateInstall(release) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("download_update_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Retry Update ${release.tagName}")
                                }
                            }
                            UpdateInstallState.Idle,
                            is UpdateInstallState.ReadyToInstall -> {
                                Button(
                                    onClick = {
                                        if (!release.apkDownloadUrl.isNullOrBlank()) {
                                            viewModel.startUpdateInstall(release)
                                        } else {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)))
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("download_update_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(if (!release.apkDownloadUrl.isNullOrBlank()) "Update Now (${release.tagName})" else "Download ${release.tagName}")
                                }
                            }
                        }
                    }
                }
            }

            // App Info
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "FinMagic v${viewModel.installedVersionName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Nazim's Idea developed with AI",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }
    }
}

@Composable
fun ThresholdDialog(
    initial: Double,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit
) {
    var text by remember { mutableStateOf("%.0f".format(initial)) }
    val value = text.replace(",", "").toDoubleOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = value != null && value > 0, onClick = { onConfirm(value!!) }) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        title = { Text("Large Debit Threshold") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Amount (৳)") },
                singleLine = true
            )
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationTimePickerDialog(
    initialTime: String,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    val initialHour = initialTime.substringBefore(":").toIntOrNull() ?: 9
    val initialMinute = initialTime.substringAfter(":").toIntOrNull() ?: 0
    val timePickerState = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(timePickerState.hour, timePickerState.minute) }) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        title = { Text("Select Alert Time") },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                TimePicker(state = timePickerState)
            }
        }
    )
}

@Composable
fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    initiallyExpanded: Boolean = true,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val headerTag = remember(title) {
        "settings_group_${title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')}"
    }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (collapsible) {
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable { expanded = !expanded }
                            .testTag(headerTag)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f)
            )
            if (collapsible) {
                if (!expanded && !summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        AnimatedVisibility(visible = !collapsible || expanded) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(content = content)
            }
        }
    }
}

@Composable
fun AlertRuleItem(
    rule: String,
    label: String,
    activeRules: Set<String>,
    onToggle: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(rule) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = activeRules.contains(rule),
            onCheckedChange = { onToggle(rule) },
            colors = CheckboxDefaults.colors(checkedColor = StatusSafe)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

private val ALERT_RULE_OPTIONS = listOf(
    "DAILY" to "Daily (all unpaid bills)",
    "DUE_4_DAILY" to "4 days before: Daily",
    "DUE_3_DAILY" to "3 days before: Daily",
    "DUE_2_12H" to "2 days before: 12 hourly",
    "DUE_2_6H" to "2 days before: 6 hourly",
    "DUE_1_3H" to "1 day before: 3 hourly",
    "DUE_1_1H" to "1 day before: Hourly"
)

private val DETECTED_CATEGORIES = listOf(
    TxnCategory.ATM, TxnCategory.CASH_DEPOSIT, TxnCategory.INTEREST, TxnCategory.DPS,
    TxnCategory.FUND_TRANSFER, TxnCategory.CARD_PAYMENT, TxnCategory.CASH_IN,
    TxnCategory.PAYMENT, TxnCategory.RECEIVED, TxnCategory.BILL_PAY,
    TxnCategory.NPSB, TxnCategory.CREDIT, TxnCategory.MANUAL, TxnCategory.ADJUSTMENT
)

@Composable
fun AlertRulesModal(
    activeRules: Set<String>,
    onDismiss: () -> Unit,
    onToggle: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alert Rules") },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(ALERT_RULE_OPTIONS) { (rule, label) ->
                    AlertRuleItem(
                        rule = rule,
                        label = label,
                        activeRules = activeRules,
                        onToggle = onToggle
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryNicknamesModal(
    currentNicknames: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Pair<String, String>) -> Unit
) {
    var drafts by remember(currentNicknames) {
        mutableStateOf(DETECTED_CATEGORIES.associateWith { currentNicknames[it] ?: "" })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Category Nicknames") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DETECTED_CATEGORIES) { category ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = category,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(104.dp)
                        )
                        OutlinedTextField(
                            value = drafts[category] ?: "",
                            onValueChange = { drafts = drafts + (category to it) },
                            placeholder = { Text(category) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                drafts.forEach { (cat, nick) ->
                    val trimmed = nick.trim()
                    if (trimmed != (currentNicknames[cat] ?: "")) {
                        onSave(cat to trimmed)
                    }
                }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun SettingsItem(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            Box(modifier = Modifier.padding(start = 8.dp)) {
                trailing()
            }
        }
    }
}

@Composable
internal fun SavedCsvBackupRow(
    backup: SavedCsvBackup,
    formattedTime: String,
    isBusy: Boolean,
    onRestore: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val sizeLabel = remember(backup.sizeBytes) {
        if (backup.sizeBytes >= 1024L * 1024L) {
            String.format(Locale.US, "%.1f MB", backup.sizeBytes / (1024.0 * 1024.0))
        } else {
            val kb = (backup.sizeBytes / 1024.0).coerceAtLeast(0.1)
            String.format(Locale.US, "%.1f KB", kb)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = backup.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "$formattedTime • $sizeLabel",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TextButton(
                onClick = onRestore,
                enabled = !isBusy,
                modifier = Modifier.testTag("restore_saved_csv_${backup.name}")
            ) {
                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Restore")
            }
            TextButton(
                onClick = onSave,
                enabled = !isBusy,
                modifier = Modifier.testTag("save_saved_csv_${backup.name}")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Save")
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(
                onClick = onShare,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("share_saved_csv_${backup.name}")
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = "Share ${backup.name}",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(
                onClick = onDelete,
                enabled = !isBusy,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("delete_saved_csv_${backup.name}")
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete ${backup.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun StatusMiniTile(
    label: String,
    value: String,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tint
            )
        }
    }
}

@Composable
private fun StartOfMonthDayDialog(
    currentDay: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    var pickedDay by remember { mutableIntStateOf(BillingCycle.sanitizeStartDay(currentDay)) }
    val presets = listOf(1, 5, 10, 15, 20, 25, 28)

    val (activeY, activeM) = remember(pickedDay) {
        BillingCycle.monthForTimestamp(System.currentTimeMillis(), pickedDay)
    }
    val activeLabel = remember(activeY, activeM) { BillingCycle.formatMonthLabel(activeY, activeM) }
    val activeSpan = remember(activeY, activeM, pickedDay) {
        if (pickedDay == BillingCycle.DEFAULT_START_DAY) {
            "1st – last day of month"
        } else {
            BillingCycle.formatCycleSpan(activeY, activeM, pickedDay)
        }
    }
    val decemberSpan = remember(pickedDay) {
        val sampleYear = Calendar.getInstance().get(Calendar.YEAR)
        if (pickedDay == BillingCycle.DEFAULT_START_DAY) {
            "1 Dec – 31 Dec"
        } else {
            BillingCycle.formatCycleSpan(sampleYear, Calendar.DECEMBER, pickedDay)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start of Month Day", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Choose which day of the month your monthly cycle begins. Days 15–31 count as the start of next month (e.g. 25 Nov starts December; 15 Nov counts in December, 14 Nov in November).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = { pickedDay = (pickedDay - 1).coerceAtLeast(BillingCycle.MIN_START_DAY) },
                        enabled = pickedDay > BillingCycle.MIN_START_DAY,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("start_month_day_dec")
                    ) {
                        Text("-", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Day $pickedDay",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (pickedDay >= BillingCycle.NEXT_MONTH_RULE_THRESHOLD) {
                                "Counts in next month"
                            } else {
                                "Counts in same month"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = { pickedDay = (pickedDay + 1).coerceAtMost(BillingCycle.MAX_START_DAY) },
                        enabled = pickedDay < BillingCycle.MAX_START_DAY,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("start_month_day_inc")
                    ) {
                        Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    presets.chunked(4).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            row.forEach { preset ->
                                FilterChip(
                                    selected = pickedDay == preset,
                                    onClick = { pickedDay = preset },
                                    label = { Text("$preset") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("start_month_preset_$preset")
                                )
                            }
                            repeat(4 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "December example: $decemberSpan",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Active month today: $activeLabel ($activeSpan)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(pickedDay) },
                modifier = Modifier.testTag("start_month_day_save")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

