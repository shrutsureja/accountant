package com.sureja.accountant.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sureja.accountant.MainActivity
import com.sureja.accountant.data.AccountantRepository
import com.sureja.accountant.data.ExpenseInput
import com.sureja.accountant.data.local.PaymentMethod
import com.sureja.accountant.data.local.TransactionListItem
import com.sureja.accountant.data.preferences.AuthStore
import com.sureja.accountant.sync.SyncWorker
import com.sureja.accountant.ui.AddViewModel
import com.sureja.accountant.ui.CategoryPickerSheet
import com.sureja.accountant.ui.CategoryQuickGrid
import com.sureja.accountant.ui.PrimaryButton
import com.sureja.accountant.ui.QuickChoiceChip
import com.sureja.accountant.ui.SecondaryButton
import com.sureja.accountant.ui.categoryPickerSections
import com.sureja.accountant.ui.money
import com.sureja.accountant.ui.parseAmountPaise
import com.sureja.accountant.ui.theme.AccountantColors
import com.sureja.accountant.ui.theme.AccountantSpacing
import com.sureja.accountant.ui.theme.AccountantTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/**
 * A small sheet that opens over the home screen from the widget: add an expense, or pick a
 * category for a detected one, without opening the full app. It runs in its own task, so
 * saving closes it and leaves the person on the home screen.
 */
@AndroidEntryPoint
class QuickAddActivity : ComponentActivity() {
    @Inject lateinit var authStore: AuthStore

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val reviewId = intent?.getStringExtra(EXTRA_REVIEW_ID)
        val categoryId = intent?.getStringExtra(EXTRA_CATEGORY_ID)
        setContent {
            AccountantTheme {
                val signedIn by authStore.hasSession.collectAsState(initial = null)
                Scrim(onDismiss = ::finish) {
                    when {
                        signedIn == null -> Unit
                        signedIn == false -> SignedOut(onOpenApp = ::openApp)
                        reviewId != null -> CategorizeSheet(reviewId, onDone = ::done, onOpenApp = ::openApp)
                        else -> AddSheet(categoryId, onDone = ::done, onOpenApp = ::openApp)
                    }
                }
            }
        }
    }

    private fun done(message: String) {
        SyncWorker.now(this)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun openApp(target: String?) {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (target != null) putExtra(MainActivity.EXTRA_OPEN, target)
            },
        )
        finish()
    }

    companion object {
        const val EXTRA_REVIEW_ID = "com.sureja.accountant.extra.REVIEW_ID"
        const val EXTRA_CATEGORY_ID = "com.sureja.accountant.extra.CATEGORY_ID"

        /** Opens the add sheet, with [categoryId] already chosen when a category shortcut was tapped. */
        fun addIntent(context: Context, categoryId: String? = null) = Intent(context, QuickAddActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            // A distinct URI per shortcut keeps each widget tile's PendingIntent separate.
            data = Uri.parse("accountant://quick/add/${categoryId ?: "any"}")
            if (categoryId != null) putExtra(EXTRA_CATEGORY_ID, categoryId)
        }

        fun categorizeIntent(context: Context, transactionId: String) = Intent(context, QuickAddActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            // A distinct URI per transaction keeps each widget row's PendingIntent separate.
            data = Uri.parse("accountant://quick/categorize/$transactionId")
            putExtra(EXTRA_REVIEW_ID, transactionId)
        }
    }
}

@HiltViewModel
class QuickReviewViewModel @Inject constructor(private val repository: AccountantRepository) : ViewModel() {
    fun item(id: String) = repository.reviewQueue().map { queue -> queue.firstOrNull { it.id == id } }

    fun confirm(item: TransactionListItem, categoryId: String, onDone: () -> Unit) = viewModelScope.launch {
        repository.updateAndConfirmExpense(
            item.id,
            ExpenseInput(item.amountPaise, categoryId, item.paidByUserId, item.paymentMethod, item.accountId, item.merchant, item.note, item.occurredAt),
        )
        onDone()
    }

    fun ignore(id: String, onDone: () -> Unit) = viewModelScope.launch { repository.ignore(id); onDone() }
}

