package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PointOfSale
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOut
import com.example.data.BackupManager
import com.example.data.BackupPreferences
import com.example.data.BackupSettingsStore
import com.example.data.CashierRepository
import com.example.data.DatabaseFormatManager
import com.example.data.ExcelExportManager
import com.example.data.Invoice
import com.example.data.LocalCashierStore
import com.example.data.NetworkSyncMonitor
import com.example.data.PdfExportManager
import com.example.data.StoreSettings
import com.example.data.UiState
import com.example.ui.AppBannerEvent
import com.example.ui.BackupFileFormat
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.data.AppThemeMode
import com.example.ai.configureAppCheck
import com.example.ui.AiAssistantViewModel
import com.example.ui.CashierViewModel
import com.example.ui.components.BulkPriceEditorSheet
import com.example.ui.components.FloatingQuickToolsOverlay
import com.example.ui.components.InvoiceReceiptSheet
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BackupScreen
import com.example.ui.screens.CustomersScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.LocalBackupsManagerSheet
import com.example.ui.screens.PosScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TeamSyncSheet
import com.example.ui.theme.CashierTheme
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

private enum class CashierTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "tab_home"),
    POS(R.string.nav_pos, Icons.Rounded.PointOfSale, Icons.Outlined.PointOfSale, "tab_pos"),
    CUSTOMERS(R.string.nav_customers, Icons.Rounded.Groups, Icons.Outlined.Groups, "tab_customers"),
    REPORTS(R.string.nav_reports, Icons.Rounded.Assessment, Icons.Outlined.Assessment, "tab_reports"),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "tab_settings")
}

private enum class SecondaryScreen(val title: String) {
    NONE(""),
    INVENTORY("إدارة المخزون والأصناف"),
    BACKUP("النسخ الاحتياطي التلقائي"),
    AI_ASSISTANT("المساعد الذكي (Gemini)")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must run before setContent, ViewModels, or any Firebase call so debug token is captured.
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val prefsStore = remember(context) { BackupSettingsStore(context.applicationContext) }
            val prefs by prefsStore.preferencesFlow.collectAsStateWithLifecycle(initialValue = BackupPreferences())
            CashierTheme(
                themeMode = prefs.themeModeEnum(),
                accentPreset = prefs.accentPresetEnum()
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppNavigation(prefs = prefs)
                }
            }
        }
    }
}

@Composable
private fun AppNavigation(prefs: BackupPreferences) {
    val context = LocalContext.current
    val firebaseReady = remember(context) {
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
    }
    var currentUser by remember(firebaseReady) {
        mutableStateOf(if (firebaseReady) runCatching { Firebase.auth.currentUser }.getOrNull() else null)
    }
    var skippedAuth by remember { mutableStateOf(false) }

    DisposableEffect(firebaseReady) {
        if (!firebaseReady) {
            onDispose { }
        } else {
            val auth = runCatching { Firebase.auth }.getOrNull()
            if (auth == null) {
                onDispose { }
            } else {
                val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                    currentUser = firebaseAuth.currentUser
                    if (firebaseAuth.currentUser != null) {
                        skippedAuth = false
                    }
                }
                auth.addAuthStateListener(listener)
                onDispose { auth.removeAuthStateListener(listener) }
            }
        }
    }

    val user = currentUser
    if (user == null && !skippedAuth) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            AuthScreen(
                onAuthSuccess = {
                    skippedAuth = false
                    currentUser = if (firebaseReady) {
                        runCatching { Firebase.auth.currentUser }.getOrNull()
                    } else null
                },
                onSkip = { skippedAuth = true }
            )
        }
    } else {
        val isLocalMode = user == null
        val sessionKey = user?.uid ?: "local_guest"
        val workspaceOwnerUid = if (!isLocalMode && prefs.linkedAccountUid == user?.uid) {
            prefs.linkedWorkspaceOwnerUid
        } else ""
        key("$sessionKey:$workspaceOwnerUid") {
            AuthenticatedCashierApp(
                currentUserId = sessionKey,
                workspaceOwnerUid = workspaceOwnerUid,
                authDisplayName = user?.displayName.orEmpty(),
                userEmail = user?.email.orEmpty(),
                isLocalMode = isLocalMode,
                onRequestSignIn = { skippedAuth = false }
            )
        }
    }
}

