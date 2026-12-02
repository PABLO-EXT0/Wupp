package com.wa.beastclient

import com.wa.beastclient.core.i18n.appString

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wa.beastclient.core.calling.CallPhase
import com.wa.beastclient.core.calling.CallStateManager
import com.wa.beastclient.core.calling.OfficialWhatsAppHelper
import com.wa.beastclient.core.calling.shouldPromptOfficialCallCoexistence
import com.wa.beastclient.core.service.WaRealtimeService
import com.wa.beastclient.core.update.WuppUpdater
import com.wa.beastclient.domain.security.AppLockManager
import com.wa.beastclient.domain.stealth.CallBackendMode
import com.wa.beastclient.domain.stealth.StealthMatrixManager
import com.wa.beastclient.ui.MainViewModel
import com.wa.beastclient.ui.calling.OfficialWhatsAppCoexistenceDialog
import com.wa.beastclient.ui.components.AppLockOverlay
import com.wa.beastclient.ui.components.AppUpdateDialog
import com.wa.beastclient.ui.components.PREF_TELEGRAM_COMMUNITY_PROMPTED
import com.wa.beastclient.ui.components.PREF_TELEGRAM_SETTINGS_HIGHLIGHT_DONE
import com.wa.beastclient.ui.components.TelegramCommunityDialog
import com.wa.beastclient.ui.components.openTelegramCommunity
import com.wa.beastclient.ui.components.shouldHighlightTelegramInSettings
import com.wa.beastclient.ui.components.shouldPromptTelegramCommunity
import com.wa.beastclient.ui.screens.ChatScreen
import com.wa.beastclient.ui.screens.ContactInfoScreen
import com.wa.beastclient.ui.screens.FirstInstallSetupScreen
import com.wa.beastclient.ui.screens.HomeScreen
import com.wa.beastclient.ui.screens.LinkDeviceScreen
import com.wa.beastclient.ui.theme.LocalWaColors
import com.wa.beastclient.ui.theme.LocaleHelper
import com.wa.beastclient.ui.theme.WuppTheme
import com.wa.beastclient.ui.components.ForwardMessageDialog
import com.wa.bridge.whatsbridge.Whatsbridge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.launch
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.wa.beastclient.core.shortcuts.AppShortcutManager
import com.wa.beastclient.ui.navigation.WuppBackStackOps
import com.wa.beastclient.ui.navigation.WuppRoute
import com.wa.beastclient.ui.theme.WuppRadius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Set on links Wupp opens from its own screens, so the chat opens on top and Back returns. */
const val EXTRA_FROM_INSIDE_WUPP = "wupp_from_inside_app"

data class IncomingShareData(
    val text: String? = null,
    val uris: List<android.net.Uri> = emptyList(),
    val mimeType: String? = null
)

open class MainActivity : FragmentActivity() {
    private val pendingOpenChatJid = MutableStateFlow<String?>(null)
    private val pendingOpenChatAccountId = MutableStateFlow<String?>(null)
    /** True when the pending chat was asked for from inside Wupp, so it opens on top (Back returns). */
    private val pendingOpenChatOnTop = MutableStateFlow(false)
    private val pendingShortcutAction = MutableStateFlow<AppShortcutManager.StaticShortcutAction?>(null)
    private val pendingShareData = MutableStateFlow<IncomingShareData?>(null)
    private val pendingInviteLink = MutableStateFlow<com.wa.beastclient.core.links.WhatsAppLink?>(null)

