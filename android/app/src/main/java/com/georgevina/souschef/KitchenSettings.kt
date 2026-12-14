package com.georgevina.souschef

import android.Manifest
import android.app.TimePickerDialog
import android.content.*
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.util.Calendar

// Record the decision before KitchenStore first opens. Creating an empty
// database during setup must not count as an upgrade after process death.
internal class FirstLaunch(context: Context, version: String = BuildConfig.VERSION_NAME) {
    private val release = WhatsNew.release(version)
    private val seenKey = "whatsNew.seenRelease"
    private val prefs = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    private val onboarded = if (prefs.contains("finished")) prefs.getBoolean("finished", false)
        else (context.getDatabasePath("kitchen.db").exists() ||
            java.io.File(context.noBackupFilesDir, "selected-kitchen").exists()).also { existing ->
            prefs.edit { putBoolean("finished", existing) }
        }
    private val unseen = onboarded && prefs.getString(seenKey, null) != release
    var finished by mutableStateOf(onboarded)
        private set
    var showHighlights by mutableStateOf(unseen && WhatsNew.features(version).isNotEmpty())
        private set

    init {
        if (unseen && !showHighlights) markSeen()
    }

    // Remember presentation separately from dismissal. Rotation keeps the
    // screen open, and an external launch can defer it without consuming it.
    fun onLaunch(action: String?) {
        if (action != null && action != Intent.ACTION_MAIN) hideHighlights()
    }

    fun markSeen() { prefs.edit { putString(seenKey, release) } }
    fun hideHighlights() { showHighlights = false }

    fun complete() {
        prefs.edit { putBoolean("finished", true); putString(seenKey, release) }
        hideHighlights()
        finished = true
    }
}

@Composable
private fun notificationRequest(result: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        result(it && ExpiryAlerts.available(context))
    }
    return {
        if (ExpiryAlerts.available(context)) result(true)
        else if (Build.VERSION.SDK_INT >= 33 && context.needsNotificationPermission()) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else result(false)
    }
}

@Composable
internal fun Welcome(settings: PantrySettings, finish: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val request = notificationRequest {
        if (it) { settings.notifications(true); finish() } else denied = true
    }
    BackHandler(step > 0) { step-- }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 500.dp).verticalScroll(rememberScrollState()).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Image(painterResource(R.drawable.sous_chef), null, Modifier.size(104.dp).align(Alignment.CenterHorizontally))
                Text(listOf("Sous Chef", "Your kitchen, your data", "A timely reminder")[step],
                    style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold)
                when (step) {
                    0 -> {
                        Text("Know what’s in your kitchen. Cook what you have.", style = MaterialTheme.typography.titleLarge)
                        listOf(R.drawable.pantry to "Track your pantry, fridge and freezer.",
                            R.drawable.cook to "Find recipes you can cook with what’s on hand.",
                            R.drawable.recipes to "Scan recipes and plan meals for the week.").forEach { (icon, label) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
                                Text(label, Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                    1 -> {
                        Text("Your kitchen works offline. Food, recipes and shopping lists are stored on this device. Uninstalling the app removes them.")
                        Text("Browse Community when you’re online. Searches go to the community service. Your pantry stays private.")
                        Text("You can use Sous Chef without an account.")
                    }
                    else -> {
                        Text("Get a reminder around 9 AM on days when food is close to its date. Change the time or turn reminders off in Settings.")
                        Text("Notifications also let cooking timers alert you when you leave the app.")
                        if (denied) Text("Notifications are off. You can allow them later in Settings.")
                    }
                }
                Button(onClick = { if (step < 2) step++ else if (denied) finish() else request() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(when (step) {
                        0 -> "Start cooking"
                        1 -> "Continue"
                        else -> if (denied) "Open pantry" else "Turn on notifications"
                    })
                }
                if (step == 2 && !denied) TextButton(finish, Modifier.fillMaxWidth()) { Text("Not now") }
            }
        }
    }
}

internal enum class SettingPage(val title: String, val icon: ImageVector, val tint: Color) {
    Storage("Sync and Storage", Icons.Default.Refresh, Color(0xff2568bf)),
    Household("Household", Icons.Default.Home, Color(0xffbc560c)),
    Notifications("Notifications", Icons.Default.Notifications, Color(0xffcb3847)),
    Server("Companion server", Icons.Default.Settings, Color(0xff506578)),
    Intelligence("Intelligence and Lookups", Icons.Default.Star, Color(0xff7745ad)),
    Community("Community", Icons.Default.Person, Color(0xff127951)),
    Shortcuts("Shortcuts", Icons.Default.AddCircle, Color(0xff15748b))
}

