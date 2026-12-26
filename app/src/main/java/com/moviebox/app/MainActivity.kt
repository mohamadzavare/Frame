package com.moviebox.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

val Silver = Color(0xFFB3B3B3)
val Red = Color(0xFFE50914)
val Bg = Color(0xFF000000)
val Card = Color(0xFF141414)
val Vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // فقط دیپ‌لینک frame:// نیاز به بازسازی دارد؛ باز کردن از لانچر/اعلان
        // نباید اکتیویتی را recreate کند (حلقه کرش/بسته‌شدن هنگام ورود)
        if (intent.data?.scheme == "frame") {
            handleDeepLink(intent)
            recreate()
        }
    }

    private fun handleDeepLink(intent: android.content.Intent?) {
        // لینک بازیابی رمز و لینک تأیید ایمیل (frame://email-confirmed)
        runCatching {
            val data = intent?.data
            val frag = data?.fragment.orEmpty()
            fun fragParam(name: String): String? = frag.split("&")
                .firstOrNull { it.startsWith("$name=") }?.substringAfter("=")
                ?.let { java.net.URLDecoder.decode(it.replace("+", " "), "UTF-8") }
            val type = fragParam("type")
            if (data?.host == "email-confirmed" || type == "email_change") {
                val err = fragParam("error_description")
                    ?: data?.getQueryParameter("error_description")
                if (!err.isNullOrBlank()) Prefs.set(this, "pending_email_error", err)
                else {
                    Prefs.set(this, "pending_email_confirmed", "1")
                    fragParam("access_token")?.let { Prefs.set(this, "pending_email_access", it) }
                    fragParam("refresh_token")?.let { Prefs.set(this, "pending_email_refresh", it) }
                }
            } else {
                val token = fragParam("access_token")
                if (!token.isNullOrBlank()) Prefs.set(this, "pending_reset_token", token)
            }
        }
        // لینک کوتاه اشتراک‌گذاری: frame://t/{id} (لینک قدیمی title هم کار می‌کند)
        runCatching {
            val data = intent?.data
            if (data?.scheme == "frame" && (data.host == "t" || data.host == "title")) {
                var id = data.pathSegments.firstOrNull().orEmpty()
                var type = data.getQueryParameter("type") ?: "movie"
                // شناسه کوتاه: s=سریال، m=فیلم + شماره TMDB
                if (id.length > 1 && (id[0] == 's' || id[0] == 'm') && id.drop(1).all { it.isDigit() }) {
                    type = if (id[0] == 's') "tv" else "movie"
                    id = "tmdb" + id.drop(1)
                }
                if (id.isNotBlank()) {
                    Prefs.set(this, "pending_title_id", id)
                    Prefs.set(this, "pending_title_type",
                        if (type == "tv") "tv" else "movie")
                    Prefs.set(this, "pending_title_name", data.getQueryParameter("name") ?: "")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleDeepLink(intent)
        // باندل اسم‌ها/بازیگران زود لود شود تا جستجوی لینک بدون
        // فیلترشکن هم اسم اورجینال عنوان‌ها را داشته باشد.
        // همگام و قبل از هر UI: باندل اسم‌ها لود و کش نسخه قبلی باطل شود؛
        // قبلاً لود باندل در نخ جدا بود و جستجوی لینک گاهی قبل از آماده
        // شدنش با اسم فارسی تنها می‌گشت و ۰ لینک می‌داد.
        runCatching { CastCache.init(applicationContext) }
        runCatching { FrameCache.clearIfUpdated(applicationContext) }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Red, background = Bg, surface = Card)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize(), color = Bg) { App() }
                }
            }
        }
    }
}

data class PlayReq(
    val movie: Movie, val source: Source?, val localFile: File?, val subtitle: File?,
    val epLabel: String = "", val season: Int = 0, val episode: Int = 0,
    val startPositionMs: Long = 0,
    val sources: List<Source> = emptyList(),
)

/** مشخصات ردیف خانه برای صفحه «مشاهده همه»؛ خالی بودن هر دو مسیر یعنی ردیف محلی (ادامه تماشا/علاقه‌مندی) */
data class RowSpec(val title: String, val tmdbPath: String = "", val isTv: Boolean = false,
                   val ytsSort: String = "", val tmdbQuery: String = "")

val HOME_ROW_SPECS = mapOf(
    "ترند فیلم هفته" to RowSpec("ترند فیلم هفته", "trending/movie/week"),
    "ترند سریال هفته" to RowSpec("ترند سریال هفته", "trending/tv/week", isTv = true),
    ANIME_ROW_TITLE to RowSpec(ANIME_ROW_TITLE, "discover/tv", isTv = true, tmdbQuery = ANIME_QUERY),
    "محبوب‌ترین فیلم‌ها" to RowSpec("محبوب‌ترین فیلم‌ها", "movie/popular"),
    "محبوب‌ترین سریال‌ها" to RowSpec("محبوب‌ترین سریال‌ها", "tv/popular", isTv = true),
    "بهترین امتیاز فیلم‌ها" to RowSpec("بهترین امتیاز فیلم‌ها", "movie/top_rated"),
    "بهترین امتیاز سریال‌ها" to RowSpec("بهترین امتیاز سریال‌ها", "tv/top_rated", isTv = true),
    "پردانلودترین‌ها" to RowSpec("پردانلودترین‌ها", ytsSort = "download_count"),
    "بهترین امتیازها" to RowSpec("بهترین امتیازها", ytsSort = "rating"),
    "محبوب‌ترین‌ها" to RowSpec("محبوب‌ترین‌ها", ytsSort = "like_count"),
    "تازه‌ترین‌ها" to RowSpec("تازه‌ترین‌ها", ytsSort = "date_added"),
)

sealed class Screen {
    object Home : Screen()
    data class SeeAll(val spec: RowSpec, val initial: List<Movie>,
                      val continueEntries: List<ContinueEntry> = emptyList()) : Screen()
    object Search : Screen()
    object SmartSearch : Screen()
    object Calendar : Screen()
    object BoxOffice : Screen()
    data class SmartNotification(val movie: Movie, val season: Int = 0,
                                 val episode: Int = 0) : Screen()
    object Downloads : Screen()
    object Settings : Screen()
    object Notifications : Screen()
    data class Detail(val movie: Movie, val initialSeason: Int = 0,
                      val initialEpisode: Int = 0) : Screen()
    data class Player(val req: PlayReq) : Screen()
}

/** مبدأ جزئیات روی پشته می‌رود تا بک دقیقاً به همان بخش قبلی برگردد. */
fun pushDetailOrigin(stack: List<Screen>, current: Screen): List<Screen> =
    stack + current

fun popDetailOrigin(stack: List<Screen>): Pair<Screen?, List<Screen>> =
    stack.lastOrNull() to stack.dropLast(1)

@Composable
fun NetImage(url: String, modifier: Modifier, fallbackText: String = "",
             alignment: Alignment = Alignment.Center,
             fallbackUrl: String = "", secondFallbackUrl: String = "") {
    val ctx = LocalContext.current
    val candidates = listOf(url, fallbackUrl, secondFallbackUrl)
        .filter { it.isNotBlank() }.distinct()
    // اول کش حافظه (فوری)، بعد دیسک، و فقط اگر هیچ‌کدام نبود شبکه.
    // اگر مسیر اصلی پوستر شکست خورد، پشتیبان همان کارت امتحان می‌شود تا
    // قاب خالی نماند.
    var bmp by remember(candidates) {
        mutableStateOf(candidates.firstNotNullOfOrNull { ImageCache.peek(it) })
    }
    LaunchedEffect(candidates) {
        if (bmp == null) {
            for (candidate in candidates) {
                bmp = withContext(Dispatchers.IO) { ImageCache.load(ctx, candidate) }
                if (bmp != null) break
            }
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, modifier,
        contentScale = ContentScale.Crop, alignment = alignment)
    else Box(
        modifier.background(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xFF3A1116), Color(0xFF17171B)))),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Movie, null, tint = Color(0xFFE50914),
                modifier = Modifier.size(30.dp))
            if (fallbackText.isNotBlank())
                Text(fallbackText, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
    }
}

