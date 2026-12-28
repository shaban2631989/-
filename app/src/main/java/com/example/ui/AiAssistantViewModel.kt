package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Customer
import com.example.data.Expense
import com.example.data.Invoice
import com.example.data.InvoiceKind
import com.example.data.InvoiceStatus
import com.example.data.PoultryProduct
import com.example.data.StoreSettings
import com.example.data.formatBalanceStatus
import com.example.data.formatMoney
import com.example.data.formatWeight
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TAG = "AiAssistantViewModel"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false
)

sealed interface AiRequestState {
    data object Idle : AiRequestState
    data object Loading : AiRequestState
    data class Streaming(val text: String) : AiRequestState
    data class Success(val text: String) : AiRequestState
    data class Error(val message: String) : AiRequestState
}

class AiAssistantViewModel : ViewModel() {

    private val sharedSystemInstruction = content {
        text(
            "أنت مساعد ذكي متخصص لمحل دواجن يعمل بتطبيق «كاشير بلس». " +
                "أجب باللغة العربية الواضحة والعملية وبإيجاز منظم بنقاط قصيرة. " +
                "اعتمد على بيانات المحل الحقيقية المرفقة في السؤال عند تحليل المبيعات، الأرباح، " +
                "الوزن الصافي، الأقفاص، مديونيات العملاء، مستحقات الموردين، المخزون، والنافق. " +
                "لا تخترع أرقاماً غير موجودة في البيانات المرفقة."
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400.
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private val conversationHistory = mutableListOf<Content>()
    private var messageCounter = 0L

    private val _messages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val messages: StateFlow<List<AiChatMessage>> = _messages.asStateFlow()

    private val _requestState = MutableStateFlow<AiRequestState>(AiRequestState.Idle)
    val requestState: StateFlow<AiRequestState> = _requestState.asStateFlow()

    private fun nextId(): String = "msg_${++messageCounter}"

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    fun buildStoreContextSummary(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>
    ): String {
        val completedSales = invoices.filter {
            it.status == InvoiceStatus.COMPLETED.name && it.invoiceKind != InvoiceKind.PURCHASE.name
        }
        val completedPurchases = invoices.filter {
            it.status == InvoiceStatus.COMPLETED.name && it.invoiceKind == InvoiceKind.PURCHASE.name
        }
        val totalSales = completedSales.sumOf { it.totalAmount }
        val totalCost = completedSales.sumOf { it.estimatedCost }
        val totalNetKg = completedSales.sumOf { it.totalNetKg }
        val totalPurchases = completedPurchases.sumOf { it.totalAmount }
        val totalExpenses = expenses.sumOf { it.amount }
        val totalMortalityBirds = expenses.sumOf { it.mortalityBirds }
        val netProfit = (totalSales - totalCost) - totalExpenses

        val topDebtors = customers
            .filter { it.debtBalance > 0.01 }
            .sortedByDescending { it.debtBalance }
            .take(5)
            .joinToString(" | ") { "${it.name}: ${formatBalanceStatus(it.debtBalance, store.currency)}" }
            .ifBlank { "لا توجد مديونيات عملاء" }

        val topSuppliers = customers
            .filter { it.debtBalance < -0.01 }
            .sortedBy { it.debtBalance }
            .take(5)
            .joinToString(" | ") { "${it.name}: ${formatBalanceStatus(it.debtBalance, store.currency)}" }
            .ifBlank { "لا توجد مستحقات موردين" }

        val lowStock = products
            .filter { it.stockBirds <= it.lowStockBirds }
            .take(6)
            .joinToString(" | ") { "${it.name} (${it.stockBirds} طائر / ${formatWeight(it.stockKg)})" }
            .ifBlank { "لا توجد نواقص مخزون" }

        val productsSummary = products
            .take(10)
            .joinToString(" | ") {
                "${it.name}: قطاعي ${it.retailPricePerKg}، جملة ${it.wholesalePricePerKg}، تكلفة ${it.costPerKg}، مخزون ${it.stockBirds} طائر"
            }
            .ifBlank { "لا توجد أصناف مسجلة" }

        return buildString {
            appendLine("بيانات المحل الحالية (${store.storeName} - العملة: ${store.currency}):")
            appendLine("- عدد الفواتير البيعية المكتملة: ${completedSales.size}")
            appendLine("- إجمالي المبيعات: ${formatMoney(totalSales, store.currency)} | صافي الوزن المباع: ${formatWeight(totalNetKg)}")
            appendLine("- إجمالي المشتريات: ${formatMoney(totalPurchases, store.currency)}")
            appendLine("- إجمالي المصروفات: ${formatMoney(totalExpenses, store.currency)} | إجمالي النافق: $totalMortalityBirds طائر")
            appendLine("- صافي الربح التقديري: ${formatMoney(netProfit, store.currency)}")
            appendLine("- إجمالي ديون لنا عند العملاء: ${formatMoney(customers.filter { it.debtBalance > 0.0 }.sumOf { it.debtBalance }, store.currency)}")
            appendLine("- إجمالي مستحقات للموردين: ${formatMoney(customers.filter { it.debtBalance < 0.0 }.sumOf { -it.debtBalance }, store.currency)}")
            appendLine("- أعلى العملاء مديونية: $topDebtors")
            appendLine("- أعلى مستحقات الموردين: $topSuppliers")
            appendLine("- نواقص المخزون: $lowStock")
            appendLine("- ملخص الأصناف والأسعار: $productsSummary")
        }
    }

    fun sendMessage(
        userText: String,
        storeContextSummary: String
    ) {
        val cleanQuestion = userText.trim()
        if (cleanQuestion.isEmpty()) return
        if (_requestState.value is AiRequestState.Loading || _requestState.value is AiRequestState.Streaming) return

        val userMsgId = nextId()
        val aiMsgId = nextId()
        val promptWithContext = if (conversationHistory.isEmpty()) {
            "$storeContextSummary\n\nسؤال صاحب المحل:\n$cleanQuestion"
        } else {
            "تحديث سريع للبيانات الحالية:\n$storeContextSummary\n\nسؤال صاحب المحل:\n$cleanQuestion"
        }

        _messages.value = _messages.value + listOf(
            AiChatMessage(id = userMsgId, isUser = true, text = cleanQuestion),
            AiChatMessage(id = aiMsgId, isUser = false, text = "", isStreaming = true)
        )
        _requestState.value = AiRequestState.Loading

        viewModelScope.launch {
            try {
                val historySnapshot = conversationHistory.toList()
                val fullReply = runWithFallback { model ->
                    val chat = model.startChat(history = historySnapshot)
                    val buffer = StringBuilder()
                    chat.sendMessageStream(promptWithContext).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                            val partial = buffer.toString()
                            _requestState.value = AiRequestState.Streaming(partial)
                            _messages.value = _messages.value.map { msg ->
                                if (msg.id == aiMsgId) msg.copy(text = partial, isStreaming = true) else msg
                            }
                        }
                    }
                    buffer.toString()
                }

                if (fullReply.isNotBlank()) {
                    conversationHistory.add(content("user") { text(cleanQuestion) })
                    conversationHistory.add(content("model") { text(fullReply) })
                    _messages.value = _messages.value.map { msg ->
                        if (msg.id == aiMsgId) msg.copy(text = fullReply, isStreaming = false) else msg
                    }
                    _requestState.value = AiRequestState.Success(fullReply)
                } else {
                    _messages.value = _messages.value.filterNot { it.id == aiMsgId }
                    _requestState.value = AiRequestState.Error("لم يرجع المساعد الذكي إجابة. حاول مرة أخرى.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI streaming timed out after fallback attempt", e)
                _messages.value = _messages.value.filterNot { it.id == aiMsgId }
                _requestState.value = AiRequestState.Error("انتهت مهلة الاتصال بالمساعد الذكي. يرجى المحاولة مرة أخرى.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Firebase AI generation failed", e)
                _messages.value = _messages.value.filterNot { it.id == aiMsgId }
                _requestState.value = AiRequestState.Error(
                    e.localizedMessage ?: "تعذر الاتصال بخدمة Gemini. تحقق من الإنترنت وإعدادات Firebase."
                )
            }
        }
    }

    fun clearConversation() {
        conversationHistory.clear()
        _messages.value = emptyList()
        _requestState.value = AiRequestState.Idle
    }
}
