package com.sureja.accountant.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.sureja.accountant.data.local.NamedAmount
import com.sureja.accountant.data.local.TransactionListItem
import com.sureja.accountant.ui.money

/** Spending widget: this month's total and today's, plus top categories and recent expenses when tall. */
class SpendingWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, TALL))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = widgetEntry(context)
        val flow = spendingData(entry.dao(), entry.authStore())
        provideContent {
            val data by flow.collectAsState(initial = SpendingData())
            WidgetCard(onClick = openApp(context)) {
                if (!data.signedIn) SignedOut(context) else SpendingContent(data)
            }
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)
        val WIDE = DpSize(250.dp, 110.dp)
        val TALL = DpSize(250.dp, 220.dp)
    }
}

/** Keeps the original receiver name, so a widget already on the home screen becomes this one. */
class AccountantWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SpendingWidget()
}

@Composable
private fun SpendingContent(data: SpendingData) {
    val size = LocalSize.current
    when {
        size.width >= SpendingWidget.TALL.width && size.height >= SpendingWidget.TALL.height -> Column(GlanceModifier.fillMaxSize()) {
            Headline(data, totalSize = 34)
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                if (data.categories.isNotEmpty()) {
                    val top = data.categories.first().amountPaise.coerceAtLeast(1)
                    item { SectionLabel("Top categories") }
                    items(data.categories, itemId = { ("c" + it.id).hashCode().toLong() }) { CategoryRow(it, top) }
                }
                if (data.recent.isNotEmpty()) {
                    item { SectionLabel("Recent") }
                    items(data.recent, itemId = { ("r" + it.id).hashCode().toLong() }) { RecentRow(it) }
                }
                if (data.categories.isEmpty() && data.recent.isEmpty()) {
                    item { Text("No expenses yet this month", style = TextStyle(color = WidgetColors.muted, fontSize = 14.sp)) }
                }
            }
        }
        size.width >= SpendingWidget.WIDE.width -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) { Headline(data, totalSize = 32) }
            data.categories.firstOrNull()?.let { top ->
                Spacer(GlanceModifier.width(12.dp))
                // Fixed width so a long category name can never crowd out the totals.
                Column(GlanceModifier.width(88.dp), horizontalAlignment = Alignment.End) {
                    Text("Top", style = TextStyle(color = WidgetColors.muted, fontSize = 13.sp))
                    Text(top.name, maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 15.sp))
                    Text(rupees(top.amountPaise), maxLines = 1, style = TextStyle(color = WidgetColors.muted, fontSize = 14.sp))
                }
            }
        }
        else -> Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { Headline(data, totalSize = 26) }
    }
}

@Composable
private fun Headline(data: SpendingData, totalSize: Int) {
    Text(data.monthLabel, style = TextStyle(color = WidgetColors.muted, fontSize = 14.sp))
    Text(rupees(data.monthTotalPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = totalSize.sp))
    Text("Today ${rupees(data.todayTotalPaise)}", maxLines = 1, style = TextStyle(color = WidgetColors.muted, fontSize = 14.sp))
}

@Composable
private fun CategoryRow(category: NamedAmount, top: Long) {
    Column(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(GlanceModifier.fillMaxWidth()) {
            Text(category.name, GlanceModifier.defaultWeight(), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontSize = 15.sp))
            Text(rupees(category.amountPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 15.sp))
        }
        Spacer(GlanceModifier.height(4.dp))
        LinearProgressIndicator(
            progress = (category.amountPaise.toFloat() / top).coerceIn(0f, 1f),
            modifier = GlanceModifier.fillMaxWidth().height(5.dp),
            color = WidgetColors.primary,
            backgroundColor = WidgetColors.track,
        )
    }
}

@Composable
private fun RecentRow(item: TransactionListItem) {
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight()) {
            Text(item.merchant ?: item.categoryName ?: "Expense", maxLines = 1, style = TextStyle(color = WidgetColors.text, fontSize = 15.sp))
            Text(
                listOfNotNull(item.categoryName.takeIf { item.merchant != null }, shortDate(item.occurredAt), "AI".takeIf { item.addedByAi }).joinToString(" · "),
                maxLines = 1,
                style = TextStyle(color = WidgetColors.muted, fontSize = 13.sp),
            )
        }
        Text(money(item.amountPaise), maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 15.sp))
    }
}