    /**
     * Opens WhatsApp web links in Wupp (#138): chat links open the chat with the text as a draft,
     * text-only links go to the share picker, and links Wupp can't handle yet are passed on.
     */
    private fun handleWhatsAppLinkIntent(targetIntent: Intent?): Boolean {
        if (targetIntent?.action != Intent.ACTION_VIEW) return false
        val url = targetIntent.dataString ?: return false
        val link = com.wa.beastclient.core.links.WhatsAppLinks.parse(url) ?: return false
        val fromInsideWupp = targetIntent.getBooleanExtra(EXTRA_FROM_INSIDE_WUPP, false)
        targetIntent.removeExtra(EXTRA_FROM_INSIDE_WUPP)
        targetIntent.action = Intent.ACTION_MAIN
        targetIntent.data = null
        when (link) {
            is com.wa.beastclient.core.links.WhatsAppLink.OpenChat -> {
                if (link.text.isNotBlank() &&
                    com.wa.beastclient.domain.drafts.ChatDraftManager.getDraft(link.jid).isBlank()
                ) {
                    com.wa.beastclient.domain.drafts.ChatDraftManager.saveDraft(link.jid, link.text)
                }
                pendingOpenChatOnTop.value = fromInsideWupp
                pendingOpenChatJid.value = link.jid
                pendingOpenChatAccountId.value = null
            }
            is com.wa.beastclient.core.links.WhatsAppLink.ShareText ->
                pendingShareData.value = IncomingShareData(text = link.text, mimeType = "text/plain")
            // Channel and group links open in Wupp: a dialog shows what it is, then Follow / Join.
            is com.wa.beastclient.core.links.WhatsAppLink.Channel,
            is com.wa.beastclient.core.links.WhatsAppLink.GroupInvite -> {
                pendingOpenChatOnTop.value = fromInsideWupp
                pendingInviteLink.value = link
            }
            is com.wa.beastclient.core.links.WhatsAppLink.HandOff -> handOffLink(url)
        }
        return true
    }

