package com.moviebox.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ---------- اجرای جستجوی هوشمند (بدون کلید؛ کلید اختیاری فقط فهم درخواست را بهتر می‌کند) ----------

data class SmartResult(val movie: Movie, val reason: String, val match: Int)

/** خلاصهٔ نمایشی نیت؛ بعد از تغییر نیت با AI/بذر هم باید تازه شود. */
private fun smartSummary(intent: SmartIntent): String {
    val parts = mutableListOf<String>()
    parts += when (intent.type) {
        SmartType.ANIME -> "انیمه"
        SmartType.TV -> "سریال"
        SmartType.MOVIE -> "فیلم"
        SmartType.ANY -> "فیلم و سریال"
    }
    if (intent.genres.isNotEmpty()) parts += intent.genres.joinToString(" و ")
    if (intent.similarTo.isNotBlank()) parts += "شبیه «${intent.similarTo}»"
    if (intent.minRating > 0) parts += "امتیاز بالا"
    if (intent.yearFrom > 0 && intent.yearTo == intent.yearFrom)
        parts += "سال ${faDigits(intent.yearFrom)}"
    else if (intent.yearFrom > 0) parts += "جدید"
    return parts.joinToString(" • ")
}

/** اگر کاربر کلید Groq وارد کرده باشد، نیت درخواست دقیق‌تر خوانده می‌شود؛ هر خطا = نیت محلی. */
private fun enhanceIntentWithAi(aiKey: String, query: String, local: SmartIntent): SmartIntent {
    if (aiKey.isBlank()) return local
    val system = "You extract a movie/TV search intent from a Persian request. " +
        "Reply with ONLY a JSON object: {\"type\":\"movie|tv|anime|any\",\"genres\":[Persian genre names],\"similarTo\":\"title or empty\",\"keywords\":\"plot keywords or empty\",\"yearFrom\":0,\"minRating\":0,\"language\":\"ISO code or empty\"}. " +
        "Genres must be from: ${SMART_GENRES.keys.joinToString(", ")}."
    val reply = Api.groqChat(aiKey, system, query) ?: return local
    return runCatching {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return@runCatching local
        val j = JSONObject(reply.substring(start, end + 1))
        val type = when (j.optString("type").trim().lowercase()) {
            "movie" -> SmartType.MOVIE
            "tv" -> SmartType.TV
            "anime" -> SmartType.ANIME
            "any" -> SmartType.ANY
            else -> local.type
        }
        val genres = mutableListOf<String>()
        val ga = j.optJSONArray("genres")
        if (ga != null) for (i in 0 until ga.length()) {
            val g = ga.optString(i).trim()
            if (g in SMART_GENRES && g !in genres) genres += g
        }
        val mergedGenres = genres.ifEmpty { local.genres }.let {
            if (type == SmartType.ANIME) (listOf("انیمیشن") + it).distinct() else it
        }
        // خروجی مدل قابل اعتماد نیست: زبان/سال/امتیاز نامعتبر وارد کوئری TMDB نشود.
        val language = j.optString("language").trim().lowercase()
            .takeIf { it.matches(Regex("[a-z]{2}")) }
            ?: local.language.ifBlank { if (type == SmartType.ANIME) "ja" else "" }
        val merged = local.copy(
            type = type,
            genres = mergedGenres,
            similarTo = j.optString("similarTo").trim().take(120)
                .ifBlank { local.similarTo },
            keywords = j.optString("keywords").trim().take(120)
                .ifBlank { local.keywords },
            yearFrom = j.optInt("yearFrom").takeIf { it in 1900..2100 }
                ?: local.yearFrom,
            minRating = j.optDouble("minRating")
                .takeIf { it.isFinite() && it in 0.1..10.0 } ?: local.minRating,
            language = language,
        )
        merged.copy(summary = smartSummary(merged))
    }.getOrDefault(local)
}

