package com.sureja.accountant.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.unit.ColorProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.sureja.accountant.MainActivity
import com.sureja.accountant.R
import com.sureja.accountant.data.AccountantRepository
import com.sureja.accountant.data.MonthRange
import com.sureja.accountant.data.local.NamedAmount
import com.sureja.accountant.data.local.TransactionListItem
import com.sureja.accountant.data.local.TransactionStatus
import com.sureja.accountant.sync.SyncWorker
import com.sureja.accountant.data.local.AccountantDao
import com.sureja.accountant.data.preferences.AuthStore
import com.sureja.accountant.ui.money
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun dao(): AccountantDao
    fun authStore(): AuthStore
    fun repository(): AccountantRepository
}

data class WidgetSummary(
    val signedIn: Boolean = true,
    val monthLabel: String = "",
    val monthTotalPaise: Long = 0,
    val todayTotalPaise: Long = 0,
    val reviewCount: Int = 0,
    val review: List<TransactionListItem> = emptyList(),
    val categories: List<NamedAmount> = emptyList(),
    val recent: List<TransactionListItem> = emptyList(),
)

/** Live summary for the widget, read only from Room, so it works offline. */
fun widgetSummary(dao: AccountantDao, store: AuthStore): Flow<WidgetSummary> {
    val month = YearMonth.now()
    val monthRange = MonthRange.forMonth(month)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val todayRange = MonthRange(
        today.atStartOfDay(zone).toOffsetDateTime().toString(),
        today.plusDays(1).atStartOfDay(zone).toOffsetDateTime().toString(),
    )
    val label = month.format(DateTimeFormatter.ofPattern("MMMM"))
    val totals = combine(
        store.hasSession,
        dao.observeTotal(monthRange.from, monthRange.to),
        dao.observeTotal(todayRange.from, todayRange.to),
        dao.observeReviewCount(),
    ) { signedIn, monthTotal, todayTotal, review ->
        WidgetSummary(signedIn, label, monthTotal, todayTotal, review)
    }
    return combine(
        totals,
        dao.observeLatest(TransactionStatus.DETECTED, REVIEW_ROWS),
        dao.observeCategoryTotals(monthRange.from, monthRange.to),
        dao.observeLatest(TransactionStatus.CONFIRMED, RECENT_ROWS),
    ) { summary, review, categories, recent ->
        summary.copy(review = review, categories = categories.take(CATEGORY_ROWS), recent = recent)
    }
}

private const val REVIEW_ROWS = 3
private const val CATEGORY_ROWS = 3
private const val RECENT_ROWS = 4

class AccountantWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
        val summaryFlow = widgetSummary(entry.dao(), entry.authStore())
        provideContent {
            val summary by summaryFlow.collectAsState(initial = WidgetSummary(monthLabel = YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM"))))
            WidgetContent(context, summary)
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)
        val WIDE = DpSize(250.dp, 110.dp)
        val LARGE = DpSize(250.dp, 240.dp)
    }
}

class AccountantWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AccountantWidget()
}

private val TransactionIdKey = ActionParameters.Key<String>("transactionId")
private val ConfirmKey = ActionParameters.Key<Boolean>("confirm")

/** Confirms or ignores a detected expense straight from the widget, then syncs. */
class ReviewFromWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[TransactionIdKey] ?: return
        val repository = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java).repository()
        if (parameters[ConfirmKey] == true) repository.confirm(id) else repository.ignore(id)
        SyncWorker.now(context)
        AccountantWidget().update(context, glanceId)
    }
}

private fun reviewAction(id: String, confirm: Boolean): Action =
    actionRunCallback<ReviewFromWidgetAction>(actionParametersOf(TransactionIdKey to id, ConfirmKey to confirm))

