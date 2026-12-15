package com.sureja.accountant.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.sureja.accountant.data.local.AccountantDao
import com.sureja.accountant.data.preferences.AuthStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Refreshes the home-screen widget whenever its local data changes while the app process
 * is alive (UI, sync worker, SMS receiver or notification listener). Month and day
 * rollover is covered by the widget's periodic update.
 */
@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: AccountantDao,
    private val store: AuthStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            widgetSummary(dao, store)
                .distinctUntilChanged()
                .drop(1)
                .debounce(500)
                .collect { runCatching { AccountantWidget().updateAll(context) } }
        }
    }
}