private fun discoverParams(intent: SmartIntent, isTv: Boolean): String {
    val sb = StringBuilder()
    val genreIds = intent.genres.mapNotNull { g ->
        SMART_GENRES[g]?.let { if (isTv) it.second else it.first }
    }.distinct()
    if (genreIds.isNotEmpty()) sb.append("&with_genres=").append(genreIds.joinToString(","))
    if (intent.language.isNotBlank()) sb.append("&with_original_language=").append(intent.language)
    val dateField = if (isTv) "first_air_date" else "primary_release_date"
    if (intent.yearFrom > 0) sb.append("&$dateField.gte=${intent.yearFrom}-01-01")
    if (intent.yearTo > 0) sb.append("&$dateField.lte=${intent.yearTo}-12-31")
    if (intent.minRating > 0) sb.append("&vote_average.gte=${intent.minRating}")
    return sb.toString()
}

/** اجرای کامل جستجوی هوشمند؛ بدون VPN از دامنه فریم می‌گذرد و کلید هوش
 *  مصنوعی کاربر فقط روی گوشی برای فهم درخواست استفاده می‌شود. */
fun runSmartSearch(ctx: android.content.Context, tmdbKey: String, aiKey: String,
                   query: String): Pair<SmartIntent, List<SmartResult>> {
    val intent = enhanceIntentWithAi(aiKey, query, parseSmartIntent(query))
    if (Api.iranMode) {
        val viaDomain = SmartGateway.smartSearch(ctx, intent)
        if (viaDomain.isNotEmpty()) return intent to viaDomain
    }
    val direct = runSmartSearchDirect(tmdbKey, intent)
    if (direct.second.isNotEmpty()) return direct
    val viaDomain = SmartGateway.smartSearch(ctx, intent)
    return if (viaDomain.isNotEmpty()) intent to viaDomain else direct
}

private fun runSmartSearchDirect(tmdbKey: String, intent0: SmartIntent):
        Pair<SmartIntent, List<SmartResult>> {
    var intent = intent0
    val picks = mutableListOf<Pair<Movie, String>>()

    if (intent.similarTo.isNotBlank()) {
        val candidates = Api.tmdbSearchAll(tmdbKey, intent.similarTo)
        val seed = candidates.firstOrNull {
            when (intent.type) {
                SmartType.MOVIE -> !it.isTv
                SmartType.TV, SmartType.ANIME -> it.isTv
                SmartType.ANY -> true
            }
        } ?: candidates.firstOrNull()
        if (seed != null) {
            if (16 in seed.genreIds && seed.originalLanguage == "ja" && intent.type == SmartType.ANY) {
                // «مثل فلان انیمه» بدون گفتن کلمهٔ انیمه هم باید انیمه برگرداند
                intent = intent.copy(type = SmartType.ANIME,
                    genres = (listOf("انیمیشن") + intent.genres).distinct(), language = "ja")
                intent = intent.copy(summary = smartSummary(intent))
            }
            Api.tmdbRecommendations(tmdbKey, seed).forEach {
                picks += it to "شبیه «${seed.title}»"
            }
        }
    }

    if (picks.count { matchesSmartIntent(it.first, intent) } < 20) {
        val types = when (intent.type) {
            SmartType.MOVIE -> listOf(false)
            SmartType.TV, SmartType.ANIME -> listOf(true)
            SmartType.ANY -> listOf(false, true)
        }
        val reason = buildString {
            append(intent.genres.joinToString(" و ").ifBlank { "بر اساس درخواستت" })
            if (intent.minRating > 0) append(" • امتیاز بالا")
        }
        for (isTv in types) {
            Api.tmdbDiscoverParams(tmdbKey, isTv, discoverParams(intent, isTv))
                .forEach { picks += it to reason }
        }
    }

    if (intent.keywords.isNotBlank() && intent.similarTo.isBlank()) {
        val kw = Api.tmdbSearchAll(tmdbKey, intent.keywords)
        // نتیجهٔ داستانی جلوتر می‌نشیند، ولی کشف ژانری هم می‌ماند
        val kwPicks = kw.map { it to "نزدیک به داستانی که گفتی" }
        picks.addAll(0, kwPicks)
    }

    val filtered = picks.filter { (movie, _) ->
        matchesSmartIntent(movie, intent)
    }
    val deduped = dedupeRecommendations(filtered, keyOf = { "${it.isTv}:${it.id}" }, limit = 30)
    val sorted = deduped.sortedWith(
        compareByDescending<SmartPick<Movie>> { smartRelevance(it.item, intent, it.votes) }
            .thenByDescending { it.item.popularity })
    return intent to sorted.mapIndexed { i, p ->
        SmartResult(p.item, p.reason, smartMatchPercent(i, p.item.rating))
    }
}

