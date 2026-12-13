package com.georgevina.souschef

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun AccountButton(account: CommunityAccount) {
    val state by account.state.collectAsStateWithLifecycle()
    var show by rememberSaveable(state.origin) { mutableStateOf(false) }
    TrailingDetailRow(leading = {
        Text(state.profile?.name ?: "Browse as a guest", maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }, trailing = {
        TextButton({ show = true }) { Text(if (state.profile == null) "Sign in" else "My profile") }
    })
    if (show) AccountDialog(account) { show = false }
}

@Composable
internal fun AccountDialog(account: CommunityAccount, launchApple: (Context, Uri) -> Unit = ::openAppleTab,
                           close: () -> Unit) {
    val state by account.state.collectAsStateWithLifecycle()
    val origin = state.origin
    val profile = state.profile
    var create by rememberSaveable(origin) { mutableStateOf(false) }
    var editing by rememberSaveable(origin, state.revision) { mutableStateOf(false) }
    var shared by rememberSaveable(origin, profile?.id) { mutableStateOf(false) }
    var confirm by remember(origin, state.revision) { mutableStateOf(false) }
    // Present a single window while navigating from the profile to its
    // publication list. Back returns to the existing profile state.
    if (shared) state.publisher?.let { owner ->
        MySharedRecipes(account, owner) { shared = false }
        return
    }
    fun dismiss() {
        account.dismissApple()
        close()
    }
    Dialog(::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.widthIn(max = 530.dp).fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Community account", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                    TextButton(::dismiss) { Text("Done") }
                }
                Text(origin, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (accountHost(origin) == null) {
                    Text("This address supports public browsing. For sign-in, use a Community address ending in .convex.site.")
                } else if (profile == null) {
                    if (!create) AppleSignIn(account, state, launchApple)
                    Text(if (create) "Create an email account for Community." else "Or use your Community email and password.")
                    var email by remember { mutableStateOf("") }
                    var password by remember { mutableStateOf("") }
                    var name by remember { mutableStateOf("") }
                    val valid = validCommunityEmail(email)
                    if (create) {
                        OutlinedTextField(name, { if (it.characters() <= 40) name = it }, Modifier.fillMaxWidth(),
                            label = { Text("Display name") }, singleLine = true, enabled = !state.busy)
                        Text("Other cooks see your display name on recipes, ratings and tips.")
                    }
                    OutlinedTextField(email, { if (it.length <= 320) email = it }, Modifier.fillMaxWidth(),
                        label = { Text("Community email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true, enabled = !state.busy)
                    OutlinedTextField(password, { if (it.length <= 128) password = it }, Modifier.fillMaxWidth(),
                        label = { Text("Community password") },
                        supportingText = { Text("8–128 characters") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true, enabled = !state.busy)
                    Button({
                        account.signIn(origin, email, password, if (create) name else null)
                        password = ""
                    }, Modifier.fillMaxWidth(), enabled = !state.busy && valid && password.length in 8..128 &&
                        (!create || name.isNotBlank())) {
                        Text(if (create) "Create Community account" else "Sign in to Community")
                    }
                    TextButton({ state.apple?.let { account.cancelApple(it) }; create = !create; password = "" }, enabled = !state.busy) {
                        Text(if (create) "I already have an account" else "Create an account")
                    }
                    if (!create) TextButton({ account.reset(origin, email) }, enabled = valid && !state.busy) {
                        Text("Email a password reset link")
                    }
                } else if (editing) {
                    var name by rememberSaveable { mutableStateOf(profile.name) }
                    var bio by rememberSaveable { mutableStateOf(profile.bio) }
                    OutlinedTextField(name, { if (it.characters() <= 40) name = it }, Modifier.fillMaxWidth(),
                        label = { Text("Display name") }, singleLine = true, enabled = !state.busy)
                    OutlinedTextField(bio, { if (it.characters() <= 160) bio = it }, Modifier.fillMaxWidth(),
                        label = { Text("About me") }, minLines = 3, enabled = !state.busy,
                        supportingText = { Text("${bio.characters()} of 160") })
                    Text("Your name and bio are public.")
                    Button({ account.edit(origin, name, bio) }, enabled = !state.busy && name.isNotBlank() &&
                        (profile.name != name.trim() || profile.bio != bio.trim())) { Text("Save profile") }
                    TextButton({ editing = false }, enabled = !state.busy) { Text("Cancel") }
                } else {
                    Text(profile.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    if (profile.bio.isNotBlank()) Text(profile.bio)
                    Text("${profile.recipes} recipes · ${profile.followers} followers · ${profile.follows} following")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ editing = true }, enabled = !state.busy) { Text("Edit profile") }
                        TextButton({ account.refresh(origin) }, enabled = !state.busy) { Text("Refresh") }
                    }
                    TextButton({ shared = true }, enabled = !state.busy) { Text("My shared recipes") }
                    HorizontalDivider()
                    Text("Signing out disconnects Community on this device. Your kitchen and saved recipes stay here.")
                    OutlinedButton({ account.signOut(origin) }, enabled = !state.busy) { Text("Sign out") }
                    TextButton({ confirm = true }, enabled = !state.busy) {
                        Text("Delete Community account", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (confirm && profile != null) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Delete your Community account?") },
            text = { Text("Your profile, shared recipes, ratings, tips and follows will be permanently removed. Recipes saved in your kitchen will stay on this device.") },
            confirmButton = {
                TextButton({ confirm = false; account.delete(origin) }, enabled = !state.busy) {
                    Text("Delete account and recipes", color = MaterialTheme.colorScheme.error)
                }
            }, dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
    }
}

private fun openAppleTab(context: Context, url: Uri) {
    val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
    tab.intent.setPackage("com.android.chrome")
    tab.launchUrl(context, url)
}

@Composable
private fun AppleSignIn(account: CommunityAccount, state: AccountState, launch: (Context, Uri) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pending = state.apple
    LaunchedEffect(pending) {
        val url = pending?.launchOnce() ?: return@LaunchedEffect
        try {
            launch(context, url)
        } catch (_: android.content.ActivityNotFoundException) {
            account.cancelApple(pending, "Open or install Chrome to sign in with Apple.")
        } catch (_: SecurityException) {
            account.cancelApple(pending, "Chrome couldn’t open. Check your browser settings.")
        }
    }
    Button({ account.beginApple(state.origin) }, Modifier.fillMaxWidth(), enabled = !state.busy,
        colors = ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color.Black,
            contentColor = androidx.compose.ui.graphics.Color.White)) {
        Text(if (pending == null) "Sign in with Apple" else "Restart Apple sign-in")
    }
    if (pending != null) TextButton({ account.cancelApple(pending) }) { Text("Cancel Apple sign-in") }
    Text("Use the Apple Account you used for your iPhone Community profile. Your private kitchen stays separate.",
        style = MaterialTheme.typography.bodyMedium)
}