private object WidgetColors {
    val background = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF1B1F27))
    val primary = ColorProvider(day = Color(0xFF2563EB), night = Color(0xFF8AB4FF))
    val onPrimary = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF0B1A33))
    val text = ColorProvider(day = Color(0xFF0F172A), night = Color(0xFFE6E9EF))
    val muted = ColorProvider(day = Color(0xFF64748B), night = Color(0xFF9AA4B2))
    val chip = ColorProvider(day = Color(0xFFFFF4E5), night = Color(0xFF3A2A12))
    val onChip = ColorProvider(day = Color(0xFFB45309), night = Color(0xFFFBBF77))
    val track = ColorProvider(day = Color(0xFFE2E8F0), night = Color(0xFF2C323D))
    val confirm = ColorProvider(day = Color(0xFFDCFCE7), night = Color(0xFF173A26))
    val onConfirm = ColorProvider(day = Color(0xFF15803D), night = Color(0xFF86EFAC))
    val ignore = ColorProvider(day = Color(0xFFF1F5F9), night = Color(0xFF2C323D))
}

private fun openApp(context: Context, target: String?): Action {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        // A distinct data URI per target keeps each widget button's PendingIntent separate.
        data = Uri.parse("accountant://widget/${target ?: "home"}")
        if (target != null) putExtra(MainActivity.EXTRA_OPEN, target)
    }
    return actionStartActivity(intent)
}

@Composable
private fun WidgetContent(context: Context, summary: WidgetSummary) {
    val size = LocalSize.current
    val large = size.height >= AccountantWidget.LARGE.height && size.width >= AccountantWidget.LARGE.width
    val wide = size.width >= AccountantWidget.WIDE.width
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp)
            .background(WidgetColors.background).padding(14.dp),
    ) {
        when {
            !summary.signedIn -> Column(GlanceModifier.fillMaxSize().clickable(openApp(context, null)), verticalAlignment = Alignment.CenterVertically) {
                Text("Accountant", style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp))
                Spacer(GlanceModifier.height(4.dp))
                Text("Sign in to see your spending", style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp))
            }
            large -> LargeContent(context, summary)
            wide -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight().clickable(openApp(context, null))) { Totals(summary) }
                Column(horizontalAlignment = Alignment.End) {
                    ReviewChip(context, summary.reviewCount)
                    Spacer(GlanceModifier.height(8.dp))
                    AddButton(context, label = true)
                }
            }
            else -> Column(GlanceModifier.fillMaxSize()) {
                Column(GlanceModifier.clickable(openApp(context, null))) { Totals(summary) }
                Spacer(GlanceModifier.defaultWeight())
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(GlanceModifier.defaultWeight()) { ReviewChip(context, summary.reviewCount) }
                    AddButton(context, label = false)
                }
            }
        }
    }
}

@Composable
private fun LargeContent(context: Context, summary: WidgetSummary) {
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight().clickable(openApp(context, null))) { Totals(summary) }
            AddButton(context, label = true)
        }
        Spacer(GlanceModifier.height(10.dp))
        LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
            if (summary.review.isNotEmpty()) {
                item { SectionLabel("To review · ${summary.reviewCount}", openApp(context, MainActivity.OPEN_REVIEW)) }
                items(summary.review, itemId = { it.id.hashCode().toLong() }) { ReviewRow(context, it) }
            }
            if (summary.categories.isNotEmpty()) {
                val top = summary.categories.first().amountPaise.coerceAtLeast(1)
                item { SectionLabel("Top categories", openApp(context, null)) }
                items(summary.categories, itemId = { ("c" + it.id).hashCode().toLong() }) { CategoryRow(it, top) }
            }
            if (summary.recent.isNotEmpty()) {
                item { SectionLabel("Recent", openApp(context, null)) }
                items(summary.recent, itemId = { ("r" + it.id).hashCode().toLong() }) { RecentRow(it) }
            }
            if (summary.review.isEmpty() && summary.categories.isEmpty() && summary.recent.isEmpty()) {
                item { Text("No expenses yet this month", style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp)) }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, onClick: Action) {
    Text(
        text.uppercase(),
        GlanceModifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).clickable(onClick),
        style = TextStyle(color = WidgetColors.muted, fontWeight = FontWeight.Medium, fontSize = 11.sp),
    )
}