// ---------- صفحه جستجوی هوشمند ----------

@Composable
fun SmartSearchScreen(open: (Movie) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var intentSummary by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SmartResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var gen by remember { mutableStateOf(0) }

    fun ask(text: String) {
        val q = text.trim()
        if (q.isBlank()) return
        asked = q; searched = true; loading = true; results = emptyList()
        val myGen = ++gen
        scope.launch {
            val (intent, found) = withContext(Dispatchers.IO) {
                runCatching { runSmartSearch(ctx, Prefs.tmdbKey(ctx), Prefs.aiKey(ctx), q) }
                    .getOrDefault(parseSmartIntent(q) to emptyList())
            }
            if (myGen != gen) return@launch
            intentSummary = intent.summary
            results = found
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowForward, "برگشت", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text("جستجوی هوشمند", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 21.sp)
                Text("بگو چی می‌خوای ببینی؛ خودم پیداش می‌کنم", color = Silver,
                    fontFamily = Vazir, fontSize = 12.sp)
            }
            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF2A0D10))
                .border(1.dp, Color(0xFF6E1A22), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = Color(0xFFFF3B47),
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("هوش مصنوعی", color = Color(0xFFFF3B47), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!searched) {
                item {
                    Spacer(Modifier.height(8.dp))
                    Text("مثلاً بپرس:", color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    listOf(
                        "یه انیمه مثل حمله به تایتان می‌خوام اکشنش زیاد باشه",
                        "فیلم ترسناک جدید با امتیاز بالا",
                        "سریال جنایی تاریک و سنگین",
                        "یه فیلم عاشقانه ایرانی",
                    ).forEach { example ->
                        Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Card)
                            .border(1.dp, Color(0xFF26262E), RoundedCornerShape(14.dp))
                            .clickable { query = example; ask(example) }
                            .padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text(example, color = Color.White, fontFamily = Vazir, fontSize = 14.sp)
                        }
                    }
                }
            } else {
                item {
                    // حباب درخواست کاربر
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                        Box(Modifier.fillMaxWidth(0.85f).clip(
                            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                                bottomStart = 18.dp, bottomEnd = 4.dp))
                            .background(Red).padding(horizontal = 14.dp, vertical = 11.dp)) {
                            Text(asked, color = Color.White, fontFamily = Vazir, fontSize = 15.sp,
                                lineHeight = 24.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(34.dp).clip(CircleShape)
                            .background(Brush.radialGradient(
                                listOf(Color(0xFFFF2B35), Color(0xFF8F0E16)))),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = Color.White,
                                modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(9.dp))
                        Box(Modifier.weight(1f).clip(
                            RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp,
                                bottomStart = 18.dp, bottomEnd = 18.dp))
                            .background(Card).padding(horizontal = 14.dp, vertical = 11.dp)) {
                            Text(when {
                                loading -> "دارم برات می‌گردم…"
                                results.isEmpty() ->
                                    "چیزی پیدا نکردم؛ اینترنت را چک کن یا درخواستت را جور دیگری بگو."
                                else -> "این‌ها نزدیک‌ترین‌ها به درخواستت هستن" +
                                    if (intentSummary.isNotBlank()) " ($intentSummary):" else ":"
                            }, color = Color.White, fontFamily = Vazir, fontSize = 14.sp,
                                lineHeight = 23.sp)
                        }
                    }
                    if (loading) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
                    }
                }
                items(results, key = { "${it.movie.isTv}:${it.movie.id}" }) { r ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
                        .border(1.dp, Color(0xFF26262E), RoundedCornerShape(14.dp))
                        .clickable { open(r.movie) }.padding(10.dp)) {
                        NetImage(r.movie.poster,
                            Modifier.width(64.dp).height(92.dp).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.movie.title, color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(
                                if (r.movie.isTv) "سریال" else null,
                                if (r.movie.year > 0) faDigits(r.movie.year) else null,
                                if (r.movie.rating.isFinite() && r.movie.rating > 0)
                                    "★ ${String.format(java.util.Locale.US, "%.1f", r.movie.rating)}"
                                else null,
                            ).joinToString(" • "),
                                color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                            Spacer(Modifier.height(5.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.clip(RoundedCornerShape(50))
                                    .background(Color(0xFF2A0D10))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text("تطابق ${faDigits(r.match)}٪",
                                        color = Color(0xFFFF3B47), fontFamily = Vazir,
                                        fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(7.dp))
                                Text(r.reason, color = Color.Gray, fontFamily = Vazir,
                                    fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = false,
                maxLines = 2,
                placeholder = { Text("بپرس، جستجو کن…", color = Color.Gray, fontFamily = Vazir) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onSearch = { ask(query) }),
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = Red, unfocusedBorderColor = Color(0xFF3A3C44),
                    focusedContainerColor = Color(0xFF141519),
                    unfocusedContainerColor = Color(0xFF141519)))
            Spacer(Modifier.width(9.dp))
            Box(Modifier.size(52.dp).clip(CircleShape).background(Red)
                .clickable { ask(query) },
                contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(
                    Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Filled.Send, "بپرس", tint = Color.White,
                    modifier = Modifier.size(23.dp))
            }
        }
    }
}

