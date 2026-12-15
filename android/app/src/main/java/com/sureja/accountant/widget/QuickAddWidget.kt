package com.sureja.accountant.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.sureja.accountant.R
import com.sureja.accountant.data.local.CategoryEntity

/** Quick add widget: a big Add button plus one-tap shortcuts for the most-used categories. */
class QuickAddWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, TALL))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = widgetEntry(context)
        val flow = quickAddData(entry.dao(), entry.authStore())
        provideContent {
            val data by flow.collectAsState(initial = QuickAddData())
            WidgetCard {
                if (!data.signedIn) SignedOut(context) else QuickAddContent(context, data)
            }
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)
        val WIDE = DpSize(250.dp, 110.dp)
        val TALL = DpSize(250.dp, 200.dp)
    }
}

class QuickAddWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddWidget()
}

@Composable
private fun QuickAddContent(context: Context, data: QuickAddData) {
    val size = LocalSize.current
    val add = actionStartActivity(QuickAddActivity.addIntent(context))
    when {
        size.width >= QuickAddWidget.TALL.width && size.height >= QuickAddWidget.TALL.height -> Column(GlanceModifier.fillMaxSize()) {
            Row(
                GlanceModifier.fillMaxWidth().cornerRadius(18.dp).background(WidgetColors.primary).padding(14.dp).clickable(add),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlusIcon(26)
                Spacer(GlanceModifier.width(10.dp))
                Text("Add expense", GlanceModifier.defaultWeight(), style = TextStyle(color = WidgetColors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp))
                Text("Today ${rupees(data.todayTotalPaise)}", style = TextStyle(color = WidgetColors.onPrimary, fontSize = 13.sp))
            }
            Spacer(GlanceModifier.height(10.dp))
            data.shortcuts.chunked(3).take(2).forEach { row ->
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    row.forEachIndexed { index, category ->
                        if (index > 0) Spacer(GlanceModifier.width(8.dp))
                        CategoryTile(context, category, GlanceModifier.defaultWeight().fillMaxHeight())
                    }
                    repeat(3 - row.size) { Spacer(GlanceModifier.width(8.dp)); Box(GlanceModifier.defaultWeight()) {} }
                }
                Spacer(GlanceModifier.height(8.dp))
            }
        }
        size.width >= QuickAddWidget.WIDE.width -> Row(GlanceModifier.fillMaxSize()) {
            Column(
                GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(18.dp).background(WidgetColors.primary).clickable(add),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PlusIcon(30)
                Text("Add", style = TextStyle(color = WidgetColors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp))
            }
            data.shortcuts.take(2).forEach { category ->
                Spacer(GlanceModifier.width(8.dp))
                CategoryTile(context, category, GlanceModifier.defaultWeight().fillMaxHeight())
            }
        }
        else -> Column(
            GlanceModifier.fillMaxSize().cornerRadius(18.dp).background(WidgetColors.primary).clickable(add),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlusIcon(36)
            Text("Add expense", style = TextStyle(color = WidgetColors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp))
        }
    }
}

@Composable
private fun PlusIcon(size: Int) {
    Image(ImageProvider(R.drawable.ic_widget_add), contentDescription = "Add expense", colorFilter = ColorFilter.tint(WidgetColors.onPrimary), modifier = GlanceModifier.size(size.dp))
}

@Composable
private fun CategoryTile(context: Context, category: CategoryEntity, modifier: GlanceModifier) {
    Box(
        modifier.cornerRadius(18.dp).background(WidgetColors.tile).padding(8.dp)
            .clickable(actionStartActivity(QuickAddActivity.addIntent(context, category.id))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            category.name,
            maxLines = 2,
            style = TextStyle(color = WidgetColors.onTile, fontWeight = FontWeight.Medium, fontSize = 15.sp, textAlign = TextAlign.Center),
        )
    }
}