@Composable
fun App() {
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    remember { FrameCache.clearIfUpdated(appCtx); true }
    val ctx = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var smartReturn by remember { mutableStateOf<Screen>(Screen.Home) }
    // پشته برگشت جزئیات: مبدأ دقیق هر عنوان نگه داشته می‌شود؛ تقویم و
    // باکس‌آفیس به همان بخش برمی‌گردند و عنوان مرتبط هم یک‌به‌یک عقب می‌رود.
    var detailBackStack by remember { mutableStateOf<List<Screen>>(emptyList()) }
    var homeRefresh by remember { mutableStateOf(0) }
    val calendarUiState = remember { CalendarUiState() }
    val boxOfficeUiState = remember { BoxOfficeUiState() }
    fun openDetail(movie: Movie, season: Int = 0, episode: Int = 0) {
        detailBackStack = pushDetailOrigin(detailBackStack, screen)
        screen = Screen.Detail(movie, season, episode)
    }
    fun backFromDetail() {
        val (previous, remaining) = popDetailOrigin(detailBackStack)
        detailBackStack = remaining
        if (previous == null || previous is Screen.Home) {
            homeRefresh++
            screen = Screen.Home
        } else {
            screen = previous
        }
    }
    fun openSmart(movie: Movie, season: Int = 0, episode: Int = 0) {
        smartReturn = screen
        screen = Screen.SmartNotification(movie, season, episode)
    }
    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        runCatching { FavNotify.schedule(ctx) }
        runCatching { FrameDownloads.recover(ctx) }
        runCatching {
            if (!FavNotify.hasPermission(ctx) &&
                android.os.Build.VERSION.SDK_INT >= 33)
                notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // باز کردن مستقیم عنوان از لینک اشتراک‌گذاری frame://title/...
    LaunchedEffect(Unit) {
        val pendingId = Prefs.get(ctx, "pending_title_id")
        if (pendingId.isNotBlank()) {
            val pendingTv = Prefs.get(ctx, "pending_title_type") == "tv"
            val pendingName = Prefs.get(ctx, "pending_title_name")
            Prefs.set(ctx, "pending_title_id", "")
            val found = try {
                withContext(Dispatchers.IO) {
                    if (pendingId.startsWith("tmdb"))
                        Api.tmdbById(Prefs.tmdbKey(ctx), pendingId, pendingTv)
                    else {
                        val hits = CCloud.catalogSearch(pendingName)
                        hits.firstOrNull { it.id == pendingId } ?: hits.firstOrNull()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { null }
            if (found != null) screen = Screen.Detail(found)
            else Toast.makeText(ctx, "این عنوان پیدا نشد", Toast.LENGTH_SHORT).show()
        }
    }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var updateRunning by remember { mutableStateOf(false) }
    // پاپ‌آپ به‌روزرسانی مثل بقیه اپ‌های محمد: نسخه جدید با دکمه دانلود/بعداً
    var updateDialog by remember { mutableStateOf<Api.Release?>(null) }
    var updateInfoDialog by remember { mutableStateOf<String?>(null) }
    var updatePct by remember { mutableStateOf(-1) }
    fun downloadUpdate(rel: Api.Release) {
        if (updateRunning) return
        updateRunning = true; updatePct = 0
        scope.launch {
            try {
                val dest = File(ctx.cacheDir, "frame-update-${rel.version}.apk")
                // فایل‌های آپدیت نسخه‌های قبلی پاک شوند تا APK قدیمی اشتباهی نصب نشود
                withContext(Dispatchers.IO) {
                    ctx.cacheDir.listFiles()?.filter {
                        it.name.startsWith("frame-update-") && it.name != dest.name && it.name != dest.name + ".part"
                    }?.forEach { it.delete() }
                    // اگر APK کاملِ همین نسخه از قبل هست ولی نسخه‌اش نمی‌خواند، حذفش کن
                    if (dest.exists()) {
                        val info = ctx.packageManager.getPackageArchiveInfo(dest.absolutePath, 0)
                        if (info?.versionName == null || Api.compareVersions(info.versionName!!, rel.version) != 0) dest.delete()
                    }
                }
                updateMsg = "نسخه ${rel.version} در حال دانلود… ۰٪"
                val err = withContext(Dispatchers.IO) {
                    Api.downloadWithResume(rel.url, dest, rel.size) { done, total ->
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        scope.launch {
                            updatePct = pct
                            updateMsg = "نسخه ${rel.version} در حال دانلود… ٪$pct (${done / 1048576} از ${total / 1048576} مگابایت)"
                        }
                    }
                }
                if (err != null) {
                    updateMsg = "دانلود به‌روزرسانی ناموفق بود: $err"
                    updateInfoDialog = updateMsg; return@launch
                }
                // قبل از نصب، نسخه واقعی داخل APK چک شود؛ اگر با ریلیز نمی‌خواند نصب نکن
                val apkInfo = ctx.packageManager.getPackageArchiveInfo(dest.absolutePath, 0)
                val apkVersion = apkInfo?.versionName
                val apkCode = if (android.os.Build.VERSION.SDK_INT >= 28) apkInfo?.longVersionCode ?: 0L
                              else (apkInfo?.versionCode ?: 0).toLong()
                if (apkVersion == null || Api.compareVersions(apkVersion, rel.version) != 0 ||
                    Api.compareVersions(apkVersion, BuildConfig.VERSION_NAME) <= 0 || apkCode <= BuildConfig.VERSION_CODE) {
                    withContext(Dispatchers.IO) { dest.delete(); File(dest.absolutePath + ".part").delete() }
                    updateMsg = "فایل دانلودشده نسخه ${apkVersion ?: "نامشخص"} بود، نه ${rel.version}؛ پاک شد. دوباره «بررسی به‌روزرسانی» را بزن"
                    updateInfoDialog = updateMsg; return@launch
                }
                updateMsg = "دانلود کامل شد؛ نصب را تأیید کن"
                updateDialog = null
                if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
                    updateMsg = "دانلود کامل شد؛ اول اجازه نصب از فریم را بده، بعد دوباره «بررسی به‌روزرسانی» را بزن"
                    updateInfoDialog = updateMsg
                    ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return@launch
                }
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", dest)
                ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                updateMsg = "دانلود به‌روزرسانی ناموفق بود؛ دوباره تلاش کن"
                updateInfoDialog = updateMsg
            } finally { updateRunning = false; updatePct = -1 }
        }
    }
    fun checkUpdate(manual: Boolean) {
        // بتا جدا از فریم اصلی نصب می‌شود؛ بررسی به‌روزرسانی خاموش است تا
        // APK پکیج اصلی روی بتا نصب نشود.
        if (manual) updateInfoDialog =
            "این نسخه بتای جداگانه است (${BuildConfig.VERSION_NAME})؛ به‌روزرسانی خودکار در بتا خاموش است."
    }
    LaunchedEffect(Unit) {
        checkUpdate(false)
        if (Account.isLoggedIn(ctx)) try {
            withContext(Dispatchers.IO) {
                Account.refreshProfile(ctx); Account.pullAndMerge(ctx)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* همگام‌سازی ناموفق نباید اپ را ببندد */ }
    }

    // قسمت بعدی خودکار: منبع قسمت بعد را پیدا و پخش کن
    var playNextRunning by remember { mutableStateOf(false) }
    fun playNextEpisode(req: PlayReq) {
        if (playNextRunning) return
        playNextRunning = true
        val show = req.movie
        scope.launch {
            try {
                Toast.makeText(ctx, "در حال پیدا کردن قسمت بعدی…", Toast.LENGTH_LONG).show()
                val candidates = listOf(req.season to req.episode + 1, req.season + 1 to 1)
                for ((s, e) in candidates) {
                    val sources = try {
                        withContext(Dispatchers.IO) {
                            Api.episodeSources(show, s, e, Prefs.torrentEnabled(ctx)) }
                    } catch (ex: CancellationException) { throw ex }
                    catch (ex: Exception) { emptyList() }
                    val prefQ = Prefs.defaultQuality(ctx)
                    val best = sources.filter { it.isDirect }.minByOrNull { src ->
                        val q = Regex("(2160|1440|1080|720|576|480|360)").find(src.quality)?.value?.toIntOrNull() ?: 0
                        if (prefQ == "auto") -q else kotlin.math.abs(q - (prefQ.toIntOrNull() ?: 1080))
                    } ?: sources.firstOrNull { it.seeds > 0 } ?: sources.firstOrNull()
                    if (best != null) {
                        // کاربر وسط جستجو برگشته باشد، او را به زور به پلیر نبر
                        if (screen is Screen.Player) screen = Screen.Player(PlayReq(
                            show, best, null, null, "فصل $s قسمت $e", s, e,
                            sources = sources))
                        return@launch
                    }
                }
                if (screen is Screen.Player) {
                    Toast.makeText(ctx, "قسمت بعدی پیدا نشد", Toast.LENGTH_LONG).show()
                    screen = Screen.Detail(show)
                }
            } finally { playNextRunning = false }
        }
    }

    // شروع برنامه: نصب تازه معرفی + پرسشنامه؛ کاربر قدیمی بدون سلیقه یا با
    // هوش مصنوعی خاموش فقط پرسشنامه چندصفحه‌ای را یک بار می‌بیند. اگر سلیقه
    // دارد و هوش مصنوعی روشن است، تکرار نمی‌شود و از تنظیمات ویرایش می‌کند.
    val questionnaireOnly = remember { Prefs.onboardingDone(ctx) }
    var showOnboarding by remember {
        mutableStateOf(Prefs.shouldShowTasteQuestionnaire(ctx))
    }
    if (showOnboarding) {
        OnboardingScreen(questionnaireOnly = questionnaireOnly) {
            showOnboarding = false
            homeRefresh++
        }
        return
    }
    var showSplash by remember { mutableStateOf(true) }
    // صفحه لودینگ: وضعیت اتصال سنجیده می‌شود؛ TMDB باز نشد یعنی حالت بدون فیلترشکن
    LaunchedEffect(Unit) {
        val started = System.currentTimeMillis()
        try {
            withContext(Dispatchers.IO) { Api.probeMode(Prefs.tmdbKey(ctx)) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* سنجش شبکه ناموفق نباید ورود را ببندد */ }
        val wait = 1200 - (System.currentTimeMillis() - started)
        if (wait > 0) delay(wait)
        showSplash = false
    }
    // با تغییر شبکه (روشن/خاموش شدن فیلترشکن) حالت دوباره سنجیده می‌شود
    DisposableEffect(Unit) {
        val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as android.net.ConnectivityManager
        // سنجش‌های هم‌زمان شبکه: فقط نتیجه آخرین رویداد اعمال شود،
        // وگرنه سنجش قدیمیِ دیررس حالت را برعکس می‌کند.
        val probeGen = java.util.concurrent.atomic.AtomicInteger(0)
        fun reprobe() {
            val gen = probeGen.incrementAndGet()
            scope.launch {
                val before = Api.iranMode
                try {
                    withContext(Dispatchers.IO) { Api.probeMode(Prefs.tmdbKey(ctx)) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { return@launch }
                if (gen == probeGen.get() && Api.iranMode != before) homeRefresh++
            }
        }
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = reprobe()
            override fun onLost(network: android.net.Network) = reprobe()
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }
    if (showSplash) { SplashScreen(); return }
    updateDialog?.let { rel ->
        Dialog(onDismissRequest = { if (!updateRunning) updateDialog = null }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF141418))
                .border(1.dp, Color(0xFF26262E), RoundedCornerShape(24.dp))
                .padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(76.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFF2B35), Color(0xFF8F0E16)))),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Download, null, tint = Color.White,
                        modifier = Modifier.size(38.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text("نسخه جدید ${rel.version} آماده است", color = Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 21.sp,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(9.dp))
                Box(Modifier.clip(RoundedCornerShape(9.dp)).background(Color(0xFF2A0D10))
                    .border(1.dp, Color(0xFF6E1A22), RoundedCornerShape(9.dp))
                    .padding(horizontal = 12.dp, vertical = 3.dp)) {
                    Text("v${rel.version}", color = Color(0xFFFF3B47), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text("بهبود کیفیت پخش، رفع اشکال‌ها و تجربه‌ای روان‌تر از فریم را تجربه کنید." +
                    if (rel.size > 0) " حجم دانلود: ${rel.size / 1048576} مگابایت." else "",
                    color = Color(0xFFB9B9C0), fontFamily = Vazir, fontSize = 14.sp,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                listOf(Icons.Filled.AutoAwesome to "پخش پایدارتر و روان‌تر",
                    Icons.Filled.BugReport to "رفع اشکال‌های جزئی",
                    Icons.Filled.Bolt to "عملکرد بهتر و سرعت بیشتر").forEach { (icon, label) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = Color(0xFFFF3B47), modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(label, color = Color(0xFFE6E6EA), fontFamily = Vazir, fontSize = 14.sp)
                    }
                    HorizontalDivider(color = Color(0xFF232329))
                }
                if (updatePct >= 0) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(progress = { updatePct / 100f },
                        Modifier.fillMaxWidth(), color = Red)
                    Text("در حال دانلود… ٪$updatePct", color = Silver, fontFamily = Vazir,
                        fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(18.dp))
                Button(onClick = { downloadUpdate(rel) }, enabled = !updateRunning,
                    modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                    Text(if (updateRunning) "در حال دانلود…" else "به‌روزرسانی",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Filled.Download, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { updateDialog = null }, enabled = !updateRunning,
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A30))) {
                    Text("بعداً", color = Color(0xFFC9C9CF), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
    updateInfoDialog?.let { info ->
        AlertDialog(onDismissRequest = { updateInfoDialog = null }, containerColor = Card,
            title = { Text("به‌روزرسانی", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold) },
            text = { Text(info, color = Silver, fontFamily = Vazir) },
            confirmButton = {
                Button(onClick = { updateInfoDialog = null },
                    colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                    Text("باشه", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            })
    }
    // برگشت از تب‌های جستجو/کتابخانه/فریم من اول به خانه می‌رود؛ روی خانه رفتار پیش‌فرض
    // سیستم (خروج از اپ) است و برگشت جزئیات/پلیر مثل قبل می‌ماند.
    BackHandler(enabled = screen is Screen.Search || screen is Screen.Downloads ||
        screen is Screen.Settings || screen is Screen.Detail || screen is Screen.SmartSearch ||
        screen is Screen.Notifications || screen is Screen.Calendar ||
        screen is Screen.BoxOffice || screen is Screen.SmartNotification) {
        when {
            screen is Screen.SmartNotification -> screen = smartReturn
            screen is Screen.Detail -> backFromDetail()
            else -> {
                detailBackStack = emptyList()
                homeRefresh++; screen = Screen.Home
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(bottom = if (screen is Screen.Player) 0.dp else 84.dp)) {
            when (val s = screen) {
                is Screen.Home -> HomeScreen(homeRefresh,
                    open = { openDetail(it) },
                    seeAll = { spec, movies, entries -> screen = Screen.SeeAll(spec, movies, entries) },
                    requireLogin = { screen = Screen.Settings },
                    openNotifications = { screen = Screen.Notifications },
                    openSmartSearch = { screen = Screen.SmartSearch },
                    resume = { entry ->
                        screen = Screen.Player(PlayReq(entry.movie,
                            Source(entry.sourceName, "", "", 0, 0,
                                if (entry.magnet.startsWith("http")) "" else entry.magnet, "",
                                url = if (entry.magnet.startsWith("http")) entry.magnet else ""),
                            null, null, entry.epLabel, entry.season, entry.episode,
                            entry.positionMs))
                    })
                is Screen.SeeAll -> key(s.spec) { SeeAllScreen(s.spec, s.initial,
                    onBack = { screen = Screen.Home },
                    open = { m ->
                        val entry = s.continueEntries.firstOrNull { it.movie.id == m.id }
                        if (entry != null) screen = Screen.Player(PlayReq(entry.movie,
                            Source(entry.sourceName, "", "", 0, 0,
                                if (entry.magnet.startsWith("http")) "" else entry.magnet, "",
                                url = if (entry.magnet.startsWith("http")) entry.magnet else ""),
                            null, null, entry.epLabel, entry.season, entry.episode,
                            entry.positionMs))
                        else openDetail(m)
                    }) }
                is Screen.Search -> SearchScreen(open = { openDetail(it) },
                    openSmartSearch = { screen = Screen.SmartSearch })
                is Screen.SmartSearch -> SmartSearchScreen(
                    open = { openDetail(it) },
                    onBack = { screen = Screen.Home })
                is Screen.Calendar -> CalendarScreen(
                    openDetail = { movie, season, episode ->
                        openDetail(movie, season, episode)
                    },
                    openSmart = { movie, season, episode ->
                        openSmart(movie, season, episode)
                    },
                    openBoxOffice = { screen = Screen.BoxOffice },
                    state = calendarUiState)
                is Screen.BoxOffice -> BoxOfficeScreen(
                    openDetail = { openDetail(it) },
                    openSmart = { openSmart(it) },
                    openCalendar = { screen = Screen.Calendar },
                    state = boxOfficeUiState)
                is Screen.SmartNotification -> SmartNotificationScreen(
                    s.movie, s.season, s.episode,
                    onBack = { screen = smartReturn })
                is Screen.Downloads -> DownloadsScreen(
                    playLocal = { entry ->
                        screen = Screen.Player(PlayReq(
                            entry.movieSnapshot(),
                            null, File(entry.filePath),
                            entry.subtitlePath.takeIf { it.isNotBlank() }
                                ?.let { File(it) }?.takeIf { it.exists() },
                            epLabel = if (entry.season > 0 && entry.episode > 0)
                                "فصل ${entry.season} قسمت ${entry.episode}" else "",
                            season = entry.season, episode = entry.episode))
                    },
                    open = { openDetail(it) },
                    resume = { entry ->
                        screen = Screen.Player(PlayReq(entry.movie,
                            Source(entry.sourceName, "", "", 0, 0,
                                if (entry.magnet.startsWith("http")) "" else entry.magnet, "",
                                url = if (entry.magnet.startsWith("http")) entry.magnet else ""),
                            null, null, entry.epLabel, entry.season, entry.episode,
                            entry.positionMs))
                    },
                    requireLogin = { screen = Screen.Settings },
                    openSmart = { openSmart(it) })
                is Screen.Settings -> MyFrameScreen(updateMsg) { checkUpdate(true) }
                is Screen.Notifications -> NotificationsScreen(
                    onBack = { homeRefresh++; screen = Screen.Home },
                    requireLogin = { screen = Screen.Settings },
                    open = { openDetail(it) })
                // key: رفتن از یک عنوان به عنوان مرتبط نباید وضعیت عنوان قبلی
                // (منبع‌ها، فصل/قسمت، رأی، علاقه‌مندی) را روی عنوان تازه نگه دارد.
                is Screen.Detail -> key(s.movie.id, s.initialSeason, s.initialEpisode) {
                    DetailScreen(s.movie, s.initialSeason, s.initialEpisode,
                        onBack = { backFromDetail() },
                        requireLogin = { screen = Screen.Settings },
                        open = { openDetail(it) },
                        openSmart = { movie, season, episode ->
                            openSmart(movie, season, episode)
                        }) { req ->
                        screen = Screen.Player(req)
                    }
                }
                is Screen.Player -> key(s.req.movie.id, s.req.season, s.req.episode,
                    s.req.source?.url, s.req.source?.magnet, s.req.localFile?.path) {
                    PlayerScreen(s.req,
                    // برگشت از پلیر به صفحه همان فیلم/سریال می‌رود، نه خانه؛
                    // برای فایل دانلودشده محلی که صفحه جزئیات ندارد، به دانلودها برمی‌گردد.
                    onBack = {
                        screen = if (s.req.localFile != null) Screen.Downloads
                            else Screen.Detail(s.req.movie, s.req.season, s.req.episode)
                    },
                    onEnded = {
                        if (s.req.movie.isTv && s.req.season > 0) playNextEpisode(s.req)
                        else { homeRefresh++; screen = Screen.Home }
                    }) }
            }
        }
        if (screen !is Screen.Player) {
            // نوار پایین شیشه‌ای شماره ۳ (انتخاب محمد): پیل شناور گرد و نیمه‌شفاف
            // با حاشیه روشن ظریف؛ فقط آیکن و برچسب آیتم فعال قرمز می‌شوند.
            val pillShape = RoundedCornerShape(32.dp)
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .shadow(18.dp, pillShape, clip = false)
                    .clip(pillShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF2A2A30).copy(alpha = 0.88f),
                                Color(0xFF101014).copy(alpha = 0.82f),
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.38f),
                                Color.White.copy(alpha = 0.10f),
                            )
                        ),
                        pillShape,
                    )
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        Triple(Icons.Outlined.Home, "خانه", screen is Screen.Home),
                        Triple(Icons.Outlined.Search, "جستجو", screen is Screen.Search),
                        Triple(Icons.Outlined.CalendarMonth, "تقویم",
                            screen is Screen.Calendar || screen is Screen.BoxOffice),
                        Triple(null, "کتابخانه", screen is Screen.Downloads),
                        Triple(Icons.Outlined.Person, "فریم من", screen is Screen.Settings),
                    ).forEachIndexed { i, (icon, label, sel) ->
                        val tint = if (sel) Red else Color(0xFFD6D6DA)
                        Column(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable {
                                    detailBackStack = emptyList()
                                    when (i) {
                                        0 -> { homeRefresh++; screen = Screen.Home }
                                        1 -> screen = Screen.Search
                                        2 -> screen = Screen.Calendar
                                        3 -> screen = Screen.Downloads
                                        else -> screen = Screen.Settings
                                    }
                                }.padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            if (icon == null) {
                                LibraryShelfIcon(tint, Modifier.size(27.dp))
                            } else {
                                Icon(icon, label, tint = tint, modifier = Modifier.size(25.dp))
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(label, color = tint, fontFamily = Vazir, fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

/**
 * آیکون تأییدشده «کتابخانه»: سه جلد/پوستر روی قفسه، جلد وسط بلندتر با دکمه پخش.
 * هندسه همان گزینه ۱ طرح محمد است و با رنگ فعال/غیرفعال ناوبری رسم می‌شود.
 */
@Composable
fun LibraryShelfIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = minOf(size.width / 76f, size.height / 60f)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val stroke = Stroke(width = 5.5f * u)
        fun spine(x1: Float, y1: Float, x2: Float, y2: Float, fill: Color? = null) {
            val topLeft = Offset(cx + x1 * u, cy + y1 * u)
            val spineSize = Size((x2 - x1) * u, (y2 - y1) * u)
            val radius = CornerRadius(4f * u, 4f * u)
            if (fill != null) {
                drawRoundRect(fill, topLeft, spineSize, radius)
            }
            drawRoundRect(color, topLeft, spineSize, radius, style = stroke)
        }
        spine(-30f, -16f, -13f, 20f)
        spine(-8f, -27f, 9f, 20f,
            fill = if (color == Red) Color(0xFF780810) else color.copy(alpha = 0.18f))
        spine(14f, -16f, 30f, 20f)
        val play = Path().apply {
            moveTo(cx - 3f * u, cy - 8f * u)
            lineTo(cx - 3f * u, cy + 6f * u)
            lineTo(cx + 6f * u, cy - 1f * u)
            close()
        }
        drawPath(play, Color.White)
        drawLine(
            color = color,
            start = Offset(cx - 36f * u, cy + 27f * u),
            end = Offset(cx + 36f * u, cy + 27f * u),
            strokeWidth = 6.5f * u,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun SplashScreen() {
    // مثل ویدیوی نتفلیکس محمد: صفحه مشکی، حروف قرمز FRAME وسط صفحه با قوس ملایم،
    // اسپینر دایره‌ای قرمز زیر لوگو هنگام لود و محو شدن در پایان به سمت خانه.
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(2000, easing = LinearEasing))
    }
    val p = progress.value
    val wordAlpha = when {
        p < 0.10f -> p / 0.10f
        p > 0.86f -> (1f - (p - 0.86f) / 0.14f).coerceIn(0f, 1f)
        else -> 1f
    }
    val wordScale = 0.94f + 0.08f * FastOutSlowInEasing.transform((p / 0.55f).coerceIn(0f, 1f))
    val spinnerAlpha = when {
        p < 0.22f -> 0f
        p < 0.34f -> (p - 0.22f) / 0.12f
        p > 0.86f -> wordAlpha
        else -> 1f
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.graphicsLayer {
                        scaleX = wordScale; scaleY = wordScale; alpha = wordAlpha
                    },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    // قوس ملایم لوگو: حروف کناری پایین‌تر، حرف وسط بالاتر؛ اندازه همه حروف یکسان
                    val arcY = listOf(16f, 6f, 0f, 6f, 16f)
                    val arcRotation = listOf(-2.5f, -1.2f, 0f, 1.2f, 2.5f)
                    "FRAME".forEachIndexed { i, ch ->
                        val lp = ((p - i * 0.045f) / 0.34f).coerceIn(0f, 1f)
                        val eased = FastOutSlowInEasing.transform(lp)
                        Text(
                            ch.toString(), color = Red, fontWeight = FontWeight.Black,
                            fontSize = 66.sp, letterSpacing = 0.sp,
                            modifier = Modifier.graphicsLayer {
                                val sc = 0.72f + 0.28f * eased
                                scaleX = sc
                                scaleY = sc
                                alpha = eased
                                translationY = arcY[i] + (1f - eased) * 18f
                                rotationZ = arcRotation[i] * eased
                            })
                    }
                }
            }
            Spacer(Modifier.height(54.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(42.dp).alpha(spinnerAlpha),
                color = Red,
                trackColor = Red.copy(alpha = 0.18f),
                strokeWidth = 4.dp)
        }
    }
}

@Composable
fun MovieCard(m: Movie, modifier: Modifier = Modifier.width(132.dp), onClick: () -> Unit) {
    Column(modifier.clickable { onClick() }) {
        NetImage(m.poster, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.height(5.dp))
        Text(m.title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${if (m.isTv) "سریال • " else ""}${m.year}  ★ ${String.format("%.1f", m.rating)}",
            color = Silver, fontFamily = Vazir, fontSize = 12.sp)
    }
}

@Composable
fun RowTitle(title: String, onSeeAll: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.weight(1f))
        if (onSeeAll != null) {
            // روبه‌روی عنوان (سمت چپ در چیدمان راست‌چین)
            Row(Modifier.clickable { onSeeAll() }.padding(vertical = 4.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("مشاهده همه", color = Red, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Icon(Icons.Filled.ChevronLeft, "مشاهده همه", tint = Red, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** صفحه «مشاهده همه»: شبکه کامل ردیف با اسکرول بی‌نهایت و صفحه‌بندی TMDB/YTS */
@Composable
fun SeeAllScreen(spec: RowSpec, initial: List<Movie>, onBack: () -> Unit, open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    BackHandler { onBack() }
    var movies by remember(spec) { mutableStateOf(initial.distinctBy { it.id }) }
    var page by remember(spec) { mutableStateOf(1) }
    var totalPages by remember(spec) { mutableStateOf(Int.MAX_VALUE) }
    var loadingMore by remember(spec) { mutableStateOf(false) }
    var loadFailed by remember(spec) { mutableStateOf(false) }
    val paged = spec.tmdbPath.isNotBlank() || spec.ytsSort.isNotBlank()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    fun loadNext() {
        if (!paged || loadingMore || page >= totalPages) return
        loadingMore = true; loadFailed = false
        scope.launch {
            try {
                val next = page + 1
                val (more, total) = withContext(Dispatchers.IO) {
                    if (spec.tmdbPath.isNotBlank())
                        Api.tmdbRowPage(Prefs.tmdbKey(ctx), spec.tmdbPath, spec.isTv, next, spec.tmdbQuery)
                    else Api.ytsRowPage(spec.ytsSort, next)
                }
                if (more.isEmpty()) { loadFailed = true; if (total > 0) totalPages = total }
                else {
                    val seen = movies.map { it.id }.toHashSet()
                    movies = movies + more.filter { it.id !in seen }
                    page = next; totalPages = if (total > 0) total else next
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { loadFailed = true }
            finally { loadingMore = false }
        }
    }
    // نزدیک انتهای شبکه که رسیدیم صفحه بعد خودکار گرفته می‌شود
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            movies.isNotEmpty() && last >= movies.size - 6
        }
    }
    LaunchedEffect(nearEnd, movies.size) { if (nearEnd) loadNext() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, "برگشت", tint = Color.White)
            }
            Text(spec.title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (movies.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("چیزی پیدا نشد؛ اینترنت را چک کن و برگرد.", color = Silver, fontFamily = Vazir)
            }
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3), state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            gridItems(movies, key = { it.id }) { m ->
                MovieCard(m, Modifier.fillMaxWidth()) { open(m) }
            }
            if (paged && page < totalPages) item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (loadingMore) CircularProgressIndicator(color = Red, modifier = Modifier.size(28.dp))
                    else if (loadFailed) Text("صفحه بعد نیامد؛ برای تلاش دوباره بزن",
                        color = Red, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { loadNext() }.padding(8.dp))
                }
            }
        }
    }
}

@Composable
fun HomeScreen(refresh: Int, open: (Movie) -> Unit,
               seeAll: (RowSpec, List<Movie>, List<ContinueEntry>) -> Unit, requireLogin: () -> Unit,
               openNotifications: () -> Unit, openSmartSearch: () -> Unit,
               resume: (ContinueEntry) -> Unit) {
    val ctx = LocalContext.current
    // اول کش حافظه/دیسک: برگشت از جستجو/کتابخانه یا باز کردن دوباره اپ فوری است؛
    // اسپینر فقط وقتی می‌آید که هیچ کشی نباشد (اولین اجرا).
    val cached = remember { FrameCache.loadHome(ctx) }
    // کش هم اول روی چیدمان ثابت نشانده می‌شود؛ اگر کش قدیمی انیمه نداشته باشد،
    // جای ثابت انیمه از همان اول هست و با تازه‌سازی پر می‌شود.
    var rows by remember {
        // کش حالت دیگر (با/بدون فیلترشکن) نشان داده نمی‌شود.
        val usable = cached?.takeIf {
            it.note == (if (Api.iranMode) "iran" else "tmdb") }
        mutableStateOf(usable?.rows?.let { mergeFixedHomeRows(it, it) } ?: emptyList())
    }
    var loading by remember { mutableStateOf(rows.isEmpty()) }
    var reloading by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableStateOf(0) }
    val continueList = remember(refresh) { Library.continueList(ctx) }
    var watchlist by remember(refresh) { mutableStateOf(Library.watchlist(ctx)) }
    val heartFavorites = remember(refresh) { Library.heartFavorites(ctx) }
    var lastFetchAttempt by remember { mutableStateOf(0L) }
    var lastFetchIranMode by remember { mutableStateOf<Boolean?>(null) }
    var homeFallbackShown by remember { mutableStateOf(false) }
    // تغییر حالت فیلترشکن روی خانه: فقط وقتی حالت عوض شده تازه‌سازی شود،
    // وگرنه هر برگشت به خانه شبکه را دوباره صدا می‌زند و لود جاری را می‌کشد.
    LaunchedEffect(refresh) {
        if (lastFetchIranMode != null && lastFetchIranMode != Api.iranMode) reloadTick++
    }
    LaunchedEffect(reloadTick) {
        if (reloadTick == 0 && lastFetchAttempt > 0 &&
            lastFetchIranMode == Api.iranMode &&
            System.currentTimeMillis() - lastFetchAttempt < FrameCache.HOME_FRESH_MS) {
            loading = false; return@LaunchedEffect
        }
        // کش تازه است؟ اصلاً شبکه صدا زده نمی‌شود. وگرنه تازه‌سازی بی‌صدا در پس‌زمینه.
        // کشی که انیمهٔ پر ندارد تازه حساب نمی‌شود تا ردیف انیمه حتماً گرفته شود.
        // زدن «تلاش دوباره» (reloadTick) همیشه تازه‌سازی را اجباری می‌کند.
        if (reloadTick == 0 && cached != null &&
            // کش حالت دیگر (با/بدون فیلترشکن) تازه حساب نمی‌شود
            cached.note == (if (Api.iranMode) "iran" else "tmdb") &&
            cached.rows.any { it.first == ANIME_ROW_TITLE && it.second.isNotEmpty() } &&
            System.currentTimeMillis() - cached.at < FrameCache.HOME_FRESH_MS) {
            loading = false; return@LaunchedEffect
        }
        lastFetchAttempt = System.currentTimeMillis()
        lastFetchIranMode = Api.iranMode
        homeFallbackShown = false
        if (reloadTick > 0) reloading = true
        // ردیف‌های فعلی روی صفحه مبنای حفظ‌اند؛ تازه‌سازی خالی هیچ بخشی را پاک نمی‌کند.
        val previousRows = rows.ifEmpty { cached?.rows ?: emptyList() }
        try {
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                // حالت بدون فیلترشکن: خانه از کاتالوگ منبع دوم می‌آید.
                if (Api.iranMode) {
                    val fallback = CCloud.catalogHome()
                    if (fallback.any { it.second.isNotEmpty() }) {
                        rows = fallback
                        FrameCache.saveHome(ctx, fallback, "iran")
                        return@withContext
                    }
                }
                if (key.isNotBlank() && !Api.iranMode) {
                    // انیمه تا ۳ بار تلاش می‌کند؛ بار سوم بدون فیلتر حداقل رأی.
                    suspend fun fetchAnime(): List<Movie> {
                        val queries = listOf(ANIME_QUERY, ANIME_QUERY, ANIME_FALLBACK_QUERY)
                        for ((attempt, query) in queries.withIndex()) {
                            val result = Api.tmdbRowPage(key, "discover/tv", true, 1, query).first
                            if (result.isNotEmpty()) return result
                            if (attempt < queries.lastIndex) delay(700)
                        }
                        return emptyList()
                    }
                    // هر ۷ ردیف ثابت موازی گرفته می‌شوند، نه یکی‌یکی؛ ردیف خالی
                    // حذف نمی‌شود، در ادغام با کش جای ثابتش حفظ می‌شود.
                    val fresh = coroutineScope {
                        listOf(
                            async { "ترند فیلم هفته" to Api.tmdbRow(key, "trending/movie/week") },
                            async { "ترند سریال هفته" to Api.tmdbTvRow(key, "trending/tv/week") },
                            async { ANIME_ROW_TITLE to fetchAnime() },
                            async { "محبوب‌ترین فیلم‌ها" to Api.tmdbRow(key, "movie/popular") },
                            async { "محبوب‌ترین سریال‌ها" to Api.tmdbTvRow(key, "tv/popular") },
                            async { "بهترین امتیاز فیلم‌ها" to Api.tmdbRow(key, "movie/top_rated") },
                            async { "بهترین امتیاز سریال‌ها" to Api.tmdbTvRow(key, "tv/top_rated") },
                        ).awaitAll()
                    }
                    if (fresh.any { it.second.isNotEmpty() }) {
                        val merged = mergeFixedHomeRows(fresh, previousRows)
                        rows = merged
                        // فقط ردیف‌های پر کش می‌شوند؛ انیمهٔ کش‌شده در merged هست،
                        // پس کش هیچ‌وقت بدون انیمه بازنویسی نمی‌شود.
                        FrameCache.saveHome(ctx, merged.filter { it.second.isNotEmpty() },
                        "tmdb")
                        return@withContext
                    }
                }
                val ytsRows = coroutineScope {
                    listOf(
                        async { "پردانلودترین‌ها" to Api.ytsRow("download_count") },
                        async { "بهترین امتیازها" to Api.ytsRow("rating") },
                        async { "محبوب‌ترین‌ها" to Api.ytsRow("like_count") },
                        async { "تازه‌ترین‌ها" to Api.ytsRow("date_added") },
                    ).awaitAll()
                }
                if (ytsRows.any { it.second.isNotEmpty() }) {
                    // YTS جایگزین هم انیمهٔ کش‌شده را پاک نمی‌کند.
                    val cachedAnime = previousRows.filter { it.first == ANIME_ROW_TITLE }
                    val merged = mergeFixedHomeRows(ytsRows, cachedAnime)
                    rows = merged
                    FrameCache.saveHome(ctx, merged.filter { it.second.isNotEmpty() },
                        "tmdb")
                } else if (rows.isEmpty() && !homeFallbackShown) {
                    // هیچ داده‌ای نیامد؛ بخش ثابت انیمه با دکمه تلاش دوباره می‌ماند.
                    rows = mergeFixedHomeRows(emptyList(), previousRows)
                }
                // اگر شبکه قطع بود و کش داریم، همان کش روی صفحه می‌ماند.
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* کش روی صفحه می‌ماند */ }
        finally {
            loading = false
            reloading = false
        }
    }
    // اگر بخش‌های خانه تا دو دقیقه از مسیر اصلی/دامنه نیامدند، خانه خالی
    // نمی‌ماند: کاتالوگ دوم با همان پاک‌سازی خودمان (حذف غیرسینمایی‌ها و
    // خلاصه/بازیگران تمیز در parseItem) تغذیه می‌شود، نه متن خام منبع.
    LaunchedEffect(reloadTick) {
        delay(120_000)
        if (rows.any { it.second.isNotEmpty() }) return@LaunchedEffect
        val fallback = withContext(Dispatchers.IO) {
            runCatching { CCloud.catalogHome() }.getOrDefault(emptyList())
        }.map { (title, movies) ->
            title to movies.filterNot { CCloud.isJunk(it) }
        }.filter { it.second.isNotEmpty() }
        if (fallback.isNotEmpty() && rows.none { it.second.isNotEmpty() }) {
            homeFallbackShown = true
            rows = fallback
            loading = false
            reloading = false
            FrameCache.saveHome(ctx, fallback, "iran")
        }
    }
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Red)
                Text("در حال گرفتن فیلم‌ها…", color = Silver, fontFamily = Vazir)
            }
        }
        return
    }
    // پوسترهای ابتدای هر ردیف با کمی تأخیر پیش‌بارگذاری می‌شوند؛
    // اول پوسترهای روی صفحه، بعد بقیه برای اسکرول روان.
    LaunchedEffect(rows) {
        if (rows.isNotEmpty()) {
            delay(2500)
            withContext(Dispatchers.IO) {
                ImageCache.prefetch(ctx, rows.flatMap { r -> r.second.take(10).map { it.poster } })
            }
        }
    }
    // آیتم‌های غیرسینمایی کاتالوگ (آموزش زبان/به‌روزرسانی) حتی از کش قدیمی هم نیایند
    val displayRows = rows.map { (t, movies) -> t to movies.filterNot { CCloud.isJunk(it) } }
    val hero = displayRows.firstOrNull { it.second.isNotEmpty() }?.second?.firstOrNull()
    // جای اسکرول خانه هم بین تب‌ها حفظ می‌شود
    val rememberedHomeState = rememberLazyListState()
    val listState = FrameCache.homeListState ?: rememberedHomeState.also { FrameCache.homeListState = it }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("FRAME", color = Red, fontWeight = FontWeight.Black, fontSize = 27.sp,
                    letterSpacing = 1.sp)
                Spacer(Modifier.width(8.dp))
                Column {
                    Box(Modifier.align(Alignment.End).clip(RoundedCornerShape(4.dp)).background(Red)
                        .padding(horizontal = 4.dp, vertical = 1.dp)) {
                        Text("BETA", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 8.sp)
                    }
                    Text("خانه", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = openSmartSearch) {
                    Icon(Icons.Filled.AutoAwesome, "جستجوی هوشمند", tint = Color(0xFFFF3B47))
                }
                Box(Modifier.clickable { openNotifications() }) {
                    Icon(Icons.Filled.Notifications, "اعلان‌ها", tint = Color.White)
                    val unread = remember(refresh) { FavNotify.unread(ctx) }
                    if (unread > 0) Box(Modifier.align(Alignment.TopEnd).size(17.dp)
                        .clip(CircleShape).background(Red),
                        contentAlignment = Alignment.Center) {
                        Text("$unread", color = Color.White, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (continueList.isNotEmpty()) item {
            RowTitle("ادامه تماشا") { seeAll(RowSpec("ادامه تماشا"), continueList.map { it.movie }, continueList) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(continueList) { e ->
                    Column(Modifier.width(160.dp).clickable { resume(e) }) {
                        Box {
                            NetImage(e.movie.backdrop.ifBlank { e.movie.poster },
                                Modifier.width(160.dp).height(95.dp).clip(RoundedCornerShape(10.dp)))
                            Icon(Icons.Filled.PlayCircle, null, tint = Color.White,
                                modifier = Modifier.align(Alignment.Center).size(40.dp))
                        }
                        if (e.durationMs > 0) LinearProgressIndicator(
                            progress = { (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) },
                            modifier = Modifier.width(160.dp).padding(top = 4.dp), color = Red)
                        Text(e.movie.title + if (e.epLabel.isNotBlank()) " • ${e.epLabel}" else "",
                            color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (watchlist.isNotEmpty()) item {
            RowTitle("لیست تماشای من") { seeAll(RowSpec("لیست تماشای من"), watchlist, emptyList()) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(watchlist) { m -> MovieCard(m) { open(m) } }
            }
        }
        if (hero != null) item {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .height(500.dp).clip(RoundedCornerShape(18.dp))
                .clickable { open(hero) }) {
                NetImage(hero.backdrop.ifBlank { hero.poster }, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))))
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    // عنوان فارسی بلند: فونت کوچک‌تر + ارتفاع خط کافی تا خط‌ها روی هم نیفتند
                    val heroTitleSize = when {
                        hero.title.length > 34 -> 27.sp
                        hero.title.length > 22 -> 32.sp
                        else -> 38.sp
                    }
                    Text(hero.title, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = heroTitleSize,
                        lineHeight = heroTitleSize * 1.45f, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text("${hero.year}  ★ ${String.format("%.1f", hero.rating)}  ${hero.genres.joinToString("، ")}",
                        color = Silver, fontFamily = Vazir)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { open(hero) }, shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White)) {
                            Icon(Icons.Filled.PlayArrow, null, tint = Color.Black)
                            Text("پخش", color = Color.Black, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                        }
                        var heroWatch by remember(hero.id, watchlist) {
                            mutableStateOf(Library.isWatchlisted(ctx, hero))
                        }
                        Button(onClick = {
                            heroWatch = Library.toggleWatchlist(ctx, hero)
                            watchlist = Library.watchlist(ctx)
                            Toast.makeText(ctx,
                                if (heroWatch) "به لیست تماشا اضافه شد" else "از لیست تماشا حذف شد",
                                Toast.LENGTH_SHORT).show()
                        }, shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (heroWatch) Red else Color(0xCC333333))) {
                            Icon(Icons.Filled.Bookmark, null,
                                tint = Color.White)
                            Text("لیست تماشا", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        // ردیف پیشنهاد هوش مصنوعی: جای ثابت بعد از هیرو و قبل از ردیف‌های ثابت؛
        // جای انیمه (سومین ردیف TMDB) را نمی‌گیرد و حذفش نمی‌کند.
        item {
            AiRecommendationsRow(open, heartFavorites, watchlist, continueList)
        }
        // چیدمان ثابت ردیف‌ها؛ انیمه همیشه هست و اگر خالی باشد
        // عنوانش با دکمه تلاش دوباره می‌ماند و بی‌صدا حذف نمی‌شود.
        items(displayRows.distinctBy { it.first }.filter { (t, movies) ->
            movies.isNotEmpty() || t == ANIME_ROW_TITLE
        }, key = { it.first }) { (title, movies) ->
            if (title == ANIME_ROW_TITLE && movies.isEmpty()) {
                RowTitle(title)
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Card)
                    .clickable(enabled = !reloading) { reloadTick++ }
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (reloading) CircularProgressIndicator(
                            color = Red, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.Refresh, "تلاش دوباره", tint = Red,
                            modifier = Modifier.size(20.dp))
                        Text(if (reloading) "در حال گرفتن انیمه‌ها…"
                             else "انیمه‌ها نیامد؛ برای تلاش دوباره بزن",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            } else {
                RowTitle(title) {
                    seeAll(HOME_ROW_SPECS[title] ?: RowSpec(title), movies, emptyList())
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(movies) { m -> MovieCard(m) { open(m) } }
                }
            }
        }
        if (displayRows.none { it.second.isNotEmpty() }) item {
            Text("فیلم‌ها نیامد؛ اینترنت را چک کن و اپ را دوباره باز کن.", color = Silver,
                fontFamily = Vazir, modifier = Modifier.padding(24.dp))
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

// آی‌دی ژانر فیلم و سریال در TMDB فرق دارد؛ قبلاً یک فهرست مشترک بود و اکشن/ترسناک/
// علمی‌تخیلی/ماجراجویی/هیجانیِ سریال همیشه صفر نتیجه می‌داد (زنده تأیید شد).
val GENRES_MOVIE = listOf(
    "همه" to 0, "اکشن" to 28, "کمدی" to 35, "درام" to 18, "ترسناک" to 27,
    "علمی‌تخیلی" to 878, "جنایی" to 80, "انیمیشن" to 16, "ماجراجویی" to 12,
    "عاشقانه" to 10749, "هیجانی" to 53, "فانتزی" to 14, "خانوادگی" to 10751,
    "تاریخی" to 36, "جنگی" to 10752, "معمایی" to 9648, "مستند" to 99, "وسترن" to 37,
)
val GENRES_TV = listOf(
    "همه" to 0, "اکشن و ماجراجویی" to 10759, "کمدی" to 35, "درام" to 18,
    "معمایی" to 9648, "علمی‌تخیلی و فانتزی" to 10765, "جنایی" to 80,
    "انیمیشن" to 16, "خانوادگی" to 10751, "جنگی و سیاسی" to 10768,
    "مستند" to 99, "وسترن" to 37, "کودک" to 10762, "اخبار" to 10763, "رئالیتی" to 10764,
)
val YTS_GENRES = mapOf(28 to "action", 35 to "comedy", 18 to "drama", 27 to "horror",
    878 to "sci-fi", 80 to "crime", 16 to "animation", 12 to "adventure",
    10749 to "romance", 53 to "thriller")

@Composable
fun FilterChips(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, label ->
            FilterChip(selected = i == selected, onClick = { onPick(i) },
                label = { Text(label, fontFamily = Vazir) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Red, selectedLabelColor = Color.White,
                    labelColor = Silver))
        }
    }
}


data class GenreCard(val label: String, val params: String, val c1: Long, val c2: Long, val icon: androidx.compose.ui.graphics.vector.ImageVector)

val GENRE_CARDS = listOf(
    GenreCard("درام", "&with_genres=18", 0xFF3A2A1A, 0xFF120D08, Icons.Filled.TheaterComedy),
    GenreCard("عاشقانه", "&with_genres=10749", 0xFF5A1020, 0xFF16060B, Icons.Filled.Favorite),
    GenreCard("کمدی", "&with_genres=35", 0xFF6B4A00, 0xFF1A1200, Icons.Filled.EmojiEmotions),
    GenreCard("فیلم کوتاه", "&with_runtime.lte=40", 0xFF4A2A10, 0xFF140B05, Icons.Filled.Movie),
    GenreCard("جنایی", "&with_genres=80", 0xFF40101A, 0xFF0E0508, Icons.Filled.LocalPolice),
    GenreCard("هیجان‌انگیز", "&with_genres=53", 0xFF0A2A44, 0xFF040E18, Icons.Filled.Bolt),
    GenreCard("خانوادگی", "&with_genres=10751", 0xFF4A3410, 0xFF161006, Icons.Filled.FamilyRestroom),
    GenreCard("فانتزی", "&with_genres=14", 0xFF34104A, 0xFF0E0518, Icons.Filled.AutoAwesome),
    GenreCard("اکشن", "&with_genres=28", 0xFF5A1808, 0xFF180602, Icons.Filled.SportsMartialArts),
    GenreCard("علمی‌تخیلی", "&with_genres=878", 0xFF082A4A, 0xFF020E1C, Icons.Filled.RocketLaunch),
    GenreCard("ماجراجویی", "&with_genres=12", 0xFF0E3A2A, 0xFF04120C, Icons.Filled.Explore),
    GenreCard("انیمیشن", "&with_genres=16", 0xFF144A5A, 0xFF06161C, Icons.Filled.Animation),
    GenreCard("انیمه", "&with_genres=16&with_original_language=ja", 0xFF4A1044, 0xFF16051A, Icons.Filled.Star),
    GenreCard("جنگی", "&with_genres=10752", 0xFF2E3418, 0xFF0C0E06, Icons.Filled.Shield),
    GenreCard("ترسناک", "&with_genres=27", 0xFF1A1A22, 0xFF050508, Icons.Filled.Nightlight),
    GenreCard("زندگی‌نامه", "&with_genres=36&with_keywords=5565", 0xFF3A3018, 0xFF120E06, Icons.Filled.Person),
    GenreCard("موزیکال", "&with_genres=10402", 0xFF44104A, 0xFF14041C, Icons.Filled.MusicNote),
    GenreCard("کلاسیک", "&primary_release_date.lte=1969-12-31&sort_by=vote_average.desc", 0xFF33302A, 0xFF100E0A, Icons.Filled.History),
    GenreCard("ایرانی", "&with_original_language=fa", 0xFF0E4428, 0xFF04160C, Icons.Filled.Flag),
    GenreCard("کودک و نوجوان", "&with_genres=10751,16&certification_country=US&certification.lte=PG", 0xFF14506B, 0xFF061A22, Icons.Filled.ChildCare),
    GenreCard("تاریخی", "&with_genres=36", 0xFF44331A, 0xFF161006, Icons.Filled.AccountBalance),
    GenreCard("ورزشی", "&with_keywords=6075", 0xFF0E4A1E, 0xFF041608, Icons.Filled.SportsSoccer),
    GenreCard("مستند", "&with_genres=99", 0xFF24384A, 0xFF0A121A, Icons.Filled.Videocam),
    GenreCard("معمایی", "&with_genres=9648", 0xFF1E1E3A, 0xFF08081A, Icons.Filled.Psychology),
    GenreCard("وسترن", "&with_genres=37", 0xFF5A3410, 0xFF1C1004, Icons.Filled.Landscape),
    GenreCard("موزیک", "&with_genres=10402", 0xFF2A104A, 0xFF0E041C, Icons.Filled.LibraryMusic),
)

@Composable
fun GenreCardView(g: GenreCard, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(104.dp).clip(RoundedCornerShape(18.dp))
        .background(Brush.horizontalGradient(listOf(Color(g.c1), Color(g.c2))))
        .clickable { onClick() }) {
        // نوار فیلم سینمایی
        Column(Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(5) {
                Box(Modifier.width(14.dp).height(9.dp).clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.28f)))
            }
        }
        Icon(g.icon, null, tint = Color.White.copy(alpha = 0.20f),
            modifier = Modifier.size(84.dp).align(Alignment.BottomStart).padding(start = 22.dp))
        Box(Modifier.fillMaxSize().background(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))))
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
            horizontalAlignment = Alignment.End) {
            Text(g.label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 21.sp)
            Box(Modifier.padding(top = 5.dp).width(44.dp).height(3.dp)
                .clip(RoundedCornerShape(2.dp)).background(Red))
        }
    }
}

@Composable
fun SearchScreen(open: (Movie) -> Unit, openSmartSearch: () -> Unit) {
    val ctx = LocalContext.current
    // آخرین جستجو بین تب‌ها حفظ می‌شود تا برگشت به جستجو از صفر شروع نشود
    var q by remember { mutableStateOf(FrameCache.searchQuery) }
    var results by remember { mutableStateOf(FrameCache.searchResults) }
    var loading by remember { mutableStateOf(false) }
    var showResults by remember { mutableStateOf(FrameCache.searchShowResults) }
    var resultTitle by remember { mutableStateOf(FrameCache.searchTitle) }
    var advanced by remember { mutableStateOf(false) }
    var typeIdx by remember { mutableStateOf(FrameCache.advType.coerceIn(0, 1)) }
    var genreIdx by remember { mutableStateOf(FrameCache.advGenre.coerceIn(0,
        (if (FrameCache.advType == 1) GENRES_TV else GENRES_MOVIE).lastIndex)) }
    var yearIdx by remember { mutableStateOf(FrameCache.advYear.coerceIn(0, 7)) }
    var ratingIdx by remember { mutableStateOf(FrameCache.advRating.coerceIn(0, 3)) }
    var sortIdx by remember { mutableStateOf(FrameCache.advSort.coerceIn(0, 2)) }
    var langIdx by remember { mutableStateOf(FrameCache.advLang.coerceIn(0, 7)) }
    // بازه سال (از، تا)؛ صفر یعنی بدون محدودیت آن سمت
    val years = listOf(
        Triple("همه", 0, 0), Triple("۲۰۲۶", 2026, 2026), Triple("۲۰۲۵", 2025, 2025),
        Triple("۲۰۲۴", 2024, 2024), Triple("۲۰۲۳ تا ۲۰۲۰", 2020, 2023),
        Triple("۲۰۱۹ تا ۲۰۱۰", 2010, 2019), Triple("۲۰۰۹ تا ۲۰۰۰", 2000, 2009),
        Triple("قبل از ۲۰۰۰", 0, 1999))
    val ratings = listOf(0.0, 6.0, 7.0, 8.0)
    val sorts = listOf("محبوب‌ترین" to "popularity", "بهترین امتیاز" to "rating", "جدیدترین" to "newest")
    val langs = listOf("همه" to "", "ایرانی" to "fa", "انگلیسی" to "en", "ژاپنی" to "ja",
        "کره‌ای" to "ko", "ترکی" to "tr", "هندی" to "hi", "فرانسوی" to "fr")
    var runGen by remember { mutableStateOf(0) }
    var advPage by remember { mutableStateOf(0) }          // صفر یعنی نتیجه فعلی پیشرفته نیست
    var advTotalPages by remember { mutableStateOf(0) }
    var advSnapshot by remember { mutableStateOf("") }    // فیلترهای اعمال‌شده برای صفحه بعد
    var loadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun rememberSearch() {
        FrameCache.searchQuery = q; FrameCache.searchResults = results
        FrameCache.searchTitle = resultTitle; FrameCache.searchShowResults = showResults
    }
    /** پاک کردن متن جستجو: نتیجه‌های قبلی می‌روند و کارت‌های ژانر برمی‌گردند. */
    fun clearSearch() {
        runGen++   // پاسخ جستجوی در حال انجام دیگر نتیجه را برنمی‌گرداند
        q = ""; results = emptyList()
        showResults = false; resultTitle = ""; loading = false; loadingMore = false
        advPage = 0; advTotalPages = 0; advSnapshot = ""
        rememberSearch()
    }
    /** اول کش (حافظه/دیسک) فوری نشان داده می‌شود؛ تازه‌سازی بی‌صدا در پس‌زمینه. */
    fun run(cacheKey: String, title: String, block: () -> List<Movie>) {
        val gen = ++runGen
        advPage = 0; advTotalPages = 0; advSnapshot = ""
        resultTitle = title; showResults = true
        val cached = FrameCache.loadList(ctx, cacheKey)
        if (cached != null) {
            results = cached.movies; loading = false; rememberSearch()
            if (System.currentTimeMillis() - cached.at < FrameCache.LIST_FRESH_MS) return
        } else loading = true
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { block() }
                if (gen != runGen) return@launch  // درخواست قدیمی نباید نتیجه جدید را بپوشاند
                if (fresh.isNotEmpty()) {
                    results = fresh
                    withContext(Dispatchers.IO) { FrameCache.saveList(ctx, cacheKey, fresh) }
                } else if (cached == null) results = emptyList()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (gen == runGen && cached == null) results = emptyList() }
            finally { if (gen == runGen) { loading = false; rememberSearch() } }
        }
    }
    fun searchText(explicit: String? = null) {
        val query = (explicit ?: q).trim()
        if (query.isBlank()) return
        // جستجوی جامع: فیلم و سریال با هم (قبلاً پیش‌فرض فقط فیلم بود و سریال‌ها نمی‌آمدند)
        run("search2:${query.lowercase()}", "نتیجه جستجو: $query") {
            // حالت بدون فیلترشکن: جستجو از کاتالوگ منبع دوم
            if (Api.iranMode) {
                val iran = CCloud.catalogSearch(query)
                if (iran.isNotEmpty()) return@run iran
            }
            val key = Prefs.tmdbKey(ctx)
            val tmdb = Api.tmdbSearchAll(key, query)
            val catalog = Api.persianCatalogSearch(key, query)
            val yts = Api.ytsSearch(query)
            val seen = mutableSetOf<String>()
            fun keyOf(m: Movie) = "${m.isTv}:${m.title.lowercase()}:${m.year}"
            val out = mutableListOf<Movie>()
            // اول TMDB (مرتب‌شده با ربط و محبوبیت)، بعد کاتالوگ فارسی و YTS که در TMDB نیستند
            for (m in tmdb + catalog + yts) if (seen.add(keyOf(m))) out += m
            out
        }
    }
    fun applyAdvanced() {
        val isTv = typeIdx == 1
        val genres = if (isTv) GENRES_TV else GENRES_MOVIE
        val genreId = genres[genreIdx.coerceIn(genres.indices)].second
        val (yLabel, yFrom, yTo) = years[yearIdx.coerceIn(years.indices)]
        val rating = ratings[ratingIdx.coerceIn(ratings.indices)]
        val sort = sorts[sortIdx.coerceIn(sorts.indices)].second
        val lang = langs[langIdx.coerceIn(langs.indices)].second
        FrameCache.advType = typeIdx; FrameCache.advGenre = genreIdx; FrameCache.advYear = yearIdx
        FrameCache.advRating = ratingIdx; FrameCache.advSort = sortIdx; FrameCache.advLang = langIdx
        // کلید کش از خودِ مقادیر فیلتر ساخته می‌شود (نه شماره چیپ) تا با تغییر فهرست‌ها قاطی نشود
        val cacheKey = "adv2:${if (isTv) "tv" else "movie"}:g$genreId:$yFrom-$yTo:r$rating:$sort:$lang"
        val gen = ++runGen
        advanced = false
        resultTitle = "جستجوی پیشرفته"; showResults = true
        advSnapshot = cacheKey; advPage = 1; advTotalPages = 0
        val cached = FrameCache.loadList(ctx, cacheKey)
        if (cached != null) {
            results = cached.movies; loading = false; rememberSearch()
            if (System.currentTimeMillis() - cached.at < FrameCache.LIST_FRESH_MS) { advTotalPages = 999; return }
        } else { results = emptyList(); loading = true }
        scope.launch {
            try {
                val key = Prefs.tmdbKey(ctx)
                val page = withContext(Dispatchers.IO) {
                    Api.tmdbDiscoverPage(key, isTv, genreId, yFrom, yTo, rating, sort, lang, 1)
                }
                var fresh = page.movies
                if (fresh.isEmpty() && !isTv && lang.isBlank()) {
                    // جایگزین YTS فقط برای فیلم؛ بازه سال روی نتیجه‌اش اعمال می‌شود
                    fresh = withContext(Dispatchers.IO) { Api.ytsFilter(YTS_GENRES[genreId] ?: "", rating.toInt()) }
                        .filter { (yFrom == 0 || it.year >= yFrom) && (yTo == 0 || it.year <= yTo) }
                }
                if (gen != runGen) return@launch
                advTotalPages = page.totalPages
                if (fresh.isNotEmpty()) {
                    results = fresh
                    withContext(Dispatchers.IO) { FrameCache.saveList(ctx, cacheKey, fresh) }
                } else if (cached == null) results = emptyList()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (gen == runGen && cached == null) results = emptyList() }
            finally { if (gen == runGen) { loading = false; rememberSearch() } }
        }
    }
    fun loadMoreAdvanced() {
        if (loadingMore || advPage == 0 || advPage >= advTotalPages) return
        val parts = advSnapshot.split(":")
        if (parts.size < 7) return
        val isTv = parts[1] == "tv"
        val genreId = parts[2].removePrefix("g").toIntOrNull() ?: 0
        val (yFrom, yTo) = parts[3].split("-").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        val rating = parts[4].removePrefix("r").toDoubleOrNull() ?: 0.0
        val next = advPage + 1
        val gen = runGen
        loadingMore = true
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    Api.tmdbDiscoverPage(Prefs.tmdbKey(ctx), isTv, genreId, yFrom, yTo, rating, parts[5], parts[6], next)
                }
                // جستجوی تازه/پاک‌کردن وسط راه: نتیجه قدیمی نباید برگردد
                if (gen != runGen) return@launch
                val seen = results.map { "${it.isTv}:${it.id}" }.toMutableSet()
                results = results + page.movies.filter { seen.add("${it.isTv}:${it.id}") }
                advPage = next; advTotalPages = page.totalPages
                rememberSearch()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* دکمه نمایش بیشتر برای تلاش دوباره می‌ماند */ }
            finally { if (gen == runGen) loadingMore = false }
        }
    }
    fun resetAdvanced() {
        typeIdx = 0; genreIdx = 0; yearIdx = 0; ratingIdx = 0; sortIdx = 0; langIdx = 0
        FrameCache.advType = 0; FrameCache.advGenre = 0; FrameCache.advYear = 0
        FrameCache.advRating = 0; FrameCache.advSort = 0; FrameCache.advLang = 0
    }
    fun openGenre(g: GenreCard) {
        run("genre2:${g.label}:${g.params}", g.label) {
            val key = Prefs.tmdbKey(ctx)
            val list = Api.tmdbDiscoverParams(key, false, g.params)
            if (list.isNotEmpty()) list
            else {
                // آی‌دی ژانر فیلم برای سریال معتبر نیست؛ به معادل سریالی تبدیل می‌شود
                var tvParams = g.params.replace("primary_release_date", "first_air_date")
                for ((m, t) in listOf("with_genres=28" to "with_genres=10759", "with_genres=878" to "with_genres=10765",
                    "with_genres=27" to "with_genres=9648", "with_genres=53" to "with_genres=9648",
                    "with_genres=12" to "with_genres=10759", "with_genres=10749" to "with_genres=18",
                    "with_genres=14" to "with_genres=10765", "with_genres=10752" to "with_genres=10768",
                    "with_genres=10402" to "with_genres=10764", "with_runtime.lte=40" to "with_runtime.lte=40"))
                    tvParams = tvParams.replace(m, t)
                Api.tmdbDiscoverParams(key, true, tvParams)
            }
        }
    }

    // جستجوی صوتی باید نتیجه‌اش را بگیرد؛ قبلاً فقط صفحه تشخیص صدا باز می‌شد
    // و متن گفته‌شده هیچ‌وقت به جستجو نمی‌رسید.
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data
            ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()?.trim().orEmpty()
        if (spoken.isNotBlank()) {
            q = spoken; FrameCache.searchQuery = spoken
            searchText(spoken)
        }
    }
    val rememberedSearchState = rememberLazyListState()
    val listState = FrameCache.searchListState ?: rememberedSearchState.also { FrameCache.searchListState = it }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = listState,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Spacer(Modifier.height(10.dp))
            Text("جستجو فیلم و سریال", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 26.sp,
                modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(q, { if (it.isEmpty()) clearSearch() else { q = it; FrameCache.searchQuery = it } },
                Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("نام فیلم یا سریال...", color = Color.Gray, fontFamily = Vazir) },
                leadingIcon = {
                    IconButton(onClick = { searchText() }) {
                        Icon(Icons.Filled.Search, "جستجو", tint = Color.White)
                    }
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (q.isNotEmpty()) IconButton(onClick = { clearSearch() }) {
                            Icon(Icons.Filled.Close, "پاک کردن جستجو", tint = Silver)
                        }
                        IconButton(onClick = {
                        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                        }
                        runCatching { voiceLauncher.launch(intent) }
                            .onFailure { Toast.makeText(ctx, "جستجوی صوتی در دسترس نیست", Toast.LENGTH_SHORT).show() }
                        }) { Icon(Icons.Filled.Mic, "جستجوی صوتی", tint = Silver) }
                    }
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { searchText() }),
                shape = RoundedCornerShape(50),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = Red, unfocusedBorderColor = Color(0xFF3A3C44),
                    focusedContainerColor = Color(0xFF141519), unfocusedContainerColor = Color(0xFF141519)))
            Spacer(Modifier.height(12.dp))
            Button(onClick = { advanced = !advanced },
                Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White)) {
                Icon(Icons.Filled.Tune, null, tint = Color.Black)
                Spacer(Modifier.width(8.dp))
                Text("جستجوی پیشرفته", color = Color.Black, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = openSmartSearch,
                Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A0D10)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6E1A22))) {
                Icon(Icons.Filled.AutoAwesome, null, tint = Color(0xFFFF3B47))
                Spacer(Modifier.width(8.dp))
                Text("جستجوی هوشمند با هوش مصنوعی", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            if (advanced) {
                Spacer(Modifier.height(8.dp))
                FilterChips(listOf("فیلم", "سریال"), typeIdx) { typeIdx = it; genreIdx = 0 }
                Text("ژانر", color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                FilterChips((if (typeIdx == 1) GENRES_TV else GENRES_MOVIE).map { it.first }, genreIdx) { genreIdx = it }
                Text("سال ساخت", color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                FilterChips(years.map { it.first }, yearIdx) { yearIdx = it }
                Text("حداقل امتیاز", color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                FilterChips(ratings.map { if (it == 0.0) "همه" else "★ $it+" }, ratingIdx) { ratingIdx = it }
                Text("مرتب‌سازی", color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                FilterChips(sorts.map { it.first }, sortIdx) { sortIdx = it }
                Text("زبان اصلی", color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                FilterChips(langs.map { it.first }, langIdx) { langIdx = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { applyAdvanced() }, Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                        Text("اعمال فیلترها", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { resetAdvanced() }) {
                        Text("بازنشانی", color = Silver, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (showResults) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(resultTitle, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { clearSearch() }) {
                        Text("ژانرها", color = Silver, fontFamily = Vazir)
                    }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
                if (!loading && results.isEmpty())
                    Text("نتیجه‌ای پیدا نشد؛ اگر بدون فیلترشکن هستی ممکن است جستجو موقتاً کار نکند، دوباره تلاش کن.", color = Color.Gray, fontFamily = Vazir)
            }
            items(results) { m ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
                    .clickable { open(m) }.padding(10.dp)) {
                    NetImage(m.poster, Modifier.width(64.dp).height(92.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(m.title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("${if (m.isTv) "سریال • " else ""}${m.year}  ★ ${String.format("%.1f", m.rating)}",
                            color = Silver, fontFamily = Vazir)
                        Text(m.genres.joinToString("، "), color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                    }
                }
            }
            if (advPage in 1 until advTotalPages && results.isNotEmpty()) {
                item {
                    Button(onClick = { loadMoreAdvanced() }, Modifier.fillMaxWidth(),
                        enabled = !loadingMore,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))) {
                        Text(if (loadingMore) "در حال گرفتن..." else "نمایش بیشتر",
                            color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            item {
                Text("ژانرها", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
            }
            items(GENRE_CARDS.chunked(2)) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GenreCardView(pair[0], Modifier.weight(1f)) { openGenre(pair[0]) }
                    if (pair.size > 1) GenreCardView(pair[1], Modifier.weight(1f)) { openGenre(pair[1]) }
                    else Spacer(Modifier.weight(1f))
                }
            }
        }
        item { Spacer(Modifier.height(14.dp)) }
    }
}

/** ردیف منبع: پخش‌فقط، دانلود‌فقط، یا هر دو دکمه (باکس تورنت) */
@Composable
fun SourceRow(src: Source, playOnly: Boolean,
              onDownloadAction: (() -> Unit)? = null, inset: Int = 16, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = inset.dp, vertical = 5.dp)
        .clip(RoundedCornerShape(12.dp)).background(Card)
        .clickable { onAction() }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // کیفیت + برچسب نوع واقعی فایل (دوربینی/HDTC/WEB-DL/…) + حجم؛
            // نام خام فایل نشان داده نمی‌شود و اگر نوع معلوم نباشد برچسبی نیست.
            // هر دو باکس پخش آنلاین و دانلود از همین ردیف استفاده می‌کنند.
            val qParts = src.quality.split(" • ").map { it.trim() }.filter { it.isNotBlank() }
            val qHead = qParts.firstOrNull() ?: ""
            val qRest = (qParts.drop(1) + listOf(src.size).filter {
                it.isNotBlank() && qParts.none { part -> part.equals(it, true) }
            }).joinToString("  •  ")
            val enc = src.encodeLabel
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()) {
                    if (qHead.isNotBlank())
                        Text(qHead, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold)
                    if (enc.isNotBlank()) {
                        val (chipBg, chipFg) = when {
                            Api.isWarningEncode(src) ->
                                Color(0xFF3A2A10) to Color(0xFFFFB84D)
                            enc in setOf("WEB-DL", "WEBRip", "WEB", "WEBHD", "VODRip", "VOD",
                                "AMZN", "NF", "DSNP", "HMAX", "ATVP", "PCOK", "PMTP",
                                "CRAV", "HULU", "iTunes", "VUDU", "ALL4", "MY5") ->
                                Color(0xFF123524) to Color(0xFF5FE08A)
                            enc in setOf("BluRay", "REMUX") ->
                                Color(0xFF12283F) to Color(0xFF6FB7FF)
                            else -> Color(0xFF2A2D33) to Color(0xFFC9CDD6)
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.clip(RoundedCornerShape(50))
                            .background(chipBg).padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Text(enc, color = chipFg, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    if (qRest.isNotBlank())
                        Text("  •  $qRest", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold)
                }
            }
            Text(if (src.isDirect) src.provider else "سیدر: ${src.seeds}   پیر: ${src.peers}",
                color = if (src.isDirect) Color(0xFF8FE388) else Silver, fontFamily = Vazir, fontSize = 13.sp)
        }
        if (onDownloadAction != null) {
            // هر دو دکمه: پخش و دانلود روی همان لینک مستقیم
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.White)
                Text("پخش", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onDownloadAction,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))) {
                Icon(Icons.Filled.Download, null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text("دانلود", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
        } else if (playOnly) {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.White)
                Text("پخش", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))) {
                Icon(Icons.Filled.Download, null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text("دانلود", color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * دانلود آفلاین از صف فریم رد می‌شود: یک دانلود هم‌زمان، بقیه در صف،
 * با توقف/ادامه و وضعیت واقعی در صفحه دانلودها.
 */
fun startOfflineDownload(ctx: android.content.Context, movie: Movie, src: Source,
                         scope: kotlinx.coroutines.CoroutineScope,
                         season: Int = 0, episode: Int = 0) {
    val result = FrameDownloads.enqueue(ctx, movie, src, season, episode)
    Toast.makeText(ctx, result.message, Toast.LENGTH_LONG).show()
}


/**
 * دو باکس اصلی منبع، بدون هیچ زیرباکس تو در تو:
 * ۱) «پخش آنلاین» — با باز کردنش مستقیم لیست لینک‌های مستقیم ایرانی می‌آید، هر ردیف دکمه «پخش».
 * ۲) «دانلود مستقیم» — همان لینک‌ها با دکمه «دانلود».
 * تورنت فقط وقتی سوییچ تنظیمات روشن است به‌صورت یک باکس جدا اضافه می‌شود.
 */
@Composable
fun SourceBoxes(sources: List<Source>, loading: Boolean, trailerKey: String,
                onPlay: (Source) -> Unit, onDownload: (Source) -> Unit,
                only: String? = null, linksOnly: Boolean = false) {
    val ctx = LocalContext.current
    // بدون کلید sources: رسیدن لینک‌های تازه (partial) باکس باز را نمی‌بندد
    var openPlay by remember { mutableStateOf(false) }
    var openDownload by remember { mutableStateOf(false) }
    var openTorrent by remember { mutableStateOf(false) }
    val prefQ = Prefs.defaultQuality(ctx)
    fun qRank(src: Source): Int {
        val q = Regex("(2160|1440|1080|720|576|480|360)").find(src.quality)?.value?.toIntOrNull() ?: 0
        return if (prefQ == "auto") -q else kotlin.math.abs(q - (prefQ.toIntOrNull() ?: 1080))
    }
    val torrentEnabled = Prefs.torrentEnabled(ctx)
    val direct = sources.filter { it.isDirect }.sortedBy { qRank(it) }
    // تورنت خاموش (پیش‌فرض): هیچ ردیف/باکس تورنتی دیده نمی‌شود، حتی از کش قدیمی
    val torrent = if (torrentEnabled) sources.filter { !it.isDirect }.sortedBy { qRank(it) }
        else emptyList()
    if (linksOnly) {
        // فقط ردیف لینک‌ها، بدون هدر قرصی: کارت قسمت خودش قرص‌های پخش/دانلود را دارد
        // و لینک‌ها همان‌جا زیر قرص‌ها باز می‌شوند؛ باکس تکراری ساخته نمی‌شود.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (direct.isEmpty() && torrent.isEmpty() && !loading)
                Text(if (only == "download") "لینک مستقیمی برای دانلود پیدا نشد."
                    else "لینک پخش مستقیمی پیدا نشد.",
                    color = Silver, fontFamily = Vazir,
                    modifier = Modifier.padding(vertical = 6.dp))
            direct.forEach { src ->
                SourceRow(src, playOnly = only != "download", inset = 0) {
                    if (only == "download") onDownload(src) else onPlay(src)
                }
            }
            torrent.forEach { src ->
                SourceRow(src, playOnly = only != "download", inset = 0) {
                    if (only == "download") onDownload(src) else onPlay(src)
                }
            }
        }
        return
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (only == null || only == "play") {
            // باکس ۱: پخش آنلاین — لیست لینک‌ها مستقیم زیر خودش باز می‌شود
            // طرح ۶ تأییدشده محمد: دکمه قرصی قرمز براق، آیکون سمت راست
            Box(Modifier.fillMaxWidth().height(60.dp).shadow(10.dp, RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(listOf(Color(0xFFFF2E3A), Red, Color(0xFFB00610))))
                .clickable { openPlay = !openPlay }
                .padding(horizontal = 22.dp), contentAlignment = Alignment.CenterStart) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("پخش آنلاین", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(if (loading) "در حال بررسی لینک‌ها…"
                            else "${direct.size} لینک • دوبله و زیرنویس فارسی",
                            color = Color.White.copy(alpha = 0.85f), fontFamily = Vazir, fontSize = 12.sp)
                    }
                    Icon(if (openPlay) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Color.White)
                }
            }
            if (openPlay) {
                if (direct.isEmpty() && !loading)
                    Text("لینک پخش مستقیمی پیدا نشد.", color = Silver, fontFamily = Vazir)
                direct.forEach { src -> SourceRow(src, playOnly = true) { onPlay(src) } }
            }
        }
        if (only == null || only == "download") {
            // باکس ۲: دانلود مستقیم — همان لینک‌ها با دکمه دانلود
            // طرح ۶: دکمه قرصی تیره مات زیر دکمه پخش
            Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(50))
                .background(Color(0xFF232323))
                .border(1.dp, Color(0xFF383838), RoundedCornerShape(50))
                .clickable { openDownload = !openDownload }
                .padding(horizontal = 22.dp), contentAlignment = Alignment.CenterStart) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Download, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("دانلود مستقیم", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(if (loading) "در حال بررسی لینک‌ها…"
                            else "${direct.size} لینک • دوبله و زیرنویس فارسی",
                            color = Silver, fontFamily = Vazir, fontSize = 12.sp)
                    }
                    Icon(if (openDownload) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Color.White)
                }
            }
            if (openDownload) {
                if (direct.isEmpty() && !loading)
                    Text("لینک مستقیمی برای دانلود پیدا نشد.", color = Silver, fontFamily = Vazir)
                direct.forEach { src -> SourceRow(src, playOnly = false) { onDownload(src) } }
            }
        }
        if (torrentEnabled) {
            // باکس جدا: تورنت — فقط وقتی در تنظیمات فعال شده باشد
            Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(50))
                .background(Color(0xFF1A1A1A))
                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(50))
                .clickable { openTorrent = !openTorrent }
                .padding(horizontal = 22.dp), contentAlignment = Alignment.CenterStart) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Silver, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("تورنت", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(if (loading) "در حال بررسی لینک‌ها…"
                            else "${torrent.size} منبع • کیفیت‌های مختلف",
                            color = Silver, fontFamily = Vazir, fontSize = 12.sp)
                    }
                    Icon(if (openTorrent) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Color.White)
                }
            }
            if (openTorrent) {
                if (torrent.isEmpty() && !loading)
                    Text("منبع تورنتی پیدا نشد.", color = Silver, fontFamily = Vazir)
                torrent.forEach { src ->
                    when (only) {
                        "play" -> SourceRow(src, playOnly = true) { onPlay(src) }
                        "download" -> SourceRow(src, playOnly = false) { onDownload(src) }
                        else -> SourceRow(src, playOnly = true,
                            onDownloadAction = { onDownload(src) }) { onPlay(src) }
                    }
                }
            }
        }
    }
}


