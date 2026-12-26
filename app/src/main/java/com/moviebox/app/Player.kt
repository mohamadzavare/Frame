package com.moviebox.app

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.util.Rational
import android.util.TypedValue
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun fmtTime(ms: Long): String {
    if (ms <= 0) return "00:00"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

private data class SrtCue(val startMs: Long, val endMs: Long, val text: String)

private fun parseSrt(file: File): List<SrtCue> = runCatching {
    val bytes = file.readBytes()
    val text = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }.getOrElse { String(bytes, Charset.forName("windows-1256")) }
    fun stamp(v: String): Long {
        val parts = v.trim().replace(',', '.').split(':', '.')
        if (parts.size < 4) return 0L
        return ((parts[0].toLongOrNull() ?: 0) * 3600 +
            (parts[1].toLongOrNull() ?: 0) * 60 +
            (parts[2].toLongOrNull() ?: 0)) * 1000 +
            (parts[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0)
    }
    text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n\\s*\n"))
        .mapNotNull { block ->
            val lines = block.lines().map { it.trim() }.filter { it.isNotBlank() }
            val timing = lines.firstOrNull { it.contains("-->") } ?: return@mapNotNull null
            val range = timing.split("-->")
            if (range.size != 2) return@mapNotNull null
            val cue = lines.dropWhile { !it.contains("-->") }.drop(1)
                .joinToString("\n").replace(Regex("<[^>]+>"), "").trim()
            if (cue.isBlank()) null else SrtCue(stamp(range[0]), stamp(range[1]), cue)
        }
}.getOrDefault(emptyList())

private fun qualityRank(q: String): Int = when {
    q.contains("2160") || q.contains("4K", true) -> 7
    q.contains("1440") -> 6
    q.contains("1080") -> 5
    q.contains("720") -> 4
    q.contains("576") -> 3
    q.contains("480") -> 2
    q.contains("360") -> 1
    else -> 0
}

private fun sourceKey(s: Source?) = s?.url?.ifBlank { s.magnet } ?: ""

enum class Sheet { NONE, QUALITY, SUBTITLE, AUDIO, SPEED }

/**
 * پلیر داخلی فریم نسخه ۲٫۹ — کنترل‌های سفارشی تمام‌صفحه به سبک نتفلیکس/MX:
 * اسکریم گرادیانی، نوار پخش LTR با بافر، ژست روشنایی/صدا، دابل‌تپ جلو/عقب،
 * انتخاب کیفیت/زیرنویس/صدا/سرعت، نسبت تصویر، قفل، PiP و قسمت بعدی.
 * بافرینگ: بافر بزرگ (۳۰ تا ۱۲۰ ثانیه)، تلاش مجدد با عقب‌نشینی نمایی و
 * سقوط خودکار به منبع/کیفیت پایین‌تر اگر پخش بیش از ۱۵ ثانیه گیر کند.
 */
@Composable
fun PlayerScreen(req: PlayReq, onBack: () -> Unit, onEnded: () -> Unit) {
    // قسمت بعدی با req تازه در همان جای ترکیب می‌آید؛ بدون key وضعیت قسمت قبلی
    // (منبع، فایل، زیرنویس، موقعیت) می‌ماند و همان قسمت قبلی ادامه پیدا می‌کرد
    key(req) { PlayerScreenContent(req, onBack, onEnded) }
}

@Composable
private fun PlayerScreenContent(req: PlayReq, onBack: () -> Unit, onEnded: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember { ctx.findActivity() }
    val scope = rememberCoroutineScope()

    val allSources = remember(req) {
        Api.cleanSources(req.sources + listOfNotNull(req.source))
    }
    var currentSource by remember { mutableStateOf(req.source) }
    var resumePos by remember { mutableLongStateOf(req.startPositionMs) }
    var file by remember { mutableStateOf<File?>(req.localFile) }
    var ready by remember { mutableStateOf(
        (req.localFile?.exists() == true) || req.source?.isDirect == true) }
    var failed by remember { mutableStateOf<String?>(when {
        req.localFile != null && !req.localFile.exists() ->
            "فایل دانلودشده روی گوشی پیدا نشد؛ شاید حذف شده باشد."
        req.localFile == null && req.source == null -> "منبعی برای پخش نیست."
        else -> null
    }) }
    var status by remember { mutableStateOf("در حال وصل شدن به تورنت…") }
    var attempt by remember { mutableIntStateOf(0) }
    var torrentAttempt by remember { mutableIntStateOf(0) }
    var errorRetries by remember { mutableIntStateOf(0) }
    var playbackErrorAt by remember { mutableLongStateOf(0L) }
    val triedSources = remember { mutableStateListOf<String>() }

    var playerRef by remember { mutableStateOf<ExoPlayer?>(null) }
    var exited by remember { mutableStateOf(false) }
    var endedHandled by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) } // هر تعامل، تایمر مخفی‌شدن را از نو شروع می‌کند
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(req.startPositionMs) }
    var duration by remember { mutableLongStateOf(0L) }
    var bufferedPos by remember { mutableLongStateOf(0L) }
    var bufferSpeed by remember { mutableLongStateOf(0L) } // بایت بر ثانیه تقریبی
    var scrubPos by remember { mutableStateOf<Long?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var aspectIdx by remember { mutableIntStateOf(
        (Prefs.get(ctx, "sub_aspect").toIntOrNull() ?: 0).coerceIn(0, 2)) }
    // ۰ اصلی، ۱ تمام‌صفحه، ۲ کشیده
    var subStyle by remember { mutableStateOf(loadSubtitleStyle(ctx)) }
    // تأخیر زنده زیرنویس/صدا؛ با عوض شدن منبع پلیر تازه ساخته می‌شود و
    // پردازشگر صدا هم تازه است تا وضعیت بافر قبلی روی منبع تازه ننشیند.
    val subtitleDelayHolder = remember(sourceKey(currentSource), file?.absolutePath, attempt) {
        SubtitleDelayHolder(subStyle.subtitleDelayMs)
    }
    val audioDelayProcessor = remember(sourceKey(currentSource), file?.absolutePath, attempt) {
        AudioDelayProcessor(subStyle.audioDelayMs)
    }
    LaunchedEffect(subStyle.subtitleDelayMs, subStyle.audioDelayMs) {
        subtitleDelayHolder.delayMs = subStyle.subtitleDelayMs
        audioDelayProcessor.targetDelayMs = subStyle.audioDelayMs
    }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var subtitlesOffByUser by remember { mutableStateOf(false) }
    // راست؟، ثانیه، زمان نمایش — زمان باعث می‌شود هر دابل‌تپ یک رویداد تازه باشد
    // و تایمر محو شدن همیشه از نو شروع شود (قبلاً مقدار تکراری تایمر را راه نمی‌انداخت)
    var seekFlash by remember { mutableStateOf<Triple<Boolean, Int, Long>?>(null) }
    var gestureHint by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // روشنایی؟، مقدار
    var pipMode by remember { mutableStateOf(false) }
    var stallNote by remember { mutableStateOf<String?>(null) }
    // زیرنویس: متن cue فعلی برای رندر دستی تضمینی روی صفحه
    var cueText by remember { mutableStateOf("") }
    var externalSub by remember { mutableStateOf<File?>(req.subtitle) }
    var externalSubLang by remember { mutableStateOf("fa") }
    var externalSubId by remember { mutableStateOf("") }
    var secondarySub by remember { mutableStateOf<File?>(null) }
    var secondarySubId by remember { mutableStateOf("") }
    var secondaryLabel by remember { mutableStateOf("") }
    var secondaryCues by remember { mutableStateOf<List<SrtCue>>(emptyList()) }
    var secondaryCueText by remember { mutableStateOf("") }
    var secondaryVisible by remember { mutableStateOf(false) }
    var smartSubs by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var smartLoading by remember { mutableStateOf(false) }
    var smartLoaded by remember { mutableStateOf(false) }
    var smartError by remember { mutableStateOf("") }
    var manualSubs by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var manualLoading by remember { mutableStateOf(false) }
    var manualError by remember { mutableStateOf("") }
    var osMsg by remember { mutableStateOf<String?>(null) }
    var downloadingKey by remember { mutableStateOf<String?>(null) }

    // آمار تورنت
    var tProgress by remember { mutableFloatStateOf(0f) }
    var tRate by remember { mutableLongStateOf(0L) }
    var tPeers by remember { mutableIntStateOf(0) }
    var tSeeds by remember { mutableIntStateOf(0) }

    fun savePosition() {
        val pl = playerRef ?: return
        val src = currentSource ?: return
        runCatching {
            Library.saveContinue(ctx, ContinueEntry(
                req.movie, req.epLabel, src.magnet.ifBlank { src.url }, src.name,
                pl.currentPosition, pl.duration.coerceAtLeast(0), req.season, req.episode))
        }
    }

    fun exit() {
        if (exited) return
        exited = true
        savePosition()
        runCatching { playerRef?.stop(); playerRef?.release() }
        playerRef = null
        currentSource?.let { src ->
            val downloading = Library.downloads(ctx).filter { !it.done }.map { it.magnet }.toSet()
            TorrentStream.stopUnlessDownloading(src.magnet, downloading)
        }
        onBack()
    }

    /** پایان/قسمت بعدی فقط یک بار؛ پایان طبیعی و دکمه «قسمت بعدی» با هم دو بار نمی‌روند. */
    fun handleEnded() {
        if (endedHandled || exited) return
        endedHandled = true
        savePosition()
        onEnded()
    }
    BackHandler {
        when {
            sheet != Sheet.NONE -> sheet = Sheet.NONE
            locked -> { locked = false; controlsVisible = true }
            else -> exit()
        }
    }

    fun switchSource(src: Source, atPos: Long) {
        triedSources += sourceKey(currentSource)
        resumePos = atPos
        position = atPos
        currentSource = src
        errorRetries = 0
        failed = null
        stallNote = null
        cueText = ""
        scrubPos = null
        file = null
        ready = src.isDirect
        buffering = true
        attempt++
        if (!src.isDirect) torrentAttempt++
    }

    /** منبع مستقیم با کیفیت پایین‌تر (یا هر منبع امتحان‌نشده) برای سقوط هنگام گیرکردن */
    fun fallbackSource(): Source? {
        val cur = currentSource
        val curRank = qualityRank(cur?.quality ?: "")
        val untried = allSources.filter {
            sourceKey(it) != sourceKey(cur) && sourceKey(it) !in triedSources
        }
        return untried.filter { it.isDirect && qualityRank(it.quality) < curRank }
            .maxByOrNull { qualityRank(it.quality) }
            ?: untried.firstOrNull { it.isDirect }
            ?: untried.firstOrNull()
    }

    fun subtitleTitle(): String = listOf(req.movie.englishTitle, req.movie.originalTitle,
        req.movie.title).firstOrNull { it.isNotBlank() } ?: req.movie.title

    fun smartSubtitleInfo(): String {
        val parts = mutableListOf<String>()
        parts += subtitleTitle()
        if (req.movie.year > 0) parts += req.movie.year.toString()
        if (req.season > 0 && req.episode > 0) parts += "فصل ${req.season} قسمت ${req.episode}"
        currentSource?.quality?.takeIf { it.isNotBlank() }?.let { parts += "کیفیت $it" }
        currentSource?.encodeLabel?.takeIf { it.isNotBlank() }?.let { parts += it }
        return "جست‌وجوی هوشمند بر اساس «" + parts.joinToString(" • ") +
            "» در OpenSubtitles انجام می‌شود و نزدیک‌ترین نسخه‌ها اول می‌آیند."
    }

    fun loadSmartSubtitles(force: Boolean = false) {
        if (smartLoading || (smartLoaded && !force)) return
        smartLoading = true; smartError = ""
        val src = currentSource
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                Api.smartSubtitles(req.movie, req.season, req.episode,
                    src?.quality ?: "", src?.encodeLabel ?: "",
                    src?.name?.ifBlank { src.url } ?: file?.name ?: "",
                    Prefs.openSubtitlesKey(ctx))
            }
            smartLoading = false; smartLoaded = true
            if (exited) return@launch
            smartSubs = result.items
            smartError = result.error
        }
    }

    fun loadManualSubtitles(query: String, languages: String) {
        if (manualLoading) return
        manualLoading = true; manualError = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                Api.manualSubtitles(query, languages, Prefs.openSubtitlesKey(ctx))
            }
            manualLoading = false
            if (exited) return@launch
            manualSubs = result.items
            manualError = result.error
        }
    }

    fun attachPrimarySubtitle(f: File, lang: String, id: String) {
        externalSub = f; externalSubLang = lang.ifBlank { "fa" }; externalSubId = id
        subtitlesOffByUser = false
        val pl = playerRef ?: return
        val pos = pl.currentPosition
        val uri = currentSource?.url?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            ?: file?.let { Uri.fromFile(it) } ?: return
        val item = MediaItem.Builder().setUri(uri)
            .setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage(externalSubLang)
                    .setLabel("زیرنویس دانلودشده")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .setRoleFlags(C.ROLE_FLAG_SUBTITLE).build()))
            .build()
        pl.setMediaItem(item, pos)
        pl.prepare(); pl.playWhenReady = true
        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguage(externalSubLang).build()
    }

    fun pickSubtitle(sub: Subtitle, secondary: Boolean) {
        if (downloadingKey != null) return
        val key = "${sub.id}:${if (secondary) "secondary" else "primary"}"
        downloadingKey = key
        osMsg = "در حال دانلود و وصل کردن زیرنویس…"
        scope.launch {
            val dir = File(ctx.filesDir, "subs")
            val safeId = sub.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                .ifBlank { sub.fileId.toString() }
            val cached = File(dir, "sub-$safeId.srt")
            val f = if (cached.exists() && cached.length() > 0) cached
                else withContext(Dispatchers.IO) {
                    Api.downloadSubtitle(Prefs.openSubtitlesKey(ctx), sub, dir)
                }
            downloadingKey = null
            if (exited) return@launch
            if (f == null) {
                osMsg = "دانلود زیرنویس ناموفق بود؛ شاید سهمیه روزانه تمام شده باشد."
                return@launch
            }
            if (secondary) {
                val cues = withContext(Dispatchers.IO) { parseSrt(f) }
                if (cues.isEmpty()) {
                    osMsg = "این فایل زیرنویس خوانا نبود؛ یکی دیگر را انتخاب کن."
                    return@launch
                }
                secondarySub = f; secondarySubId = sub.id
                secondaryLabel = sub.release.ifBlank { sub.name }
                secondaryCues = cues; secondaryVisible = true
                osMsg = "زیرنویس دوم وصل شد."
            } else {
                attachPrimarySubtitle(f, sub.lang, sub.id)
                osMsg = "زیرنویس اصلی وصل شد."
            }
        }
    }

    // تمام‌صفحه غوطه‌ور + افقی + روشن ماندن صفحه
    DisposableEffect(Unit) {
        val win = activity?.window
        val prevOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (win != null) {
            WindowCompat.setDecorFitsSystemWindows(win, false)
            WindowInsetsControllerCompat(win, win.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (win != null) {
                WindowCompat.setDecorFitsSystemWindows(win, true)
                WindowInsetsControllerCompat(win, win.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation =
                prevOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (!exited) {
                savePosition()
                currentSource?.let { src ->
                    val downloading = Library.downloads(ctx).filter { !it.done }.map { it.magnet }.toSet()
                    TorrentStream.stopUnlessDownloading(src.magnet, downloading)
                }
            }
        }
    }

    // رفتن برنامه به پس‌زمینه (نه PiP) پخش را متوقف می‌کند؛ وگرنه صدا در پس‌زمینه
    // ادامه داشت و موقعیت هم ذخیره نمی‌شد
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (activity?.isInPictureInPictureMode == true) return
                savePosition()
                runCatching { playerRef?.pause() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // جریان تورنت (منبع غیرمستقیم)
    LaunchedEffect(currentSource?.magnet, torrentAttempt) {
        val src = currentSource ?: return@LaunchedEffect
        if (src.isDirect || req.localFile != null) return@LaunchedEffect
        failed = null; ready = false; file = null
        tProgress = 0f; tRate = 0; tPeers = 0; tSeeds = 0
        status = "در حال وصل شدن به تورنت…"
        val ticker = launch {
            while (true) {
                val st = TorrentStream.stats()
                tProgress = st.progress; tRate = st.rate; tPeers = st.peers; tSeeds = st.seeds
                delay(1000)
            }
        }
        val f = withContext(Dispatchers.IO) { TorrentStream.start(ctx, src.magnet) }
        if (exited) { ticker.cancel(); return@LaunchedEffect }
        if (f == null) {
            ticker.cancel()
            val fb = fallbackSource()
            if (fb != null && fb.isDirect) {
                stallNote = "تورنت وصل نشد؛ رفتم سراغ پخش مستقیم"
                switchSource(fb, resumePos)
            } else {
                failed = TorrentStream.error
                    ?: "به تورنت وصل نشد؛ سیدر این منبع کم است یا اینترنت ضعیف است."
            }
            return@LaunchedEffect
        }
        file = f
        status = "وصل شد؛ در حال گرفتن ابتدای فیلم…"
        var waited = 0
        var lastProgressAt = 0
        var lastProgress = -1f
        while (true) {
            val st = TorrentStream.stats()
            tProgress = st.progress; tRate = st.rate; tPeers = st.peers; tSeeds = st.seeds
            val have = if (f.exists()) f.length() else 0L
            status = "دانلود: ${(st.progress * 100).toInt()}٪  •  ${Api.humanSize(st.rate)}/s" +
                "  •  سیدر: ${st.seeds}  •  پیر: ${st.peers}"
            if (st.progress > lastProgress + 0.001f) {
                lastProgress = st.progress; lastProgressAt = waited
            }
            // فایل sparse از اول حجم کامل دارد؛ قطعه اول واقعاً باید رسیده باشد
            if ((have > 8 * 1024 * 1024 || st.progress > 0.03f) &&
                TorrentStream.firstPieceReady()) { ready = true; break }
            if (exited) break
            // ۴۵ ثانیه بدون هیچ پیشرفتی یعنی این منبع مرده است؛ قبلاً اگر کمی داده
            // آمده بود، صفحه بارگذاری برای همیشه می‌ماند
            if (waited - lastProgressAt >= 45) {
                val fb = fallbackSource()
                if (fb != null && fb.isDirect) {
                    stallNote = "از تورنت داده‌ای نیامد؛ رفتم سراغ پخش مستقیم"
                    TorrentStream.stop()
                    switchSource(fb, resumePos)
                } else {
                    failed = "از این منبع داده‌ای نمی‌آید؛ سیدرش کم است. منبع دیگری را امتحان کن."
                    TorrentStream.stop()
                }
                break
            }
            delay(1000); waited++
        }
        ticker.cancel()
    }

    // خطای پخش: تلاش مجدد با عقب‌نشینی، بعد سقوط به کیفیت پایین‌تر
    LaunchedEffect(playbackErrorAt) {
        if (playbackErrorAt == 0L || exited) return@LaunchedEffect
        val pos = playerRef?.currentPosition ?: position
        val errorSourceKey = sourceKey(currentSource)
        if (errorRetries < 3) {
            errorRetries++
            stallNote = "قطع شد؛ تلاش دوباره $errorRetries از ۳…"
            delay(2000L * errorRetries)
            // کاربر در این فاصله منبع را عوض کرده؛ تلاش مجدد منبع قدیمی پخش تازه را قطع نکند
            if (exited || sourceKey(currentSource) != errorSourceKey) return@LaunchedEffect
            resumePos = pos
            cueText = ""
            attempt++
        } else {
            val fb = fallbackSource()
            if (fb != null) {
                stallNote = "این منبع جواب نداد؛ رفتم سراغ منبع دیگر"
                switchSource(fb, pos)
            } else {
                failed = "پخش این منبع ناموفق بود؛ منبع دیگری را امتحان کن."
                ready = false
            }
        }
    }

    // مخفی شدن خودکار کنترل‌ها
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, sheet, locked, buffering) {
        if (controlsVisible && isPlaying && sheet == Sheet.NONE && !locked && !buffering) {
            delay(3000)
            controlsVisible = false
        }
    }
    LaunchedEffect(sheet) {
        if (sheet == Sheet.SUBTITLE) loadSmartSubtitles()
    }
    LaunchedEffect(seekFlash?.third) {
        if (seekFlash != null) { delay(650); seekFlash = null }
    }
    LaunchedEffect(gestureHint) {
        if (gestureHint != null) { delay(900); gestureHint = null }
    }
    LaunchedEffect(stallNote) {
        if (stallNote != null) { delay(4000); stallNote = null }
    }

    val showPlayer = ready && (file != null || currentSource?.isDirect == true)
    val player: ExoPlayer? = if (showPlayer) {
        remember(sourceKey(currentSource), file?.absolutePath, attempt) {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent("Frame/5.2 Android")
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000)
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(currentSource?.headers ?: emptyMap())
            // بافر بزرگ برای اینترنت ناپایدار: حداقل ۳۰، حداکثر ۱۲۰ ثانیه
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            val defSub = Prefs.defaultSubtitle(ctx)
            val trackSelector = DefaultTrackSelector(ctx).apply {
                setParameters(buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, defSub == "off" || subtitlesOffByUser)
                    .setPreferredTextLanguage(if (defSub == "off") "fa" else defSub)
                    .setSelectUndeterminedTextLanguage(true)
                    .setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE or C.ROLE_FLAG_CAPTION)
                    .build())
            }
            ExoPlayer.Builder(ctx)
                .setRenderersFactory(FrameRenderersFactory(
                    ctx, audioDelayProcessor) { subtitleDelayHolder.delayMs })
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build().apply {
                    val directUrl = currentSource?.url ?: ""
                    val builder = MediaItem.Builder()
                        .setUri(if (directUrl.isNotBlank()) Uri.parse(directUrl) else Uri.fromFile(file))
                    val sub = externalSub
                    if (sub != null && sub.exists()) {
                        builder.setSubtitleConfigurations(listOf(
                            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(sub))
                                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                                .setLanguage(externalSubLang).setLabel("زیرنویس دانلودشده")
                                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                                .setRoleFlags(C.ROLE_FLAG_SUBTITLE).build()))
                    }
                    setMediaItem(builder.build())
                    if (resumePos > 0) seekTo(resumePos)
                    setPlaybackSpeed(speed)
                    prepare(); playWhenReady = true
                    val self = this
                    var resumeChecked = false
                    addListener(object : Player.Listener {
                        override fun onCues(cueGroup: CueGroup) {
                            cueText = cueGroup.cues.mapNotNull { it.text?.toString() }
                                .joinToString("\n")
                                .replace(Regex("<[^>]+>"), "").trim()
                        }
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state == Player.STATE_READY && !resumeChecked) {
                                resumeChecked = true
                                // موقعیت ادامه از مدت این نسخه جلوتر است؛ از اول پخش شود
                                // نه اینکه همان لحظه «تمام‌شده» حساب شود
                                if (resumePos > 0 && self.duration > 0 &&
                                    resumePos >= self.duration) {
                                    resumePos = 0; position = 0; self.seekTo(0)
                                }
                            }
                            if (state == Player.STATE_ENDED) handleEnded()
                        }
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            if (!exited) playbackErrorAt = System.currentTimeMillis()
                        }
                        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                            tracksVersion++
                            // انتخاب خودکار اولین ترک فارسی اگر هیچ ترک متنی انتخاب نشده
                            if (!subtitlesOffByUser && Prefs.defaultSubtitle(ctx) != "off") {
                                val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                                if (textGroups.isNotEmpty() && textGroups.none { it.isSelected }) {
                                    val faGroup = textGroups.firstOrNull { g ->
                                        (0 until g.length).any { idx ->
                                            val f = g.getTrackFormat(idx)
                                            f.language?.startsWith(Prefs.defaultSubtitle(ctx)) == true ||
                                                f.label?.contains(Prefs.defaultSubtitle(ctx), true) == true
                                        }
                                    } ?: textGroups.first()
                                    val faIdx = (0 until faGroup.length).firstOrNull { idx ->
                                        faGroup.getTrackFormat(idx).language
                                            ?.startsWith(Prefs.defaultSubtitle(ctx)) == true
                                    } ?: 0
                                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setPreferredTextLanguage(Prefs.defaultSubtitle(ctx))
                                        .setOverrideForType(
                                            TrackSelectionOverride(faGroup.mediaTrackGroup, faIdx))
                                        .build()
                                }
                            }
                        }
                    })
                }
        }
    } else null

    SideEffect { if (player != null) playerRef = player }
    DisposableEffect(player) {
        onDispose {
            if (player != null) {
                runCatching { player.stop() }
                runCatching { player.release() }
                if (playerRef === player) playerRef = null
            }
        }
    }

    // همگام‌سازی زیرنویس دوم با موقعیت پلیر، جدا از حلقه آمار تا تأخیرش محسوس نباشد
    LaunchedEffect(secondaryVisible, secondaryCues, subStyle.subtitleDelayMs) {
        if (!secondaryVisible) { secondaryCueText = ""; return@LaunchedEffect }
        while (true) {
            // همان تأخیر زیرنویس اصلی روی زیرنویس دوم هم اعمال می‌شود
            val pos = (playerRef?.currentPosition ?: 0L) - subStyle.subtitleDelayMs
            secondaryCueText = secondaryCues.firstOrNull {
                pos in it.startMs..it.endMs
            }?.text ?: ""
            delay(100)
        }
    }
    // پایش وضعیت + تشخیص گیرکردن (stall) و سقوط به کیفیت پایین‌تر
    LaunchedEffect(player) {
        val pl = player ?: return@LaunchedEffect
        var bufferingSince = 0L
        var stallBufferedMark = 0L
        var lastBuffered = 0L
        var lastTick = System.currentTimeMillis()
        var saveCounter = 0
        while (true) {
            delay(500)
            if (exited) break
            val now = System.currentTimeMillis()
            runCatching {
                position = pl.currentPosition
                duration = pl.duration.coerceAtLeast(0)
                bufferedPos = pl.bufferedPosition
                isPlaying = pl.isPlaying
                buffering = pl.playbackState == Player.STATE_BUFFERING
                pipMode = activity?.isInPictureInPictureMode == true
            }
            // سرعت تقریبی بافر از رشد موقعیت بافرشده
            val dBuf = (bufferedPos - lastBuffered).coerceAtLeast(0)
            val dt = (now - lastTick).coerceAtLeast(1)
            // تبدیل میلی‌ثانیه ویدیو به بایت تقریبی با بیت‌ریت متوسط نامشخص است؛
            // به‌جای آن «ثانیه بافر جلوتر» و نرخ رشد را نگه می‌داریم
            bufferSpeed = if (duration > 0 && file == null) {
                // برای منبع مستقیم، حجم تقریبی از روی اندازه منبع اگر معلوم باشد
                dBuf * 1000 / dt // میلی‌ثانیه ویدیو بر ثانیه (نمایش به‌صورت ضریب سرعت)
            } else tRate
            lastBuffered = bufferedPos; lastTick = now

            if (buffering && pl.playWhenReady) {
                if (bufferingSince == 0L) {
                    bufferingSince = now; stallBufferedMark = bufferedPos
                } else if (bufferedPos - stallBufferedMark >= 10_000) {
                    // بافر در حال جلو رفتن است؛ گیرکردن حساب نمی‌شود
                    bufferingSince = now; stallBufferedMark = bufferedPos
                }
                val stalledFor = now - bufferingSince
                if (stalledFor > 15_000) {
                    val fb = fallbackSource()
                    if (fb != null) {
                        stallNote = "پخش گیر کرد؛ رفتم سراغ کیفیت/منبع پایین‌تر"
                        switchSource(fb, position)
                        break
                    } else if (stalledFor > 45_000) {
                        // منبع جایگزین نیست: یک بار از نو وصل شو
                        stallNote = "اتصال ضعیف است؛ در حال وصل شدن دوباره…"
                        resumePos = position
                        errorRetries = 0
                        attempt++
                        break
                    }
                }
            } else bufferingSince = 0L

            saveCounter++
            if (saveCounter >= 10) { saveCounter = 0; savePosition() }
            if (currentSource?.isDirect == false) {
                val st = TorrentStream.stats()
                tProgress = st.progress; tRate = st.rate; tPeers = st.peers; tSeeds = st.seeds
            }
        }
    }

    fun showControls() { controlsVisible = true; controlsTick++ }
    // playerRef همیشه پلیر فعلی است؛ لایه ژست با pointerInput(Unit) ساخته می‌شود و
    // اگر به player همان ترکیب اول بچسبد، بعد از تعویض منبع روی پلیر آزادشده عمل می‌کند
    fun togglePlay() {
        val pl = playerRef ?: return
        when {
            pl.isPlaying -> pl.pause()
            pl.playbackState == Player.STATE_ENDED -> { pl.seekTo(0); pl.play() }
            else -> pl.play()
        }
        showControls()
    }
    fun seekBy(deltaMs: Long) {
        val pl = playerRef ?: return
        val dur = pl.duration.coerceAtLeast(0)
        val target = if (dur > 0) (pl.currentPosition + deltaMs).coerceIn(0, dur)
            else (pl.currentPosition + deltaMs).coerceAtLeast(0)
        pl.seekTo(target)
        position = target
        seekFlash = Triple(deltaMs > 0, (deltaMs / 1000).toInt(), System.nanoTime())
        showControls()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (player != null) {
            AndroidView(factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            }, update = { view ->
                if (view.player !== player) view.player = player
                view.resizeMode = when (aspectIdx) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM // تمام‌صفحه
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL // کشیده
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT // اصلی
                }
                view.subtitleView?.visibility = android.view.View.GONE
                view.subtitleView?.apply {
                    setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subStyle.effectiveTextSize)
                    setStyle(CaptionStyleCompat(
                        subStyle.textColor.toArgb(),
                        if (subStyle.backgroundEnabled) subStyle.backgroundColor.toArgb()
                            else android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                        if (subStyle.outline) CaptionStyleCompat.EDGE_TYPE_OUTLINE
                            else CaptionStyleCompat.EDGE_TYPE_NONE,
                        android.graphics.Color.BLACK, null))
                    setBottomPaddingFraction(0.06f)
                }
            }, modifier = Modifier.fillMaxSize())

            // زیرنویس: رندر دستی cueها با Compose — تضمینی روی صفحه می‌نشیند
            // (SubtitleView داخلی/جدا روی گوشی محمد cue انتخاب‌شده را نشان نمی‌داد)
            // زیرنویس دوم از فایل SRT دانلودشده خوانده و با موقعیت پلیر همگام می‌شود.
            val primaryTop = subStyle.positionMode == 2 || subStyle.positionMode == 3
            val secondaryTop = subStyle.positionMode == 0 || subStyle.positionMode == 2
            if (cueText.isNotBlank() && !subtitlesOffByUser) {
                Box(Modifier.fillMaxSize().padding(
                    start = 28.dp, end = 28.dp,
                    top = (subStyle.topDistance + if (controlsVisible) 58f else 0f).dp,
                    bottom = (subStyle.bottomDistance + if (controlsVisible) 86f else 0f).dp),
                    contentAlignment = if (primaryTop) Alignment.TopCenter
                        else Alignment.BottomCenter) {
                    StyledSubtitleText(cueText, subStyle)
                }
            }
            if (secondaryCueText.isNotBlank() && secondaryVisible) {
                val sameSideOffset = if (primaryTop == secondaryTop &&
                    cueText.isNotBlank() && !subtitlesOffByUser) 64f else 0f
                Box(Modifier.fillMaxSize().padding(
                    start = 28.dp, end = 28.dp,
                    top = (subStyle.topDistance + sameSideOffset +
                        if (controlsVisible) 58f else 0f).dp,
                    bottom = (subStyle.bottomDistance + sameSideOffset +
                        if (controlsVisible) 86f else 0f).dp),
                    contentAlignment = if (secondaryTop) Alignment.TopCenter
                        else Alignment.BottomCenter) {
                    StyledSubtitleText(secondaryCueText, subStyle)
                }
            }

            // لایه ژست یکپارچه: تک‌لمس، دابل‌تپ و کشیدن عمودی لبه‌ها در یک لایه‌اند
            // تا هیچ لایه‌ای لمس را نبلعد. نمایش کنترل‌ها فوری است (بدون انتظار دابل‌تپ)؛
            // فقط مخفی‌کردن کمی صبر می‌کند تا اگر لمس دوم آمد، جلو/عقب انجام شود.
            if (!locked && !pipMode) {
                val controlsNow by rememberUpdatedState(controlsVisible)
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    var lastTapAt = 0L
                    var pendingHide: kotlinx.coroutines.Job? = null
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downAt = down.uptimeMillis
                            val start = down.position
                            var dragging = false
                            // مبدأ ژست در لحظه شروع درگ قفل می‌شود؛ مقدار از فاصله کلی
                            // دست حساب می‌شود، نه جمع افزایش‌های کوچک هر رویداد، تا حرکت
                            // ریز دقیق و بدون پرش/گیجی باشد.
                            var dragStartY = start.y
                            var dragStartValue = 0f
                            var up = false
                            var upAt = downAt
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (change.changedToUp()) { up = true; upAt = change.uptimeMillis; break }
                                val totalDy = change.position.y - start.y
                                val totalDx = change.position.x - start.x
                                if (!dragging &&
                                    kotlin.math.abs(totalDy) > viewConfiguration.touchSlop &&
                                    // حرکت باید آشکارا عمودی باشد تا با لمس/دابل‌تپ قاطی نشود
                                    kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * 1.35f &&
                                    (start.x < size.width * 0.18f || start.x > size.width * 0.82f)) {
                                    dragging = true
                                    dragStartY = change.position.y
                                    dragStartValue = if (start.x < size.width / 2) {
                                        val b = activity?.window?.attributes?.screenBrightness ?: -1f
                                        if (b < 0f) 0.5f else b
                                    } else {
                                        val am = ctx.getSystemService(Context.AUDIO_SERVICE)
                                            as AudioManager
                                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                            .coerceAtLeast(1)
                                        am.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            .toFloat() / max
                                    }
                                }
                                if (dragging) {
                                    change.consume()
                                    // یک ارتفاع کامل صفحه = کل بازه؛ حساسیت کمتر از قبل
                                    // (1.4) تا حرکت کوچک، تغییر کوچک و قابل‌کنترل بدهد.
                                    val frac = -(change.position.y - dragStartY) / size.height
                                    if (start.x < size.width / 2) {
                                        val win = activity?.window
                                        if (win != null) {
                                            val attrs = win.attributes
                                            val next = (dragStartValue + frac).coerceIn(0.02f, 1f)
                                            attrs.screenBrightness = next
                                            win.attributes = attrs
                                            gestureHint = true to next
                                        }
                                    } else {
                                        val am = ctx.getSystemService(Context.AUDIO_SERVICE)
                                            as AudioManager
                                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                            .coerceAtLeast(1)
                                        val next = (dragStartValue + frac).coerceIn(0f, 1f)
                                        // گردکردن به نزدیک‌ترین پله صدا؛ برش قبلی حرکت ریز
                                        // را می‌خورد و بعد ناگهان یک پله می‌پرید.
                                        am.setStreamVolume(AudioManager.STREAM_MUSIC,
                                            kotlin.math.round(next * max).toInt(), 0)
                                        gestureHint = false to next
                                    }
                                    showControls()
                                }
                            }
                            if (!up || dragging) continue
                            val now = System.currentTimeMillis()
                            if (upAt - downAt > 600) continue // نگه‌داشتن طولانی لمس حساب نمی‌شود
                            if (now - lastTapAt < 320) {
                                // لمس دوم: دابل‌تپ جلو/عقب؛ کنترل‌ها حتماً دیده شوند
                                pendingHide?.cancel(); pendingHide = null
                                lastTapAt = 0L
                                if (start.x > size.width / 2) seekBy(10_000)
                                else seekBy(-10_000)
                                showControls()
                            } else {
                                lastTapAt = now
                                if (!controlsNow) {
                                    // نمایش فوری با همان یک لمس
                                    pendingHide?.cancel(); pendingHide = null
                                    showControls()
                                } else {
                                    // مخفی‌کردن بعد از پنجره دابل‌تپ؛ لمس دوم لغوش می‌کند
                                    pendingHide?.cancel()
                                    pendingHide = scope.launch {
                                        delay(330)
                                        controlsVisible = false
                                    }
                                }
                            }
                        }
                    }
                })
            }
        }

        // فلش دابل‌تپ
        seekFlash?.let { (forward, secs, _) ->
            // جهت چیدمان اینجا باید چپ‌به‌راست باشد؛ در RTL جای جلو/عقب برعکس می‌شد
            // و علامت +۱۰ سمت چپ تصویر می‌نشست
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.fillMaxSize(), contentAlignment =
                if (forward) BiasAlignment(0.65f, 0f) else BiasAlignment(-0.65f, 0f)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)).padding(22.dp)) {
                    Icon(if (forward) Icons.Filled.Forward10 else Icons.Filled.Replay10,
                        null, tint = Color.White, modifier = Modifier.size(40.dp))
                    Text("${if (forward) "+" else "-"}${kotlin.math.abs(secs)} ثانیه",
                        color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            }
            }
        }
        // نشانگر روشنایی/صدا
        gestureHint?.let { (isBrightness, value) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Icon(if (isBrightness) Icons.Filled.BrightnessHigh else Icons.Filled.VolumeUp,
                        null, tint = Color.White)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(140.dp).height(7.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0f, 1f))
                            .background(Silver))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("${(value * 100).toInt()}٪", color = Color.White, fontFamily = Vazir)
                }
            }
        }
        stallNote?.let { note ->
            Box(Modifier.fillMaxSize().padding(top = 64.dp), contentAlignment = Alignment.TopCenter) {
                Text(note, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 18.dp, vertical = 8.dp))
            }
        }

        val err = failed
        when {
            err != null -> {
                Column(Modifier.fillMaxSize()) {
                    TopBar(req, currentSource, onBack = { exit() }, onCast = {}, showCast = false)
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)) {
                            Icon(Icons.Filled.CloudOff, null, tint = Silver,
                                modifier = Modifier.size(52.dp))
                            Spacer(Modifier.height(16.dp))
                            Text(err, color = Color.White, fontFamily = Vazir)
                            Spacer(Modifier.height(20.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = {
                                    failed = null; errorRetries = 0
                                    if (currentSource?.isDirect == true) { ready = true; attempt++ }
                                    else torrentAttempt++
                                }, colors = ButtonDefaults.buttonColors(containerColor = Silver)) {
                                    Icon(Icons.Filled.Refresh, null, tint = Color.Black)
                                    Spacer(Modifier.width(6.dp))
                                    Text("تلاش دوباره", color = Color.Black, fontFamily = Vazir,
                                        fontWeight = FontWeight.Bold)
                                }
                                val fb = fallbackSource()
                                if (fb != null) OutlinedButton(onClick = { switchSource(fb, resumePos) }) {
                                    Text("منبع دیگر", color = Silver, fontFamily = Vazir)
                                }
                                OutlinedButton(onClick = { exit() }) {
                                    Text("برگشت", color = Silver, fontFamily = Vazir)
                                }
                            }
                        }
                    }
                }
            }
            player == null -> {
                Column(Modifier.fillMaxSize()) {
                    TopBar(req, currentSource, onBack = { exit() }, onCast = {}, showCast = false)
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)) {
                            CircularProgressIndicator(color = Silver, modifier = Modifier.size(56.dp))
                            Spacer(Modifier.height(18.dp))
                            Text(status, color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            Text("سیدر: $tSeeds  •  پیر: $tPeers  •  سرعت: ${Api.humanSize(tRate)}/s",
                                color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("اگر منبع تورنت جواب ندهد، خودکار سراغ پخش مستقیم می‌رود.",
                                color = Color.Gray, fontFamily = Vazir, fontSize = 13.sp)
                        }
                    }
                }
            }
            else -> {
                // بافرینگ وسط صفحه
                if (buffering && !pipMode) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.45f)).padding(22.dp)) {
                            CircularProgressIndicator(color = Silver, modifier = Modifier.size(52.dp))
                            Spacer(Modifier.height(12.dp))
                            val aheadSec = ((bufferedPos - position).coerceAtLeast(0) / 1000)
                            Text("در حال بافرینگ…", color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold)
                            Text(
                                if (currentSource?.isDirect == false)
                                    "سرعت دانلود: ${Api.humanSize(tRate)}/s • سیدر: $tSeeds"
                                else "بافر جلوتر: $aheadSec ثانیه",
                                color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                        }
                    }
                }

                if (locked) {
                    IconButton(onClick = { locked = false; controlsVisible = true },
                        modifier = Modifier.align(BiasAlignment(0.92f, -0.88f))
                            .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))) {
                        Icon(Icons.Filled.LockOpen, "باز کردن قفل", tint = Color.White)
                    }
                } else if (!pipMode) {
                    AnimatedVisibility(visible = controlsVisible,
                        enter = fadeIn(), exit = fadeOut()) {
                        Box(Modifier.fillMaxSize()) {
                            // اسکریم بالا و پایین
                            Box(Modifier.fillMaxWidth().height(110.dp).align(Alignment.TopCenter)
                                .background(Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))))
                            Box(Modifier.fillMaxWidth().height(170.dp).align(Alignment.BottomCenter)
                                .background(Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))))

                            Column(Modifier.fillMaxSize()) {
                                TopBar(req, currentSource, onBack = { exit() },
                                    onCast = {
                                        Toast.makeText(ctx,
                                            "کست روی تلویزیون در این نسخه نیست؛ از PiP استفاده کن",
                                            Toast.LENGTH_LONG).show()
                                    }, showCast = true)
                                Spacer(Modifier.weight(1f))
                                // کنترل‌های وسط (RTL: اولین دکمه سمت راست است؛ جلو راست، عقب چپ)
                                Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { seekBy(10_000) },
                                        modifier = Modifier.size(64.dp)) {
                                        Icon(Icons.Filled.Forward10, "۱۰ ثانیه جلو",
                                            tint = Color.White, modifier = Modifier.size(42.dp))
                                    }
                                    Spacer(Modifier.width(26.dp))
                                    Box(Modifier.size(78.dp).clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.16f))
                                        .clickable { togglePlay() },
                                        contentAlignment = Alignment.Center) {
                                        Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            if (isPlaying) "توقف" else "پخش", tint = Color.White,
                                            modifier = Modifier.size(48.dp))
                                    }
                                    Spacer(Modifier.width(26.dp))
                                    IconButton(onClick = { seekBy(-10_000) },
                                        modifier = Modifier.size(64.dp)) {
                                        Icon(Icons.Filled.Replay10, "۱۰ ثانیه عقب",
                                            tint = Color.White, modifier = Modifier.size(42.dp))
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                // نوار پخش LTR با بافر
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                                        val shownPos = scrubPos ?: position
                                        Box(Modifier.fillMaxWidth().height(28.dp),
                                            contentAlignment = Alignment.Center) {
                                            // مسیر بافرشده پشت اسلایدر
                                            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                                .height(4.dp).clip(RoundedCornerShape(2.dp))
                                                .background(Color.White.copy(alpha = 0.25f))) {
                                                val bufFrac = if (duration > 0)
                                                    (bufferedPos.toFloat() / duration).coerceIn(0f, 1f) else 0f
                                                Box(Modifier.fillMaxHeight().fillMaxWidth(bufFrac)
                                                    .background(Color.White.copy(alpha = 0.55f)))
                                            }
                                            Slider(
                                                value = if (duration > 0)
                                                    (shownPos.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                                                onValueChange = { frac ->
                                                    scrubPos = (frac * duration).toLong()
                                                    showControls()
                                                },
                                                onValueChangeFinished = {
                                                    scrubPos?.let { playerRef?.seekTo(it); position = it }
                                                    scrubPos = null
                                                },
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Silver,
                                                    activeTrackColor = Silver,
                                                    inactiveTrackColor = Color.Transparent),
                                                modifier = Modifier.fillMaxWidth())
                                        }
                                        Row(Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Text(fmtTime(shownPos), color = Color.White,
                                                fontFamily = Vazir, fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold)
                                            Text("  /  ${fmtTime(duration)}", color = Silver,
                                                fontFamily = Vazir, fontSize = 13.sp)
                                            Spacer(Modifier.weight(1f))
                                            Text("-" + fmtTime((duration - shownPos).coerceAtLeast(0)),
                                                color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                                        }
                                    }
                                }
                                // ردیف دکمه‌های پایین
                                Row(Modifier.fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (req.movie.isTv && req.season > 0) {
                                        PlayerAction(Icons.Filled.SkipNext, "قسمت بعدی") {
                                            handleEnded()
                                        }
                                    }
                                    PlayerAction(Icons.Filled.HighQuality,
                                        currentSource?.quality?.ifBlank { "کیفیت" } ?: "کیفیت") {
                                        sheet = Sheet.QUALITY
                                    }
                                    PlayerAction(Icons.Filled.Subtitles, "زیرنویس") {
                                        sheet = Sheet.SUBTITLE
                                    }
                                    PlayerAction(Icons.Filled.Audiotrack, "صدا") {
                                        sheet = Sheet.AUDIO
                                    }
                                    PlayerAction(Icons.Filled.Speed, "${speed}x") {
                                        sheet = Sheet.SPEED
                                    }
                                    PlayerAction(Icons.Filled.AspectRatio,
                                        listOf("اصلی", "تمام‌صفحه", "کشیده")[aspectIdx]) {
                                        aspectIdx = (aspectIdx + 1) % 3
                                        Prefs.set(ctx, "sub_aspect", aspectIdx.toString())
                                        Toast.makeText(ctx,
                                            listOf("نسبت تصویر: اصلی",
                                                "نسبت تصویر: تمام‌صفحه",
                                                "نسبت تصویر: کشیده")[aspectIdx],
                                            Toast.LENGTH_SHORT).show()
                                    }
                                    PlayerAction(Icons.Filled.PictureInPictureAlt, "شناور") {
                                        runCatching {
                                            val vs = player.videoSize
                                            val ratio = when {
                                                vs.width <= 0 || vs.height <= 0 -> Rational(16, 9)
                                                vs.width.toFloat() / vs.height > 2.39f ->
                                                    Rational(239, 100)
                                                vs.width.toFloat() / vs.height < 0.418f ->
                                                    Rational(418, 1000)
                                                else -> Rational(vs.width, vs.height)
                                            }
                                            activity?.enterPictureInPictureMode(
                                                PictureInPictureParams.Builder()
                                                    .setAspectRatio(ratio).build())
                                        }.onFailure {
                                            Toast.makeText(ctx, "حالت شناور در دسترس نیست",
                                                Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    PlayerAction(Icons.Filled.Lock, "قفل") {
                                        locked = true; controlsVisible = false
                                    }
                                    if (currentSource?.isDirect == false) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("دانلود: ${(tProgress * 100).toInt()}٪ • ${Api.humanSize(tRate)}/s",
                                            color = Silver, fontFamily = Vazir, fontSize = 12.sp)
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                }
            }
        }

        // پنل تنظیمات پلیر و زیرنویس (سه تب: زیرنویس/کادر و تصویر/جست‌وجوی زیرنویس)
        if (sheet == Sheet.SUBTITLE && player != null && !locked) {
            @Suppress("UNUSED_EXPRESSION") tracksVersion
            val textGroups = player.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_TEXT }
            val trackOptions = buildList {
                add(SubtitleTrackOption("خاموش",
                    subtitlesOffByUser || textGroups.none { it.isSelected }) {
                    subtitlesOffByUser = true
                    secondaryVisible = false
                    externalSubId = ""
                    player.trackSelectionParameters =
                        player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                })
                textGroups.forEach { group ->
                    for (i in 0 until group.length) {
                        val f = group.getTrackFormat(i)
                        val langName = when {
                            f.language?.startsWith("fa") == true -> "فارسی"
                            f.language?.startsWith("en") == true -> "انگلیسی"
                            f.language?.startsWith("ar") == true -> "عربی"
                            else -> f.language ?: ""
                        }
                        val cleanLabel = (f.label ?: "")
                            .replace(Regex("\\s*[•·-]\\s*(fa|en|ar)\\s*$",
                                RegexOption.IGNORE_CASE), "").trim()
                        val label = listOf(langName, cleanLabel)
                            .filter { it.isNotBlank() }.distinct()
                            .joinToString(" • ").ifBlank { "زیرنویس ${i + 1}" }
                        add(SubtitleTrackOption(label, group.isTrackSelected(i)) {
                            subtitlesOffByUser = false
                            if (cleanLabel != "زیرنویس دانلودشده") externalSubId = ""
                            player.trackSelectionParameters =
                                player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                    .setOverrideForType(
                                        TrackSelectionOverride(group.mediaTrackGroup, i))
                                    .build()
                        })
                    }
                }
            }
            SubtitleSettingsPanel(
                style = subStyle,
                onStyleChange = { subStyle = it; saveSubtitleStyle(ctx, it) },
                aspectIdx = aspectIdx,
                onAspectChange = {
                    aspectIdx = it; Prefs.set(ctx, "sub_aspect", it.toString())
                },
                trackOptions = trackOptions,
                secondaryLabel = secondaryLabel,
                onClearSecondary = {
                    secondarySub = null; secondarySubId = ""; secondaryLabel = ""
                    secondaryCues = emptyList(); secondaryCueText = ""
                    secondaryVisible = false
                },
                smartInfo = smartSubtitleInfo(),
                smartResults = smartSubs,
                smartLoading = smartLoading,
                smartError = smartError,
                onSmartSearch = { loadSmartSubtitles(force = true) },
                manualInitialQuery = subtitleTitle() +
                    if (req.season > 0 && req.episode > 0)
                        " S%02dE%02d".format(req.season, req.episode) else "",
                manualResults = manualSubs,
                manualLoading = manualLoading,
                manualError = manualError,
                onManualSearch = { q, langs -> loadManualSubtitles(q, langs) },
                selectedPrimaryId = externalSubId,
                selectedSecondaryId = secondarySubId,
                downloadingKey = downloadingKey,
                message = osMsg,
                onPickSubtitle = { sub, secondary -> pickSubtitle(sub, secondary) },
                onClose = { sheet = Sheet.NONE },
            )
        }

        // پنل‌های انتخاب (کیفیت/صدا/سرعت)
        if (sheet != Sheet.NONE && sheet != Sheet.SUBTITLE && player != null && !locked) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                .clickable { sheet = Sheet.NONE })
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(Color(0xFF141519)).padding(18.dp)
                .verticalScroll(rememberScrollState())) {
                Box(Modifier.align(Alignment.CenterHorizontally).width(44.dp).height(4.dp)
                    .clip(RoundedCornerShape(2.dp)).background(Color.Gray))
                Spacer(Modifier.height(14.dp))
                when (sheet) {
                    Sheet.QUALITY -> {
                        SheetTitle("کیفیت و منبع پخش")
                        if (allSources.isEmpty())
                            Text("منبع دیگری نیست.", color = Silver, fontFamily = Vazir)
                        allSources.forEach { src ->
                            val selected = sourceKey(src) == sourceKey(currentSource)
                            SheetRow(
                                title = src.quality.ifBlank { "کیفیت نامشخص" } +
                                    if (src.encodeLabel.isNotBlank())
                                        "  [${src.encodeLabel}]" else "",
                                subtitle = (if (src.isDirect) "پخش مستقیم" else "تورنت • سیدر ${src.seeds}") +
                                    (if (src.size.isNotBlank()) " • ${src.size}" else ""),
                                selected = selected) {
                                sheet = Sheet.NONE
                                if (!selected) switchSource(src, player.currentPosition)
                            }
                        }
                    }
                    Sheet.SPEED -> {
                        SheetTitle("سرعت پخش")
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { s ->
                            SheetRow("${s}x", "", selected = s == speed) {
                                speed = s; player.setPlaybackSpeed(s); sheet = Sheet.NONE
                            }
                        }
                    }
                    Sheet.SUBTITLE -> {}
                    Sheet.AUDIO -> {
                        SheetTitle("ترک صدا")
                        @Suppress("UNUSED_EXPRESSION") tracksVersion
                        val audioGroups = player.currentTracks.groups
                            .filter { it.type == C.TRACK_TYPE_AUDIO }
                        if (audioGroups.isEmpty())
                            Text("ترک صدای جداگانه‌ای در این منبع نیست.",
                                color = Color.Gray, fontFamily = Vazir, fontSize = 13.sp)
                        audioGroups.forEach { group ->
                            for (i in 0 until group.length) {
                                val f = group.getTrackFormat(i)
                                val label = listOfNotNull(f.label, f.language)
                                    .joinToString(" • ").ifBlank { "صدا ${i + 1}" }
                                val detail = listOfNotNull(
                                    f.codecs,
                                    if (f.channelCount > 0) "${f.channelCount} کانال" else null,
                                    if (f.bitrate > 0) "${f.bitrate / 1000} kbps" else null)
                                    .joinToString(" • ")
                                SheetRow(label, detail, selected = group.isTrackSelected(i)) {
                                    player.trackSelectionParameters =
                                        player.trackSelectionParameters.buildUpon()
                                            .setOverrideForType(
                                                TrackSelectionOverride(group.mediaTrackGroup, i))
                                            .build()
                                    sheet = Sheet.NONE
                                }
                            }
                        }
                    }
                    Sheet.NONE -> {}
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun TopBar(req: PlayReq, source: Source?, onBack: () -> Unit,
                   onCast: () -> Unit, showCast: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.Filled.ArrowBack, "برگشت", tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(req.movie.title + if (req.epLabel.isNotBlank()) " • ${req.epLabel}" else "",
                color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            source?.let {
                Text((if (it.isDirect) "پخش مستقیم" else "تورنت") +
                    if (it.quality.isNotBlank()) " • ${it.quality}" else "",
                    color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showCast) IconButton(onClick = onCast) {
            Icon(Icons.Filled.Cast, "کست", tint = Color.White)
        }
    }
}

@Composable
private fun PlayerAction(icon: androidx.compose.ui.graphics.vector.ImageVector,
                         label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(24.dp))
        Text(label, color = Color.White, fontFamily = Vazir, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text, color = Color.White, fontFamily = Vazir,
        fontWeight = FontWeight.Bold, fontSize = 18.sp)
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun SheetRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (selected) Color(0xFF26282E) else Color.Transparent)
        .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            if (subtitle.isNotBlank())
                Text(subtitle, color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Filled.Check, null, tint = Silver)
    }
}
