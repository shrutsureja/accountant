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
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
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
import androidx.glance.unit.ColorProvider
import com.sureja.accountant.MainActivity
import com.sureja.accountant.R
import com.sureja.accountant.data.local.TransactionListItem
import com.sureja.accountant.sync.SyncWorker
import com.sureja.accountant.ui.money

/** Review widget: detected expenses to confirm, categorise or ignore from the home screen. */
class ReviewWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, LIST))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = widgetEntry(context)
        val flow = reviewData(entry.dao(), entry.authStore())
        provideContent {
            val data by flow.collectAsState(initial = ReviewData())
            WidgetCard {
                when {
                    !data.signedIn -> SignedOut(context)
                    LocalSize.current.width < LIST.width -> CountOnly(context, data.count)
                    else -> ReviewList(context, data)
                }
            }
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)
        val LIST = DpSize(250.dp, 110.dp)
    }
}

class ReviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReviewWidget()
}

private val TransactionIdKey = ActionParameters.Key<String>("transactionId")
private val ConfirmKey = ActionParameters.Key<Boolean>("confirm")

/** Confirms or ignores a detected expense straight from the widget, then syncs. */
class ReviewFromWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[TransactionIdKey] ?: return
        val repository = widgetEntry(context).repository()
        if (parameters[ConfirmKey] == true) repository.confirm(id) else repository.ignore(id)
        SyncWorker.now(context)
        updateAllWidgets(context)
    }
}

private fun reviewAction(id: String, confirm: Boolean): Action =
    actionRunCallback<ReviewFromWidgetAction>(actionParametersOf(TransactionIdKey to id, ConfirmKey to confirm))

@Composable
private fun CountOnly(context: Context, count: Int) {
    Column(GlanceModifier.fillMaxSize().clickable(openApp(context, MainActivity.OPEN_REVIEW)), verticalAlignment = Alignment.CenterVertically) {
        Text(if (count > 0) "$count" else "✓", style = TextStyle(color = if (count > 0) WidgetColors.onChip else WidgetColors.onConfirm, fontWeight = FontWeight.Bold, fontSize = 36.sp))
        Text(if (count > 0) "to review" else "All reviewed", style = TextStyle(color = WidgetColors.muted, fontSize = 15.sp))
    }
}

@Composable
private fun ReviewList(context: Context, data: ReviewData) {
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth().clickable(openApp(context, MainActivity.OPEN_REVIEW)), verticalAlignment = Alignment.CenterVertically) {
            Text("To review", GlanceModifier.defaultWeight(), style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp))
            if (data.count > 0) {
                Box(GlanceModifier.cornerRadius(12.dp).background(WidgetColors.chip).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("${data.count}", style = TextStyle(color = WidgetColors.onChip, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                }
            }
        }
        Spacer(GlanceModifier.height(6.dp))
        if (data.items.isEmpty()) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("All caught up ✓", style = TextStyle(color = WidgetColors.onConfirm, fontWeight = FontWeight.Medium, fontSize = 16.sp))
            }
        } else {
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(data.items, itemId = { it.id.hashCode().toLong() }) { ReviewRow(context, it) }
            }
        }
    }
}

@Composable
private fun ReviewRow(context: Context, item: TransactionListItem) {
    val categorize = actionStartActivity(QuickAddActivity.categorizeIntent(context, item.id))
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight().clickable(categorize)) {
            Text("${money(item.amountPaise)} · ${item.merchant ?: "Detected"}", maxLines = 1, style = TextStyle(color = WidgetColors.text, fontWeight = FontWeight.Medium, fontSize = 15.sp))
            Text("${item.categoryName ?: "No category"} · ${shortDate(item.occurredAt)}", maxLines = 1, style = TextStyle(color = WidgetColors.muted, fontSize = 13.sp))
        }
        Spacer(GlanceModifier.width(8.dp))
        if (item.categoryId != null) {
            RoundIcon(R.drawable.ic_widget_check, "Confirm", WidgetColors.confirm, WidgetColors.onConfirm, reviewAction(item.id, confirm = true))
        } else {
            Box(GlanceModifier.height(36.dp).cornerRadius(18.dp).background(WidgetColors.chip).padding(horizontal = 12.dp).clickable(categorize), contentAlignment = Alignment.Center) {
                Text("Pick", style = TextStyle(color = WidgetColors.onChip, fontWeight = FontWeight.Medium, fontSize = 14.sp))
            }
        }
        Spacer(GlanceModifier.width(8.dp))
        RoundIcon(R.drawable.ic_widget_close, "Ignore", WidgetColors.ignore, WidgetColors.muted, reviewAction(item.id, confirm = false))
    }
}

@Composable
private fun RoundIcon(icon: Int, description: String, background: ColorProvider, tint: ColorProvider, onClick: Action) {
    Box(GlanceModifier.size(36.dp).cornerRadius(18.dp).background(background).clickable(onClick), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = description, colorFilter = ColorFilter.tint(tint), modifier = GlanceModifier.size(20.dp))
    }
}
