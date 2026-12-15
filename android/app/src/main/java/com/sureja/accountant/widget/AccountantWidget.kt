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
import com.sureja.accountant.data.MonthRange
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
}

data class WidgetSummary(
    val signedIn: Boolean = true,
    val monthLabel: String = "",
    val monthTotalPaise: Long = 0,
    val todayTotalPaise: Long = 0,
    val reviewCount: Int = 0,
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
    return combine(
        store.hasSession,
        dao.observeTotal(monthRange.from, monthRange.to),
        dao.observeTotal(todayRange.from, todayRange.to),
        dao.observeReviewCount(),
    ) { signedIn, monthTotal, todayTotal, review ->
        WidgetSummary(signedIn, label, monthTotal, todayTotal, review)
    }
}

class AccountantWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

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
    }
}

class AccountantWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AccountantWidget()
}

private object WidgetColors {
    val background = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF1B1F27))
    val primary = ColorProvider(day = Color(0xFF2563EB), night = Color(0xFF8AB4FF))
    val onPrimary = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF0B1A33))
    val text = ColorProvider(day = Color(0xFF0F172A), night = Color(0xFFE6E9EF))
    val muted = ColorProvider(day = Color(0xFF64748B), night = Color(0xFF9AA4B2))
    val chip = ColorProvider(day = Color(0xFFFFF4E5), night = Color(0xFF3A2A12))
    val onChip = ColorProvider(day = Color(0xFFB45309), night = Color(0xFFFBBF77))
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
    val wide = LocalSize.current.width >= AccountantWidget.WIDE.width
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp)
            .background(WidgetColors.background).padding(14.dp)
            .clickable(openApp(context, null)),
    ) {
        if (!summary.signedIn) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Text("Accountant", style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp))
                Spacer(GlanceModifier.height(4.dp))
                Text("Sign in to see your spending", style = TextStyle(color = WidgetColors.muted, fontSize = 12.sp))
            }
        } else if (wide) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) { Totals(summary) }
                Column(horizontalAlignment = Alignment.End) {
                    ReviewChip(context, summary.reviewCount)
                    Spacer(GlanceModifier.height(8.dp))
                    AddButton(context, label = true)
                }
            }
        } else {
            Column(GlanceModifier.fillMaxSize()) {
                Totals(summary)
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
            .clickable(openApp(context, MainActivity.OPEN_ADD)),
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