@Composable
internal fun SettingLink(page: SettingPage, description: String, open: (String) -> Unit) {
    SettingRow(page.title, description, page) { open(page.title) }
}

@Composable
private fun SettingRow(title: String, description: String, page: SettingPage? = null, action: () -> Unit) {
    Surface(onClick = action, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val tile = if (largeText()) null else page
            if (tile != null) {
                Box(Modifier.size(30.dp).background(tile.tint, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    Icon(tile.icon, null, Modifier.size(19.dp), tint = Color.White)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (tile != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Notifications(settings: PantrySettings, kitchen: Kitchen) {
    val context = LocalContext.current
    val controls = rememberAlertControls(kitchen)
    var denied by rememberSaveable { mutableStateOf(false) }
    val request = notificationRequest {
        denied = !it
        if (it) settings.notifications(true)
    }
    val time = DateFormat.getTimeFormat(context).format(Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, settings.minute / 60)
        set(Calendar.MINUTE, settings.minute % 60)
    }.time)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AlertPermissions(controls, settings.remind)
        SectionTitle("Expiry reminders")
        Row(Modifier.fillMaxWidth().toggleable(settings.remind, role = Role.Switch) {
            if (it) request() else settings.notifications(false)
        }, verticalAlignment = Alignment.CenterVertically) {
            Text("Daily expiry reminder", Modifier.weight(1f))
            Switch(settings.remind, null)
        }
        Text("Only on days with food to use up. Tap for recipes or choose Show in Pantry. Android may delay delivery.")
        if (!controls.access.canRemind && (settings.remind || denied)) {
            Text("Android is blocking reminders.", color = MaterialTheme.colorScheme.error)
            OutlinedButton({ controls.open(AlertDestination.Expiry) }) { Text("Check reminder access") }
        }
        SettingRow("Remind me around", time) {
            TimePickerDialog(context, { _, h, m -> settings.at(h * 60 + m) }, settings.minute / 60,
                settings.minute % 60, DateFormat.is24HourFormat(context)).show()
        }
        SectionTitle("Use soon")
        Text("Include food expiring within this many days in Pantry, Cook and reminders.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 2, 3, 5, 7).forEach { n ->
                FilterChip(settings.days == n, { settings.window(n) }, { Text(if (n == 1) "1 day" else "$n days") })
            }
        }
        SectionTitle("Cooking timers")
        if (Build.VERSION.SDK_INT >= 36) {
            var live by remember(context) { mutableStateOf(TimerAlerts.liveCountdown(context)) }
            Row(Modifier.fillMaxWidth().toggleable(live, role = Role.Switch) {
                TimerAlerts.showLiveCountdown(context, it)
                live = it
                kitchen.refreshTimers()
            }, verticalAlignment = Alignment.CenterVertically) {
                Text("Status bar countdown", Modifier.weight(1f))
                Switch(live, null)
            }
            Text("Ask Android to show the next timer as a Live Update. Other timers show finish times in the notification. " +
                "If Live Updates are unavailable, the regular countdown stays in the notification shade.")
        }
        var clock by remember(context) { mutableStateOf(TimerAlerts.lockScreenClock(context)) }
        Row(Modifier.fillMaxWidth().toggleable(clock, role = Role.Switch) {
            TimerAlerts.showLockScreenClock(context, it)
            clock = it
            kitchen.refreshTimers()
        }, verticalAlignment = Alignment.CenterVertically) {
            Text("Lock screen countdown", Modifier.weight(1f))
            Switch(clock, null)
        }
        Text("When Android hides notification details, show the next countdown and finish time without names. " +
            "Your phone’s lock screen settings still apply.")
        var repeat by remember { mutableStateOf(TimerAlerts.repeating(context)) }
        Row(Modifier.fillMaxWidth().toggleable(repeat, role = Role.Switch) {
            TimerAlerts.repeatSound(context, it)
            repeat = it
        }, verticalAlignment = Alignment.CenterVertically) {
            Text("Repeat timer sound", Modifier.weight(1f))
            Switch(repeat, null)
        }
        Text("Ask Android to repeat the sound for up to five minutes. Opening notifications may silence it. " +
            "Stop silences the alert and leaves the timer in Cook. Sound depends on your phone settings.")
        SettingRow("Android notification settings", "Cooking timers and expiry reminders") {
            controls.open(AlertDestination.App)
        }
    }
}

@Composable
internal fun KitchenSettings(kitchen: Kitchen, state: KitchenState, prefs: PantrySettings, initialPage: String, close: () -> Unit) {
    val context = LocalContext.current
    var path by rememberSaveable {
        mutableStateOf(listOfNotNull(initialPage.takeIf { it.isNotEmpty() }))
    }
    val detail = path.lastOrNull().orEmpty()
    val open: (String) -> Unit = { page ->
        if (page != detail) path = path + page
    }
    // A sync may have started inside Household or Sync and Storage.
    // Preserve the existing Settings back stack on a review shortcut.
    LaunchedEffect(kitchen.requestedReview.value) {
        if (kitchen.requestedReview.value == state.selected && state.householdReview != null) {
            open("Sync and Storage")
            kitchen.requestedReview.value = null
        }
    }
    var build by rememberSaveable { mutableStateOf(false) }
    var linkError by remember { mutableStateOf(false) }
    fun link(url: String) {
        try {
            context.startActivity(Intent(if (url.startsWith("mailto:")) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) { linkError = true }
    }
    val back: () -> Unit = {
        if (path.isEmpty()) close() else {
            if (detail == "Sync and Storage") kitchen.discardBackup()
            path = path.dropLast(1)
        }
    }
    if (detail.isEmpty() || detail == "Household") {
        InvitationReview(kitchen, state) { open("Household") }
    }
    val listScroll = rememberScrollState()
    // Keep the parent in place while a child is open. Reset when entering
    // another section or switching to a different kitchen.
    val sectionScroll = rememberSaveable(state.selected, path.firstOrNull(), saver = ScrollState.Saver) {
        ScrollState(0)
    }
    if (detail == "What’s new") {
        WhatsNewScreen(BuildConfig.VERSION_NAME, back)
        return
    }
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().widthIn(max = 640.dp).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                val title = detail.ifEmpty { "Settings" }
                BasicText(title, Modifier.semantics { heading() },
                    maxLines = if (' ' in title) 2 else 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 28.sp, stepSize = 1.sp),
                    style = MaterialTheme.typography.headlineMedium.copy(color = LocalContentColor.current,
                        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold))
            }
            when (detail) {
                "Sync and Storage" -> SyncStorage(kitchen, state, sectionScroll, open)
                "Household" -> if (state.selected.startsWith("server-")) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Disconnect the companion server before opening an iCloud household.")
                        Button({ open("Companion server") }) { Text("Companion server") }
                    }
                } else Household(kitchen, state)
                "Companion server" -> {
                    val server by kitchen.serverStatus
                    LaunchedEffect(state.busy, server.loaded) {
                        if (!state.busy && !server.loaded && kitchen.currentHousehold == null)
                            kitchen.server(ServerCommand.Restore)
                    }
                    ServerSettings(state, server, kitchen, send = kitchen::server)
                }
                "Intelligence and Lookups" -> IntelligenceSettings(kitchen, state, sectionScroll) { open("Companion server") }
                "Notifications" -> Notifications(prefs, kitchen)
                "Community", "Blocked and hidden", "Server filters" -> {
                    val server = rememberServerCommunity(kitchen, state.selected)
                    CommunityPreferences(kitchen.community, kitchen.communityConfig, server, detail, open)
                }
                "Shortcuts" -> ShortcutSettings(!state.busy && !state.error) {
                    kitchen.navigate(it.request())
                    close()
                }
                "Welcome" -> Welcome(prefs, back)
                else -> Column(Modifier.verticalScroll(listScroll).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Image(painterResource(R.drawable.sous_chef), null, Modifier.size(64.dp))
                        Column {
                            SectionTitle("Sous Chef")
                            Text("Your kitchen, your data", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SectionTitle("Kitchen")
                    val server by kitchen.serverStatus
                    SettingLink(SettingPage.Storage, state.storageLabel(kitchen.currentHousehold, server), open)
                    SettingLink(SettingPage.Household, state.householdOptions(), open)
                    val alerts by rememberAlertAccess()
                    SettingLink(SettingPage.Notifications, alerts.warning(prefs.remind)?.let { "Needs attention · $it" }
                        ?: "Expiry reminders and cooking timers", open)
                    SettingLink(SettingPage.Server, if (state.selected.startsWith("server-"))
                        "Refresh or change your server kitchen" else "Connect a self-hosted kitchen", open)
                    SectionTitle("Features")
                    SettingLink(SettingPage.Intelligence, "Recipe ideas, privacy and barcode lookups", open)
                    val account by kitchen.community.state.collectAsState()
                    SettingLink(SettingPage.Community, if (state.selected.startsWith("server-")) "Server and direct accounts" else account.profile?.name ?:
                        if (account.busy) "Checking account…" else "Not signed in", open)
                    SettingLink(SettingPage.Shortcuts, "Open actions or pin them to your Home screen", open)
                    UndoSettings(kitchen.undo)
                    SectionTitle("About Sous Chef")
                    if (WhatsNew.features(BuildConfig.VERSION_NAME).isNotEmpty()) {
                        SettingRow("What’s new", "Highlights in Sous Chef ${WhatsNew.release(BuildConfig.VERSION_NAME)}") {
                            open("What’s new")
                        }
                    }
                    SettingRow("Welcome tour", "Review how Sous Chef works") { open("Welcome") }
                    SettingRow("Website", "souschefkitchen.app") { link("https://souschefkitchen.app") }
                    SettingRow("Contact", "contact@souschefkitchen.app") { link("mailto:contact@souschefkitchen.app") }
                    SettingRow("Source code", "GitHub · AGPL-3.0") { link("https://github.com/gamerg21/sous-chef") }
                    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
                    @Suppress("DEPRECATION")
                    SettingRow("Version", if (build) "${version.versionName} (${version.versionCode})" else version.versionName.orEmpty()) { build = !build }
                    if (linkError) Text("No app can open this link.")
                }
            }
        }
    }
}

