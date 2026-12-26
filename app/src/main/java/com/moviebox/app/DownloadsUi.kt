package com.moviebox.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import android.widget.Toast
import java.io.File

private val DlCard = Color(0xFF17171B)
private val DlBorder = Color(0xFF2C2C33)

@Composable
private fun StorageCard(storage: FrameStorage) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(DlCard).border(1.dp, DlBorder, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) {
        val capacity = storage.capacityBytes.coerceAtLeast(1L)
        val usedBytes = (capacity - storage.freeBytes).coerceIn(0L, capacity)
        val otherBytes = (usedBytes - storage.frameBytes).coerceAtLeast(0L)
        val usedPct = (usedBytes * 100 / capacity).toInt()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("فضای دانلودهای فریم", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.weight(1f))
            Text("٪${faDigits(usedPct)} پر", color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
        }
        Text(
            "حافظه گوشی: ${faSize(usedBytes)} از ${faSize(capacity)} پر است" +
                " • آزاد: ${faSize(storage.freeBytes)}",
            color = Silver, fontFamily = Vazir, fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp))
        Text(
            "سهم فریم: ${faSize(storage.frameBytes)}",
            color = Silver, fontFamily = Vazir, fontSize = 13.sp,
            modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(13.dp))
        // نوار زنده پر بودن حافظه: بخش‌های فریم + بقیه گوشی + فضای آزاد
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(13.dp)
                .clip(RoundedCornerShape(50)).background(Color(0xFF34343A)),
        ) {
            val capF = capacity.toFloat()
            fun segW(bytes: Long) =
                maxWidth * (bytes / capF).coerceIn(0f, 1f)
            Row(Modifier.fillMaxSize()) {
                val videoW = segW(storage.videoBytes)
                if (videoW > 0.dp)
                    Box(Modifier.width(videoW).fillMaxHeight().background(Red))
                val subW = segW(storage.subtitleBytes)
                if (subW > 0.dp)
                    Box(Modifier.width(subW).fillMaxHeight()
                        .background(Color(0xFF55B7F5)))
                val cacheW = segW(storage.cacheBytes)
                if (cacheW > 0.dp)
                    Box(Modifier.width(cacheW).fillMaxHeight()
                        .background(Color(0xFFFFC46B)))
                val otherW = segW(otherBytes)
                if (otherW > 0.dp)
                    Box(Modifier.width(otherW).fillMaxHeight()
                        .background(Color(0xFF8E8E99)))
                // باقی نوار = فضای آزاد گوشی
            }
        }
        Spacer(Modifier.height(11.dp))
        val legend = listOf(
            Triple("فیلم و سریال", storage.videoBytes, Red),
            Triple("زیرنویس", storage.subtitleBytes, Color(0xFF55B7F5)),
            Triple("کش", storage.cacheBytes, Color(0xFFFFC46B)),
            Triple("بقیه گوشی", otherBytes, Color(0xFF8E8E99)),
            Triple("آزاد", storage.freeBytes, Color(0xFF34343A)),
        )
        legend.chunked(3).forEach { rowItems ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                rowItems.forEach { (label, bytes, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).clip(CircleShape)
                            .background(color)
                            .border(1.dp, DlBorder, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text("$label ${faSize(bytes)}", color = Silver,
                            fontFamily = Vazir, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadToggleRow(label: String, checked: Boolean,
                              onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(DlCard).border(1.dp, DlBorder, RoundedCornerShape(18.dp))
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 16.sp,
            modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Red,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF3A3A40),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

private fun downloadRowTitle(e: DownloadEntry): String =
    if (e.isTv && e.episode > 0)
        "قسمت ${faDigits(e.episode)} • ${e.movieTitle.ifBlank { e.title }}"
    else e.title

private fun downloadStatusText(ctx: android.content.Context,
                               e: DownloadEntry): String {
    val pct = (e.progress * 100).toInt().coerceIn(0, 100)
    return when (e.effectiveStatus) {
        DownloadStatus.DOWNLOADING -> buildString {
            append("در حال دانلود • ${faDigits(pct)}٪")
            if (e.speedBytesPerSec > 0)
                append(" • ${faSize(e.speedBytesPerSec)} بر ثانیه")
            if (e.totalBytes > 0)
                append(" • ${faSize(e.downloadedBytes)} از ${faSize(e.totalBytes)}")
            if (e.error.isNotBlank()) append(" • ${e.error}")
        }
        DownloadStatus.QUEUED -> {
            val pos = FrameDownloads.queuePosition(ctx, e.id)
            if (pos <= 1) "در صف • دانلود بعدی"
            else "در صف • جایگاه ${faDigits(pos)}"
        }
        DownloadStatus.PAUSED -> buildString {
            append("متوقف • ${faDigits(pct)}٪")
            if (e.error.isNotBlank()) append(" • ${e.error}")
        }
        DownloadStatus.FAILED ->
            "ناموفق" + if (e.error.isNotBlank()) " • ${e.error}" else ""
        else -> buildString {
            append("کامل شد")
            append(when (e.subtitleState) {
                "attached" -> " • زیرنویس فارسی دارد"
                "hardsub" -> " • زیرنویس چسبیده دارد"
                "none" -> " • زیرنویس فارسی پیدا نشد"
                else -> ""
            })
            val size = if (e.filePath.isNotBlank())
                runCatching { File(e.filePath).length() }.getOrDefault(0L)
            else e.totalBytes
            if (size > 0) append(" • ${faSize(size)}")
        }
    }
}

@Composable
private fun DownloadQueueRow(e: DownloadEntry, onPlay: () -> Unit,
                             onOpen: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val status = e.effectiveStatus
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(DlCard).border(1.dp, DlBorder, RoundedCornerShape(20.dp))
            .clickable {
                when {
                    status == DownloadStatus.COMPLETED &&
                        e.filePath.isNotBlank() && File(e.filePath).exists() -> onPlay()
                    e.movieId.isNotBlank() -> onOpen()
                }
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(e.poster,
            Modifier.width(64.dp).height(82.dp).clip(RoundedCornerShape(13.dp)),
            e.title.take(1))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(downloadRowTitle(e), color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(
                if (e.season > 0) "فصل ${faDigits(e.season)}" else "",
                e.quality, e.encode,
            ).filter { it.isNotBlank() }.joinToString(" • "),
                color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(downloadStatusText(ctx, e),
                color = if (status == DownloadStatus.COMPLETED)
                    Color(0xFF5FE08A) else Silver,
                fontFamily = Vazir, fontSize = 12.sp, lineHeight = 19.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status == DownloadStatus.DOWNLOADING ||
                status == DownloadStatus.QUEUED ||
                status == DownloadStatus.PAUSED) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { e.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                        .clip(RoundedCornerShape(50)),
                    color = Red, trackColor = Color(0xFF34343A),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(Color(0xFF26262C))
                    .border(1.dp, DlBorder, CircleShape)
                    .clickable {
                        when (status) {
                            DownloadStatus.DOWNLOADING,
                            DownloadStatus.QUEUED ->
                                FrameDownloads.pause(ctx, e.id)
                            DownloadStatus.PAUSED,
                            DownloadStatus.FAILED ->
                                FrameDownloads.resume(ctx, e.id)
                            else -> onPlay()
                        }
                        onChanged()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    when (status) {
                        DownloadStatus.DOWNLOADING -> Icons.Filled.Pause
                        DownloadStatus.QUEUED -> Icons.Filled.Schedule
                        DownloadStatus.PAUSED -> Icons.Filled.PlayArrow
                        DownloadStatus.FAILED -> Icons.Filled.Refresh
                        else -> Icons.Filled.Check
                    },
                    contentDescription = when (status) {
                        DownloadStatus.DOWNLOADING -> "توقف"
                        DownloadStatus.QUEUED -> "توقف صف"
                        DownloadStatus.PAUSED -> "ادامه"
                        DownloadStatus.FAILED -> "تلاش دوباره"
                        else -> "پخش"
                    },
                    tint = when (status) {
                        DownloadStatus.COMPLETED -> Color(0xFF5FE08A)
                        DownloadStatus.DOWNLOADING -> Red
                        else -> Color.White
                    },
                    modifier = Modifier.size(25.dp),
                )
            }
            IconButton(onClick = {
                FrameDownloads.delete(ctx, e)
                onChanged()
            }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Delete, "حذف دانلود", tint = Silver,
                    modifier = Modifier.size(19.dp))
            }
        }
    }
}


/** نوار اشتراک عمومی لیست: فقط با اقدام کاربر منتشر می‌شود و لغو دارد. */
@Composable
private fun ShareListBar(kind: String, listTitle: String, itemCount: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var shareState by remember(kind) { mutableStateOf(SharedLists.state(ctx, kind)) }
    var busy by remember { mutableStateOf(false) }
    var confirmPublish by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }

    fun sendLink(url: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "$listTitle من در فریم:\n$url")
        }
        runCatching { ctx.startActivity(Intent.createChooser(send, "اشتراک‌گذاری لیست")) }
    }
    fun publish(sendAfter: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val owner = if (Account.isLoggedIn(ctx)) Account.username(ctx) else ""
                val published = withContext(Dispatchers.IO) {
                    SharedLists.publish(ctx, kind, owner)
                }
                shareState = published
                Toast.makeText(ctx, "لینک $listTitle آماده است", Toast.LENGTH_SHORT).show()
                if (sendAfter) sendLink(published.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "اشتراک‌گذاری انجام نشد",
                    Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
    fun revoke() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { SharedLists.revoke(ctx, kind) }
                shareState = null
                Toast.makeText(ctx, "اشتراک $listTitle لغو شد و لینک دیگر کار نمی‌کند",
                    Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "لغو اشتراک انجام نشد",
                    Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    if (confirmPublish) {
        AlertDialog(
            onDismissRequest = { confirmPublish = false },
            title = { Text("اشتراک‌گذاری $listTitle", fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Text(
                "هر کسی لینک را داشته باشد می‌تواند این لیست را در سایت فریم ببیند. " +
                    "هر وقت خواستی می‌توانی اشتراک را لغو کنی تا لینک از کار بیفتد.",
                fontFamily = Vazir, lineHeight = 24.sp) },
            confirmButton = {
                TextButton(onClick = { confirmPublish = false; publish(true) }) {
                    Text("منتشر کن و بفرست", fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, color = Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPublish = false }) {
                    Text("بی‌خیال", fontFamily = Vazir)
                }
            },
        )
    }
    if (confirmRevoke) {
        AlertDialog(
            onDismissRequest = { confirmRevoke = false },
            title = { Text("لغو اشتراک $listTitle", fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Text("لیست از سایت حذف می‌شود و لینک قبلی دیگر باز نمی‌شود.",
                fontFamily = Vazir, lineHeight = 24.sp) },
            confirmButton = {
                TextButton(onClick = { confirmRevoke = false; revoke() }) {
                    Text("لغو کن", fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, color = Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = false }) {
                    Text("بی‌خیال", fontFamily = Vazir)
                }
            },
        )
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp)).background(DlCard)
            .border(1.dp, DlBorder, RoundedCornerShape(18.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.IosShare, null, tint = Red, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (shareState == null) "اشتراک‌گذاری $listTitle"
                     else "لینک اشتراک $listTitle فعال است",
                    color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(if (shareState == null)
                         "با لینک سایت فریم برای دیگران بفرست"
                     else "هر کسی لینک را داشته باشد لیست را می‌بیند",
                    color = Silver, fontFamily = Vazir, fontSize = 12.sp)
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Red,
                strokeWidth = 2.5.dp)
        }
        Spacer(Modifier.height(10.dp))
        if (shareState == null) {
            Button(
                onClick = { confirmPublish = true },
                enabled = !busy && itemCount > 0,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White),
            ) {
                Text("ساختن لینک و اشتراک‌گذاری", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { shareState?.let { sendLink(it.url) } },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White),
                ) {
                    Text("ارسال لینک", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { publish(false) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(13.dp),
                ) {
                    Text("به‌روزرسانی", fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { confirmRevoke = true },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(13.dp),
                ) {
                    Text("لغو اشتراک", fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}

/** صفحه کتابخانه: دانلود، لیست تماشا، علاقه‌مندی، پیگیری و مشاهده‌ها جدا از هم. */
@Composable
fun DownloadsScreen(playLocal: (DownloadEntry) -> Unit, open: (Movie) -> Unit,
                    resume: (ContinueEntry) -> Unit, requireLogin: () -> Unit,
                    openSmart: (Movie) -> Unit = {}) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var list by remember { mutableStateOf(Library.downloads(ctx)) }
    var continueList by remember { mutableStateOf(Library.continueList(ctx)) }
    var watchlist by remember { mutableStateOf(Library.watchlist(ctx)) }
    var heartFavorites by remember { mutableStateOf(Library.heartFavorites(ctx)) }
    var tracking by remember {
        mutableStateOf(FavNotify.smartRules(ctx).filter { it.anyEnabled })
    }
    var storage by remember { mutableStateOf<FrameStorage?>(null) }
    var wifiOnly by remember { mutableStateOf(Prefs.wifiOnlyDownload(ctx)) }
    var autoDelete by remember {
        mutableStateOf(Prefs.get(ctx, "auto_delete_watched") == "1")
    }
    var refreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTick) {
        var loops = 0
        while (true) {
            list = Library.downloads(ctx)
            continueList = Library.continueList(ctx)
            watchlist = Library.watchlist(ctx)
            heartFavorites = Library.heartFavorites(ctx)
            tracking = FavNotify.smartRules(ctx).filter { it.anyEnabled }
            if (loops % 3 == 0) {
                storage = withContext(Dispatchers.IO) {
                    FrameDownloads.storage(ctx)
                }
            }
            loops++
            delay(1000)
        }
    }

    // کارت فصل کامل برای آخرین سریالِ در حال تماشا/علاقه‌مندی/دانلود
    val candidate = remember(continueList, watchlist, list) {
        val fromContinue = continueList.firstOrNull { it.movie.isTv }
        when {
            fromContinue != null -> fromContinue.movie to
                fromContinue.season.coerceAtLeast(1)
            watchlist.any { it.isTv } ->
                watchlist.first { it.isTv } to 1
            list.any { it.isTv && it.movieId.isNotBlank() } -> {
                val e = list.first { it.isTv && it.movieId.isNotBlank() }
                e.movieSnapshot() to e.season.coerceAtLeast(1)
            }
            else -> null
        }
    }
    var candidateSeason by remember(candidate?.first?.id) {
        mutableIntStateOf(candidate?.second ?: 1)
    }
    var candidateSeasons by remember(candidate?.first?.id) {
        mutableStateOf<List<Int>>(emptyList())
    }
    var candidateEpisodes by remember(candidate?.first?.id, candidateSeason) {
        mutableStateOf<List<Episode>>(emptyList())
    }
    LaunchedEffect(candidate?.first?.id, candidateSeason) {
        val movie = candidate?.first ?: return@LaunchedEffect
        try {
            val (seasons, episodes) = withContext(Dispatchers.IO) {
                if (Api.iranMode || movie.id.startsWith("cc")) {
                    val ss = CCloud.seriesSeasons(movie)
                    ss to CCloud.seriesEpisodes(movie, candidateSeason)
                } else {
                    val key = Prefs.tmdbKey(ctx)
                    val ss = Api.tmdbTvDetail(key, movie).second
                    val eps = Api.tmdbEpisodes(key, movie, candidateSeason)
                        .ifEmpty { CCloud.seriesEpisodes(movie, candidateSeason) }
                    ss to eps
                }
            }
            candidateSeasons = seasons
            candidateEpisodes = episodes
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            candidateEpisodes = emptyList()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF260A0D))
                        .border(1.dp, Red, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    LibraryShelfIcon(Red, Modifier.size(38.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("کتابخانه", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 30.sp)
                }
                Text("FRAME", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Card).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    "لیست دانلود" to Icons.Filled.Download,
                    "لیست تماشا" to Icons.Filled.Bookmark,
                    "علاقه‌مندی‌ها" to Icons.Filled.Favorite,
                    "پیگیری من" to Icons.Filled.Notifications,
                    "مشاهده‌ها" to Icons.Filled.History,
                ).forEachIndexed { i, (label, icon) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                            .background(if (tab == i) Red else Color.Transparent)
                            .clickable { tab = i }
                            .padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(icon, label,
                            tint = if (tab == i) Color.White else Silver,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(3.dp))
                        Text(label,
                            color = if (tab == i) Color.White else Silver,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 10.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        when (tab) {
            0 -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    val currentStorage = storage
                    if (currentStorage == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
                    } else {
                        StorageCard(currentStorage)
                    }
                }
                if (candidate != null) {
                    item {
                        if (candidateSeasons.size > 1) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                candidateSeasons.forEach { s ->
                                    val isSelected = s == candidateSeason
                                    Box(
                                        Modifier.clip(RoundedCornerShape(12.dp))
                                            .background(if (isSelected) Red
                                                else Color(0xFF1F1F1F))
                                            .border(1.dp,
                                                if (isSelected) Red
                                                else Color(0xFF3A3A3A),
                                                RoundedCornerShape(12.dp))
                                            .clickable { candidateSeason = s }
                                            .padding(horizontal = 16.dp,
                                                vertical = 7.dp),
                                    ) {
                                        Text("فصل ${faDigits(s)}",
                                            color = Color.White, fontFamily = Vazir,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        SeasonDownloadCard(candidate.first, candidateSeason,
                            candidateEpisodes)
                    }
                }
                item {
                    Text("صف دانلود", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 20.sp)
                }
                if (list.isEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(DlCard)
                                .border(1.dp, DlBorder, RoundedCornerShape(18.dp))
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(Icons.Filled.CloudDownload, null,
                                tint = Color.DarkGray, modifier = Modifier.size(58.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("هیچ دانلودی یافت نشد", color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 17.sp)
                            Text("از صفحه هر فیلم یا سریال، دانلود یا دانلود فصل را بزن تا اینجا بیاید.",
                                color = Silver, fontFamily = Vazir, fontSize = 13.sp,
                                textAlign = TextAlign.Center, lineHeight = 22.sp)
                        }
                    }
                }
                val sorted = list.sortedWith(
                    compareBy<DownloadEntry> {
                        when (it.effectiveStatus) {
                            DownloadStatus.DOWNLOADING -> 0
                            DownloadStatus.QUEUED -> 1
                            DownloadStatus.PAUSED -> 2
                            DownloadStatus.FAILED -> 3
                            else -> 4
                        }
                    }.thenBy {
                        if (it.effectiveStatus == DownloadStatus.COMPLETED)
                            -it.createdAt else it.createdAt
                    })
                items(sorted, key = { it.id }) { e ->
                    DownloadQueueRow(
                        e = e,
                        onPlay = { playLocal(e) },
                        onOpen = { open(e.movieSnapshot()) },
                        onChanged = { refreshTick++ },
                    )
                }
                item {
                    DownloadToggleRow("فقط با وای‌فای دانلود کن", wifiOnly) { on ->
                        wifiOnly = on
                        Prefs.set(ctx, "wifi_only", if (on) "1" else "0")
                        if (!on) FrameDownloads.kick(ctx, resumeWifiWaiting = true)
                    }
                }
                item {
                    DownloadToggleRow("بعد از تماشا خودکار حذف کن", autoDelete) { on ->
                        autoDelete = on
                        Prefs.set(ctx, "auto_delete_watched", if (on) "1" else "0")
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            1 -> Column(Modifier.fillMaxSize()) {
                if (watchlist.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.Bookmark, "لیست تماشایت خالی است",
                        "روی روبان بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                } else LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(watchlist.distinctBy { it.id + it.isTv },
                        key = { it.id + it.isTv }) { m ->
                        Box {
                            MovieCard(m, Modifier.fillMaxWidth()) { open(m) }
                            IconButton(onClick = {
                                Library.toggleWatchlist(ctx, m)
                                watchlist = Library.watchlist(ctx)
                            }, modifier = Modifier.align(Alignment.TopStart)) {
                                Icon(Icons.Filled.Bookmark,
                                    "حذف از لیست تماشا", tint = Red)
                            }
                        }
                    }
                }
            }
            2 -> Column(Modifier.fillMaxSize()) {
                ShareListBar(SharedLists.KIND_FAVORITES, "لیست علاقه‌مندی‌ها",
                    heartFavorites.size)
                if (heartFavorites.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.Favorite, "هنوز علاقه‌مندی نداری",
                        "روی قلب بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                } else LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(heartFavorites.distinctBy { it.id + it.isTv },
                        key = { it.id + it.isTv }) { m ->
                        Box {
                            MovieCard(m, Modifier.fillMaxWidth()) { open(m) }
                            IconButton(onClick = {
                                Library.toggleHeartFavorite(ctx, m)
                                heartFavorites = Library.heartFavorites(ctx)
                            }, modifier = Modifier.align(Alignment.TopStart)) {
                                Icon(Icons.Filled.Favorite,
                                    "حذف از علاقه‌مندی‌ها", tint = Red)
                            }
                        }
                    }
                }
            }
            3 -> if (tracking.isEmpty()) DownloadsEmptyState(
                    Icons.Filled.Notifications, "هنوز چیزی را پیگیری نمی‌کنی",
                    "روی زنگوله بالای صفحه هر فیلم و سریال بزن تا از قسمت جدید و کیفیت بهترش باخبر شوی و اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(tracking, key = { it.key }) { rule ->
                        Box {
                            MovieCard(rule.movie, Modifier.fillMaxWidth()) {
                                open(rule.movie)
                            }
                            Box(
                                Modifier.align(Alignment.TopStart).padding(4.dp)
                                    .size(34.dp).clip(CircleShape)
                                    .background(Color(0xCC000000))
                                    .clickable { openSmart(rule.movie) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Notifications,
                                    "تنظیمات پیگیری", tint = Red,
                                    modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            else -> Column(Modifier.fillMaxSize()) {
                if (continueList.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.History, "هنوز چیزی تماشا نکردی",
                        "فیلم و سریال‌هایی که ببینی اینجا می‌آیند تا از همان‌جا ادامه بدهی.")
                } else LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                gridItems(continueList.distinctBy { it.movie.id + it.epLabel },
                    key = { it.movie.id + it.epLabel }) { e ->
                    val frac = if (e.durationMs > 0)
                        (e.positionMs.toFloat() / e.durationMs)
                            .coerceIn(0f, 1f) else 0f
                    val watchedFull = frac >= 0.90f
                    Column(Modifier.clickable { resume(e) }) {
                        Box {
                            NetImage(e.movie.poster,
                                Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(10.dp)))
                            Box(
                                Modifier.align(Alignment.TopStart).padding(4.dp)
                                    .size(28.dp).clip(CircleShape)
                                    .background(Color(0xCC000000)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Visibility, null,
                                    tint = if (watchedFull)
                                        Color(0xFF22C55E) else Color(0xFF9E9E9E),
                                    modifier = Modifier.size(17.dp))
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(e.movie.title, color = Color.White,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(listOf(e.epLabel,
                            e.movie.genres.firstOrNull() ?: "",
                            if (e.movie.year > 0) e.movie.year.toString() else "")
                            .filter { it.isNotBlank() }.joinToString(" • "),
                            color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (watchedFull) "کامل دیده‌ای" else "نصفه دیده‌ای",
                            color = if (watchedFull) Color(0xFF22C55E) else Silver,
                            fontFamily = Vazir, fontSize = 12.sp)
                    }
                }
            }
            }
        }
    }
}