/** نام قسمت از TMDB گاهی خودش «قسمت ۱»/«1قسمت»/«Episode 1» است؛
 *  چنین نام‌های عمومی را حذف می‌کنیم تا برچسب تکراری نشود. */
fun cleanEpisodeName(ep: Episode): String {
    var name = ep.name.trim()
    if (name.isBlank()) return ""
    val normalized = name.map { c ->
        when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        }
    }.joinToString("").lowercase()
        .replace(Regex("""[\u200B-\u200F\u202A-\u202E\u2060\uFEFF]"""), " ")
        .replace(Regex("""\s+"""), " ").trim()
    val generic = listOf(
        Regex("""^(قسمت|episode|ep\.?|e)[\s\-:#.]*\d+$"""),
        Regex("""^\d+[\s\-:#.]*(قسمت|episode)$"""),
        Regex("""^فصل[\s\-:#.]*\d+[\s\-:#.]*قسمت[\s\-:#.]*\d+$"""),
        Regex("""^season[\s\-:#.]*\d+[\s\-:#.]*episode[\s\-:#.]*\d+$"""),
        Regex("""^s\d+[\s\-:#.]*e\d+$"""),
        Regex("""^\d+$"""),
    )
    if (generic.any { it.matches(normalized) }) return ""
    // «قسمت ۱: عنوان واقعی» -> فقط عنوان واقعی بماند
    name = name.replace(Regex("""^(قسمت|Episode|Ep\.?)\s*[0-9۰-۹٠-٩]+\s*[:\-–]\s*""", RegexOption.IGNORE_CASE), "")
    return name.trim()
}