@Composable
private fun AuthenticatedCashierApp(
    currentUserId: String,
    workspaceOwnerUid: String,
    authDisplayName: String,
    userEmail: String,
    isLocalMode: Boolean,
    onRequestSignIn: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: CashierViewModel = viewModel(
        key = "$currentUserId:$workspaceOwnerUid",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val repo = if (!isLocalMode) {
                    val databaseId = app.getString(R.string.firestore_database_id)
                    CashierRepository(FirebaseFirestore.getInstance(databaseId))
                } else null
                val localStore = if (isLocalMode) {
                    LocalCashierStore(app.applicationContext)
                } else null
                val backupMgr = BackupManager(app.applicationContext)
                val pdfMgr = PdfExportManager(app.applicationContext)
                val excelMgr = ExcelExportManager(app.applicationContext)
                val dbFormatMgr = DatabaseFormatManager(
                    context = app.applicationContext,
                    backupManager = backupMgr,
                    excelExportManager = excelMgr,
                    pdfExportManager = pdfMgr
                )
                CashierViewModel(
                    repository = repo,
                    localStore = localStore,
                    backupSettingsStore = BackupSettingsStore(app.applicationContext),
                    backupManager = backupMgr,
                    pdfExportManager = pdfMgr,
                    excelExportManager = excelMgr,
                    networkSyncMonitor = NetworkSyncMonitor(app.applicationContext),
                    authUserId = currentUserId,
                    workspaceOwnerUid = workspaceOwnerUid,
                    authDisplayName = authDisplayName,
                    authUserEmail = userEmail,
                    isLocalMode = isLocalMode,
                    databaseFormatManager = dbFormatMgr
                )
            }
        }
    )

    val storeState by viewModel.storeSettingsState.collectAsStateWithLifecycle()
    val productsState by viewModel.productsState.collectAsStateWithLifecycle()
    val customersState by viewModel.customersState.collectAsStateWithLifecycle()
    val invoicesState by viewModel.invoicesState.collectAsStateWithLifecycle()
    val expensesState by viewModel.expensesState.collectAsStateWithLifecycle()
    val paymentsState by viewModel.paymentsState.collectAsStateWithLifecycle()
    val backupLogsState by viewModel.backupLogsState.collectAsStateWithLifecycle()
    val backupPrefs by viewModel.backupPrefs.collectAsStateWithLifecycle()
    val saleType by viewModel.saleType.collectAsStateWithLifecycle()
    val invoiceKind by viewModel.invoiceKind.collectAsStateWithLifecycle()
    val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val localBackups by viewModel.localBackups.collectAsStateWithLifecycle()
    val teamInvites by viewModel.teamInvitesState.collectAsStateWithLifecycle()
    val teamMembers by viewModel.teamMembersState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isBackingUp by viewModel.isBackingUp.collectAsStateWithLifecycle()

    val store = (storeState as? UiState.Success)?.data ?: StoreSettings()
    val products = (productsState as? UiState.Success)?.data ?: emptyList()
    val customers = (customersState as? UiState.Success)?.data ?: emptyList()
    val invoices = (invoicesState as? UiState.Success)?.data ?: emptyList()
    val expenses = (expensesState as? UiState.Success)?.data ?: emptyList()
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()

    var currentTab by remember { mutableStateOf(CashierTab.HOME) }
    var secondaryScreen by remember { mutableStateOf(SecondaryScreen.NONE) }
    var activeReceiptInvoice by remember { mutableStateOf<Invoice?>(null) }
    var showTeamSyncSheet by remember { mutableStateOf(false) }
    var showLocalBackupsSheet by remember { mutableStateOf(false) }
    var showQuickBulkPricesSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val isDarkTheme = when (backupPrefs.themeModeEnum()) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AppBannerEvent.Message -> {
                    snackbarHostState.showSnackbar(event.text)
                }
                is AppBannerEvent.OpenInvoiceReceipt -> {
                    activeReceiptInvoice = event.invoice
                    if (event.autoPromptWhatsapp) {
                        viewModel.shareInvoiceOnWhatsapp(event.invoice)
                    }
                }
            }
        }
    }

    // Back returns from secondary screen first, otherwise back to Home dashboard
    BackHandler(enabled = secondaryScreen != SecondaryScreen.NONE || currentTab != CashierTab.HOME) {
        if (secondaryScreen != SecondaryScreen.NONE) {
            secondaryScreen = SecondaryScreen.NONE
        } else {
            currentTab = CashierTab.HOME
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                }
            },
            bottomBar = {
                if (!useRail && secondaryScreen == SecondaryScreen.NONE) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        CashierTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    secondaryScreen = SecondaryScreen.NONE
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        CashierTab.entries.forEach { tab ->
                            val selected = secondaryScreen == SecondaryScreen.NONE && currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    secondaryScreen = SecondaryScreen.NONE
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (secondaryScreen != SecondaryScreen.NONE) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    IconButton(
                                        onClick = { secondaryScreen = SecondaryScreen.NONE },
                                        modifier = Modifier.testTag("secondary_back_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "رجوع"
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = secondaryScreen.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                when (secondaryScreen) {
                                    SecondaryScreen.INVENTORY -> InventoryScreen(
                                        store = store,
                                        productsState = productsState,
                                        onSaveProduct = viewModel::saveProduct,
                                        onDeleteProduct = viewModel::deleteProduct,
                                        onBulkUpdatePrices = viewModel::bulkUpdatePrices,
                                        onAddStarterProducts = viewModel::addStarterProducts,
                                        onRecordShipment = viewModel::recordIncomingShipment,
                                        onRecordMortality = viewModel::recordMortality,
                                        onPrintInventoryPdf = { viewModel.printInventoryPdf(context) }
                                    )

                                    SecondaryScreen.BACKUP -> BackupScreen(
                                        store = store,
                                        userEmail = userEmail,
                                        backupPrefs = backupPrefs,
                                        logsState = backupLogsState,
                                        isBackingUp = isBackingUp,
                                        isLocalMode = isLocalMode,
                                        syncStatus = syncStatus,
                                        localBackupsCount = localBackups.size,
                                        onSaveStoreSettings = viewModel::saveStoreSettings,
                                        onUpdateBackupPrefs = viewModel::updateBackupPreferences,
                                        onDriveFolderPicked = viewModel::setDriveFolderUri,
                                        onExportManualPdfToUri = viewModel::exportManualPdfToUri,
                                        onExportManualExcelToUri = viewModel::exportManualExcelToUri,
                                        onExportManualToUri = viewModel::exportManualBackupToUri,
                                        onExportZipToUri = viewModel::exportDatabaseZipToUri,
                                        onExportDbToUri = viewModel::exportDatabaseSqliteToUri,
                                        onExportCsvToUri = viewModel::exportDatabaseCsvToUri,
                                        onExportSqlToUri = viewModel::exportDatabaseSqlToUri,
                                        onShareDatabaseFormat = viewModel::shareDatabaseExport,
                                        onUploadToGoogleDrive = viewModel::uploadBackupToGoogleDrive,
                                        onPrintFullBackupPdf = { viewModel.printFullBackupPdf(context) },
                                        onRestoreFromUri = viewModel::restoreFromUri,
                                        onRunFullBackupNow = viewModel::runFullBackupNow,
                                        onRunLocalBackupNow = viewModel::runLocalBackupNow,
                                        onOpenLocalBackups = { showLocalBackupsSheet = true },
                                        onOpenTeamSync = { showTeamSyncSheet = true },
                                        onSyncNow = { viewModel.syncNow(silent = false) },
                                        onTestTelegram = viewModel::testTelegramConnection,
                                        onShareWhatsappBackup = viewModel::shareFullBackupOnWhatsapp,
                                        onRequestSignIn = onRequestSignIn,
                                        onSignOut = {
                                            signOut(credentialManager = credentialManager, scope = scope)
                                        }
                                    )

                                    SecondaryScreen.AI_ASSISTANT -> {
                                        val aiViewModel: AiAssistantViewModel = viewModel()
                                        AiAssistantScreen(
                                            store = store,
                                            products = products,
                                            customers = customers,
                                            invoices = invoices,
                                            expenses = expenses,
                                            aiViewModel = aiViewModel
                                        )
                                    }

                                    SecondaryScreen.NONE -> Unit
                                }
                            }
                        }
                    } else {
                        when (currentTab) {
                            CashierTab.HOME -> HomeScreen(
                                store = store,
                                prefs = backupPrefs,
                                isLocalMode = isLocalMode,
                                syncStatus = syncStatus,
                                localBackupsCount = localBackups.size,
                                products = products,
                                customers = customers,
                                invoices = invoices,
                                expenses = expenses,
                                payments = payments,
                                onOpenPos = { currentTab = CashierTab.POS },
                                onOpenInventory = { secondaryScreen = SecondaryScreen.INVENTORY },
                                onOpenCustomers = { currentTab = CashierTab.CUSTOMERS },
                                onOpenReports = { currentTab = CashierTab.REPORTS },
                                onOpenBackup = { secondaryScreen = SecondaryScreen.BACKUP },
                                onOpenSettings = { currentTab = CashierTab.SETTINGS },
                                onOpenAiAssistant = { secondaryScreen = SecondaryScreen.AI_ASSISTANT },
                                onOpenTeamSync = { showTeamSyncSheet = true },
                                onOpenLocalBackups = { showLocalBackupsSheet = true },
                                onToggleTheme = viewModel::toggleThemeMode,
                                onUpdatePrefs = viewModel::updateBackupPreferences,
                                onBulkUpdatePrices = viewModel::bulkUpdatePrices,
                                onAddExpense = viewModel::addExpense,
                                onUpdateExpense = viewModel::updateExpense,
                                onDeleteExpense = viewModel::deleteExpense,
                                onRecordReceiptPayment = viewModel::recordPartyPayment,
                                onDeleteLocalPayment = viewModel::deleteLocalPayment,
                                onPrintPeriodPdf = { label, invs, exps ->
                                    viewModel.printReportPdf(context, label, invs, exps)
                                },
                                onShareCustomerPdf = viewModel::shareCustomerStatementOnWhatsapp,
                                onPrintCustomerPdf = { cust -> viewModel.printCustomerStatementPdf(context, cust) },
                                onSendCustomerTelegram = viewModel::sendCustomerStatementToTelegram,
                                onShareExcelWhatsapp = {
                                    viewModel.shareFullBackupOnWhatsapp(BackupFileFormat.EXCEL)
                                },
                                onSaveQuickNotes = viewModel::saveQuickNotes,
                                onSendPaymentReminder = viewModel::sendPaymentReminderOnWhatsapp
                            )

                            CashierTab.POS -> PosScreen(
                                store = store,
                                productsState = productsState,
                                customers = customers,
                                invoices = invoices,
                                payments = payments,
                                saleType = saleType,
                                invoiceKind = invoiceKind,
                                cartItems = cartItems,
                                backupPrefs = backupPrefs,
                                syncStatus = syncStatus,
                                isBackingUp = isBackingUp,
                                isBusy = isBusy,
                                isLocalMode = isLocalMode,
                                onSaleTypeChange = viewModel::setSaleType,
                                onInvoiceKindChange = viewModel::setInvoiceKind,
                                onAddCartItem = viewModel::addCartItem,
                                onUpdateCartItem = viewModel::updateCartItem,
                                onRemoveCartItem = viewModel::removeCartItem,
                                onClearCart = viewModel::clearCart,
                                onCompleteSale = viewModel::completeSale,
                                onSaveProduct = viewModel::saveProduct,
                                onDeleteProduct = viewModel::deleteProduct,
                                onBulkUpdatePrices = viewModel::bulkUpdatePrices,
                                onAddStarterProducts = viewModel::addStarterProducts,
                                onSaveCustomerAndSelect = viewModel::saveCustomerAndSelect,
                                onOpenBackupSettings = { secondaryScreen = SecondaryScreen.BACKUP },
                                onOpenTeamSync = { showTeamSyncSheet = true },
                                onPrintCustomerPdf = { cust -> viewModel.printCustomerStatementPdf(context, cust) },
                                onShareCustomerWhatsapp = viewModel::shareCustomerStatementOnWhatsapp,
                                onSendCustomerTelegram = viewModel::sendCustomerStatementToTelegram
                            )

                            CashierTab.CUSTOMERS -> CustomersScreen(
                                store = store,
                                customersState = customersState,
                                invoices = invoices,
                                payments = payments,
                                overdueGraceDays = backupPrefs.overdueGraceDays,
                                onSaveCustomer = viewModel::saveCustomer,
                                onDeleteCustomer = viewModel::deleteCustomer,
                                onRecordPartyPayment = viewModel::recordPartyPayment,
                                onPrintStatementPdf = { cust -> viewModel.printCustomerStatementPdf(context, cust) },
                                onShareStatementWhatsapp = viewModel::shareCustomerStatementOnWhatsapp,
                                onSendStatementTelegram = viewModel::sendCustomerStatementToTelegram,
                                onMergeCustomerGroup = viewModel::mergeCustomerGroup,
                                onMergeAllDuplicates = viewModel::mergeAllDuplicateCustomers
                            )

                            CashierTab.REPORTS -> ReportsScreen(
                                store = store,
                                reportResetEpochMs = backupPrefs.reportResetEpochMs,
                                invoicesState = invoicesState,
                                expensesState = expensesState,
                                customers = customers,
                                payments = payments,
                                products = products,
                                onOpenInvoice = { activeReceiptInvoice = it },
                                onAddExpense = viewModel::addExpense,
                                onDeleteExpense = viewModel::deleteExpense,
                                onPrintReportPdf = { label, invs, exps ->
                                    viewModel.printReportPdf(context, label, invs, exps)
                                },
                                onShareCustomerPdf = viewModel::shareCustomerStatementOnWhatsapp,
                                onPrintCustomerPdf = { cust -> viewModel.printCustomerStatementPdf(context, cust) },
                                onSendCustomerTelegram = viewModel::sendCustomerStatementToTelegram,
                                onExportExcel = {
                                    viewModel.shareFullBackupOnWhatsapp(BackupFileFormat.EXCEL)
                                }
                            )

                            CashierTab.SETTINGS -> SettingsScreen(
                                store = store,
                                prefs = backupPrefs,
                                products = products,
                                userEmail = userEmail,
                                isLocalMode = isLocalMode,
                                isBusy = isBusy,
                                syncStatus = syncStatus,
                                isJoinedSeller = viewModel.isJoinedSeller,
                                localBackupsCount = localBackups.size,
                                onSaveStoreSettings = viewModel::saveStoreSettings,
                                onUpdatePrefs = viewModel::updateBackupPreferences,
                                onBulkUpdatePrices = viewModel::bulkUpdatePrices,
                                onAddStarterProducts = viewModel::addStarterProducts,
                                onOpenInventory = { secondaryScreen = SecondaryScreen.INVENTORY },
                                onOpenBackup = { secondaryScreen = SecondaryScreen.BACKUP },
                                onOpenAiAssistant = { secondaryScreen = SecondaryScreen.AI_ASSISTANT },
                                onOpenTeamSync = { showTeamSyncSheet = true },
                                onOpenLocalBackups = { showLocalBackupsSheet = true },
                                onExportPdfToUri = viewModel::exportManualPdfToUri,
                                onExportExcelToUri = viewModel::exportManualExcelToUri,
                                onRestoreFromUri = viewModel::restoreFromUri,
                                onPrintFullBackupPdf = { viewModel.printFullBackupPdf(context) },
                                onResetReportPeriod = viewModel::resetReportPeriodToNow,
                                onClearLocalInvoices = viewModel::clearLocalInvoicesOnly,
                                customers = customers,
                                onDeleteSelectedCustomers = viewModel::deleteSelectedCustomers,
                                onDeleteAllCustomers = viewModel::deleteAllCustomers,
                                onRequestSignIn = onRequestSignIn,
                                onSignOut = {
                                    signOut(credentialManager = credentialManager, scope = scope)
                                }
                            )
                        }
                    }
                }
            }
        }

        FloatingQuickToolsOverlay(
            isDarkTheme = isDarkTheme,
            sideDockToolsJson = backupPrefs.sideDockToolsJson,
            onUpdateSideDockToolsJson = { json ->
                viewModel.updateBackupPreferences { it.copy(sideDockToolsJson = json) }
            },
            onOpenPos = {
                secondaryScreen = SecondaryScreen.NONE
                currentTab = CashierTab.POS
            },
            onOpenInventory = {
                secondaryScreen = SecondaryScreen.INVENTORY
            },
            onOpenCustomers = {
                secondaryScreen = SecondaryScreen.NONE
                currentTab = CashierTab.CUSTOMERS
            },
            onOpenReports = {
                secondaryScreen = SecondaryScreen.NONE
                currentTab = CashierTab.REPORTS
            },
            onOpenBulkPrices = {
                showQuickBulkPricesSheet = true
            },
            onOpenBackup = {
                secondaryScreen = SecondaryScreen.BACKUP
            },
            onOpenLocalBackups = {
                showLocalBackupsSheet = true
            },
            onOpenTeamSync = {
                showTeamSyncSheet = true
            },
            onPrintFullBackupPdf = {
                viewModel.printFullBackupPdf(context)
            },
            onToggleTheme = viewModel::toggleThemeMode,
            onOpenSettings = {
                secondaryScreen = SecondaryScreen.NONE
                currentTab = CashierTab.SETTINGS
            },
            onCopyCalculatorResult = { copied ->
                scope.launch {
                    snackbarHostState.showSnackbar("تم نسخ النتيجة ($copied) إلى الحافظة")
                }
            }
        )
    }

    if (showTeamSyncSheet) {
        TeamSyncSheet(
            syncStatus = syncStatus,
            isLocalMode = isLocalMode,
            isJoinedSeller = viewModel.isJoinedSeller,
            isBusy = isBusy,
            userEmail = userEmail,
            sellerDisplayName = backupPrefs.sellerDisplayName.ifBlank { authDisplayName },
            invites = teamInvites,
            members = teamMembers,
            onUpdateSellerName = { name ->
                viewModel.updateBackupPreferences { it.copy(sellerDisplayName = name.trim()) }
            },
            onSyncNow = { viewModel.syncNow(silent = false) },
            onCreateInvite = { viewModel.createTeamInviteCode() },
            onDeactivateInvite = { code -> viewModel.deactivateTeamInvite(code) },
            onJoinByCode = { code, name ->
                viewModel.joinWorkspaceByCode(code, name) {
                    showTeamSyncSheet = false
                }
            },
            onLeaveWorkspace = {
                viewModel.leaveTeamWorkspace {
                    showTeamSyncSheet = false
                }
            },
            onRemoveMember = { uid -> viewModel.removeTeamMember(uid) },
            onRequestSignIn = {
                showTeamSyncSheet = false
                onRequestSignIn()
            },
            onDismiss = { showTeamSyncSheet = false }
        )
    }

    if (showLocalBackupsSheet) {
        LocalBackupsManagerSheet(
            backupPrefs = backupPrefs,
            backups = localBackups,
            isBackingUp = isBackingUp,
            isBusy = isBusy,
            onToggleLocalAuto = { enabled ->
                viewModel.updateBackupPreferences { it.copy(localAutoEnabled = enabled) }
            },
            onToggleIncludePdfExcel = { enabled ->
                viewModel.updateBackupPreferences { it.copy(localIncludePdfExcel = enabled) }
            },
            onPickLocalFolder = viewModel::setLocalFolderUri,
            onRunBackupNow = viewModel::runLocalBackupNow,
            onRestoreBackup = viewModel::restoreFromLocalBackup,
            onShareFile = viewModel::shareLocalBackupFile,
            onDeleteBackup = viewModel::deleteLocalBackup,
            onDismiss = { showLocalBackupsSheet = false }
        )
    }

    activeReceiptInvoice?.let { inv ->
        InvoiceReceiptSheet(
            invoice = inv,
            store = store,
            onPrintPdf = { viewModel.printInvoicePdf(context, inv) },
            onShareWhatsapp = { viewModel.shareInvoiceOnWhatsapp(inv) },
            onSendTelegram = { viewModel.sendInvoiceToTelegram(inv) },
            onVoid = {
                viewModel.voidInvoice(inv) {
                    activeReceiptInvoice = null
                }
            },
            onDismiss = { activeReceiptInvoice = null }
        )
    }

    if (showQuickBulkPricesSheet) {
        BulkPriceEditorSheet(
            products = products,
            currency = store.currency,
            onSave = { updated ->
                viewModel.bulkUpdatePrices(updated) {
                    showQuickBulkPricesSheet = false
                }
            },
            onDismiss = { showQuickBulkPricesSheet = false }
        )
    }
}
