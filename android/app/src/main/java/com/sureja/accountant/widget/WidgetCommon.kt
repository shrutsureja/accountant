package com.sureja.accountant.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.sureja.accountant.MainActivity
import com.sureja.accountant.data.AccountantRepository
import com.sureja.accountant.data.MonthRange
import com.sureja.accountant.data.local.AccountantDao
import com.sureja.accountant.data.local.CategoryEntity
import com.sureja.accountant.data.local.NamedAmount
import com.sureja.accountant.data.local.TransactionListItem
import com.sureja.accountant.data.local.TransactionStatus
import com.sureja.accountant.data.preferences.AuthStore
import com.sureja.accountant.ui.categoryPickerSections
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun dao(): AccountantDao
    fun authStore(): AuthStore
    fun repository(): AccountantRepository
}

internal fun widgetEntry(context: Context): WidgetEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)

/** Refreshes every Accountant widget on the home screen. */
suspend fun updateAllWidgets(context: Context) {
    runCatching { SpendingWidget().updateAll(context) }
    runCatching { ReviewWidget().updateAll(context) }
    runCatching { QuickAddWidget().updateAll(context) }
}

// ---- Data (read only from Room, so the widgets work offline) ----

data class SpendingData(
    val signedIn: Boolean = true,
    val monthLabel: String = currentMonthLabel(),
    val monthTotalPaise: Long = 0,
    val todayTotalPaise: Long = 0,
    val categories: List<NamedAmount> = emptyList(),
    val recent: List<TransactionListItem> = emptyList(),
)

data class ReviewData(
    val signedIn: Boolean = true,
    val count: Int = 0,
    val items: List<TransactionListItem> = emptyList(),
)

data class QuickAddData(
    val signedIn: Boolean = true,
    val todayTotalPaise: Long = 0,
    val shortcuts: List<CategoryEntity> = emptyList(),
)

internal fun currentMonthLabel(): String = YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM"))

private fun todayRange(): MonthRange {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    return MonthRange(
        today.atStartOfDay(zone).toOffsetDateTime().toString(),
        today.plusDays(1).atStartOfDay(zone).toOffsetDateTime().toString(),
    )
}

fun spendingData(dao: AccountantDao, store: AuthStore): Flow<SpendingData> {
    val month = MonthRange.current()
    val today = todayRange()
    return combine(
        store.hasSession,
        dao.observeTotal(month.from, month.to),
        dao.observeTotal(today.from, today.to),
        dao.observeCategoryTotals(month.from, month.to),
        dao.observeLatest(TransactionStatus.CONFIRMED, 4),
    ) { signedIn, monthTotal, todayTotal, categories, recent ->
        SpendingData(signedIn, currentMonthLabel(), monthTotal, todayTotal, categories.take(3), recent)
    }
}

fun reviewData(dao: AccountantDao, store: AuthStore): Flow<ReviewData> = combine(
    store.hasSession,
    dao.observeReviewCount(),
    dao.observeLatest(TransactionStatus.DETECTED, 10),
) { signedIn, count, items -> ReviewData(signedIn, count, items) }

fun quickAddData(dao: AccountantDao, store: AuthStore): Flow<QuickAddData> {
    val today = todayRange()
    return combine(
        store.hasSession,
        dao.observeTotal(today.from, today.to),
        dao.observeCategories(),
        dao.observeRecentCategoryUsage(LocalDate.now().minusDays(90).toString()),
    ) { signedIn, todayTotal, categories, usage ->
        val sections = categoryPickerSections(categories, usage)
        QuickAddData(signedIn, todayTotal, (sections.frequent + sections.remaining).take(6))
    }
}

/** Whole rupees for big headline figures, so they stay large and fit. */
internal fun rupees(paise: Long): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply { maximumFractionDigits = 0 }
        .format(Math.round(paise / 100.0))

// ---- Shared look ----

internal object WidgetColors {
    val background = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF1B1F27))
    val primary = ColorProvider(day = Color(0xFF2563EB), night = Color(0xFF8AB4FF))
    val onPrimary = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF0B1A33))
    val tile = ColorProvider(day = Color(0xFFEAF2FF), night = Color(0xFF253247))
    val onTile = ColorProvider(day = Color(0xFF1D4ED8), night = Color(0xFFB9D0FF))
    val text = ColorProvider(day = Color(0xFF0F172A), night = Color(0xFFE6E9EF))
    val muted = ColorProvider(day = Color(0xFF64748B), night = Color(0xFF9AA4B2))
    val chip = ColorProvider(day = Color(0xFFFFF4E5), night = Color(0xFF3A2A12))
    val onChip = ColorProvider(day = Color(0xFFB45309), night = Color(0xFFFBBF77))
    val track = ColorProvider(day = Color(0xFFE2E8F0), night = Color(0xFF2C323D))
    val confirm = ColorProvider(day = Color(0xFFDCFCE7), night = Color(0xFF173A26))
    val onConfirm = ColorProvider(day = Color(0xFF15803D), night = Color(0xFF86EFAC))
    val ignore = ColorProvider(day = Color(0xFFF1F5F9), night = Color(0xFF2C323D))
}

internal fun openApp(context: Context, target: String? = null): Action {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        // A distinct data URI per target keeps each widget button's PendingIntent separate.
        data = Uri.parse("accountant://widget/${target ?: "home"}")
        if (target != null) putExtra(MainActivity.EXTRA_OPEN, target)
    }
    return actionStartActivity(intent)
}

@Composable
internal fun WidgetCard(onClick: Action? = null, content: @Composable () -> Unit) {
    var modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(22.dp)
        .background(WidgetColors.background).padding(16.dp)
    if (onClick != null) modifier = modifier.clickable(onClick)
    Box(modifier) { content() }
}

@Composable
internal fun SignedOut(context: Context) {
    Column(GlanceModifier.fillMaxSize().clickable(openApp(context)), verticalAlignment = Alignment.CenterVertically) {
        Text("Accountant", style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp))
        Spacer(GlanceModifier.height(4.dp))
        Text("Sign in to use this widget", style = TextStyle(color = WidgetColors.muted, fontSize = 14.sp))
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        GlanceModifier.padding(top = 10.dp, bottom = 4.dp),
        style = TextStyle(color = WidgetColors.muted, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    )
}
