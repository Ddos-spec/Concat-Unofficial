package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * Template tab: search/paste bar, real CapCut categories as chips, 2-column feed of real
 * templates (cover, usage count, clip count/duration, title). Nothing here is hardcoded:
 * categories and cards come from [CapCutFeedClient].
 */
@Composable
internal fun CapCutCleanTemplateFeedScreen(
    categories: List<CapCutFeedCategory>,
    items: List<CapCutFeedItem>,
    selectedTag: String,
    onSelectTag: (String) -> Unit,
    connected: Boolean,
    loading: Boolean,
    errorText: String?,
    hasMore: Boolean,
    searchQuery: String,
    searching: Boolean = false,
    searchActive: Boolean = false,
    onSearchChange: (String) -> Unit,
    onResolveLinkOrSearch: (String) -> Unit,
    onConnect: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenAutoCut: () -> Unit,
    onTemplateFromVideo: () -> Unit = {},
    onSelectItem: (CapCutFeedItem) -> Unit,
    onNavigateTab: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(LightBg)) {
        // 1. Search / paste-link bar + AutoCut
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LightCardGray)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text("Cari CapCut", color = MutedGray, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onResolveLinkOrSearch(searchQuery) }),
                        textStyle = TextStyle(color = InkBlack, fontSize = 15.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clickable { onSearchChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("×", color = MutedGray, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Box(
                    Modifier
                        .size(width = 50.dp, height = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .clickable { onResolveLinkOrSearch(searchQuery) },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(20.dp)) {
                        val w = size.width
                        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
                        drawCircle(InkBlack, radius = w * 0.34f, center = Offset(w * 0.42f, w * 0.42f), style = stroke)
                        drawLine(InkBlack, Offset(w * 0.68f, w * 0.68f), Offset(w * 0.92f, w * 0.92f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                    }
                }
            }
            Column(Modifier.clickable { onTemplateFromVideo() }, horizontalAlignment = Alignment.CenterHorizontally) {
                CapCutIcons.TemplateCardsNav(size = 22.dp, color = InkBlack)
                Text("Dari videoku", color = InkBlack, fontSize = 10.sp)
            }
            Column(Modifier.clickable { onOpenAutoCut() }, horizontalAlignment = Alignment.CenterHorizontally) {
                CapCutIcons.AutoCut(size = 22.dp, color = InkBlack)
                Text("AutoCut", color = InkBlack, fontSize = 10.sp)
            }
        }

        if (!connected && !searchActive) {
            ConnectPanel(loading = loading || searching, errorText = errorText, onConnect = onConnect, modifier = Modifier.weight(1f))
        } else {
            if (!searchActive) {
                // 2. Real category chips
                var menuOpen by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (cat in categories) {
                        val active = selectedTag == cat.tagId
                        Box(
                            Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(LightBg)
                                .border(
                                    width = if (active) 1.5.dp else 1.dp,
                                    color = if (active) InkBlack else Color(0xFFE0E0E4),
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectTag(cat.tagId) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                cat.label,
                                color = if (active) InkBlack else Color(0xFF66676E),
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                    Box {
                        Box(
                            Modifier.height(36.dp).padding(horizontal = 6.dp).clickable { menuOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.size(18.dp)) {
                                val w = size.width
                                val st = Stroke(width = w * 0.12f, cap = StrokeCap.Round)
                                drawLine(InkBlack, Offset(w * 0.18f, w * 0.36f), Offset(w * 0.5f, w * 0.68f), strokeWidth = st.width, cap = StrokeCap.Round)
                                drawLine(InkBlack, Offset(w * 0.5f, w * 0.68f), Offset(w * 0.82f, w * 0.36f), strokeWidth = st.width, cap = StrokeCap.Round)
                            }
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            for (cat in categories) {
                                DropdownMenuItem(text = { Text(cat.label) }, onClick = { menuOpen = false; onSelectTag(cat.tagId) })
                            }
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (searching) "Mencari \"$searchQuery\"..."
                        else "Ditemukan ${items.size} template untuk \"$searchQuery\"",
                        color = MutedGray,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Reset",
                        color = InkBlack,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onSearchChange("") }.padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))

            // 3. Feed grid with infinite scroll
            val gridState = rememberLazyGridState()
            val nearEnd by remember(items.size) {
                derivedStateOf {
                    val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    items.isNotEmpty() && last >= items.size - 5
                }
            }
            LaunchedEffect(nearEnd, items.size, selectedTag, hasMore, loading, errorText, searchActive) {
                if (!searchActive && nearEnd && hasMore && !loading && errorText == null) onLoadMore()
            }
            LaunchedEffect(selectedTag, searchActive) { runCatching { gridState.scrollToItem(0) } }

            if (searchActive && !searching && !loading && items.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Template \"$searchQuery\" tidak ditemukan.",
                            color = InkBlack,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Coba kata kunci lain (mis. slowmo, birthday, meme, lyrics) atau tempel tautan CapCut, lalu tekan Cari.",
                            color = MutedGray,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(items, key = { it.id }) { item -> FeedCard(item, onClick = { onSelectItem(item) }) }
                    if (loading || searching) {
                        item(span = { GridItemSpan(2) }) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp), color = InkBlack, strokeWidth = 2.dp)
                            }
                        }
                    }
                    if (!searchActive && errorText != null && !loading) {
                        item(span = { GridItemSpan(2) }) {
                            Box(Modifier.fillMaxWidth().padding(16.dp).clickable { onLoadMore() }, contentAlignment = Alignment.Center) {
                                Text("$errorText Ketuk untuk coba lagi.", color = MutedGray, fontSize = 12.sp, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }

        // 4. Bottom navigation
        CapCutLightBottomBar(activeTab = "Template", onSelectTab = onNavigateTab)
    }
}

@Composable
private fun ConnectPanel(loading: Boolean, errorText: String?, onConnect: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(32.dp), color = InkBlack, strokeWidth = 3.dp)
            Spacer(Modifier.height(16.dp))
            Text("Menghubungkan ke CapCut...", color = InkBlack, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        } else {
            Text("Template CapCut", color = InkBlack, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Hubungkan untuk menampilkan seluruh katalog template CapCut langsung di sini.",
                color = MutedGray,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            if (errorText != null) {
                Spacer(Modifier.height(10.dp))
                Text(errorText, color = Color(0xFFD64545), fontSize = 12.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(InkBlack)
                    .clickable { onConnect() }
                    .padding(horizontal = 22.dp, vertical = 13.dp),
            ) {
                Text(
                    if (errorText != null) "Coba lagi" else "Hubungkan dengan CapCut",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun FeedCard(item: CapCutFeedItem, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF23252C)),
        ) {
            AsyncImage(
                model = item.coverUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0x00000000), Color(0x00000000), Color(0x99000000)))),
            )
            Row(
                Modifier.align(Alignment.BottomStart).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CapCutIcons.ScissorsNav(size = 12.dp, color = Color.White)
                Text(formatCount(item.useCount), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (item.title.isNotBlank()) {
            Text(
                item.title,
                color = InkBlack,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
