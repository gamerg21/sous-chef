package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CommunityPhoto(url: String, bytes: ByteArray?, modifier: Modifier, pixels: Int) {
    val brand = MaterialTheme.colorScheme.primary
    Box(modifier.background(Brush.linearGradient(listOf(brand.copy(alpha = .28f), brand.copy(alpha = .08f)))),
        contentAlignment = Alignment.Center) {
        key(url, bytes, pixels) {
            val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
                if (url.isBlank() && bytes == null) return@produceState
                try {
                    value = withContext(Dispatchers.IO) {
                        PhotoCodec.decode(bytes ?: RecipeWeb.photo(url), pixels).asImageBitmap()
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Missing photos leave a cutlery placeholder. */ }
            }
            val loaded = image
            if (loaded == null) Icon(painterResource(R.drawable.cutlery), null, Modifier.size(32.dp), tint = brand.copy(alpha = .7f))
            else androidx.compose.foundation.Image(loaded, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

internal fun communityTime(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} hr"
    else -> "${minutes / 60} hr ${minutes % 60} min"
}

internal fun communityRating(value: Double): String = java.text.NumberFormat.getNumberInstance().apply {
    maximumFractionDigits = 1
}.format(value)

internal fun Publication.cardSummary(legacy: Boolean, saved: Boolean, showPantry: Boolean) = buildList {
    add(title)
    add("by ${author.name}")
    minutes?.let { add(communityTime(it)) }
    if (!legacy) rating?.let { add("rated ${communityRating(it)} out of 5") }
    if (saved) add("saved to your recipes")
    pantry?.takeIf { showPantry && it.total > 0 }?.let {
        add(if (it.ready) "You have everything" else "You have ${it.have} of ${it.total}")
        it.missingText(3)?.let(::add)
    }
}.joinToString(", ")

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun PublicationCard(row: Publication, legacy: Boolean, saved: Boolean, showPantry: Boolean,
                             actions: CommunityReactions,
                             report: () -> Unit, hide: () -> Unit, block: () -> Unit, select: () -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.66f)
    val primary = MaterialTheme.colorScheme.primary
    var menu by remember { mutableStateOf(false) }
    val own = row.author.own || actions.viewer == row.author.id
    val summary = remember(row, legacy, saved, showPantry) { row.cardSummary(legacy, saved, showPantry) }
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface) {
        Column {
            Column(Modifier.semantics { contentDescription = summary }.combinedClickable(onClick = select,
                onLongClickLabel = "Recipe actions", onLongClick = if (own) null else ({ menu = true }))) {
                Box {
                    CommunityPhoto(row.photo, null, Modifier.fillMaxWidth().height(120.dp * scale), 720)
                    if (saved) Surface(Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = .94f)) {
                        Text("Saved", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium, color = primary)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        minLines = 2, maxLines = if (largeText()) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    Text("By ${row.author.name}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (largeText()) 3 else 1,
                        overflow = TextOverflow.Ellipsis)
                    row.pantry?.takeIf { showPantry && it.total > 0 }?.let { match ->
                        Text(if (match.ready) "You have everything" else "You have ${match.have} of ${match.total}",
                            style = MaterialTheme.typography.labelMedium, color = if (match.ready) primary else insightOrange())
                        match.missingText(3)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            DropdownMenu(menu && !own, { menu = false }) {
                DropdownMenuItem({ Text("Report recipe") }, { menu = false; report() })
                DropdownMenuItem({ Text("Hide recipe") }, { menu = false; hide() })
                if (row.author.id.isNotBlank()) DropdownMenuItem({ Text("Block ${row.author.name}") },
                    { menu = false; block() })
            }
            TrailingDetailRow(Modifier.padding(start = 10.dp, end = 4.dp, bottom = if (legacy) 10.dp else 4.dp),
                minimumLeadingWidth = 78.dp, leading = {
                    FlowRow(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.minutes?.let { Text(communityTime(it), style = MaterialTheme.typography.labelMedium) }
                        if (!legacy) row.rating?.let {
                            Text("★ ${communityRating(it)}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }, trailing = { if (!legacy) LikeButton(actions, row, compact = true) })
        }
    }
}

@Composable
internal fun CommunityIngredients(ingredients: List<Ingredient>, match: CommunityMatch?) {
    if (match != null && match.total > 0) {
        Card(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("From your pantry", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { match.share.toFloat() }, modifier = Modifier.fillMaxWidth(),
                    color = if (match.ready) MaterialTheme.colorScheme.primary else insightOrange(),
                    trackColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = .14f))
                Text(if (match.ready) "You have everything for this recipe."
                    else "You have ${match.have} of ${match.total} ingredients.")
                match.missingText(8)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    val missing = remember(match) { match?.missing?.mapTo(mutableSetOf(), ::normalizeName) }
    SectionTitle("Ingredients")
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 14.dp)) {
            if (ingredients.isEmpty()) Text("No ingredients listed.", Modifier.padding(vertical = 12.dp))
            ingredients.forEachIndexed { index, ingredient ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (match != null && match.total > 0 && missing != null) {
                        if (normalizeName(ingredient.name) in missing)
                            Box(Modifier.size(20.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .semantics { contentDescription = "Not in your pantry" })
                        else Icon(Icons.Default.CheckCircle, "In your pantry", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    TrailingDetailRow(Modifier.weight(1f), leading = {
                        Column {
                            Text(ingredient.name)
                            if (ingredient.note.isNotBlank()) Text(ingredient.note, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }, trailing = {
                        Text(Units.amount(ingredient.quantity, ingredient.unit), style = MaterialTheme.typography.bodyMedium)
                    })
                }
            }
        }
    }
}