fun faDigits(n: Int): String = n.toString().map { c ->
    if (c.isDigit()) '۰' + (c - '0') else c
}.joinToString("")

fun episodeLabel(ep: Episode, withSeason: Boolean): String {
    val base = if (withSeason) "فصل ${faDigits(ep.season)} قسمت ${faDigits(ep.number)}"
        else "قسمت ${faDigits(ep.number)}"
    val name = cleanEpisodeName(ep)
    return if (name.isBlank()) base else "$base - $name"
}


/** لبه پایینی منحنی بک‌دراپ: قوس رو به بالا در وسط، مثل طرح مرجع محمد. */
val CurvedBackdropShape = GenericShape { size, _ ->
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    quadraticBezierTo(size.width / 2f, size.height - 110f, 0f, size.height)
    close()
}

/** دکمه تریلر طرح مرجع: لوزی قرمز وسط مرز بک‌دراپ و بدنه،
 *  آیکون پخش سفید وسطش و «مشاهده تریلر» زیرش. */
@Composable
fun TrailerDiamond(onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clickable { onClick() },
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(58.dp)
                .graphicsLayer { rotationZ = 45f }
                .shadow(16.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(
                    listOf(Color(0xFFFF2E3A), Red, Color(0xFFB00610)))))
            Icon(Icons.Filled.PlayArrow, "مشاهده تریلر", tint = Color.White,
                modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text("مشاهده تریلر", color = Silver, fontFamily = Vazir, fontSize = 13.sp)
    }
}