@Composable
private fun Scrim(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = AccountantColors.Surface,
        ) {
            Column(
                Modifier.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = AccountantSpacing.page, vertical = AccountantSpacing.base),
                verticalArrangement = Arrangement.spacedBy(AccountantSpacing.md),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).background(AccountantColors.Border, RoundedCornerShape(2.dp)))
                content()
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, onOpenApp: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        TextButton(onClick = onOpenApp) { Text("Open app") }
    }
}

@Composable
private fun SignedOut(onOpenApp: (String?) -> Unit) {
    Text("Sign in to Accountant first", style = MaterialTheme.typography.titleMedium)
    Text("Open the app and sign in, then you can add expenses from the widget.", color = AccountantColors.SecondaryText)
    PrimaryButton("Open Accountant", onClick = { onOpenApp(null) }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun AddSheet(initialCategoryId: String?, onDone: (String) -> Unit, onOpenApp: (String?) -> Unit, viewModel: AddViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val lastPayment by viewModel.lastPayment.collectAsState()
    var amount by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(initialCategoryId) }
    var memberId by rememberSaveable { mutableStateOf<String?>(null) }
    var payment by rememberSaveable { mutableStateOf<PaymentMethod?>(null) }
    var merchant by rememberSaveable { mutableStateOf("") }
    var browse by remember { mutableStateOf(false) }
    val sections = remember(state.categories, state.categoryUsage) { categoryPickerSections(state.categories, state.categoryUsage) }
    val ordered = sections.frequent + sections.remaining
    val quick = ordered.take(8).let { top -> state.categories.firstOrNull { it.id == categoryId }?.takeIf { it !in top }?.let { listOf(it) + top.dropLast(1) } ?: top }

    LaunchedEffect(state.members, state.currentUserId) {
        if (memberId == null) memberId = state.members.firstOrNull { it.id == state.currentUserId }?.id
    }
    val method = payment ?: lastPayment

    SheetHeader("Add expense") { onOpenApp(MainActivity.OPEN_ADD) }
    Text(
        "₹" + amount.ifEmpty { "0" },
        Modifier.fillMaxWidth(),
        fontSize = 40.sp,
        fontWeight = FontWeight.Bold,
        color = if (amount.isEmpty()) AccountantColors.SecondaryText else AccountantColors.Text,
    )
    ChipRow {
        quick.forEach { category ->
            QuickChoiceChip(category.name, selected = category.id == categoryId, modifier = Modifier.widthIn(min = 84.dp)) { categoryId = category.id }
        }
        if (ordered.size > quick.size) QuickChoiceChip("More…", selected = false, modifier = Modifier.widthIn(min = 84.dp)) { browse = true }
    }
    if (state.members.size > 1) ChipRow {
        state.members.forEach { member ->
            QuickChoiceChip(member.displayName, selected = member.id == memberId, modifier = Modifier.widthIn(min = 84.dp)) { memberId = member.id }
        }
    }
    ChipRow {
        PaymentMethod.entries.forEach { option ->
            val label = if (option == PaymentMethod.UPI) "UPI/Online" else option.name.lowercase().replaceFirstChar(Char::uppercase)
            QuickChoiceChip(label, selected = option == method, modifier = Modifier.widthIn(min = 84.dp)) { payment = option }
        }
    }
    OutlinedTextField(
        merchant,
        { merchant = it.take(80) },
        Modifier.fillMaxWidth(),
        placeholder = { Text("Where or what (optional)") },
        singleLine = true,
    )
    Keypad(amount) { amount = it }
    state.error?.let { Text(it, color = AccountantColors.Danger, style = MaterialTheme.typography.bodyMedium) }
    PrimaryButton(
        if (state.saving) "Saving…" else "Save expense",
        onClick = {
            val categoryName = state.categories.firstOrNull { it.id == categoryId }?.name
            viewModel.save(amount, categoryId, memberId, method, null, merchant, "", LocalDate.now()) {
                onDone("Added ${parseAmountPaise(amount)?.let(::money) ?: ""}${categoryName?.let { " · $it" } ?: ""}")
            }
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = !state.saving && parseAmountPaise(amount)?.let { it > 0 } == true && categoryId != null,
    )

    if (browse) {
        CategoryPickerSheet(
            title = "Choose category",
            categories = state.categories,
            usage = state.categoryUsage,
            selectedId = categoryId,
            onSelect = { categoryId = it; browse = false },
            onDismiss = { browse = false },
        )
    }
}

@Composable
private fun CategorizeSheet(id: String, onDone: (String) -> Unit, onOpenApp: (String?) -> Unit) {
    val review: QuickReviewViewModel = hiltViewModel()
    val catalog: AddViewModel = hiltViewModel()
    val itemFlow = remember(id) { review.item(id) }
    val item by itemFlow.collectAsState(initial = null)
    val state by catalog.state.collectAsState()
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var browse by remember { mutableStateOf(false) }
    val sections = remember(state.categories, state.categoryUsage) { categoryPickerSections(state.categories, state.categoryUsage) }
    val ordered = sections.frequent + sections.remaining
    LaunchedEffect(item?.categoryId) { if (categoryId == null) categoryId = item?.categoryId }

    SheetHeader("Review expense") { onOpenApp(MainActivity.OPEN_REVIEW) }
    val current = item
    if (current == null) {
        Text("This expense was already reviewed.", color = AccountantColors.SecondaryText)
        return
    }
    Column {
        Text(money(current.amountPaise), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(
            listOfNotNull(current.merchant, current.memberName, shortDate(current.occurredAt), current.accountName).joinToString(" · "),
            color = AccountantColors.SecondaryText,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Text("Category", style = MaterialTheme.typography.labelLarge)
    CategoryQuickGrid(
        categories = ordered.take(8),
        selectedId = categoryId,
        showMore = ordered.size > 8,
        onSelect = { categoryId = it },
        onMore = { browse = true },
    )
    if (categoryId != null && ordered.take(8).none { it.id == categoryId }) {
        Text("Selected: ${state.categories.firstOrNull { it.id == categoryId }?.name ?: ""}", color = AccountantColors.BlueDark)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(AccountantSpacing.sm)) {
        SecondaryButton("Ignore", onClick = { review.ignore(current.id) { onDone("Ignored") } }, modifier = Modifier.weight(1f))
        PrimaryButton(
            "Confirm",
            onClick = { categoryId?.let { chosen -> review.confirm(current, chosen) { onDone("Confirmed ${money(current.amountPaise)}") } } },
            modifier = Modifier.weight(1f),
            enabled = categoryId != null,
        )
    }

    if (browse) {
        CategoryPickerSheet(
            title = "Choose category",
            categories = state.categories,
            usage = state.categoryUsage,
            selectedId = categoryId,
            onSelect = { categoryId = it; browse = false },
            onDismiss = { browse = false },
        )
    }
}

@Composable
private fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AccountantSpacing.sm), content = content)
}

/** An on-sheet number pad, so the system keyboard never covers the choices. */
@Composable
private fun Keypad(value: String, onChange: (String) -> Unit) {
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "⌫")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        keys.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { key ->
                    Surface(
                        onClick = { onChange(applyKey(value, key)) },
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = MaterialTheme.shapes.small,
                        color = AccountantColors.MutedSurface,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (key == "⌫") Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete", tint = AccountantColors.Text)
                            else Text(key, fontSize = 22.sp, fontWeight = FontWeight.Medium, color = AccountantColors.Text)
                        }
                    }
                }
            }
        }
    }
}

internal fun applyKey(value: String, key: String): String {
    if (key == "⌫") return value.dropLast(1)
    val next = if (key == "." && value.isEmpty()) "0." else value + key
    val normalized = if (next.length > 1 && next.startsWith("0") && next[1] != '.') next.drop(1) else next
    return if (normalized.matches(Regex("\\d{0,7}(\\.\\d{0,2})?"))) normalized else value
}

internal fun shortDate(occurredAt: String): String = runCatching {
    val time = OffsetDateTime.parse(occurredAt)
    if (time.toLocalDate() == LocalDate.now()) "Today " + time.format(DateTimeFormatter.ofPattern("HH:mm"))
    else time.format(DateTimeFormatter.ofPattern("d MMM"))
}.getOrDefault("")