// ---------- ردیف پیشنهاد شخصی‌سازی‌شده خانه ----------

/** پارامتر discover سلیقه‌ای: ژانرها با «یا» تا انتخاب چند ژانر نتیجه را خفه نکند. */
private fun tasteDiscoverParams(intent: SmartIntent, isTv: Boolean): String {
    val sb = StringBuilder()
    val genreIds = intent.genres.mapNotNull { g ->
        SMART_GENRES[g]?.let { if (isTv) it.second else it.first }
    }.distinct()
    if (genreIds.isNotEmpty()) sb.append("&with_genres=").append(genreIds.joinToString("|"))
    if (intent.language.isNotBlank()) sb.append("&with_original_language=").append(intent.language)
    val dateField = if (isTv) "first_air_date" else "primary_release_date"
    if (intent.yearFrom > 0) sb.append("&$dateField.gte=${intent.yearFrom}-01-01")
    if (intent.yearTo > 0) sb.append("&$dateField.lte=${intent.yearTo}-12-31")
    return sb.toString()
}

/**
 * پیشنهاد واقعی بر اساس سلیقه ذخیره‌شده کاربر + بذرهای علاقه‌مندی/ادامه تماشا.
 * دیگر fallback ترند هفته نیست: اگر هوش مصنوعی خاموش است ردیف نمی‌آید و اگر
 * سلیقه و بذری نیست، صادقانه گفته می‌شود سلیقه را مشخص کن.
 */

/**
 * پشتیبان ردیف پیشنهاد خانه بعد از دو دقیقه: کاتالوگ دوم با همان
 * پاک‌سازی خودمان (حذف آیتم غیرسینمایی، خلاصه تمیز و بازیگران جدا از متن)
 * خوانده می‌شود؛ متن خام و شلخته منبع مستقیم نشان داده نمی‌شود.
 */
