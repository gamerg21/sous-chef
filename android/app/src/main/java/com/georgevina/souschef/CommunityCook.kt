package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

@Composable
internal fun CookProfile(cook: PublicCook, actions: CommunityReactions, block: () -> Unit) {
    val shown = actions.profile(cook)
    val own = cook.own || actions.viewer == cook.id
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TrailingDetailRow(leading = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val colors = MaterialTheme.colorScheme
                    Icon(Icons.Default.Person, null, Modifier.size(52.dp).background(colors.primaryContainer, CircleShape)
                        .padding(12.dp), tint = colors.onPrimaryContainer)
                    Text(shown.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                }
            }, trailing = {
                if (!own) Row(verticalAlignment = Alignment.CenterVertically) {
                    FollowButton(actions, shown, fromProfile = true)
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More about ${cook.name}") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Block ${cook.name}", color = MaterialTheme.colorScheme.error) },
                                { menu = false; block() })
                        }
                    }
                }
            }, minimumLeadingWidth = 148.dp)
            if (shown.bio.isNotBlank()) Text(shown.bio, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val stats = listOf(shown.recipes to if (shown.recipes == 1) "Recipe" else "Recipes",
                shown.followers to if (shown.followers == 1) "Follower" else "Followers", shown.follows to "Following")
            val format = NumberFormat.getIntegerInstance()
            val compact = android.icu.text.CompactDecimalFormat.getInstance(java.util.Locale.getDefault(),
                android.icu.text.CompactDecimalFormat.CompactStyle.SHORT)
            if (largeText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                stats.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(format.format(value), fontWeight = FontWeight.Bold)
                        Text(label)
                    }
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                stats.forEach { (value, label) ->
                    Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${format.format(value)} $label" }) {
                        Text(compact.format(value.toLong()), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    SectionTitle(if (own) "Your recipes" else "Recipes")
}