/** بخش «داستان» طرح مرجع: خلاصه با «بیشتر بخون» قرمز برای متن کامل. */
@Composable
fun StorySection(movie: Movie) {
    // کش قدیمی ممکن است متن درهم کاتالوگ دوم را داشته باشد؛ هنگام نمایش هم تمیز شود
    val overview = remember(movie.id, movie.overview) { Api.cleanOverview(movie.overview) }
    if (overview.isBlank()) return
    var expanded by remember(movie.id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text("داستان", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Spacer(Modifier.height(8.dp))
        Text(overview, color = Color.LightGray, fontFamily = Vazir,
            fontSize = 15.sp, lineHeight = 27.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis)
        if (overview.length > 170) {
            Spacer(Modifier.height(6.dp))
            Text(if (expanded) "کمتر بخون" else "بیشتر بخون",
                color = Color(0xFFFF3B47), fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp))
        }
    }
}

/** بازیگران با آواتار دایره‌ای عکس‌دار (بدون عکس: حرف اول اسم) و «امتیاز تو» با ۵ ستاره،
 *  مثل طرح مرجع؛ رأی همان سیستم شمرده‌شده موجود است (هر دستگاه یک رأی). */
@Composable
fun CastAndRatingSection(movie: Movie, voteCount: Int?, myVote: Boolean,
                         voteBusy: Boolean, onVote: () -> Unit) {
    // کادر بازیگران برای همه عنوان‌ها می‌آید؛ اگر هیچ اسمی در هیچ منبعی
    // نبود، دایره‌های خالی با حرف اول عنوان می‌مانند و اسم جعلی ساخته نمی‌شود.
    run {
        Column(Modifier.padding(top = 20.dp)) {
            Text("بازیگران", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp,
                modifier = Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(maxOf(movie.cast.size, 4)) { i ->
                    val member = movie.cast.getOrNull(i)
                    val name = member?.name ?: ""
                    Column(Modifier.width(76.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(64.dp).clip(CircleShape)
                            .background(Color(0xFF232323))
                            .border(1.dp, Color(0xFF333333), CircleShape),
                            contentAlignment = Alignment.Center) {
                            val bundledBmp = remember(member?.photo) {
                                if (member?.photo?.startsWith("bundled:") == true)
                                    CastCache.photoBytes(member!!.photo)?.let { bytes ->
                                        android.graphics.BitmapFactory
                                            .decodeByteArray(bytes, 0, bytes.size)
                                    }
                                else null
                            }
                            if (bundledBmp != null)
                                // کراپ بالا‌محور: صورت‌ها بالای عکس‌اند و با کراپ وسط
                                // نصف صورت بیرون دایره می‌ماند
                                Image(bundledBmp.asImageBitmap(), null,
                                    Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    alignment = BiasAlignment(0f, -0.65f))
                            else if (!member?.photo.isNullOrBlank() &&
                                member?.photo?.startsWith("bundled:") != true)
                                NetImage(member!!.photo, Modifier.fillMaxSize(),
                                    name.trim().take(1),
                                    alignment = BiasAlignment(0f, -0.65f))
                            else
                                Text(name.trim().take(1)
                                    .ifBlank { movie.title.trim().take(1) },
                                    color = Color.White,
                                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                    fontSize = 24.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(name.ifBlank { "—" }, color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            lineHeight = 17.sp)
                    }
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("امتیاز تو", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Spacer(Modifier.weight(1f))
            Text(when {
                voteBusy -> "در حال ثبت…"
                voteCount != null -> "${faDigits(voteCount)} رأی"
                else -> ""
            }, color = Silver, fontFamily = Vazir, fontSize = 13.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            repeat(5) { i ->
                IconButton(onClick = onVote, modifier = Modifier.size(48.dp)) {
                    Icon(if (myVote) Icons.Filled.Star else Icons.Outlined.Star,
                        "امتیاز", tint = Color(0xFFF5C518),
                        modifier = Modifier.size(36.dp))
                }
            }
        }
    }
}

/** خلاصه لینک‌های موجود برای زیر باکس‌ها: تعداد، کیفیت‌های موجود
 *  (۴۸۰/۷۲۰/۱۰۸۰…) و دوبله/زیرنویس چسبیده فقط اگر واقعاً وجود داشته باشند. */
fun sourceSummary(sources: List<Source>, loading: Boolean): String {
    val direct = sources.filter { it.isDirect }
    if (loading && direct.isEmpty()) return "در حال بررسی لینک‌ها…"
    val parts = mutableListOf("${faDigits(direct.size)} لینک")
    val qualities = direct.mapNotNull {
        Regex("(2160|1440|1080|720|576|480|360)").find(it.quality)?.value?.toIntOrNull()
    }.distinct().sorted()
    if (qualities.isNotEmpty())
        parts += qualities.joinToString("/") { faDigits(it) }
    if (direct.any { it.quality.contains("دوبله") }) parts += "دوبله"
    if (direct.any { it.quality.contains("زیرنویس چسبیده") }) parts += "زیرنویس چسبیده"
    return parts.joinToString(" • ")
}

/** دو باکس پخش آنلاین و دانلود مستقیم: دقیقاً مثل موکاپ تأییدشده؛
 *  هم‌اندازه، در یک خط کنار هم، داخل هر باکس فقط یک خط مرتب (آیکن + متن وسط).
 *  حالت عادی هر دو تیره‌اند؛ باکسی که باز است قرمز می‌شود.
 *  خلاصه لینک‌ها (تعداد/کیفیت/دوبله/زیرنویس چسبیده) یک خط کوچک و مرتب زیر ردیف است،
 *  نه داخل باکس‌ها. زدن هر باکس بخش مربوط را باز می‌کند؛ زدن دوباره می‌بندد. */
@Composable
fun PlayDownloadPills(sources: List<Source>, loading: Boolean, mode: String?,
                      onMode: (String?) -> Unit) {
    Column {
        // طرح ۱ شیشه‌ای تأییدشده: پخش و دانلود داخل یک قاب شیشه‌ای واحد
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF171717))
            .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(18.dp))
            .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DetailActionBox("پخش آنلاین", Icons.Filled.PlayArrow,
                active = mode == "play", primary = mode != "download",
                modifier = Modifier.weight(1f)) {
                onMode(if (mode == "play") null else "play")
            }
            DetailActionBox("دانلود", Icons.Filled.Download,
                active = mode == "download", primary = mode == "download",
                modifier = Modifier.weight(1f)) {
                onMode(if (mode == "download") null else "download")
            }
        }
        Text(sourceSummary(sources, loading), color = Silver, fontFamily = Vazir,
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}

/** باکس تک‌خطی صفحه جزئیات (پخش/دانلود/امتیاز/نظرها): هم‌اندازه و هم‌شکل،
 *  آیکن و متن وسط، بدون نوشته اضافه داخل باکس. */
@Composable
fun DetailActionBox(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                    active: Boolean = false, primary: Boolean = false,
                    iconTint: Color = Color.White,
                    extra: String? = null, modifier: Modifier = Modifier,
                    onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.height(50.dp)
        .then(if (primary || active) Modifier.shadow(8.dp, shape) else Modifier)
        .clip(shape)
        .background(
            if (primary) Brush.verticalGradient(
                listOf(Color(0xFFFF2E3A), Red, Color(0xFFB00610)))
            else Brush.verticalGradient(
                if (active) listOf(Color(0xFF333333), Color(0xFF262626))
                else listOf(Color(0xFF242424), Color(0xFF1B1B1B))))
        .border(1.dp, when {
            active && primary -> Color.White.copy(alpha = 0.55f)
            active -> Color(0xFFFF3B47)
            primary -> Color(0xFFFF3B47)
            else -> Color(0xFF333333)
        }, shape)
        .clickable { onClick() }, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
            if (extra != null) {
                Spacer(Modifier.width(6.dp))
                Text(extra, color = if (active) Color.White.copy(alpha = 0.85f) else Silver,
                    fontFamily = Vazir, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** زنگوله اعلان هوشمند بالای صفحه جزئیات، کنار قلب، روبان و اشتراک‌گذاری.
 *  وقتی قانون اعلان این عنوان روشن است، زنگوله قرمز و نقطه‌دار دیده می‌شود. */
@Composable
fun SmartNotifyBell(movie: Movie, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val hasRule = FavNotify.smartRuleFor(ctx, movie)?.anyEnabled == true
    Box(Modifier.size(48.dp).clickable { onClick() },
        contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Notifications,
            if (hasRule) "اعلان هوشمند روشن است" else "اعلان هوشمند",
            tint = if (hasRule) Red else Color.White,
            modifier = Modifier.size(29.dp))
        if (hasRule) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp)
                .size(10.dp).clip(CircleShape).background(Red)
                .border(1.5.dp, Color.White, CircleShape))
        }
    }
}

fun faSize(bytes: Long): String {
    if (bytes <= 0) return "نامشخص"
    val text = when {
        bytes >= 1_073_741_824L -> "%.1f گیگ".format(bytes / 1073741824.0)
        bytes >= 1_048_576L -> "%.0f مگ".format(bytes / 1048576.0)
        else -> "%.0f کیلوبایت".format(bytes / 1024.0)
    }
    return text.map { c -> when {
        c.isDigit() -> '۰' + (c - '0')
        c == '.' -> '٫'
        else -> c
    } }.joinToString("")
}

/**
 * کارت دانلود فصل کامل، عین طرح تأییدشده: کیفیت انتخابی، حجم تقریبی از
 * حجم واقعی منبع هر قسمت، و صف شدن تک‌تک قسمت‌ها.
 */
@Composable
fun SeasonDownloadCard(movie: Movie, season: Int, episodes: List<Episode>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var quality by remember(movie.id, season) { mutableIntStateOf(1080) }
    var plan by remember(movie.id, season, quality) {
        mutableStateOf<SeasonPlan?>(null)
    }
    var preparing by remember(movie.id, season, quality) { mutableStateOf(false) }
    var enqueueing by remember { mutableStateOf(false) }

    LaunchedEffect(movie.id, season, quality, episodes.size) {
        if (episodes.isEmpty()) return@LaunchedEffect
        preparing = true
        plan = null
        try {
            plan = withContext(Dispatchers.IO) {
                FrameDownloads.prepareSeason(ctx, movie, season, episodes, quality)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            plan = null
        } finally {
            preparing = false
        }
    }

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(
                listOf(Color(0xFF2A0D10), Color(0xFF141014))))
            .border(1.dp, Color(0xFF5A151D), RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(movie.poster,
            Modifier.width(92.dp).height(128.dp).clip(RoundedCornerShape(14.dp)),
            movie.title.take(1))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("دانلود فصل کامل", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("${movie.title} • فصل ${faDigits(season)}",
                color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 15.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (episodes.isEmpty()) "در حال گرفتن قسمت‌های فصل…"
                else "${faDigits(episodes.size)} قسمت • زیرنویس فارسی هر قسمت بررسی می‌شود",
                color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                lineHeight = 19.sp)
            Spacer(Modifier.height(9.dp))
            // هر سه کیفیت دقیقاً هم‌عرض و هم‌ارتفاع‌اند؛ در عرض گوشی و با فونت
            // بزرگ‌تر هم متن 2160p نباید عمودی بشکند یا دکمه آخر فشرده شود.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf(720, 1080, 2160).forEach { q ->
                    val isSelected = quality == q
                    Box(
                        Modifier.weight(1f).height(38.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (isSelected) Red else Color(0xFF26262C))
                            .border(1.dp, if (isSelected) Red
                                else Color(0xFF3A3A40), RoundedCornerShape(50))
                            .clickable { quality = q }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${q}p", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            maxLines = 1, softWrap = false,
                            textAlign = TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            val currentPlan = plan
            Text(when {
                episodes.isEmpty() -> "حجم تقریبی: در حال بررسی…"
                preparing -> "حجم تقریبی: در حال بررسی لینک قسمت‌ها…"
                currentPlan == null -> "حجم تقریبی: بررسی نشد؛ دوباره کیفیت را بزن"
                currentPlan.found.isEmpty() ->
                    "برای این فصل با این کیفیت لینکی پیدا نشد"
                else -> buildString {
                    append("حجم تقریبی: ")
                    append(faSize(currentPlan.knownBytes))
                    if (currentPlan.unknownSizeCount > 0)
                        append(" + حجم نامشخص ${faDigits(currentPlan.unknownSizeCount)} قسمت")
                    if (currentPlan.fallbackCount > 0)
                        append(" • ${faDigits(currentPlan.fallbackCount)} قسمت با نزدیک‌ترین کیفیت")
                    if (currentPlan.missing.isNotEmpty())
                        append(" • ${faDigits(currentPlan.missing.size)} قسمت لینک ندارد")
                }
            }, color = Color(0xFFFFC46B), fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val readyPlan = plan ?: return@Button
                    if (enqueueing || readyPlan.found.isEmpty()) return@Button
                    enqueueing = true
                    scope.launch {
                        try {
                            val (queued, already) = withContext(Dispatchers.IO) {
                                FrameDownloads.enqueueSeason(ctx, readyPlan)
                            }
                            Toast.makeText(ctx, buildString {
                                append("${faDigits(queued)} قسمت در صف دانلود رفت")
                                if (already > 0)
                                    append("؛ ${faDigits(already)} قسمت از قبل بود")
                                if (readyPlan.missing.isNotEmpty())
                                    append("؛ ${faDigits(readyPlan.missing.size)} قسمت لینک نداشت")
                            }, Toast.LENGTH_LONG).show()
                        } finally {
                            enqueueing = false
                        }
                    }
                },
                enabled = !preparing && !enqueueing &&
                    (plan?.found?.isNotEmpty() == true),
                colors = ButtonDefaults.buttonColors(containerColor = Red),
                shape = RoundedCornerShape(50),
                modifier = Modifier.height(48.dp),
            ) {
                if (preparing || enqueueing) {
                    CircularProgressIndicator(color = Color.White,
                        modifier = Modifier.size(19.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(Icons.Filled.Download, null, tint = Color.White,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(7.dp))
                }
                Text("دانلود فصل", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
fun DetailScreen(movie0: Movie, initialSeason: Int = 0, initialEpisode: Int = 0,
                 onBack: () -> Unit, requireLogin: () -> Unit,
                 open: (Movie) -> Unit = {},
                 openSmart: (Movie, Int, Int) -> Unit = { _, _, _ -> },
                 play: (PlayReq) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // جزئیات/فصل/قسمت از کش حافظه/دیسک و منبع‌ها از کش حافظه فوری می‌آیند؛
    // تازه‌سازی بی‌صدا در پس‌زمینه است و اسپینر فقط بدون کش دیده می‌شود.
    val cachedDetail = remember { FrameCache.loadDetail(ctx, movie0) }
    val cachedSources = remember { FrameCache.loadSources("movie:${movie0.id}") }
    var movie by remember { mutableStateOf(
        CastCache.enrich(ctx, cachedDetail?.first ?: movie0)) }
    var sources by remember { mutableStateOf(cachedSources ?: movie0.torrents) }
    // کش جزئیات بدون لینک مستقیم نباید باکس را «۰ لینک» نشان بدهد؛
    // تا وقتی منبع‌ها گرفته نشده‌اند وضعیت درست «در حال بررسی» است.
    var loading by remember { mutableStateOf(
        cachedSources?.none { it.isDirect } != false &&
            movie0.torrents.none { it.isDirect }) }
    var msg by remember { mutableStateOf<String?>(null) }
    var isHeartFavorite by remember {
        mutableStateOf(Library.isHeartFavorite(ctx, movie0))
    }
    var isWatchlisted by remember {
        mutableStateOf(Library.isWatchlisted(ctx, movie0))
    }
    fun toggleHeartFavorite() {
        isHeartFavorite = Library.toggleHeartFavorite(ctx, movie)
    }
    fun toggleWatchlist() {
        isWatchlisted = Library.toggleWatchlist(ctx, movie)
    }
    // امتیاز کاربران: هر دستگاه یک رأی، رأی دوباره یعنی برداشتن رأی
    var voteCount by remember { mutableStateOf<Int?>(null) }
    var myVote by remember { mutableStateOf(false) }
    var voteBusy by remember { mutableStateOf(false) }
    // کش داخلی بازیگران: اگر شبکه/کاتالوگ دوم بازیگر نداد، از داخل اپ بیاید
    var bundledCast by remember { mutableStateOf<List<CastMember>>(emptyList()) }
    LaunchedEffect(movie0.id) {
        bundledCast = withContext(Dispatchers.IO) {
            runCatching { CastCache.lookup(ctx, movie) }.getOrDefault(emptyList())
                .ifEmpty { CCloud.castFor(movie) }
        }
    }
    LaunchedEffect(movie.englishTitle) {
        if (bundledCast.isEmpty() && movie.englishTitle.isNotBlank()) {
            bundledCast = withContext(Dispatchers.IO) {
                runCatching { CastCache.lookup(ctx, movie) }.getOrDefault(emptyList())
                    .ifEmpty { CCloud.castFor(movie) }
            }
        }
    }
    // بازیگر شبکه با عکس اولویت دارد؛ کش داخلی/کاتالوگ فقط وقتی شبکه نداد
    val movieForCast = if (movie.cast.any { it.photo.isNotBlank() }) movie
        else if (bundledCast.isNotEmpty()) movie.copy(cast = bundledCast)
        else movie
    LaunchedEffect(movie0.id) {
        try {
            val st = withContext(Dispatchers.IO) { Account.fetchRating(ctx, movie0) }
            if (st.error == null) { voteCount = st.count; myVote = st.mine }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* شمارنده رأی خالی می‌ماند */ }
    }
    fun toggleVote() {
        if (voteBusy) return
        voteBusy = true
        scope.launch {
            try {
                val st = withContext(Dispatchers.IO) { Account.toggleRating(ctx, movie, myVote) }
                if (st.error != null) Toast.makeText(ctx, st.error, Toast.LENGTH_LONG).show()
                else {
                    voteCount = st.count; myVote = st.mine
                    Toast.makeText(ctx,
                        if (st.mine) "رأی تو ثبت شد" else "رأیت برداشته شد",
                        Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(ctx, "ثبت رأی ناموفق بود؛ دوباره تلاش کن",
                    Toast.LENGTH_LONG).show()
            } finally { voteBusy = false }
        }
    }
    // تریلر یوتیوب داخل برنامه
    var trailerKeyToPlay by remember { mutableStateOf<String?>(null) }
    var trailerChecking by remember { mutableStateOf(false) }
    fun playTrailer() {
        if (trailerChecking) return
        val key = movie.trailer
        if (key.isBlank()) {
            Toast.makeText(ctx,
                if (loading) "در حال پیدا کردن تریلر…" else "تریلری یافت نشد",
                Toast.LENGTH_SHORT).show()
            return
        }
        trailerChecking = true
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { Api.youtubeReachable() }
                if (ok) trailerKeyToPlay = key
                else Toast.makeText(ctx, "برای دیدن تریلر فیلترشکن را روشن کن",
                    Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(ctx, "برای دیدن تریلر فیلترشکن را روشن کن",
                    Toast.LENGTH_LONG).show()
            } finally { trailerChecking = false }
        }
    }
    var showShare by remember { mutableStateOf(false) }
    fun shareTitle() { showShare = true }
    if (showShare) {
        val numeric = movie.id.removePrefix("tmdb")
        val shortId = if (movie.id.startsWith("tmdb") && numeric.isNotEmpty() &&
            numeric.all { it.isDigit() })
            (if (movie.isTv) "s" else "m") + numeric else movie.id
        // لینک اینترنتی قابل کلیک؛ صفحه واسط برنامه را باز می‌کند یا به دانلود می‌رود
        val webLink = "https://frameapp.cv/t.html?t=" +
            java.net.URLEncoder.encode(shortId, "UTF-8") +
            "&n=" + java.net.URLEncoder.encode(movie.title, "UTF-8") +
            (if (movie.year > 0) "&y=" + movie.year else "") +
            (if (movie.rating > 0) "&r=" + String.format("%.1f", movie.rating) else "")
        val shareText = buildString {
            append(movie.title)
            if (movie.year > 0) append(" (${movie.year})")
            append("\n")
            if (movie.rating > 0) append("امتیاز: " + String.format("%.1f", movie.rating) + "/10\n")
            append("تماشا در فریم: ").append(webLink).append("\n")
            append("برای دریافت اپ فریم از لینک زیر استفاده نمایید:\n")
            append("https://github.com/mahd3v/Frame/releases/latest")
        }
        fun sendTo(pkg: String?) {
            val send = Intent(Intent.ACTION_SEND).apply {
                this.type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
                if (pkg != null) setPackage(pkg)
            }
            runCatching { ctx.startActivity(send) }
                .onFailure {
                    Toast.makeText(ctx, "این برنامه روی گوشی نیست", Toast.LENGTH_SHORT).show()
                }
            showShare = false
        }
        Dialog(onDismissRequest = { showShare = false }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF141414)).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("اشتراک‌گذاری", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = { showShare = false }) {
                        Icon(Icons.Filled.Close, "بستن", tint = Color.White)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E1E1E)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    NetImage(movie.poster,
                        Modifier.width(56.dp).height(80.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(movie.title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 16.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(buildString {
                            if (movie.year > 0) append(movie.year)
                            if (movie.rating > 0) {
                                if (isNotEmpty()) append("  •  ")
                                append("★ " + String.format("%.1f", movie.rating))
                            }
                        }, color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E1E1E)).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(webLink, color = Silver, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("frame", webLink))
                        Toast.makeText(ctx, "لینک کپی شد", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Filled.ContentCopy, "کپی لینک", tint = Color.White)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val apps = listOf(
                        Triple("تلگرام", Icons.Filled.Send, Color(0xFF229ED9)),
                        Triple("واتساپ", Icons.Filled.ChatBubble, Color(0xFF25D366)),
                        Triple("پیامک", Icons.Filled.Sms, Color(0xFF3A3A3A)),
                        Triple("کپی لینک", Icons.Filled.Link, Color(0xFF3A3A3A)),
                    )
                    apps.forEach { (label, icon, bg) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                when (label) {
                                    "تلگرام" -> sendTo("org.telegram.messenger")
                                    "واتساپ" -> sendTo("com.whatsapp")
                                    "پیامک" -> {
                                        runCatching {
                                            ctx.startActivity(Intent(Intent.ACTION_SENDTO,
                                                Uri.parse("smsto:")).apply {
                                                    putExtra("sms_body", shareText)
                                                })
                                        }
                                        showShare = false
                                    }
                                    else -> {
                                        val cm = ctx.getSystemService(
                                            android.content.Context.CLIPBOARD_SERVICE)
                                            as android.content.ClipboardManager
                                        cm.setPrimaryClip(android.content.ClipData
                                            .newPlainText("frame", shareText))
                                        Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
                                        showShare = false
                                    }
                                }
                            }.padding(4.dp)) {
                            Box(Modifier.size(56.dp).clip(CircleShape).background(bg),
                                contentAlignment = Alignment.Center) {
                                Icon(icon, label, tint = Color.White,
                                    modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(label, color = Color.White, fontFamily = Vazir, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(
                        listOf(Color(0xFFF6121D), Color(0xFFB00610))))
                    .clickable { sendTo(null) },
                    contentAlignment = Alignment.Center) {
                    Text("ارسال", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
        }
    }
    trailerKeyToPlay?.let { tKey ->
        Dialog(onDismissRequest = { trailerKeyToPlay = null }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(Card).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تریلر", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = { trailerKeyToPlay = null }) {
                        Icon(Icons.Filled.Close, "بستن", tint = Color.White)
                    }
                }
                AndroidView(factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(view: WebView?,
                                request: WebResourceRequest?, error: WebResourceError?) {
                                if (request?.isForMainFrame == true) {
                                    trailerKeyToPlay = null
                                    Toast.makeText(ctx,
                                        "برای دیدن تریلر فیلترشکن را روشن کن",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        loadUrl("https://www.youtube-nocookie.com/embed/" + tKey +
                            "?autoplay=1&rel=0&playsinline=1")
                    }
                }, onRelease = { wv ->
                    // بستن دیالوگ باید پخش و خود WebView را واقعاً تمام کند
                    wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy()
                }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp)))
            }
        }
    }
    // سریال
    var seasons by remember { mutableStateOf(cachedDetail?.second ?: emptyList()) }
    var season by remember { mutableStateOf(if (initialSeason > 0) initialSeason else seasons.firstOrNull() ?: 1) }
    var episodes by remember {
        mutableStateOf(FrameCache.loadEpisodes(ctx, movie0, season) ?: emptyList())
    }
    var selectedEp by remember { mutableStateOf<Episode?>(null) }
    var epBoxMode by remember { mutableStateOf<String?>(null) }
    // طرح دو مرحله‌ای شفاف: ۱ انتخاب قسمت، ۲ انتخاب کیفیت
    var flowStep by remember { mutableStateOf(1) }
    var downloadChecked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var downloadBusy by remember { mutableStateOf(false) }
    var movieBoxMode by remember { mutableStateOf<String?>(null) }
    var epSources by remember { mutableStateOf<List<Source>>(emptyList()) }
    var epLoading by remember { mutableStateOf(movie0.isTv) }
    // پیش‌fetch قسمت اول نگه داشته می‌شود تا loadEpisode همان را
    // منتظر بماند، نه اینکه درخواست دوم پشت قفل جستجو صف بکشد.
    var prefetchKey by remember { mutableStateOf<String?>(null) }
    var prefetchJob by remember { mutableStateOf<Deferred<List<Source>>?>(null) }
    var showRecap by remember { mutableStateOf(false) }
    val detailListState = rememberLazyListState()

    LaunchedEffect(movie0.id) {
        // پیش‌fetch لینک قسمت از همان لحظه باز شدن صفحه، موازی با لود جزئیات
        if (movie0.isTv) {
            val pSeason = if (initialSeason > 0) initialSeason else season
            val pEpisode = if (initialEpisode > 0) initialEpisode else 1
            val pKey = "episode:${movie0.id}:$pSeason:$pEpisode"
            if (FrameCache.loadSources(pKey) == null) {
                prefetchKey = pKey
                prefetchJob = scope.async(Dispatchers.IO) {
                    try {
                        val pre = Api.episodeSources(movie, pSeason, pEpisode,
                            Prefs.torrentEnabled(ctx)) { partial ->
                            if (partial.isNotEmpty()) {
                                FrameCache.saveSources(pKey, partial)
                                scope.launch {
                                    if (selectedEp?.season == pSeason &&
                                        selectedEp?.number == pEpisode) {
                                        epSources = partial; epLoading = false
                                    }
                                }
                            }
                        }
                        if (pre.isNotEmpty()) FrameCache.saveSources(pKey, pre)
                        else scope.launch {
                            // لینکی پیدا نشد: وضعیت قطعی «۰ لینک» بیاید،
                            // نه «در حال بررسی» بی‌پایان.
                            if (selectedEp == null ||
                                (selectedEp?.season == pSeason &&
                                    selectedEp?.number == pEpisode)) epLoading = false
                        }
                        pre
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { emptyList() }
                }
            }
        }
        val detailFresh = FrameCache.detailAge(ctx, movie0) < FrameCache.DETAIL_FRESH_MS
        try {
        if (movie0.isTv) {
            if (detailFresh && episodes.isNotEmpty()) { loading = false; return@LaunchedEffect }
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                // بدون VPN جزئیات و قسمت‌ها از دامنه فریم می‌آیند تا صفحه
                // عنوان کامل باشد؛ کاتالوگ دوم فقط پشتیبان است.
                if (Api.iranMode && movie0.id.startsWith("tmdb")) {
                    val viaDomain = SmartGateway.detail(ctx, movie, season)
                    if (viaDomain != null) {
                        movie = viaDomain.movie
                        if (viaDomain.seasons.isNotEmpty()) seasons = viaDomain.seasons
                        if (season !in seasons) season = seasons.firstOrNull() ?: 1
                        var eps = viaDomain.episodes
                        if (eps.isEmpty() || season != viaDomain.episodes.firstOrNull()?.season) {
                            eps = SmartGateway.detail(ctx, viaDomain.movie, season)
                                ?.episodes ?: eps
                        }
                        if (eps.isNotEmpty()) {
                            episodes = eps
                            FrameCache.saveDetail(ctx, viaDomain.movie, seasons)
                            FrameCache.saveEpisodes(ctx, viaDomain.movie, season, eps)
                        }
                        loading = false
                        if (episodes.isEmpty()) epLoading = false
                        return@withContext
                    }
                }
                // حالت بدون فیلترشکن یا عنوان کاتالوگ منبع دوم: فصل/قسمت از همان منبع
                if (Api.iranMode || movie0.id.startsWith("cc")) {
                    val ss = CCloud.seriesSeasons(movie)
                    if (ss.isNotEmpty()) {
                        seasons = ss
                        if (season !in ss) season = ss.first()
                        val eps = CCloud.seriesEpisodes(movie, season)
                        if (eps.isNotEmpty()) episodes = eps
                        loading = false
                        if (episodes.isEmpty()) epLoading = false
                        return@withContext
                    }
                }
                // جزئیات و قسمت‌ها موازی گرفته می‌شوند؛ قبلاً پشت سر هم
                // بودند و با فیلترشکن کند، صفحه دقیقه‌ها «در حال بارگذاری» بود.
                val requestedSeason = season
                val detailDeferred = async { Api.tmdbTvDetail(key, movie0) }
                val episodesDeferred = async { Api.tmdbEpisodes(key, movie0, requestedSeason) }
                val (full, ss) = detailDeferred.await()
                if (full.imdb.isNotBlank() || full.genres.isNotEmpty() || cachedDetail == null) {
                    movie = full; seasons = ss
                    FrameCache.saveDetail(ctx, full, ss)
                }
                if (season !in ss) season = ss.firstOrNull() ?: 1
                var eps = if (season == requestedSeason) episodesDeferred.await()
                    else Api.tmdbEpisodes(key, full, season)
                if (eps.isEmpty()) {
                    // TMDB جواب نداد: فصل/قسمت از منبع دوم بیاید تا باکس‌ها
                    // و لیست قسمت‌ها خالی و در حال جستجو نمانند.
                    val css = CCloud.seriesSeasons(full)
                    if (css.isNotEmpty()) {
                        seasons = css
                        if (season !in css) season = css.first()
                        eps = CCloud.seriesEpisodes(full, season)
                    }
                }
                if (eps.isNotEmpty()) {
                    episodes = eps
                    FrameCache.saveEpisodes(ctx, full, season, eps)
                } else epLoading = false
                loading = false
            }
        } else {
            // کش فقط‌تورنت/بدون لینک مستقیم تازه نیست؛ وگرنه تا ۲۰ دقیقه
            // اصلاً منبع مستقیم پرسیده نمی‌شد و باکس «۰ لینک» می‌ماند.
            val sourcesFresh = cachedSources?.any { it.isDirect } == true
            if (detailFresh && sourcesFresh) { loading = false; return@LaunchedEffect }
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                val torrentOn = Prefs.torrentEnabled(ctx)
                // لینک‌ها از همان لحظه باز شدن صفحه و موازی با جزئیات گرفته می‌شوند؛
                // نتیجه هر منبع به محض رسیدن در UI می‌نشیند (partial)
                val acc = java.util.Collections.synchronizedList(
                    (cachedSources ?: movie0.torrents).toMutableList())
                fun pushPartial(part: List<Source>) {
                    if (part.isEmpty()) return
                    val snapshot = synchronized(acc) { acc += part; acc.toList() }
                    val merged = Api.cleanSources(snapshot)
                    scope.launch { sources = merged; loading = false }
                    FrameCache.saveSources("movie:${movie0.id}", merged)
                }
                val detailJob = async {
                    // کش قدیمی بدون نام اصلی برای مجموعه‌هایی مثل رجب
                    // (عنوان فارسی در منبع نتیجه ندارد) لینک را خراب می‌کند؛
                    // حتی اگر تازه باشد، نام اصلی از TMDB گرفته شود.
                    if (detailFresh && cachedDetail != null &&
                        cachedDetail.first.originalTitle.isNotBlank()) cachedDetail.first
                    else if (Api.iranMode && movie0.id.startsWith("tmdb"))
                        SmartGateway.detail(ctx, cachedDetail?.first ?: movie0)?.movie
                            ?: cachedDetail?.first ?: movie0
                    else Api.tmdbDetail(key, cachedDetail?.first ?: movie0)
                }
                val jobs = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
                if (!sourcesFresh) {
                    jobs += async { pushPartial(CCloud.movieSources(movie)) }
                    jobs += async {
                        val imdb = (cachedDetail?.first ?: movie0).imdb
                        if (imdb.isNotBlank()) pushPartial(
                            Api.builtInStreams(imdb, false, includeTorrent = torrentOn))
                    }
                    if (torrentOn) jobs += async {
                        pushPartial(Api.apibay("${movie0.title} ${movie0.year}")) }
                }
                val full = try { detailJob.await() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { cachedDetail?.first ?: movie0 }
                movie = full
                if (!detailFresh) FrameCache.saveDetail(ctx, full, emptyList())
                // اگر imdb تازه از جزئیات آمد و منبع داخلی هنوز پرسیده نشده، همان موقع بپرس
                if (!sourcesFresh && (cachedDetail?.first ?: movie0).imdb.isBlank() &&
                    full.imdb.isNotBlank()) {
                    jobs += async { pushPartial(
                        Api.builtInStreams(full.imdb, false, includeTorrent = torrentOn)) }
                }
                if (torrentOn && full.torrents.isNotEmpty()) pushPartial(full.torrents)
                jobs.forEach { runCatching { it.await() } }
                val initialInput = cachedDetail?.first ?: movie0
                if (synchronized(acc) { acc.none { it.isDirect } } &&
                    (full.title != initialInput.title ||
                        full.originalTitle != initialInput.originalTitle)) {
                    // ورودی اول ممکن است نام اصلی نداشته باشد (علاقه‌مندی/کش قدیمی)؛
                    // با جزئیات کامل TMDB یک بار دیگر منبع مستقیم پرسیده شود.
                    pushPartial(CCloud.movieSources(full))
                }
                loading = false
            }
        }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            loading = false
            if (selectedEp == null) epLoading = false
        }
    }
    fun loadSeason(s: Int) {
        season = s; selectedEp = null; epSources = emptyList()
        val cachedEps = FrameCache.loadEpisodes(ctx, movie, s)
        if (cachedEps != null) { episodes = cachedEps; epLoading = false }
        else { episodes = emptyList(); epLoading = true }
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) {
                    if (Api.iranMode && movie.id.startsWith("tmdb"))
                        SmartGateway.detail(ctx, movie, s)?.episodes
                            ?.ifEmpty { CCloud.seriesEpisodes(movie, s) }
                            ?: CCloud.seriesEpisodes(movie, s)
                    else if (Api.iranMode || movie.id.startsWith("cc"))
                        CCloud.seriesEpisodes(movie, s)
                    else Api.tmdbEpisodes(Prefs.tmdbKey(ctx), movie, s)
                        .ifEmpty { CCloud.seriesEpisodes(movie, s) }
                }
                if (fresh.isNotEmpty() && season == s) {
                    episodes = fresh
                    withContext(Dispatchers.IO) { FrameCache.saveEpisodes(ctx, movie, s, fresh) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* قسمت‌های کش‌شده می‌مانند */ }
            finally { if (season == s) epLoading = false }
        }
    }
    fun loadEpisode(ep: Episode) {
        selectedEp = ep
        val key = "episode:${movie.id}:${ep.season}:${ep.number}"
        val cached = FrameCache.loadSources(key)
        if (cached != null) { epSources = cached; epLoading = false; return }
        epSources = emptyList(); epLoading = true
        scope.launch {
          val startedAt = System.currentTimeMillis()
          try {
            fun onPartial(partial: List<Source>) {
                scope.launch {
                    if (selectedEp?.season == ep.season && selectedEp?.number == ep.number &&
                        partial.isNotEmpty()) { epSources = partial; epLoading = false }
                }
            }
            // اگر پیش‌fetch همین قسمت در راه است، همان منتظر بماند؛
            // درخواست دوم پشت قفل جستجو صف می‌کشید و وضعیت جستجو
            // دقیقه‌ها گیر می‌کرد.
            val joining = if (prefetchKey == key) prefetchJob else null
            var result = if (joining != null)
                withTimeoutOrNull(50_000L) { joining.await() } ?: emptyList()
            else withContext(Dispatchers.IO) {
                Api.episodeSources(movie, ep.season, ep.number,
                    Prefs.torrentEnabled(ctx)) { onPartial(it) } }
            if (result.none { it.isDirect } &&
                System.currentTimeMillis() - startedAt < 20_000L) {
                // تلاش خودکار دوم فقط برای شکست سریع/لحظه‌ای؛ اگر تلاش
                // اول خودش طولانی شده، تکرارش فقط «در حال بررسی» را
                // دو برابر می‌کند. زدن روی باکس خالی دوباره تلاش می‌کند.
                result = withContext(Dispatchers.IO) {
                    Api.episodeSources(movie, ep.season, ep.number,
                        Prefs.torrentEnabled(ctx), deadlineMs = 25_000L) { onPartial(it) }
                }
            }
            if (selectedEp?.season == ep.season && selectedEp?.number == ep.number) {
                epSources = result; epLoading = false
            }
            if (result.isNotEmpty()) FrameCache.saveSources(key, result)
            // قسمت بعدی در پس‌زمینه و جدا از این بارگذاری آماده شود
            val next = episodes.firstOrNull { it.number == ep.number + 1 }
            if (next != null) {
                val nKey = "episode:${movie.id}:${next.season}:${next.number}"
                if (FrameCache.loadSources(nKey) == null) scope.launch(Dispatchers.IO) {
                    runCatching {
                        val pre = Api.episodeSources(movie, next.season, next.number,
                            Prefs.torrentEnabled(ctx))
                        if (pre.isNotEmpty()) FrameCache.saveSources(nKey, pre)
                    }
                }
            }
          } catch (e: CancellationException) { throw e }
          catch (e: Exception) {
              // وضعیت جستجو در هر خطایی باید تمام شود
          } finally {
              if (selectedEp?.season == ep.season && selectedEp?.number == ep.number)
                  epLoading = false
          }
        }
    }
    // قسمت انتخاب‌شده بالای لیست (زیر چیپ‌های فصل) با باکس‌ها می‌نشیند؛
    // با آمدن قسمت‌های فصل، قسمت اول خودکار انتخاب می‌شود تا باکس‌ها آماده باشند.
    var restoredInitialEpisode by remember { mutableStateOf(false) }
    LaunchedEffect(episodes, season) {
        if (movie.isTv && episodes.isNotEmpty() &&
            (selectedEp == null || selectedEp!!.season != season)) {
            // برگشت از پلیر: همان فصل و قسمت پخش‌شده انتخاب شود، نه قسمت اول
            val initial = if (!restoredInitialEpisode && season == initialSeason)
                episodes.firstOrNull { it.number == initialEpisode } else null
            // تا فصل اولیه نرسیده، پرچم را مصرف نکن؛ وگرنه برگشت از پلیر
            // به‌جای قسمت پخش‌شده، قسمت اول فصل اشتباه را انتخاب می‌کند.
            if (initialSeason <= 0 || season == initialSeason)
                restoredInitialEpisode = true
            loadEpisode(initial ?: episodes.first())
        }
    }
    fun selectEpisode(ep: Episode, mode: String? = null) {
        if (mode != null) epBoxMode = mode
        loadEpisode(ep)
        // برگرد بالای باکس‌های ثابت تا لینک‌های قسمت انتخاب‌شده دیده شوند
        scope.launch {
            try { detailListState.animateScrollToItem(1) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* لیست هنوز آماده نیست */ }
        }
    }

    if (showRecap && selectedEp != null) RecapDialog(movie, selectedEp!!) { showRecap = false }
    LazyColumn(Modifier.fillMaxSize(), state = detailListState) {
        item {
            // طرح مرجع محمد: بک‌دراپ با لبه پایینی منحنی و لوزی قرمز تریلر
            // وسط مرز بک‌دراپ و بدنه. دکمه‌های بالای صفحه دست نخورده‌اند.
            Box(Modifier.fillMaxWidth().height(376.dp)) {
                Box(Modifier.fillMaxWidth().height(306.dp).clip(CurvedBackdropShape)) {
                    NetImage(movie.backdrop.ifBlank { movie.poster }, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                        listOf(Color.Transparent, Bg.copy(alpha = 0.55f)))))
                }
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    Icon(Icons.Filled.ArrowForward, "برگشت", tint = Color.White)
                }
                // چهار دکمه هم‌اندازه بالای بک‌دراپ، بدون دایره:
                // از چپ به راست زنگوله، قلب، روبان لیست تماشا و اشتراک‌گذاری.
                Row(Modifier.align(Alignment.TopEnd).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(48.dp).clickable { shareTitle() },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.IosShare, "اشتراک‌گذاری", tint = Color.White,
                            modifier = Modifier.size(29.dp))
                    }
                    Box(Modifier.size(48.dp).clickable { toggleWatchlist() },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Bookmark, "لیست تماشا",
                            tint = if (isWatchlisted) Red else Color.White,
                            modifier = Modifier.size(29.dp))
                    }
                    Box(Modifier.size(48.dp).clickable { toggleHeartFavorite() },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Favorite, "علاقه‌مندی",
                            tint = if (isHeartFavorite) Red else Color.White,
                            modifier = Modifier.size(29.dp))
                    }
                    SmartNotifyBell(movie) {
                        if (movie.isTv) openSmart(movie,
                            selectedEp?.season ?: season, selectedEp?.number ?: 0)
                        else openSmart(movie, 0, 0)
                    }
                }
                Box(Modifier.align(Alignment.TopCenter).padding(top = 262.dp)) {
                    TrailerDiamond { playTrailer() }
                }
            }
            // عنوان درشت، پوستر کوچک سمت راست، بج IMDb، سال/نوع و چیپ‌های ژانر
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.Top) {
                NetImage(movie.poster, Modifier.width(92.dp).height(138.dp)
                    .clip(RoundedCornerShape(14.dp)))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    val detailTitleSize = when {
                        movie.title.length > 34 -> 20.sp
                        movie.title.length > 22 -> 23.sp
                        else -> 27.sp
                    }
                    Text(movie.title, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = detailTitleSize,
                        lineHeight = detailTitleSize * 1.4f, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFFF5C518))
                            .padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Text("IMDb " + String.format("%.1f", movie.rating) + "/10",
                                color = Color.Black, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }
                        Text(if (movie.isTv) "سریال" else "فیلم", color = Silver,
                            fontFamily = Vazir, fontSize = 14.sp)
                        if (movie.year > 0) Text(faDigits(movie.year), color = Silver,
                            fontFamily = Vazir, fontSize = 14.sp)
                        if (movie.runtime > 0) Text("${faDigits(movie.runtime)} دقیقه",
                            color = Silver, fontFamily = Vazir, fontSize = 14.sp)
                    }
                    if (movie.genres.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            movie.genres.forEach { g ->
                                Box(Modifier.clip(RoundedCornerShape(50))
                                    .background(Color(0xFF232323))
                                    .padding(horizontal = 14.dp, vertical = 7.dp)) {
                                    Text(g, color = Color.White, fontFamily = Vazir,
                                        fontSize = 13.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            StorySection(movie)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = Red)
            msg?.let { Text(it, color = Color(0xFFFFC46B), fontFamily = Vazir, modifier = Modifier.padding(16.dp)) }
        }

        if (movie.isTv) {
            // طرح تأییدشده محمد: تریلر با متن وسط، پخش آنلاین و دانلود مستقیم
            // کوچک‌تر و هم‌اندازه در یک خط؛ قسمت‌ها پنهان‌اند و با زدن هر باکس
            // بخش مربوط (فصل‌ها، لینک‌ها و لیست قسمت‌ها) زیر باکس‌ها باز می‌شود.
            // خلاصه و بازیگران بالای صفحه‌اند؛ امتیاز و نظرها زیر دو باکس‌اند.
            item {
                Column(Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlayDownloadPills(epSources, epLoading, epBoxMode) { m ->
                        epBoxMode = m; flowStep = 1
                        if (m != null && !epLoading && epSources.none { it.isDirect })
                            selectedEp?.let { loadEpisode(it) }
                    }
                }
                if (epBoxMode != null) {
                    // چیپ‌های فصل
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                        .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        seasons.forEach { s ->
                            Box(Modifier.clip(RoundedCornerShape(12.dp))
                                .background(if (s == season) Red else Color(0xFF1F1F1F))
                                .border(1.dp, if (s == season) Red else Color(0xFF3A3A3A),
                                    RoundedCornerShape(12.dp))
                                .clickable { loadSeason(s) }
                                .padding(horizontal = 16.dp, vertical = 7.dp)) {
                                Text("فصل ${faDigits(s)}", color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (epBoxMode == "download" && flowStep == 1) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            SeasonDownloadCard(movie, season, episodes)
                        }
                    }
                    if (flowStep == 2) {
                        Text("‹ برگشت به انتخاب قسمت", color = Color(0xFFFF3B47), fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                .clickable { flowStep = 1 })
                    }
                    val selEp = selectedEp
                    if (flowStep == 1 && selEp != null &&
                        (selEp.number > 1 || selEp.season > 1)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            .clickable { showRecap = true }.padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = Color(0xFFFF3B47),
                                modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("خلاصه قسمت قبل", color = Silver, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    // لینک‌های پخش/دانلود قسمت انتخاب‌شده — فقط مرحله دوم
                    if (selEp != null && flowStep == 2) {
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            SourceBoxes(epSources, epLoading, movie.trailer,
                                onPlay = { src -> play(PlayReq(movie, src, null, null,
                                    "فصل ${selEp.season} قسمت ${selEp.number}",
                                    selEp.season, selEp.number, sources = epSources)) },
                                onDownload = { src ->
                                    // دانلود چند قسمت با همان کیفیت انتخاب‌شده
                                    val targets = episodes.filter {
                                        "${it.season}:${it.number}" in downloadChecked }
                                    if (targets.size <= 1) {
                                        startOfflineDownload(ctx, movie, src, scope,
                                            selEp.season, selEp.number)
                                    } else if (!downloadBusy) {
                                        downloadBusy = true
                                        Toast.makeText(ctx,
                                            "دانلود ${targets.size} قسمت با کیفیت ${src.quality} شروع شد؛ حجم تقریبی هر قسمت ${src.size}",
                                            Toast.LENGTH_LONG).show()
                                        scope.launch {
                                            try {
                                                val wantQ = Regex("(2160|1440|1080|720|576|480|360)")
                                                    .find(src.quality)?.value
                                                for (ep in targets) {
                                                    val list = if (ep.number == selEp.number &&
                                                        ep.season == selEp.season) epSources
                                                    else withContext(Dispatchers.IO) {
                                                        Api.episodeSources(movie, ep.season,
                                                            ep.number, Prefs.torrentEnabled(ctx)) }
                                                    val pick = list.firstOrNull { it.isDirect &&
                                                        (wantQ == null || it.quality.contains(wantQ)) }
                                                        ?: list.firstOrNull { it.isDirect }
                                                    if (pick != null) startOfflineDownload(
                                                        ctx, movie, pick, scope,
                                                        ep.season, ep.number)
                                                }
                                            } finally { downloadBusy = false }
                                        }
                                    }
                                },
                                only = epBoxMode, linksOnly = true)
                        }
                    }
                    if (epLoading) LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(16.dp), color = Red)
                }
            }
            // همه قسمت‌ها در لیست‌اند؛ قسمت انتخاب‌شده با حاشیه قرمز مشخص است و
            // زدن روی هر قسمت فقط انتخاب را عوض می‌کند.
            if (epBoxMode != null && flowStep == 1) {
                items(episodes.distinctBy { it.season to it.number },
                key = { "ep-${it.season}-${it.number}" }) { ep ->
                    val epKey = "${ep.season}:${ep.number}"
                    val isChecked = epKey in downloadChecked
                    val isSelected = if (epBoxMode == "download") isChecked
                        else selectedEp != null &&
                            ep.season == selectedEp!!.season && ep.number == selectedEp!!.number
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) Color(0xFF3A0A0E) else Color(0xFF1B1B1B))
                        .border(1.dp, if (isSelected) Red else Color(0xFF2C2C2C),
                            RoundedCornerShape(14.dp))
                        .clickable {
                            // زدن قسمت خودش کاربر را مستقیم به انتخاب کیفیت می‌برد؛
                            // در دانلود فقط یک قسمت انتخاب می‌شود.
                            if (epBoxMode == "download") {
                                downloadChecked = setOf(epKey)
                                loadEpisode(ep)
                            } else selectEpisode(ep)
                            flowStep = 2
                            scope.launch {
                                runCatching { detailListState.animateScrollToItem(1) }
                            }
                        }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).clip(CircleShape)
                            .background(if (isSelected) Red else Color(0xFF2A2A2A))
                            .clickable(enabled = epBoxMode == "download") {
                                // دایره فقط همان یک قسمت دانلود را انتخاب/حذف می‌کند
                                // و به مرحله کیفیت نمی‌رود.
                                downloadChecked = if (isChecked)
                                    emptySet() else setOf(epKey)
                                loadEpisode(ep)
                            },
                            contentAlignment = Alignment.Center) {
                            if (epBoxMode == "download" && isChecked)
                                Icon(Icons.Filled.Check, null, tint = Color.White,
                                    modifier = Modifier.size(20.dp))
                            else if (isSelected)
                                Icon(Icons.Filled.PlayArrow, null, tint = Color.White,
                                    modifier = Modifier.size(20.dp))
                            else Text(faDigits(ep.number), color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("قسمت ${faDigits(ep.number)}",
                                color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                            val sub = when {
                                movie.runtime > 0 -> "${faDigits(movie.runtime)} دقیقه"
                                cleanEpisodeName(ep).isNotBlank() -> cleanEpisodeName(ep)
                                ep.rating > 0 -> "★ " + String.format("%.1f", ep.rating)
                                else -> ""
                            }
                            if (sub.isNotBlank()) Text(sub, color = Silver,
                                fontFamily = Vazir, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        if (isSelected) Text("انتخاب شد", color = Color(0xFFFF6B74),
                            fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
            // بازیگران و امتیاز بعد از لیست قسمت‌ها می‌آیند تا انتخاب قسمت
            // بلافاصله دیده شود و زیر بخش بازیگران گم نشود.
            item {
                CastAndRatingSection(movieForCast, voteCount, myVote, voteBusy) { toggleVote() }
            }
        } else {
            item {
                Spacer(Modifier.height(8.dp))
                // تریلر با متن وسط؛ پخش آنلاین و دانلود مستقیم کوچک‌تر و
                // هم‌اندازه در یک خط؛ لینک‌ها با زدن هر باکس زیرشان باز می‌شوند.
                // خلاصه و بازیگران بالای صفحه‌اند؛ امتیاز و نظرها زیر دو باکس‌اند.
                Column(Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlayDownloadPills(sources, loading, movieBoxMode) { m ->
                        movieBoxMode = m
                    }
                }
                if (movieBoxMode != null) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        SourceBoxes(sources, loading, movie.trailer,
                            onPlay = { src -> play(PlayReq(movie, src, null, null, sources = sources)) },
                            onDownload = { src -> startOfflineDownload(ctx, movie, src, scope) },
                            only = movieBoxMode, linksOnly = true)
                    }
                }
                CastAndRatingSection(movieForCast, voteCount, myVote, voteBusy) { toggleVote() }
            }
        }

        // نظرات کاربران و عناوین مرتبط، پایین باکس دانلود مستقیم
        item { CommentsSection(movie, requireLogin) }
        item { RelatedSection(movie, open) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun DownloadsEmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)) {
            Icon(icon, null, tint = Color(0xFF3A3A3A), modifier = Modifier.size(96.dp))
            Spacer(Modifier.height(16.dp))
            Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = Silver, fontFamily = Vazir, fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 22.sp)
        }
    }
}

@Composable
fun NotificationsScreen(onBack: () -> Unit, requireLogin: () -> Unit, open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(FavNotify.items(ctx)) }
    LaunchedEffect(Unit) {
        FavNotify.markAllRead(ctx)
        items = FavNotify.items(ctx)  // نقطه خوانده‌نشده روی صفحه نماند
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ArrowForward, "برگشت", tint = Color.White,
                modifier = Modifier.size(28.dp).clickable { onBack() })
            Spacer(Modifier.width(8.dp))
            Text("اعلان‌ها", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 24.sp)
            Spacer(Modifier.weight(1f))
            if (items.isNotEmpty()) Text("پاک کردن همه", color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.clickable { FavNotify.clear(ctx); items = emptyList() })
        }
        Spacer(Modifier.height(16.dp))
        if (!Account.isLoggedIn(ctx)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
                .clickable { requireLogin() }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Person, null, tint = Red, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("برای اعلان علاقه‌مندی‌ها وارد شو", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("قسمت جدید و کیفیت بهتر فقط برای کاربر ثبت‌نام‌شده خبر داده می‌شود",
                        color = Silver, fontFamily = Vazir, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Notifications, null, tint = Color.DarkGray,
                        modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("اعلانی نیست", color = Silver, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("نسخه جدید اپ، قسمت جدید یا کیفیت بهتر علاقه‌مندی‌هایت اینجا می‌آید",
                        color = Color.Gray, fontFamily = Vazir, fontSize = 12.sp)
                }
            }
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { n ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
                    .clickable { n.movie?.takeIf { it.id.isNotBlank() }?.let(open) }
                    .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (n.movie != null) NetImage(n.movie.poster,
                        Modifier.width(52.dp).height(76.dp).clip(RoundedCornerShape(8.dp)))
                    else Box(Modifier.width(52.dp).height(76.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A0D10)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Download, null, tint = Red,
                            modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(n.title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(n.body, color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                        Text(java.text.SimpleDateFormat("yyyy/MM/dd HH:mm",
                            java.util.Locale.US).format(java.util.Date(n.ts)),
                            color = Color.Gray, fontSize = 11.sp)
                    }
                    if (!n.read) Box(Modifier.size(9.dp).clip(CircleShape).background(Red))
                }
            }
        }
    }
}