    /** Passes a link Wupp can't open to official WhatsApp, or a browser, never back to Wupp. */
    private fun handOffLink(url: String) {
        val uri = android.net.Uri.parse(url)
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val opened = runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(pkg))
            }.isSuccess
            if (opened) {
                android.widget.Toast.makeText(this, appString(R.string.links_opened_in_whatsapp), android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        runCatching {
            val chooser = Intent.createChooser(Intent(Intent.ACTION_VIEW, uri), null).apply {
                putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(this@MainActivity, MainActivity::class.java)))
            }
            startActivity(chooser)
        }.onFailure {
            android.widget.Toast.makeText(this, appString(R.string.links_cannot_open), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleShortcutAndChatIntent(targetIntent: Intent?) {
        if (targetIntent == null) return
        if (handleWhatsAppLinkIntent(targetIntent)) return
        val openJid = targetIntent.getStringExtra("open_chat_jid")?.takeIf { it.isNotBlank() }
        if (openJid != null) {
            pendingOpenChatOnTop.value = false
            pendingOpenChatJid.value = openJid
            pendingOpenChatAccountId.value = targetIntent
                .getStringExtra(AppShortcutManager.EXTRA_SHORTCUT_ACCOUNT_ID)
                ?.takeIf { it.isNotBlank() }
            targetIntent.removeExtra("open_chat_jid")
            targetIntent.removeExtra(AppShortcutManager.EXTRA_SHORTCUT_ACCOUNT_ID)
            return
        }
        AppShortcutManager.parseStaticShortcutAction(targetIntent)?.let { action ->
            pendingShortcutAction.value = action
            targetIntent.action = Intent.ACTION_MAIN
        }
    }

    private fun handleIncomingShareIntent(targetIntent: Intent?) {
        if (targetIntent == null) return
        val action = targetIntent.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        val mimeType = targetIntent.type
        val text = targetIntent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val streamUris = when (action) {
            Intent.ACTION_SEND -> {
                val uri = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    targetIntent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    targetIntent.getParcelableExtra(Intent.EXTRA_STREAM) as? android.net.Uri
                }
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    targetIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    targetIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list.orEmpty()
            }
            else -> emptyList()
        }
        val uris = if (streamUris.isNotEmpty()) {
            streamUris
        } else {
            val clip = targetIntent.clipData
            buildList {
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { add(it) }
                    }
                }
            }
        }

        if (!text.isNullOrBlank() || uris.isNotEmpty()) {
            pendingShareData.value = IncomingShareData(text = text, uris = uris, mimeType = mimeType)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onResume() {
        super.onResume()
        com.wa.beastclient.ui.theme.applyHighRefreshRate(
            this,
            StealthMatrixManager.config.value.highRefreshRate
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShortcutAndChatIntent(intent)
        handleIncomingShareIntent(intent)

        val setupPrefs = getSharedPreferences("wupp_setup_prefs", Context.MODE_PRIVATE)
        val initialSetupDone = setupPrefs.getBoolean("setup_completed_v1", false)
        CallStateManager.init(applicationContext)
        if (initialSetupDone && Whatsbridge.isNativeLoaded) {
            WaRealtimeService.ensureStarted(this)
        }

        setContent {
            val isNativeLoaded = remember { Whatsbridge.isNativeLoaded }
            if (!isNativeLoaded) {
                WuppTheme(
                    themeMode = com.wa.beastclient.ui.theme.WuppThemeMode.AMOLED,
                    assetManager = assets
                ) {
                    val colors = LocalWaColors.current
                    Box(modifier = Modifier.fillMaxSize().background(colors.appSurface), contentAlignment = Alignment.Center) {
                        AlertDialog(
                            onDismissRequest = { finish() },
                            containerColor = colors.elevatedBar,
                            title = { Text(appString(R.string.main_unsupported_architecture), color = colors.textPrimary) },
                            text = {
                                Text(
                                    appString(R.string.main_this_device_runs_a_32_bit),
                                    color = colors.textSecondary
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = { finish() }) {
                                    Text(appString(R.string.main_exit), color = colors.accentGreen)
                                }
                            }
                        )
                    }
                }
                return@setContent
            }
            val vm: MainViewModel = viewModel()
            val stealth by vm.stealthConfig.collectAsState()
            androidx.compose.runtime.LaunchedEffect(stealth.highRefreshRate) {
                com.wa.beastclient.ui.theme.applyHighRefreshRate(this@MainActivity, stealth.highRefreshRate)
            }
            val appLockConfig by vm.appLockConfig.collectAsState()
            val isAppLocked by vm.isAppLocked.collectAsState()
            val bridgeStatus by vm.bridgeStatus.collectAsState()
            val allChats by vm.allChats.collectAsState()
            val accounts by vm.accounts.collectAsState()
            val activeAccountId by vm.activeAccountId.collectAsState()
            val accountGeneration by vm.accountGeneration.collectAsState()
            val isSwitchingAccount by vm.isSwitchingAccount.collectAsState()
            val callUiState by CallStateManager.uiState.collectAsState()
            val updateState by vm.updateState.collectAsState()
            val showUpdatePrompt by vm.showUpdatePrompt.collectAsState()
            var setupDone by remember { mutableStateOf(initialSetupDone) }
            val backStack = rememberNavBackStack(WuppRoute.Home)
            val currentChatJid = WuppBackStackOps.activeChatJid(backStack)
            val requestedChatJid by pendingOpenChatJid.collectAsState()
            val requestedChatAccountId by pendingOpenChatAccountId.collectAsState()
            val requestedShortcutAction by pendingShortcutAction.collectAsState()
            var officialCoexistenceDismissed by remember {
                mutableStateOf(setupPrefs.getBoolean("official_call_coexistence_prompted_v1", false))
            }
            val installedOfficialPkg = remember(setupDone, bridgeStatus.isLoggedIn) {
                OfficialWhatsAppHelper.findInstalledPackage(this@MainActivity)
            }
            val showOfficialCoexistenceDialog = shouldPromptOfficialCallCoexistence(
                setupDone = setupDone,
                isLoggedIn = bridgeStatus.isLoggedIn,
                isAppLocked = isAppLocked,
                alreadyPrompted = officialCoexistenceDismissed,
                officialAppInstalled = installedOfficialPkg != null,
                officialMuteConfirmed = stealth.officialCallMuteConfirmed,
                suppressWhenOfficialInstalled = stealth.suppressIncomingRingWhenOfficialInstalled
            )
            var telegramCommunityDismissed by remember {
                mutableStateOf(setupPrefs.getBoolean(PREF_TELEGRAM_COMMUNITY_PROMPTED, false))
            }
            var telegramSettingsHighlightDone by remember {
                mutableStateOf(setupPrefs.getBoolean(PREF_TELEGRAM_SETTINGS_HIGHLIGHT_DONE, false))
            }
            val highlightTelegramInSettings = shouldHighlightTelegramInSettings(
                setupDone = setupDone,
                isLoggedIn = bridgeStatus.isLoggedIn,
                alreadyHighlighted = telegramSettingsHighlightDone
            )
            val canShowTelegramCommunity = shouldPromptTelegramCommunity(
                setupDone = setupDone,
                isLoggedIn = bridgeStatus.isLoggedIn,
                isAppLocked = isAppLocked,
                alreadyPrompted = telegramCommunityDismissed,
                hasActiveChatOpen = WuppBackStackOps.hasActiveConversationRoute(backStack),
                isCallActive = callUiState.phase != CallPhase.IDLE,
                hasHigherPriorityDialog = showOfficialCoexistenceDialog || showUpdatePrompt
            )
            var telegramPromptReady by remember { mutableStateOf(false) }
            LaunchedEffect(canShowTelegramCommunity) {
                if (canShowTelegramCommunity) {
                    kotlinx.coroutines.delay(350L)
                    telegramPromptReady = true
                } else {
                    telegramPromptReady = false
                }
            }

            LaunchedEffect(accountGeneration) {
                WuppBackStackOps.resetToHome(backStack)
            }

            LaunchedEffect(appLockConfig) {
                AppLockManager.applyWindowSecureFlag(this@MainActivity, appLockConfig)
            }

            val appLockActive = appLockConfig.mode != com.wa.beastclient.domain.security.AppLockMode.OFF
            LaunchedEffect(allChats, bridgeStatus.isLoggedIn, appLockActive, activeAccountId) {
                kotlinx.coroutines.delay(250L)
                withContext(Dispatchers.IO) {
                    AppShortcutManager.syncDynamicShortcuts(
                        context = this@MainActivity,
                        accountId = activeAccountId,
                        chats = allChats,
                        isLoggedIn = bridgeStatus.isLoggedIn,
                        appLockEnabled = appLockActive
                    )
                }
            }

            LaunchedEffect(currentChatJid, activeAccountId) {
                val jid = currentChatJid
                if (!jid.isNullOrBlank()) {
                    AppShortcutManager.reportChatOpened(this@MainActivity, activeAccountId, jid)
                }
            }

            LaunchedEffect(requestedShortcutAction, setupDone, bridgeStatus.isLoggedIn, isAppLocked) {
                if (requestedShortcutAction != null && setupDone && bridgeStatus.isLoggedIn && !isAppLocked) {
                    WuppBackStackOps.resetToHome(backStack)
                }
            }

            LaunchedEffect(stealth.offlineMode, stealth.callBackendMode) {
                CallStateManager.onConfigChanged(stealth)
            }

            LaunchedEffect(
                requestedChatJid,
                requestedChatAccountId,
                activeAccountId,
                accounts,
                isSwitchingAccount,
                setupDone,
                bridgeStatus.isLoggedIn,
                isAppLocked
            ) {
                val target = requestedChatJid
                if (!target.isNullOrBlank() && setupDone && !isAppLocked) {
                    val targetAccount = requestedChatAccountId
                    if (!targetAccount.isNullOrBlank() &&
                        targetAccount != activeAccountId &&
                        accounts.any { it.id == targetAccount }
                    ) {
                        if (!isSwitchingAccount) {
                            vm.switchAccount(targetAccount)
                        }
                        return@LaunchedEffect
                    }
                    if (!bridgeStatus.isLoggedIn) return@LaunchedEffect
                    val chat = vm.observeChat(target).first()
                    if (vm.isAppLocked.value || pendingOpenChatJid.value != target) return@LaunchedEffect
                    val hidden = AppLockManager.shouldSuppressAlertsForChat(
                        chatIsLocked = chat?.isLocked == true,
                        cfg = vm.appLockConfig.value,
                        revealed = vm.lockedChatsRevealed.value
                    )
                    if (hidden) {
                        WuppBackStackOps.resetToHome(backStack)
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            appString(R.string.main_unlock_locked_chats_to_open_this),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else if (pendingOpenChatOnTop.value) {
                        WuppBackStackOps.pushChat(backStack, target)
                    } else {
                        WuppBackStackOps.openChat(backStack, target)
                    }
                    pendingOpenChatOnTop.value = false
                    pendingOpenChatJid.value = null
                    pendingOpenChatAccountId.value = null
                }
            }

            LaunchedEffect(intent?.getBooleanExtra("open_update_prompt", false)) {
                if (intent?.getBooleanExtra("open_update_prompt", false) == true) {
                    intent?.removeExtra("open_update_prompt")
                    vm.openUpdatePrompt()
                }
            }

            WuppTheme(
                themeMode = stealth.themeMode,
                accentColor = stealth.accentColor,
                pureBlackOled = stealth.pureBlackOled,
                dynamicColors = stealth.dynamicMaterialYou,
                useSystemFont = stealth.useSystemFont,
                fontStyle = stealth.fontStyle,
                customFontPath = stealth.customFontPath,
                bubbleCornerRadiusDp = stealth.bubbleCornerRadiusDp,
                customOutgoingBubbleArgb = stealth.customOutgoingBubbleArgb,
                customIncomingBubbleArgb = stealth.customIncomingBubbleArgb,
                showSecondsInTimestamps = stealth.showSecondsInTimestamps,
                use24HourFormat = StealthMatrixManager.is24HourEnabled(this, stealth.clockFormat),
                chatFontScale = stealth.chatFontScale,
                classicUi = stealth.classicFlatLook,
                iconPack = stealth.iconPack,
                tickStyle = stealth.tickStyle,
                bubbleStyle = stealth.bubbleStyle,
                assetManager = assets
            ) {
                @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                val motionScheme = MaterialTheme.motionScheme

                Box(modifier = Modifier.fillMaxSize()) {

                    if (!setupDone) {
                    FirstInstallSetupScreen(
                        onCompleteSetup = {
                            setupPrefs.edit().putBoolean("setup_completed_v1", true).apply()
                            setupDone = true
                            WaRealtimeService.ensureStarted(this@MainActivity)
                        }
                    )
                } else if (!bridgeStatus.engineReady) {
                    val colors = LocalWaColors.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.appSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.wupp_logo),
                                contentDescription = "Wupp",
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(WuppRadius.XXLarge))
                            )
                            Spacer(modifier = Modifier.height(22.dp))
                            @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                            ContainedLoadingIndicator(
                                containerColor = colors.pillActiveBg,
                                indicatorColor = colors.brightGreen,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                    }
                } else if (!bridgeStatus.isLoggedIn) {
                    LinkDeviceScreen(
                        bridgeStatus = bridgeStatus,
                        onPairPhone = { phone, onCode -> vm.pairWithPhoneNumber(phone, onCode) },
                        onRefreshConnection = { vm.reconnectSocket() },
                        onSelectAndroidCompanion = { vm.setUnlinkedConnectionMode(it) },
                        accounts = accounts,
                        activeAccountId = activeAccountId,
                        isSwitchingAccount = isSwitchingAccount,
                        onSwitchAccount = { vm.switchAccount(it) },
                        onAddAccount = { vm.addAndSwitchAccount(it) },
                        onRenameAccount = { id, label -> vm.renameAccount(id, label) },
                        onRemoveAccount = { vm.removeInactiveAccount(it) }
                    )
                } else {
                    key(activeAccountId, accountGeneration) {
                        var homeTab by rememberSaveable { mutableIntStateOf(0) }
                        val chatsListState = rememberLazyListState()
                        val groupsListState = rememberLazyListState()
                        val updatesListState = rememberLazyListState()
                        val communitiesListState = rememberLazyListState()
                        val callsListState = rememberLazyListState()
                        val toolsListState = rememberLazyListState()

                        @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                        NavDisplay(
                            backStack = backStack,
                            onBack = {
                                if (!isAppLocked) {
                                    WuppBackStackOps.popBack(backStack)
                                }
                            },
                            transitionSpec = {
                                (slideInHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { it / 3 } + scaleIn(
                                    initialScale = 0.96f,
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) + fadeIn(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                )) togetherWith (slideOutHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { -it / 6 } + fadeOut(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                ))
                            },
                            popTransitionSpec = {
                                (slideInHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { -it / 6 } + fadeIn(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                )) togetherWith (slideOutHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { it / 3 } + scaleOut(
                                    targetScale = 0.96f,
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) + fadeOut(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                ))
                            },
                            predictivePopTransitionSpec = {
                                (slideInHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { -it / 6 } + fadeIn(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                )) togetherWith (slideOutHorizontally(
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) { it / 3 } + scaleOut(
                                    targetScale = 0.96f,
                                    animationSpec = motionScheme.defaultSpatialSpec()
                                ) + fadeOut(
                                    animationSpec = motionScheme.fastEffectsSpec()
                                ))
                            },
                            entryProvider = entryProvider {
                                entry<WuppRoute.Home> {
                                    HomeScreen(
                                        viewModel = vm,
                                        onOpenChat = { jid -> WuppBackStackOps.openChat(backStack, jid) },
                                        onOpenContactInfo = { jid -> WuppBackStackOps.openContactInfo(backStack, jid) },
                                        currentTab = homeTab,
                                        onSelectTab = { homeTab = it },
                                        chatsListState = chatsListState,
                                        groupsListState = groupsListState,
                                        updatesListState = updatesListState,
                                        communitiesListState = communitiesListState,
                                        callsListState = callsListState,
                                        toolsListState = toolsListState,
                                        highlightTelegramInSettings = highlightTelegramInSettings,
                                        onTelegramSettingsHighlightConsumed = {
                                            setupPrefs.edit()
                                                .putBoolean(PREF_TELEGRAM_SETTINGS_HIGHLIGHT_DONE, true)
                                                .apply()
                                            telegramSettingsHighlightDone = true
                                        },
                                        pendingShortcutAction = requestedShortcutAction.takeIf { !isAppLocked },
                                        onShortcutActionConsumed = { pendingShortcutAction.value = null },
                                        onCameraCaptured = { media ->
                                            // Photo or video first, then the usual "send to" picker (#297, #384).
                                            if (media.isNotEmpty()) {
                                                pendingShareData.value = IncomingShareData(
                                                    uris = media.map { it.uri },
                                                    mimeType = media.first().mimeType
                                                )
                                            }
                                        }
                                    )
                                }
                                entry<WuppRoute.Chat> { route ->
                                    ChatScreen(
                                        chatJid = route.chatJid,
                                        viewModel = vm,
                                        onBack = { WuppBackStackOps.popBack(backStack) },
                                        onOpenContactInfo = { jid -> WuppBackStackOps.openContactInfo(backStack, jid) },
                                        onNavigateToChat = { jid -> WuppBackStackOps.pushChat(backStack, jid) }
                                    )
                                }
                                entry<WuppRoute.ContactInfo> { route ->
                                    ContactInfoScreen(
                                        chatJid = route.chatJid,
                                        viewModel = vm,
                                        onBack = { WuppBackStackOps.popBack(backStack) },
                                        onOpenChat = { jid -> WuppBackStackOps.pushChat(backStack, jid) }
                                    )
                                }
                            }
                        )
                    }
                }

                if (showOfficialCoexistenceDialog && installedOfficialPkg != null) {
                    OfficialWhatsAppCoexistenceDialog(
                        officialPkg = installedOfficialPkg,
                        stealth = stealth,
                        onDismiss = {
                            setupPrefs.edit().putBoolean("official_call_coexistence_prompted_v1", true).apply()
                            officialCoexistenceDismissed = true
                        }
                    )
                }

                if (showUpdatePrompt && setupDone && !isAppLocked) {
                    AppUpdateDialog(
                        state = updateState,
                        onDownload = { release -> vm.downloadUpdate(release) },
                        onDownloadToDevice = { release, apkPath -> vm.downloadUpdateToDevice(release, apkPath) },
                        onInstall = { apkFile -> vm.installDownloadedApk(apkFile) },
                        onInstallExternal = { apkFile -> vm.installExternalApkFallback(apkFile) },
                        onSkipVersion = { vm.dismissUpdatePrompt(skipVersion = false) },
                        onDismiss = { vm.dismissUpdatePrompt(skipVersion = false) }
                    )
                }

                if (canShowTelegramCommunity && telegramPromptReady) {
                    TelegramCommunityDialog(
                        onJoin = {
                            setupPrefs.edit().putBoolean(PREF_TELEGRAM_COMMUNITY_PROMPTED, true).apply()
                            telegramCommunityDismissed = true
                            openTelegramCommunity(this@MainActivity)
                        },
                        onDismiss = {
                            setupPrefs.edit().putBoolean(PREF_TELEGRAM_COMMUNITY_PROMPTED, true).apply()
                            telegramCommunityDismissed = true
                        }
                    )
                }

                if (setupDone && isAppLocked) {
                    AppLockOverlay(config = appLockConfig)
                }

                val inviteLink by pendingInviteLink.collectAsState()
                val inviteTarget = when (val l = inviteLink) {
                    is com.wa.beastclient.core.links.WhatsAppLink.Channel ->
                        Triple(com.wa.beastclient.ui.INVITE_KIND_CHANNEL, l.code, l.url)
                    is com.wa.beastclient.core.links.WhatsAppLink.GroupInvite ->
                        Triple(com.wa.beastclient.ui.INVITE_KIND_GROUP, l.code, l.url)
                    else -> null
                }
                if (inviteTarget != null && setupDone && bridgeStatus.isLoggedIn && !isAppLocked) {
                    val (inviteKind, inviteCode, inviteUrl) = inviteTarget
                    com.wa.beastclient.ui.components.InviteLinkDialog(
                        kind = inviteKind,
                        code = inviteCode,
                        resolve = vm::resolveInviteLink,
                        join = vm::joinInviteLink,
                        onOpenChat = { jid ->
                            pendingInviteLink.value = null
                            pendingOpenChatJid.value = jid
                            pendingOpenChatAccountId.value = null
                        },
                        onOpenInWhatsApp = {
                            pendingInviteLink.value = null
                            handOffLink(inviteUrl)
                        },
                        onDismiss = { pendingInviteLink.value = null }
                    )
                }

                val shareData by pendingShareData.collectAsState()
                if (shareData != null && setupDone && bridgeStatus.isLoggedIn && !isAppLocked) {
                    val allChatsList by vm.allChats.collectAsState()
                    val hiddenLockedJids by vm.hiddenLockedJids.collectAsState()
                    val shareableChats = remember(allChatsList, hiddenLockedJids) {
                        if (hiddenLockedJids.isEmpty()) allChatsList
                        else allChatsList.filter { it.jid !in hiddenLockedJids && it.jid.substringBefore("@").substringBefore(":") !in hiddenLockedJids }
                    }
                    val colors = LocalWaColors.current
                    ForwardMessageDialog(
                        allChats = shareableChats,
                        announceLockedGroups = emptySet(),
                        currentChatJid = "",
                        colors = colors,
                        onDismiss = { pendingShareData.value = null },
                        onConfirmForward = { targetJids ->
                            val data = shareData
                            pendingShareData.value = null
                            if (data != null && targetJids.isNotEmpty()) {
                                if (data.uris.isNotEmpty()) {
                                    lifecycleScope.launch {
                                        for (u in data.uris) {
                                            val perUriMime = runCatching { contentResolver.getType(u) }
                                                .getOrNull()
                                                ?.takeIf { it.isNotBlank() }
                                                ?: data.mimeType
                                            val staged = vm.stageMediaForPreview(u, perUriMime) ?: continue
                                            vm.sendStagedMediaToChats(
                                                targets = targetJids,
                                                staged = staged,
                                                caption = data.text.orEmpty(),
                                                qualityMode = com.wa.beastclient.data.media.OutboundQualityMode.STANDARD
                                            )
                                        }
                                    }
                                } else if (!data.text.isNullOrBlank()) {
                                    for (targetJid in targetJids) {
                                        vm.sendText(
                                            chatJid = targetJid,
                                            text = data.text,
                                            quoted = null,
                                            ghostMentionEveryone = false
                                        )
                                    }
                                }
                                WuppBackStackOps.openChat(backStack, targetJids.first())
                            }
                        }
                    )
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_update_prompt", false)) {
            WuppUpdater.openPromptDialog()
        }
        handleShortcutAndChatIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        AppLockManager.onAppForegrounded()
        WaRealtimeService.isUiForeground = true
        CallStateManager.onAppForegroundChanged(true)
        val setupDone = getSharedPreferences("wupp_setup_prefs", Context.MODE_PRIVATE)
            .getBoolean("setup_completed_v1", false)
        if (setupDone && Whatsbridge.isNativeLoaded) {
            WaRealtimeService.ensureStarted(this)
            lifecycleScope.launch {
                WuppUpdater.onAppOpened(this@MainActivity)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        AppLockManager.onAppBackgrounded()
        WaRealtimeService.isUiForeground = false
        CallStateManager.onAppForegroundChanged(false)
        WuppUpdater.onAppBackgrounded()
    }
}
