package app.pdfreader.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import app.pdfreader.R
import app.pdfreader.ReaderApp
import app.pdfreader.ui.l10n.LocalAppLanguage
import app.pdfreader.ui.l10n.LocalStrings
import app.pdfreader.ui.l10n.NumberFormatter
import app.pdfreader.ui.l10n.localize
import app.pdfreader.ui.l10n.relativeTime
import app.pdfreader.data.DocumentEntity
import app.pdfreader.data.HandoutEntity
import app.pdfreader.data.Thumbnails
import java.io.File
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.content.Intent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    docs: List<DocumentEntity>,
    handouts: List<HandoutEntity> = emptyList(),
    onOpenPicker: () -> Unit,
    onOpen: (DocumentEntity) -> Unit,
    onToggleFavorite: (DocumentEntity) -> Unit,
    onRemove: (DocumentEntity) -> Unit,
    onDeleteHandout: (HandoutEntity) -> Unit = {},
    onOpenHandout: (HandoutEntity) -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenUsage: () -> Unit = {},
    settingsOpen: Boolean = false,
    onCloseSettings: () -> Unit = {},
    settingsContent: @Composable () -> Unit = {},
    pomodoro: PomodoroManager,
    onContinueBounds: (Offset) -> Unit = {},
) {
    val handoutsByDoc = remember(handouts) { handouts.groupBy { it.docUri } }
    // 0: اخیر (Recent), 1: قفسه (Shelf), 2: من (Me)
    var navTab by rememberSaveable { mutableIntStateOf(0) }
    // The visible page: 3 = Settings (shown inside this screen so the bottom bar stays).
    val shownTab = if (settingsOpen) 3 else navTab
    var shelfFilter by rememberSaveable { mutableIntStateOf(0) } // 0: همه, 1: موردعلاقه‌ها
    // A book is only removed after the person confirms; removal wipes everything that belongs to it.
    var pendingDelete by remember { mutableStateOf<DocumentEntity?>(null) }
    val askRemove: (DocumentEntity) -> Unit = { pendingDelete = it }
    pendingDelete?.let { d ->
        val fa = LocalStrings.current.isFa
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (fa) "دوست دارید این کتاب حذف شود؟" else "Delete this book?", style = MaterialTheme.typography.titleMedium) },
            confirmButton = {
                TextButton(onClick = { val x = d; pendingDelete = null; onRemove(x) }) {
                    Text(if (fa) "بله" else "Yes", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(if (fa) "نه" else "No") } },
        )
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        textAlign = TextAlign.Center,
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
            ) {
                NavigationBarItem(
                    selected = shownTab == 0,
                    onClick = { navTab = 0; onCloseSettings() },
                    icon = { AppIconView(AppIcon.Summary, tint = if (shownTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, size = 22.dp) },
                    label = { Text(LocalStrings.current.navRecent) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
                NavigationBarItem(
                    selected = shownTab == 1,
                    onClick = { navTab = 1; onCloseSettings() },
                    icon = { AppIconView(AppIcon.Shelf, tint = if (shownTab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, size = 22.dp) },
                    label = { Text(LocalStrings.current.navShelf) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
                NavigationBarItem(
                    selected = shownTab == 3,
                    onClick = onOpenSettings,
                    icon = { Icon(Icons.Default.Settings, contentDescription = null, tint = if (shownTab == 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp)) },
                    label = { Text(LocalStrings.current.settingsTitle) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
                NavigationBarItem(
                    selected = shownTab == 2,
                    onClick = { navTab = 2; onCloseSettings() },
                    icon = { AppIconView(AppIcon.Profile, tint = if (shownTab == 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, size = 22.dp) },
                    label = { Text(LocalStrings.current.navMe) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
            }
        },
        floatingActionButton = {
            if (shownTab == 0 || shownTab == 1) {
                ExtendedFloatingActionButton(
                    onClick = onOpenPicker,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(LocalStrings.current.openPdf) },
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
    ) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad),
        ) {
            when (shownTab) {
                // ------------------ Tab 0: اخیر (Recent + Boox Continue Reading Hero Card)
                0 -> {
                    // Filter out generated handouts so the main book stays in the Hero Card
                    val mainBooks = docs.filter { !it.uri.contains("/handouts/") && !it.uri.contains("files/handouts") }
                    if (mainBooks.isEmpty()) {
                        EmptyView(LocalStrings.current.emptyLibrary)
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // Continue-reading hero: ALWAYS the latest actual book read
                            val hero = mainBooks.first()
                            item(key = "hero_continue_reading") {
                                val heroHandouts = (handoutsByDoc[hero.uri].orEmpty())
                                    .groupBy { Triple(it.fromPage, it.toPage, it.kind) }
                                    .map { it.value.maxBy { h -> h.createdAt } }
                                    .sortedByDescending { it.createdAt }
                                Column {
                                    BooxHeroCard(hero, onOpen, askRemove, onContinueBounds)
                                    CollapsibleHandouts(
                                        handouts = heroHandouts,
                                        onDeleteHandout = onDeleteHandout,
                                        onOpenHandout = onOpenHandout,
                                        tintSurface = true,
                                    )
                                }
                            }

                            if (mainBooks.size > 1) {
                                item {
                                    Text(
                                        LocalStrings.current.let { if (it.isFa) "سایر کتاب‌ها و اسناد" else "Other books & documents" },
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                                    )
                                }
                                items(mainBooks.drop(1), key = { it.uri }) { d ->
                                    BookStrip(d, onOpen, onToggleFavorite, askRemove)
                                }
                            }
                        }
                    }
                }

                // ------------------ Tab 1: قفسه (Bookshelf Grid)
                1 -> {
                    val mainBooks = docs.filter { !it.uri.contains("/handouts/") && !it.uri.contains("files/handouts") }
                    val shelfDocs = if (shelfFilter == 0) mainBooks else mainBooks.filter { it.favorite }
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = shelfFilter == 0,
                                onClick = { shelfFilter = 0 },
                                label = { Text(if (LocalStrings.current.isFa) "همه (${mainBooks.size.localize("fa")})" else "All (${mainBooks.size})") },
                                shape = RoundedCornerShape(16.dp),
                            )
                            FilterChip(
                                selected = shelfFilter == 1,
                                onClick = { shelfFilter = 1 },
                                label = { Text(if (LocalStrings.current.isFa) "موردعلاقه‌ها (${mainBooks.count { it.favorite }.localize("fa")})" else "Favorites (${mainBooks.count { it.favorite }})") },
                                shape = RoundedCornerShape(16.dp),
                            )
                            FilterChip(
                                selected = shelfFilter == 2,
                                onClick = { shelfFilter = 2 },
                                label = { Text(if (LocalStrings.current.isFa) "جزوه‌ها" else "Handouts") },
                                shape = RoundedCornerShape(16.dp),
                            )
                            FilterChip(
                                selected = shelfFilter == 3,
                                onClick = { shelfFilter = 3 },
                                label = { Text(if (LocalStrings.current.isFa) "ترجمه‌ها" else "Translations") },
                                shape = RoundedCornerShape(16.dp),
                            )
                        }

                        if (shelfFilter >= 2) {
                            ShelfHandouts(
                                items = handouts
                                    .filter { (it.kind == "translation") == (shelfFilter == 3) }
                                    .groupBy { listOf(it.docUri, it.fromPage, it.toPage, it.kind) }
                                    .map { g -> g.value.maxBy { it.createdAt } }
                                    .sortedByDescending { it.createdAt },
                                names = docs.associate { it.uri to it.name },
                                onDelete = onDeleteHandout,
                                onOpen = onOpenHandout,
                            )
                        } else if (shelfDocs.isEmpty()) {
                            EmptyView(if (shelfFilter == 0) LocalStrings.current.emptyShelf else LocalStrings.current.emptyFavorites)
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(shelfDocs, key = { it.uri }) { d ->
                                    BookStrip(d, onOpen, onToggleFavorite, askRemove)
                                }
                            }
                        }
                    }
                }

                // ------------------ Tab 3: Settings, shown inside this screen (the bottom bar stays)
                3 -> settingsContent()

                // ------------------ Tab 2: من (Profile, Reading Stats & Quick Settings)
                2 -> {
                    ProfileTabContent(
                        docs = docs,
                        pomodoro = pomodoro,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyView(msg: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            msg,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 24.sp,
        )
    }
}

/**
 * Boox-style Continue Reading Hero Card:
 * Clean, prominent e-reader card showing cover, reading progress, and a direct Resume button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BooxHeroCard(doc: DocumentEntity, onOpen: (DocumentEntity) -> Unit, onRemove: (DocumentEntity) -> Unit, onContinueBounds: (Offset) -> Unit = {}) {
    val progress = if (doc.pageCount > 0) ((doc.lastPage + 1f) / doc.pageCount).coerceIn(0f, 1f) else 0f
    val percent = (progress * 100).toInt()
    val whenText = relativeTime(doc.lastOpened, System.currentTimeMillis(), if (LocalStrings.current.isFa) "fa" else LocalAppLanguage.current)

    Card(
        onClick = { onOpen(doc) },
        modifier = Modifier
            .fillMaxWidth()
            .shadow(6.dp, RoundedCornerShape(26.dp)),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                ) {
                    Text(
                        LocalStrings.current.continueReading,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    whenText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
                IconButton(onClick = { onRemove(doc) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Delete, contentDescription = LocalStrings.current.delete, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Thumb(
                    doc.uri,
                    Modifier
                        .width(92.dp)
                        .height(132.dp)
                        .shadow(4.dp, RoundedCornerShape(12.dp)),
                )

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BookName(doc.name, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 3)
                    Text(
                        LocalStrings.current.pageOf(doc.lastPage + 1, doc.pageCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { onOpen(doc) },
                            modifier = Modifier.height(40.dp).onGloballyPositioned { c ->
                                onContinueBounds(c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f))
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AppIconView(AppIcon.Play, tint = MaterialTheme.colorScheme.onPrimary, size = 16.dp)
                                Text(LocalStrings.current.resumeReading, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                        ProgressRing(progress = progress, percent = percent, diameter = 58.dp)
                    }
                }
            }
        }
    }
}

/** The shelf's list of saved handouts or translations: which book, and which pages. */
@Composable
private fun ShelfHandouts(
    items: List<HandoutEntity>,
    names: Map<String, String>,
    onDelete: (HandoutEntity) -> Unit,
    onOpen: (HandoutEntity) -> Unit,
) {
    val fa = LocalStrings.current.isFa
    if (items.isEmpty()) {
        EmptyView(if (fa) "هنوز چیزی ساخته نشده است." else "Nothing has been made yet.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items) { h ->
            Card(
                onClick = { onOpen(h) },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BookName(names[h.docUri] ?: h.docName, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            if (fa) "صفحات ${(h.fromPage + 1).localize("fa")}–${(h.toPage + 1).localize("fa")}" else "Pages ${h.fromPage + 1}–${h.toPage + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = { onDelete(h) }) {
                        Icon(Icons.Default.Delete, contentDescription = LocalStrings.current.delete, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Reading progress as a ring with the percentage in the middle (fills with a short animation). */
@Composable
private fun ProgressRing(progress: Float, percent: Int, modifier: Modifier = Modifier, diameter: androidx.compose.ui.unit.Dp = 66.dp) {
    val anim by androidx.compose.animation.core.animateFloatAsState(
        targetValue = progress,
        animationSpec = androidx.compose.animation.core.tween(900),
        label = "progress_ring",
    )
    val ink = androidx.compose.material3.LocalContentColor.current
    val track = ink.copy(alpha = 0.14f)
    val color = MaterialTheme.colorScheme.primary
    val lang = if (LocalStrings.current.isFa) "fa" else "en"
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val sw = (diameter.toPx() * 0.105f)
            val topLeft = androidx.compose.ui.geometry.Offset(sw / 2, sw / 2)
            val arc = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            drawArc(track, 0f, 360f, false, topLeft, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
            drawArc(
                color, -90f, 360f * anim, false, topLeft, arc,
                style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
        }
        Text(
            NumberFormatter.formatPercent(percent, lang),
            style = (if (diameter < 56.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge).copy(fontWeight = FontWeight.ExtraBold),
            color = ink,
        )
    }
}

/**
 * 2-Column Grid item for the Bookshelf view
 */
@OptIn(ExperimentalMaterial3Api::class)
/** One book as a slim horizontal strip: the whole title is readable and the list stays short. */
@Composable
private fun BookStrip(
    d: DocumentEntity,
    onOpen: (DocumentEntity) -> Unit,
    onToggleFavorite: (DocumentEntity) -> Unit,
    onRemove: (DocumentEntity) -> Unit,
) {
    val progress = if (d.pageCount > 0) ((d.lastPage + 1f) / d.pageCount).coerceIn(0f, 1f) else 0f
    val percent = (progress * 100).toInt()
    val str = LocalStrings.current
    val appLang = if (str.isFa) "fa" else LocalAppLanguage.current
    Card(
        onClick = { onOpen(d) },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Thumb(d.uri, Modifier.width(40.dp).height(56.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BookName(d.name, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                Text(
                    str.pageOf(d.lastPage + 1, d.pageCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ProgressRing(progress = progress, percent = percent, diameter = 46.dp)
            IconButton(onClick = { onToggleFavorite(d) }, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (d.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = null,
                    tint = if (d.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = { onRemove(d) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Delete, contentDescription = LocalStrings.current.delete, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
private fun BookshelfItem(
    d: DocumentEntity,
    onOpen: (DocumentEntity) -> Unit,
    onToggleFavorite: (DocumentEntity) -> Unit,
    onRemove: (DocumentEntity) -> Unit,
) {
    val progress = if (d.pageCount > 0) ((d.lastPage + 1f) / d.pageCount).coerceIn(0f, 1f) else 0f
    val percent = (progress * 100).toInt()

    Card(
        onClick = { onOpen(d) },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Thumb(
                    d.uri,
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.68f)
                        .clip(RoundedCornerShape(12.dp)),
                )
                IconButton(
                    onClick = { onToggleFavorite(d) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(32.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), CircleShape),
                ) {
                    Icon(
                        if (d.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = null,
                        tint = if (d.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = { onRemove(d) }, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).size(32.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f), CircleShape)) {
                    Icon(Icons.Default.Delete, contentDescription = LocalStrings.current.delete, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }

            BookName(d.name, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val appLang = LocalAppLanguage.current
                val str = LocalStrings.current
                Text(
                    NumberFormatter.formatPercent(percent, appLang),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    str.pagesFmt(d.pageCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(50)),
            )
        }
    }
}


@Composable
private fun CollapsibleHandouts(
    handouts: List<HandoutEntity>,
    onDeleteHandout: (HandoutEntity) -> Unit,
    onOpenHandout: (HandoutEntity) -> Unit,
    tintSurface: Boolean = false,
) {
    if (handouts.isEmpty()) return
    val fa = LocalStrings.current.isFa
    val summaries = handouts.filter { it.kind != "translation" }
    val translations = handouts.filter { it.kind == "translation" }
    // 0 = both closed, 1 = handouts open, 2 = translations open. The two headers sit side by side to save height.
    var openGroup by remember { mutableIntStateOf(0) }
    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (tintSurface) Modifier.padding(horizontal = 4.dp, vertical = 4.dp) else Modifier
            )
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (summaries.isNotEmpty()) {
                HandoutHeader(
                    label = if (fa) "جزوه‌ها" else "Handouts",
                    count = summaries.size,
                    open = openGroup == 1,
                    onClick = { openGroup = if (openGroup == 1) 0 else 1 },
                    modifier = Modifier.weight(1f),
                )
            }
            if (translations.isNotEmpty()) {
                HandoutHeader(
                    label = if (fa) "ترجمه‌ها" else "Translations",
                    count = translations.size,
                    open = openGroup == 2,
                    onClick = { openGroup = if (openGroup == 2) 0 else 2 },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val shown = when (openGroup) { 1 -> summaries; 2 -> translations; else -> emptyList() }
        AnimatedVisibility(visible = shown.isNotEmpty()) {
            HandoutList(
                items = shown,
                fallbackTitle = { h ->
                    if (fa) {
                        if (h.kind == "translation") "ترجمه از صفحه ${(h.fromPage + 1).localize("fa")} تا ${(h.toPage + 1).localize("fa")}"
                        else "جزوه · صفحات ${(h.fromPage + 1).localize("fa")} تا ${(h.toPage + 1).localize("fa")}"
                    } else {
                        if (h.kind == "translation") "Translation · pages ${h.fromPage + 1}–${h.toPage + 1}"
                        else "Handout · pages ${h.fromPage + 1}–${h.toPage + 1}"
                    }
                },
                onDeleteHandout = onDeleteHandout,
                onOpenHandout = onOpenHandout,
            )
        }
    }
}

@Composable
private fun HandoutHeader(label: String, count: Int, open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val fa = LocalStrings.current.isFa
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (open) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
    ) {
        Text(
            text = "$label " + if (open) "▲" else "▼",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun HandoutList(
    items: List<HandoutEntity>,
    fallbackTitle: (HandoutEntity) -> String,
    onDeleteHandout: (HandoutEntity) -> Unit,
    onOpenHandout: (HandoutEntity) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { h ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable { onOpenHandout(h) },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // Only the page range stands on top (no book name: the list is already under that book).
                        Text(
                            if (LocalStrings.current.isFa) "صفحات ${(h.fromPage + 1).localize("fa")}–${(h.toPage + 1).localize("fa")}" else "Pages ${h.fromPage + 1}–${h.toPage + 1}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            relativeTime(h.createdAt, System.currentTimeMillis(), if (LocalStrings.current.isFa) "fa" else LocalAppLanguage.current),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onDeleteHandout(h) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = LocalStrings.current.delete,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocRow(
    d: DocumentEntity,
    onOpen: (DocumentEntity) -> Unit,
    onToggleFavorite: (DocumentEntity) -> Unit,
    onRemove: (DocumentEntity) -> Unit,
    handouts: List<HandoutEntity> = emptyList(),
    onDeleteHandout: (HandoutEntity) -> Unit = {},
    onOpenHandout: (HandoutEntity) -> Unit = {},
) {
    val whenText = relativeTime(d.lastOpened, System.currentTimeMillis(), if (LocalStrings.current.isFa) "fa" else LocalAppLanguage.current)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(d) }
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumb(d.uri, Modifier.width(52.dp).height(74.dp).clip(RoundedCornerShape(10.dp)))

                Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BookName(d.name, MaterialTheme.typography.titleMedium)
                    Text(
                        LocalStrings.current.let { s -> if (s.isFa) "${d.pageCount.localize("fa")} صفحه  ·  $whenText" else "${d.pageCount} pages  ·  $whenText" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (d.pageCount > 0) {
                        LinearProgressIndicator(
                            progress = { ((d.lastPage + 1f) / d.pageCount).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(50)),
                        )
                    }
                }

                Row {
                    IconButton(onClick = { onToggleFavorite(d) }) {
                        Icon(
                            if (d.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = stringResource(R.string.favorite),
                            tint = if (d.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRemove(d) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.remove_from_list),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            CollapsibleHandouts(
                handouts = handouts,
                onDeleteHandout = onDeleteHandout,
                onOpenHandout = onOpenHandout,
            )
        }
    }
}

/**
 * Tab 2: Profile / Me Tab
 */
@Composable
private fun ProfileTabContent(
    docs: List<DocumentEntity>,
    pomodoro: PomodoroManager,
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as ReaderApp).container }
    val totalPages = docs.sumOf { it.pageCount }
    val readPages = docs.sumOf { it.lastPage + 1 }
    val favCount = docs.count { it.favorite }
    val settings = container.settings.state.value

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        // User Reading Stats Card
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (LocalStrings.current.isFa) "آمار و وضعیت مطالعه" else "Reading stats",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                    ) {
                        StatItem(if (LocalStrings.current.isFa) "کتاب‌ها" else "Books", if (LocalStrings.current.isFa) docs.size.localize("fa") else docs.size.toString())
                        StatItem(if (LocalStrings.current.isFa) "صفحات خوانده" else "Pages read", if (LocalStrings.current.isFa) readPages.localize("fa") else readPages.toString())
                        StatItem(if (LocalStrings.current.isFa) "موردعلاقه‌ها" else "Favorites", if (LocalStrings.current.isFa) favCount.localize("fa") else favCount.toString())
                    }
                }
            }
        }

        item { PomodoroSettingsCard(manager = pomodoro, isFa = LocalStrings.current.isFa) }
    }
}

@Composable
private fun StatItem(title: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun Thumb(uri: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(initialValue = null, uri) { value = Thumbnails.load(context, uri) }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text("PDF", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