private fun cleanedCatalogFallbackPicks(
    taste: TasteProfile,
    excludedTitles: Set<String>,
): List<SmartPick<Movie>> {
    val wantedGenres = tasteGenres(taste).toSet()
    val wantedTypes = taste.types.toSet()
    val candidates = CCloud.catalogHome()
        .flatMap { it.second }
        .filter { it.poster.isNotBlank() && !CCloud.isJunk(it) }
        .filter { movie ->
            listOf(movie.title, movie.originalTitle, movie.englishTitle)
                .map { it.trim().lowercase() }
                .none { it.isNotBlank() && it in excludedTitles }
        }
        .distinctBy { "${it.isTv}:${it.id}" }
    fun typeMatches(movie: Movie): Boolean = when {
        wantedTypes.isEmpty() -> true
        "انیمه" in wantedTypes && wantedTypes.size == 1 ->
            movie.isTv && "انیمیشن" in movie.genres
        "فیلم" in wantedTypes && "سریال" !in wantedTypes && "انیمه" !in wantedTypes ->
            !movie.isTv
        "سریال" in wantedTypes && "فیلم" !in wantedTypes -> movie.isTv
        else -> true
    }
    fun score(movie: Movie): Double {
        var value = movie.rating * 10.0
        if (typeMatches(movie)) value += 30.0
        value += movie.genres.count { it in wantedGenres } * 25.0
        if (taste.freshness == "new" && movie.year >= 2023) value += 12.0
        if (taste.freshness == "classic" && movie.year in 1..2000) value += 12.0
        return value
    }
    val ranked = candidates.sortedWith(
        compareByDescending<Movie> { score(it) }
            .thenByDescending { it.year }
            .thenByDescending { it.rating })
    val matched = ranked.filter { movie ->
        typeMatches(movie) &&
            (wantedGenres.isEmpty() || movie.genres.any { it in wantedGenres })
    }
    val chosen = (matched + ranked).distinctBy { "${it.isTv}:${it.id}" }.take(18)
    return chosen.map { movie ->
        val shared = movie.genres.filter { it in wantedGenres }
        val reason = if (shared.isNotEmpty())
            "چون ${shared.take(2).joinToString(" و ")} دوست داری"
        else "بر اساس سلیقه‌ات"
        SmartPick(movie, reason, 1)
    }
}

