package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// Use Android's own release train. Only describe features in this APK.
internal object WhatsNew {
    data class Feature(val icon: Int, val title: String, val detail: String, val accent: Color? = null)

    private val releases = mapOf(
        "0.1" to listOf(
            Feature(R.drawable.barcode, "Scan groceries offline",
                "Scan a package to refill a pantry item. You can also look up a new product before saving it."),
            Feature(R.drawable.cook, "Plan your week",
                "Drag recipes onto your week in Cook, then add missing ingredients to your shopping list.", Color(0xFFCC7518)),
            Feature(R.drawable.timer, "Keep cooking",
                "Start timers from recipe steps. Return to the same step when you reopen the app.", Color(0xFF4286C7)),
            Feature(R.drawable.glance, "Your kitchen at a glance",
                "Add widgets for tonight’s meal, food to use soon and your shopping list.", Color(0xFF8B67BF)),
            Feature(R.drawable.community, "Cook with the Community",
                "Browse recipes, follow cooks and share your own recipes. Your pantry stays private.")
        )
    )

    fun release(version: String) = version.split('.').take(2).joinToString(".")
    fun features(version: String) = releases[release(version)].orEmpty()
}

@Composable
internal fun WhatsNewScreen(version: String, close: () -> Unit, household: (() -> Unit)? = null) {
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(painterResource(R.drawable.sous_chef), null, Modifier.size(76.dp))
                        Spacer(Modifier.height(14.dp))
                        Text("What’s new", Modifier.semantics { heading() }, textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                        Text("in Sous Chef ${WhatsNew.release(version)}", textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    WhatsNew.features(version).forEach { feature ->
                        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Icon(painterResource(feature.icon), null, Modifier.size(30.dp),
                                tint = feature.accent ?: MaterialTheme.colorScheme.primary)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(feature.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(feature.detail, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Button(close, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Continue") }
                if (household != null) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(household, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Set up your household") }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