@Composable
private fun ShortcutSettings(ready: Boolean, open: (KitchenFeature) -> Unit) {
    val context = LocalContext.current
    var supported by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        supported = KitchenShortcuts.canPin(context)
        onPauseOrDispose {}
    }
    ShortcutList(ready, supported, { KitchenShortcuts.pin(context, it) }, open)
}

@Composable
internal fun ShortcutList(ready: Boolean, supported: Boolean,
                          pin: (KitchenFeature) -> Boolean, open: (KitchenFeature) -> Unit) {
    var failed by remember { mutableStateOf<KitchenFeature?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tap an action to open it in your current kitchen. You review changes before saving.")
        Text(if (supported) "Pin adds a shortcut to your Home screen after you approve it in Android."
            else "Your Home screen doesn’t support pinning shortcuts.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (feature in KitchenFeature.entries) {
            when (feature) {
                KitchenFeature.ADD_GROCERIES -> SectionTitle("Groceries")
                KitchenFeature.ON_HAND -> SectionTitle("Food on hand")
                KitchenFeature.SUGGEST -> SectionTitle("Recipes")
                KitchenFeature.PLAN -> SectionTitle("Plan and cook")
                else -> Unit
            }
            val title = androidx.compose.ui.res.stringArrayResource(feature.names).first()
            Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                TrailingDetailRow(leading = {
                    Row(Modifier.fillMaxWidth().clickable(enabled = ready, role = Role.Button) { open(feature) }
                        .heightIn(min = 56.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(feature.icon), null, tint = MaterialTheme.colorScheme.primary)
                        Text(title, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                    }
                }, trailing = {
                    if (supported) TextButton({
                        failed = if (pin(feature)) null else feature
                    }, Modifier.semantics { contentDescription = "Pin $title to Home screen" }) { Text("Pin") }
                })
            }
            if (failed == feature) Text("Android couldn’t request this shortcut. Try again.",
                color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun BarcodeLookups() {
    val context = LocalContext.current
    val products = remember { ProductSettings(context) }
    var lookups by remember { mutableStateOf(products.enabled) }
    SectionTitle("Barcode lookups")
    Row(Modifier.fillMaxWidth().toggleable(lookups, role = Role.Switch) {
        lookups = it
        products.enabled = it
    }, verticalAlignment = Alignment.CenterVertically) {
        Text("Open Food Facts lookups", Modifier.weight(1f))
        Switch(lookups, null)
    }
    Text("Look up sends the barcode and can load a package photo from Open Food Facts. Scanning and manual entry work offline.",
        style = MaterialTheme.typography.bodySmall)
}