@Composable
fun AiRecommendationsRow(open: (Movie) -> Unit, favorites: List<Movie>,
                         watchlist: List<Movie>,
                         continueList: List<ContinueEntry>) {
    val ctx = LocalContext.current
    // هوک‌ها قبل از هر return مشروط‌اند تا روشن/خاموش شدن AI در همان
    // ترکیب، جای rememberها را جابه‌جا و کرش نکند. سلیقه هر بار تازه خوانده
    // می‌شود تا ویرایش در تنظیمات بدون بازسازی صفحه خانه دیده شود.
    val aiOn = Prefs.aiEnabled(ctx)
    val taste = Prefs.taste(ctx)
    var picks by remember { mutableStateOf<List<SmartPick<Movie>>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var fallbackShown by remember { mutableStateOf(false) }
    val seedKey = (favorites.map { it.id } + watchlist.map { it.id } +
        continueList.map { it.movie.id }).joinToString(",") +
        "|" + taste.toString() + "|" + aiOn + "|" + reloadTick

    LaunchedEffect(seedKey) {
        if (!aiOn) {
            picks = emptyList(); loading = false
            return@LaunchedEffect
        }
        loading = true
        fallbackShown = false
        val seeds = (favorites.map { it to "چون «${it.title}» رو دوست داشتی" } +
            watchlist.map { it to "چون «${it.title}» توی لیست تماشاته" } +
            continueList.map { it.movie to "چون «${it.movie.title}» رو می‌بینی" })
            .distinctBy { "${it.first.isTv}:${it.first.id}" }
            .filter { it.first.id.startsWith("tmdb") }
            .take(4)
        // بدون سلیقه و بدون بذر، ردیف نباید ترند عمومی را «پیشنهاد شخصی» جا بزند.
        if (taste.isEmpty && seeds.isEmpty()) {
            picks = emptyList(); loading = false
            return@LaunchedEffect
        }
        val intents = if (taste.isEmpty) emptyList() else tasteIntents(taste)
        val excludeKeys = (favorites + watchlist + continueList.map { it.movie })
            .map { "${it.isTv}:${it.id}" }.toSet()
        // اول همیشه مسیر دامنه فریم؛ روی اینترنت ایران بدون VPN هم همین
        // انتخاب‌های ذخیره‌شده پیشنهاد می‌سازند و به سنجش VPN وابسته نیست.
        val viaDomainFirst = withContext(Dispatchers.IO) {
            runCatching { SmartGateway.tastePicks(ctx, taste, seeds, excludeKeys) }
                .getOrDefault(emptyList())
        }
        if (!isActive) return@LaunchedEffect
        if (viaDomainFirst.isNotEmpty()) {
            if (!fallbackShown) picks = viaDomainFirst
            loading = false
            return@LaunchedEffect
        }
        val found = withContext(Dispatchers.IO) {
            try {
                coroutineScope {
                    val fromTaste = intents.map { intent ->
                        async {
                            try {
                                val isTv = intent.type != SmartType.MOVIE
                                Api.tmdbDiscoverParams(Prefs.tmdbKey(ctx), isTv,
                                    tasteDiscoverParams(intent, isTv))
                                    .filter { matchesTasteIntent(it, intent) }
                                    .map { it to tasteReason(it, taste) }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { emptyList() }
                        }
                    }
                    val fromSeeds = seeds.map { (seed, reason) ->
                        async {
                            try {
                                Api.tmdbRecommendations(Prefs.tmdbKey(ctx), seed)
                                    .filter { m -> intents.isEmpty() ||
                                        intents.any { matchesTasteIntent(m, it) } }
                                    .map { it to reason }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { emptyList() }
                        }
                    }
                    (fromTaste + fromSeeds).awaitAll().flatten()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { emptyList() }
        }
        if (!isActive) return@LaunchedEffect
        if (found.isEmpty()) {
            val viaDomain = withContext(Dispatchers.IO) {
                runCatching { SmartGateway.tastePicks(ctx, taste, seeds, excludeKeys) }
                    .getOrDefault(emptyList())
            }
            if (!isActive) return@LaunchedEffect
            if (viaDomain.isNotEmpty()) {
                if (!fallbackShown) picks = viaDomain
                loading = false
                return@LaunchedEffect
            }
        }
        val deduped = dedupeRecommendations(found, keyOf = { "${it.isTv}:${it.id}" },
            excludeKeys = excludeKeys, limit = 30)
        if (!fallbackShown) picks = deduped.sortedWith(
            compareByDescending<SmartPick<Movie>> { pick ->
                val best = intents.maxOfOrNull { smartRelevance(pick.item, it, pick.votes) }
                    ?: (pick.votes * 10.0 +
                        if (pick.item.rating.isFinite()) pick.item.rating else 0.0)
                best
            }.thenByDescending {
                if (it.item.popularity.isFinite()) it.item.popularity else 0.0
            }).take(18)
        // خالی ماندن مسیر اصلی پایان کار نیست؛ تا پایان مهلت دو دقیقه‌ای
        // وضعیت بارگذاری می‌ماند و بعد کاتالوگ دومِ پاک‌سازی‌شده تغذیه می‌شود.
        if (picks.isNotEmpty() || fallbackShown) loading = false
    }

    LaunchedEffect(seedKey) {
        if (!aiOn) return@LaunchedEffect
        val hasTasteOrSeeds = !taste.isEmpty ||
            favorites.isNotEmpty() || watchlist.isNotEmpty() ||
            continueList.isNotEmpty()
        if (!hasTasteOrSeeds) return@LaunchedEffect
        delay(120_000)
        if (!isActive || picks.isNotEmpty()) return@LaunchedEffect
        val excludedTitles = (favorites + watchlist +
            continueList.map { it.movie })
            .flatMap { listOf(it.title, it.originalTitle, it.englishTitle) }
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
        val fallback = withContext(Dispatchers.IO) {
            runCatching { cleanedCatalogFallbackPicks(taste, excludedTitles) }
                .getOrDefault(emptyList())
        }
        if (!isActive || picks.isNotEmpty()) return@LaunchedEffect
        if (fallback.isNotEmpty()) {
            fallbackShown = true
            picks = fallback
        }
        loading = false
    }

    if (!aiOn) return
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.AutoAwesome, null, tint = Red, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(7.dp))
        Column {
            Text("پیشنهاد هوش مصنوعی برای تو", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(when {
                loading -> "دارم بر اساس سلیقه‌ات می‌گردم…"
                picks.isNotEmpty() -> "بر اساس سلیقه خودت"
                taste.isEmpty -> "سلیقه‌ات را در تنظیمات > سلیقه و هوش مصنوعی مشخص کن"
                else -> "پیشنهادها نیامد؛ اینترنت را بررسی کن و دوباره تلاش کن"
            }, color = Silver, fontFamily = Vazir, fontSize = 11.sp)
        }
        if (!loading && picks.isEmpty() && !taste.isEmpty) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { reloadTick++ }) {
                Text("تلاش دوباره", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
    if (picks.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp)) {
        items(picks, key = { "${it.item.isTv}:${it.item.id}" }) { pick ->
            Column(Modifier.width(132.dp).clickable { open(pick.item) }) {
                NetImage(pick.item.poster,
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                Spacer(Modifier.height(5.dp))
                Text(pick.item.title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(pick.reason, color = Color(0xFFFF5A76), fontFamily = Vazir,
                    fontSize = 11.sp, lineHeight = 16.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------- خلاصه قسمت قبل ----------

/** متن عمدتاً فارسی است؟ (حروف فارسی در برابر لاتین) */
private fun isPersianText(t: String): Boolean {
    val fa = t.count { it in '\u0600'..'\u06FF' }
    val en = t.count { it in 'a'..'z' || it in 'A'..'Z' }
    return fa >= 3 && fa > en
}

/** ترجمه قابل قبول است؟ فارسی روان و قابل فهم، بدون هشدار سهمیه و بدون لاتین زیاد.
 *  اگر بد بود false تا همان پیام صادقانه «موجود نیست» بماند (شرط محمد). */
private fun isAcceptableTranslation(t: String): Boolean {
    if (!isPersianText(t)) return false
    val lower = t.lowercase()
    if ("mymemory" in lower || "quota" in lower || "warning" in lower ||
        "invalid" in lower || "error" in lower) return false
    val fa = t.count { it in '\u0600'..'\u06FF' }
    val en = t.count { it in 'a'..'z' || it in 'A'..'Z' }
    return en * 4 < fa // لاتین حداکثر یک‌چهارم فارسی (اسم‌های خاص مجازند)
}

@Composable
fun RecapDialog(movie: Movie, selected: Episode, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    // کلیددار تا خلاصه/عکس قسمت قبلی هنگام تعویض قسمت روی صفحه نماند.
    var loading by remember(movie.id, selected.season, selected.number) {
        mutableStateOf(true)
    }
    var prev by remember(movie.id, selected.season, selected.number) {
        mutableStateOf<Episode?>(null)
    }
    var text by remember(movie.id, selected.season, selected.number) {
        mutableStateOf("")
    }
    var note by remember(movie.id, selected.season, selected.number) {
        mutableStateOf("")
    }

    LaunchedEffect(movie.id, selected.season, selected.number) {
        loading = true
        val result = withContext(Dispatchers.IO) {
            try {
                val key = Prefs.tmdbKey(ctx)
                var target = previousEpisode(selected.season, selected.number)
                if (target != null && target.second == -1) {
                    val prevSeasonEps = Api.tmdbEpisodes(key, movie, target.first)
                    val last = prevSeasonEps.maxOfOrNull { it.number } ?: 0
                    target = if (last > 0) target.first to last else null
                }
                if (target == null) return@withContext Triple<Episode?, String, String>(
                    null, "", "این قسمت اول سریال است؛ قسمت قبلی ندارد.")
                var ep = Api.tmdbEpisode(key, movie, target.first, target.second, "fa-IR")
                var overview = ep?.overview.orEmpty()
                var langNote = ""
                // TMDB با fa-IR گاهی متن انگلیسی را به‌عنوان جایگزین برمی‌گرداند (خالی نیست)؛
                // پس فارسی بودن را با خود متن می‌سنجیم، نه فقط خالی نبودن.
                if (overview.isNotBlank() && !isPersianText(overview)) {
                    langNote = "خلاصه فارسی این قسمت در TMDB نیست؛ متن اصلی آمده است."
                }
                // عکس قسمت قبل: اگر still در پاسخ فارسی نبود، از پاسخ انگلیسی بگیر
                if (ep == null || ep.still.isBlank() || overview.isBlank()) {
                    val en = Api.tmdbEpisode(key, movie, target.first, target.second, "en-US")
                    if (ep == null) ep = en
                    else if (ep.still.isBlank() && en != null)
                        ep = ep.copy(still = en.still)
                    if (overview.isBlank()) {
                        overview = en?.overview.orEmpty()
                        if (overview.isNotBlank())
                            langNote = "خلاصه فارسی این قسمت در TMDB نیست؛ متن اصلی آمده است."
                    }
                }
                if (overview.isBlank()) return@withContext Triple(ep, "",
                    "برای قسمت قبل خلاصه‌ای پیدا نشد.")
                // کلید اختیاری کاربر: خلاصه کوتاه فارسی؛ در هر خطا متن TMDB می‌ماند.
                val aiKey = Prefs.aiKey(ctx)
                var summarized: String? = null
                if (aiKey.isNotBlank()) {
                    val prompt = "تو فقط و فقط به فارسی روان و محاوره‌ای می‌نویسی. " +
                        "از متن داده‌شده خلاصه قسمت قبل را در ۳ تا ۴ جمله کوتاه فارسی بنویس. " +
                        "هیچ کلمه انگلیسی ننویس، مقدمه ننویس، و چیزی فراتر از همین قسمت لو نده."
                    summarized = Api.groqChat(aiKey, prompt, overview)
                    // اگر خروجی فارسی روان نبود، یک بار دیگر با دستور صریح‌تر
                    if (summarized != null && !isAcceptableTranslation(summarized)) {
                        summarized = Api.groqChat(aiKey,
                            "پاسخ را فقط به زبان فارسی بنویس. ترجمه و خلاصه فارسی متن زیر را در ۳ جمله بنویس:",
                            overview)
                    }
                    if (summarized != null && !isAcceptableTranslation(summarized))
                        summarized = null
                    if (summarized != null) langNote = ""
                }
                // بدون کلید هم خلاصه فارسی می‌آید: ترجمه رایگان متن اصلی
                var translated: String? = null
                if (summarized == null && !isPersianText(overview)) {
                    translated = Api.translateToPersian(overview)
                        ?.takeIf { isAcceptableTranslation(it) }
                    if (translated != null) langNote = ""
                }
                // متن ترکی/انگلیسی خام هرگز نشان داده نمی‌شود
                val finalText = when {
                    summarized != null -> summarized
                    isPersianText(overview) -> overview
                    translated != null -> translated
                    else -> ""
                }
                if (finalText.isBlank())
                    langNote = "خلاصه فارسی این قسمت موجود نیست."
                Triple(ep, finalText, langNote)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Triple<Episode?, String, String>(
                    null, "", "خلاصه نیامد؛ اینترنت را چک کن و دوباره بزن.")
            }
        }
        if (!isActive) return@LaunchedEffect
        prev = result.first
        text = result.second
        note = result.third
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF141418))
            .border(1.dp, Color(0xFF26262E), RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(180.dp)) {
                NetImage(prev?.still?.takeIf { it.isNotBlank() }
                        ?: movie.backdrop.ifBlank { movie.poster },
                    Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color(0xFF141418)))))
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = Color(0xFFFF3B47),
                            modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("خلاصه قسمت قبل", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                    val p = prev
                    if (p != null) Text(
                        "فصل ${faDigits(p.season)} قسمت ${faDigits(p.number)}" +
                            cleanEpisodeName(p).let { if (it.isBlank()) "" else " - $it" },
                        color = Silver, fontFamily = Vazir, fontSize = 13.sp)
                }
                IconButton(onClick = onDismiss,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    Icon(Icons.Filled.Close, "بستن", tint = Color.White)
                }
            }
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = Red, modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp)
                        Spacer(Modifier.width(9.dp))
                        Text("در حال آوردن خلاصه…", color = Silver, fontFamily = Vazir)
                    }
                } else {
                    if (text.isNotBlank()) Text(text, color = Color(0xFFE6E6EA),
                        fontFamily = Vazir, fontSize = 15.sp, lineHeight = 27.sp)
                    if (note.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(note, color = Silver, fontFamily = Vazir, fontSize = 12.sp,
                            lineHeight = 20.sp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick = onDismiss, Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                    Text("فهمیدم، بریم قسمت جدید", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