@Composable
private fun ReviewRow(context: Context, item: TransactionListItem) {
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight().clickable(actionStartActivity(QuickAddActivity.categorizeIntent(context, item.id)))) {
            Text(item.merchant ?: "Detected expense", maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp))
            Text(
                "${money(item.amountPaise)} · ${item.categoryName ?: "No category"} · ${shortDate(item.occurredAt)}",
                maxLines = 1,
                style = TextStyle(color = WidgetColors.muted, fontSize = 11.sp),
            )
        }
        Spacer(GlanceModifier.width(6.dp))
        if (item.categoryId != null) {
            RoundIcon(R.drawable.ic_widget_check, "Confirm", WidgetColors.confirm, WidgetColors.onConfirm, reviewAction(item.id, confirm = true))
        } else {
            Box(
                GlanceModifier.cornerRadius(14.dp).background(WidgetColors.chip).padding(horizontal = 10.dp, vertical = 6.dp)
                    .clickable(actionStartActivity(QuickAddActivity.categorizeIntent(context, item.id))),
            ) {
                Text("Pick", style = TextStyle(color = WidgetColors.onChip, fontWeight = FontWeight.Medium, fontSize = 12.sp))
            }
        }
        Spacer(GlanceModifier.width(6.dp))
        RoundIcon(R.drawable.ic_widget_close, "Ignore", WidgetColors.ignore, WidgetColors.muted, reviewAction(item.id, confirm = false))
    }
}

@Composable
private fun RoundIcon(icon: Int, description: String, background: ColorProvider, tint: ColorProvider, onClick: Action) {
    Box(
        GlanceModifier.size(30.dp).cornerRadius(15.dp).background(background).clickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(ImageProvider(icon), contentDescription = description, colorFilter = ColorFilter.tint(tint), modifier = GlanceModifier.size(18.dp))
    }
}

@Composable
private fun CategoryRow(category: NamedAmount, top: Long) {
    Column(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(GlanceModifier.fillMaxWidth()) {
            Text(category.name, GlanceModifier.defaultWeight(), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontSize = 13.sp))
            Text(money(category.amountPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp))
        }
        Spacer(GlanceModifier.height(3.dp))
        LinearProgressIndicator(
            progress = (category.amountPaise.toFloat() / top).coerceIn(0f, 1f),
            modifier = GlanceModifier.fillMaxWidth().height(4.dp),
            color = WidgetColors.primary,
            backgroundColor = WidgetColors.track,
        )
    }
}

@Composable
private fun RecentRow(item: TransactionListItem) {
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight()) {
            Text(item.merchant ?: item.categoryName ?: "Expense", maxLines = 1, style = TextStyle(color = WidgetColors.text, fontSize = 13.sp))
            Text(
                listOfNotNull(item.categoryName.takeIf { item.merchant != null }, item.memberName, shortDate(item.occurredAt)).joinToString(" · "),
                maxLines = 1,
                style = TextStyle(color = WidgetColors.muted, fontSize = 11.sp),
            )
        }
        Text(money(item.amountPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp))
    }
}

@Composable
private fun Totals(summary: WidgetSummary) {
    Text("${summary.monthLabel} spend", style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp))
    Text(money(summary.monthTotalPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = 22.sp))
    Text("Today ${money(summary.todayTotalPaise)}", maxLines = 1, style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp))
}

@Composable
private fun ReviewChip(context: Context, count: Int) {
    if (count <= 0) {
        Text("All reviewed", style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp))
        return
    }
    Box(
        GlanceModifier.cornerRadius(12.dp).background(WidgetColors.chip)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clickable(openApp(context, MainActivity.OPEN_REVIEW)),
    ) {
        Text("$count to review", maxLines = 1, style = TextStyle(color = WidgetColors.onChip, fontWeight = FontWeight.Medium, fontSize = 12.sp))
    }
}

@Composable
private fun AddButton(context: Context, label: Boolean) {
    Row(
        GlanceModifier.cornerRadius(18.dp).background(WidgetColors.primary)
            .padding(horizontal = if (label) 12.dp else 8.dp, vertical = 8.dp)
            .clickable(actionStartActivity(QuickAddActivity.addIntent(context))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            ImageProvider(R.drawable.ic_widget_add),
            contentDescription = "Add expense",
            colorFilter = ColorFilter.tint(WidgetColors.onPrimary),
            modifier = GlanceModifier.size(20.dp),
        )
        if (label) {
            Spacer(GlanceModifier.width(6.dp))
            Text("Add", style = TextStyle(color = WidgetColors.onPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp))
        }
    }
}
