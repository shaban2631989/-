package com.example.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Xml
import com.google.firebase.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportedBackupPayload(
    val jsonContent: String,
    val formatLabel: String,
    val summary: String
)

enum class DatabaseExportFormat(
    val labelAr: String,
    val extension: String,
    val mimeType: String
) {
    ZIP("ZIP شامل", "zip", "application/zip"),
    DB("قاعدة DB", "db", "application/octet-stream"),
    EXCEL("Excel", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PDF("PDF", "pdf", "application/pdf"),
    JSON("JSON", "json", "application/json"),
    CSV("CSV", "csv", "text/csv"),
    SQL("SQL", "sql", "application/sql")
}

class DatabaseFormatManager(
    private val context: Context,
    private val backupManager: BackupManager,
    private val excelExportManager: ExcelExportManager,
    private val pdfExportManager: PdfExportManager
) {
    companion object {
        private const val MAX_IMPORT_BYTES = 50L * 1024 * 1024 // 50 MB
        private const val MAX_ZIP_ENTRIES = 64
        private const val MAX_ZIP_ENTRY_BYTES = 25L * 1024 * 1024
        private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }

    private fun workDir(): File = File(context.cacheDir, "db_exports").apply {
        if (!exists()) mkdirs()
        listFiles()?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach {
            runCatching { it.delete() }
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    // =========================================================
    // 1. SQLite (.db) Export & Import
    // =========================================================

    suspend fun generateSqliteDbFile(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>,
        fileName: String = "cashier_backup_${formatFileStamp()}.db"
    ): File = withContext(Dispatchers.IO) {
        val outFile = File(workDir(), sanitizeFileName(fileName))
        if (outFile.exists()) outFile.delete()

        val db = SQLiteDatabase.openOrCreateDatabase(outFile, null)
        try {
            db.beginTransaction()
            createSqliteSchema(db)

            db.insert(
                "store_settings",
                null,
                ContentValues().apply {
                    put("id", "store")
                    put("store_name", store.storeName)
                    put("phone", store.phone)
                    put("currency", store.currency)
                    put("default_crate_weight_kg", store.defaultCrateWeightKg)
                    put("exported_at_ms", System.currentTimeMillis())
                }
            )

            products.forEach { p ->
                db.insert(
                    "products",
                    null,
                    ContentValues().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("category", p.category)
                        put("retail_price_per_kg", p.retailPricePerKg)
                        put("wholesale_price_per_kg", p.wholesalePricePerKg)
                        put("cost_per_kg", p.costPerKg)
                        put("stock_birds", p.stockBirds)
                        put("stock_kg", p.stockKg)
                        put("low_stock_birds", p.lowStockBirds)
                        put("notes", p.notes)
                    }
                )
            }

            customers.forEach { c ->
                db.insert(
                    "customers",
                    null,
                    ContentValues().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("phone", c.phone)
                        put("customer_type", c.customerType)
                        put("debt_balance", c.debtBalance)
                        put("total_purchases", c.totalPurchases)
                        put("notes", c.notes)
                    }
                )
            }

            invoices.forEach { inv ->
                db.insert(
                    "invoices",
                    null,
                    ContentValues().apply {
                        put("id", inv.id)
                        put("invoice_number", inv.invoiceNumber)
                        put("invoice_kind", inv.invoiceKind)
                        put("sale_type", inv.saleType)
                        put("customer_id", inv.customerId)
                        put("customer_name", inv.customerName)
                        put("payment_method", inv.paymentMethod)
                        put("status", inv.status)
                        put("total_birds", inv.totalBirds)
                        put("total_gross_kg", inv.totalGrossKg)
                        put("total_tare_kg", inv.totalTareKg)
                        put("total_net_kg", inv.totalNetKg)
                        put("subtotal", inv.subtotal)
                        put("discount", inv.discount)
                        put("total_amount", inv.totalAmount)
                        put("paid_amount", inv.paidAmount)
                        put("remaining_amount", inv.remainingAmount)
                        put("previous_debt", inv.previousDebt)
                        put("old_debt_paid", inv.oldDebtPaid)
                        put("estimated_cost", inv.estimatedCost)
                        put("seller_uid", inv.sellerUid)
                        put("seller_name", inv.sellerName)
                        put("notes", inv.notes)
                        put("created_at_ms", inv.createdAt?.toDate()?.time ?: 0L)
                    }
                )
                inv.items.forEach { item ->
                    db.insert(
                        "invoice_items",
                        null,
                        ContentValues().apply {
                            put("invoice_id", inv.id)
                            put("product_id", item.productId)
                            put("product_name", item.productName)
                            put("bird_count", item.birdCount)
                            put("crate_count", item.crateCount)
                            put("tare_per_crate_kg", item.tarePerCrateKg)
                            put("gross_weight_kg", item.grossWeightKg)
                            put("tare_weight_kg", item.tareWeightKg)
                            put("net_weight_kg", item.netWeightKg)
                            put("price_per_kg", item.pricePerKg)
                            put("cost_per_kg", item.costPerKg)
                            put("line_total", item.lineTotal)
                        }
                    )
                }
            }

            expenses.forEach { e ->
                db.insert(
                    "expenses",
                    null,
                    ContentValues().apply {
                        put("id", e.id)
                        put("title", e.title)
                        put("category", e.category)
                        put("amount", e.amount)
                        put("mortality_birds", e.mortalityBirds)
                        put("mortality_kg", e.mortalityKg)
                        put("seller_uid", e.sellerUid)
                        put("seller_name", e.sellerName)
                        put("notes", e.notes)
                        put("created_at_ms", e.createdAt?.toDate()?.time ?: 0L)
                    }
                )
            }

            payments.forEach { p ->
                db.insert(
                    "payments",
                    null,
                    ContentValues().apply {
                        put("id", p.id)
                        put("customer_id", p.customerId)
                        put("customer_name", p.customerName)
                        put("amount", p.amount)
                        put("payment_method", p.paymentMethod)
                        put("payment_kind", p.paymentKind)
                        put("seller_uid", p.sellerUid)
                        put("seller_name", p.sellerName)
                        put("notes", p.notes)
                        put("created_at_ms", p.createdAt?.toDate()?.time ?: 0L)
                    }
                )
            }

            db.setTransactionSuccessful()
        } finally {
            runCatching { db.endTransaction() }
            runCatching { db.close() }
        }
        outFile
    }

    private fun createSqliteSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS store_settings (
                id TEXT PRIMARY KEY,
                store_name TEXT NOT NULL,
                phone TEXT,
                currency TEXT,
                default_crate_weight_kg REAL,
                exported_at_ms INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS products (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                category TEXT,
                retail_price_per_kg REAL,
                wholesale_price_per_kg REAL,
                cost_per_kg REAL,
                stock_birds INTEGER,
                stock_kg REAL,
                low_stock_birds INTEGER,
                notes TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS customers (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                phone TEXT,
                customer_type TEXT,
                debt_balance REAL,
                total_purchases REAL,
                notes TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS invoices (
                id TEXT PRIMARY KEY,
                invoice_number TEXT,
                invoice_kind TEXT,
                sale_type TEXT,
                customer_id TEXT,
                customer_name TEXT,
                payment_method TEXT,
                status TEXT,
                total_birds INTEGER,
                total_gross_kg REAL,
                total_tare_kg REAL,
                total_net_kg REAL,
                subtotal REAL,
                discount REAL,
                total_amount REAL,
                paid_amount REAL,
                remaining_amount REAL,
                previous_debt REAL,
                old_debt_paid REAL,
                estimated_cost REAL,
                seller_uid TEXT,
                seller_name TEXT,
                notes TEXT,
                created_at_ms INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS invoice_items (
                row_id INTEGER PRIMARY KEY AUTOINCREMENT,
                invoice_id TEXT NOT NULL,
                product_id TEXT,
                product_name TEXT,
                bird_count INTEGER,
                crate_count INTEGER,
                tare_per_crate_kg REAL,
                gross_weight_kg REAL,
                tare_weight_kg REAL,
                net_weight_kg REAL,
                price_per_kg REAL,
                cost_per_kg REAL,
                line_total REAL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS expenses (
                id TEXT PRIMARY KEY,
                title TEXT,
                category TEXT,
                amount REAL,
                mortality_birds INTEGER,
                mortality_kg REAL,
                seller_uid TEXT,
                seller_name TEXT,
                notes TEXT,
                created_at_ms INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS payments (
                id TEXT PRIMARY KEY,
                customer_id TEXT,
                customer_name TEXT,
                amount REAL,
                payment_method TEXT,
                payment_kind TEXT,
                seller_uid TEXT,
                seller_name TEXT,
                notes TEXT,
                created_at_ms INTEGER
            )
            """.trimIndent()
        )
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean {
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(table)
        ).use { c -> return c.moveToFirst() }
    }

    private fun Cursor.str(col: String, fallback: String = ""): String {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getString(idx) ?: fallback else fallback
    }

    private fun Cursor.dbl(col: String, fallback: Double = 0.0): Double {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getDouble(idx) else fallback
    }

    private fun Cursor.lng(col: String, fallback: Long = 0L): Long {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else fallback
    }

    suspend fun importSqliteDbFileToJson(dbFile: File): ImportedBackupPayload =
        withContext(Dispatchers.IO) {
            val db = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            val root = JSONObject().apply {
                put("schemaVersion", 1)
                put("app", "كاشير بلس للدواجن")
                put("triggerEvent", "استيراد قاعدة SQLite (.db)")
                put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
            }

            var prodCount = 0
            var custCount = 0
            var invCount = 0
            var expCount = 0
            var payCount = 0

            try {
                if (tableExists(db, "store_settings")) {
                    db.rawQuery("SELECT * FROM store_settings LIMIT 1", null).use { c ->
                        if (c.moveToFirst()) {
                            root.put("store", JSONObject().apply {
                                put("storeName", c.str("store_name", "كاشير بلس للدواجن"))
                                put("phone", c.str("phone"))
                                put("currency", c.str("currency", "ج.م"))
                                put("defaultCrateWeightKg", c.dbl("default_crate_weight_kg", 5.5))
                            })
                        }
                    }
                }

                val productsArr = JSONArray()
                if (tableExists(db, "products")) {
                    db.rawQuery("SELECT * FROM products", null).use { c ->
                        while (c.moveToNext()) {
                            productsArr.put(JSONObject().apply {
                                put("id", c.str("id"))
                                put("name", c.str("name", "صنف"))
                                put("category", c.str("category", PoultryCategory.WHITE.name))
                                put("retailPricePerKg", c.dbl("retail_price_per_kg"))
                                put("wholesalePricePerKg", c.dbl("wholesale_price_per_kg"))
                                put("costPerKg", c.dbl("cost_per_kg"))
                                put("stockBirds", c.lng("stock_birds"))
                                put("stockKg", c.dbl("stock_kg"))
                                put("lowStockBirds", c.lng("low_stock_birds", 10L))
                                put("notes", c.str("notes"))
                            })
                            prodCount++
                        }
                    }
                }
                root.put("products", productsArr)

                val customersArr = JSONArray()
                if (tableExists(db, "customers")) {
                    db.rawQuery("SELECT * FROM customers", null).use { c ->
                        while (c.moveToNext()) {
                            customersArr.put(JSONObject().apply {
                                put("id", c.str("id"))
                                put("name", c.str("name", "عميل"))
                                put("phone", c.str("phone"))
                                put("customerType", c.str("customer_type", CustomerType.WHOLESALE.name))
                                put("debtBalance", c.dbl("debt_balance"))
                                put("totalPurchases", c.dbl("total_purchases"))
                                put("notes", c.str("notes"))
                            })
                            custCount++
                        }
                    }
                }
                root.put("customers", customersArr)

                val itemsByInvoice = mutableMapOf<String, JSONArray>()
                if (tableExists(db, "invoice_items")) {
                    db.rawQuery("SELECT * FROM invoice_items", null).use { c ->
                        while (c.moveToNext()) {
                            val invId = c.str("invoice_id")
                            val arr = itemsByInvoice.getOrPut(invId) { JSONArray() }
                            arr.put(JSONObject().apply {
                                put("productId", c.str("product_id"))
                                put("productName", c.str("product_name"))
                                put("birdCount", c.lng("bird_count"))
                                put("crateCount", c.lng("crate_count"))
                                put("tarePerCrateKg", c.dbl("tare_per_crate_kg"))
                                put("grossWeightKg", c.dbl("gross_weight_kg"))
                                put("tareWeightKg", c.dbl("tare_weight_kg"))
                                put("netWeightKg", c.dbl("net_weight_kg"))
                                put("pricePerKg", c.dbl("price_per_kg"))
                                put("costPerKg", c.dbl("cost_per_kg"))
                                put("lineTotal", c.dbl("line_total"))
                            })
                        }
                    }
                }

                val invoicesArr = JSONArray()
                if (tableExists(db, "invoices")) {
                    db.rawQuery("SELECT * FROM invoices", null).use { c ->
                        while (c.moveToNext()) {
                            val id = c.str("id")
                            invoicesArr.put(JSONObject().apply {
                                put("id", id)
                                put("invoiceNumber", c.str("invoice_number"))
                                put("invoiceKind", c.str("invoice_kind", InvoiceKind.SALE.name))
                                put("saleType", c.str("sale_type", SaleType.RETAIL.name))
                                put("customerId", c.str("customer_id"))
                                put("customerName", c.str("customer_name", "عميل نقدي"))
                                put("paymentMethod", c.str("payment_method", PaymentMethod.CASH.name))
                                put("status", c.str("status", InvoiceStatus.COMPLETED.name))
                                put("totalBirds", c.lng("total_birds"))
                                put("totalGrossKg", c.dbl("total_gross_kg"))
                                put("totalTareKg", c.dbl("total_tare_kg"))
                                put("totalNetKg", c.dbl("total_net_kg"))
                                put("subtotal", c.dbl("subtotal"))
                                put("discount", c.dbl("discount"))
                                put("totalAmount", c.dbl("total_amount"))
                                put("paidAmount", c.dbl("paid_amount"))
                                put("remainingAmount", c.dbl("remaining_amount"))
                                put("previousDebt", c.dbl("previous_debt"))
                                put("oldDebtPaid", c.dbl("old_debt_paid"))
                                put("estimatedCost", c.dbl("estimated_cost"))
                                put("sellerUid", c.str("seller_uid"))
                                put("sellerName", c.str("seller_name"))
                                put("notes", c.str("notes"))
                                put("createdAtMs", c.lng("created_at_ms"))
                                put("items", itemsByInvoice[id] ?: JSONArray())
                            })
                            invCount++
                        }
                    }
                }
                root.put("invoices", invoicesArr)

                val expensesArr = JSONArray()
                if (tableExists(db, "expenses")) {
                    db.rawQuery("SELECT * FROM expenses", null).use { c ->
                        while (c.moveToNext()) {
                            expensesArr.put(JSONObject().apply {
                                put("id", c.str("id"))
                                put("title", c.str("title"))
                                put("category", c.str("category", ExpenseCategory.OTHER.name))
                                put("amount", c.dbl("amount"))
                                put("mortalityBirds", c.lng("mortality_birds"))
                                put("mortalityKg", c.dbl("mortality_kg"))
                                put("sellerUid", c.str("seller_uid"))
                                put("sellerName", c.str("seller_name"))
                                put("notes", c.str("notes"))
                                put("createdAtMs", c.lng("created_at_ms"))
                            })
                            expCount++
                        }
                    }
                }
                root.put("expenses", expensesArr)

                val paymentsArr = JSONArray()
                if (tableExists(db, "payments")) {
                    db.rawQuery("SELECT * FROM payments", null).use { c ->
                        while (c.moveToNext()) {
                            paymentsArr.put(JSONObject().apply {
                                put("id", c.str("id"))
                                put("customerId", c.str("customer_id"))
                                put("customerName", c.str("customer_name"))
                                put("amount", c.dbl("amount"))
                                put("paymentMethod", c.str("payment_method", PaymentMethod.CASH.name))
                                put("paymentKind", c.str("payment_kind", PaymentKind.COLLECTION.name))
                                put("sellerUid", c.str("seller_uid"))
                                put("sellerName", c.str("seller_name"))
                                put("notes", c.str("notes"))
                                put("createdAtMs", c.lng("created_at_ms"))
                            })
                            payCount++
                        }
                    }
                }
                root.put("payments", paymentsArr)
            } finally {
                runCatching { db.close() }
            }

            if (prodCount + custCount + invCount + expCount + payCount == 0) {
                throw IllegalArgumentException("ملف قاعدة البيانات لا يحتوي على جداول متوافقة مع كاشير بلس.")
            }

            ImportedBackupPayload(
                jsonContent = root.toString(2),
                formatLabel = "SQLite (.db)",
                summary = "$prodCount صنف • $custCount عميل • $invCount فاتورة • $expCount مصروف • $payCount سند"
            )
        }

    // =========================================================
    // 2. CSV (UTF-8 BOM) Export & Import
    // =========================================================

    private fun csvCell(value: Any?): String {
        val raw = value?.toString().orEmpty()
        val needsQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        return if (needsQuote) "\"${raw.replace("\"", "\"\"")}\"" else raw
    }

    private fun csvRow(values: List<Any?>): String = values.joinToString(",") { csvCell(it) }

    fun buildCombinedCsv(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>
    ): String = buildString {
        appendLine(csvRow(listOf("RECORD_TYPE", "ID", "COL1", "COL2", "COL3", "COL4", "COL5", "COL6", "COL7", "COL8", "COL9", "COL10", "COL11", "COL12", "COL13", "COL14", "COL15", "COL16", "COL17", "COL18", "COL19")))
        appendLine(csvRow(listOf("STORE", "store", store.storeName, store.phone, store.currency, store.defaultCrateWeightKg)))
        products.forEach { p ->
            appendLine(
                csvRow(
                    listOf(
                        "PRODUCT", p.id, p.name, p.category, p.retailPricePerKg,
                        p.wholesalePricePerKg, p.costPerKg, p.stockBirds, p.stockKg,
                        p.lowStockBirds, p.notes
                    )
                )
            )
        }
        customers.forEach { c ->
            appendLine(
                csvRow(
                    listOf(
                        "CUSTOMER", c.id, c.name, c.phone, c.customerType,
                        c.debtBalance, c.totalPurchases, c.notes
                    )
                )
            )
        }
        invoices.forEach { inv ->
            val itemsJson = JSONArray().apply {
                inv.items.forEach { item ->
                    put(JSONObject().apply {
                        put("productId", item.productId)
                        put("productName", item.productName)
                        put("birdCount", item.birdCount)
                        put("crateCount", item.crateCount)
                        put("tarePerCrateKg", item.tarePerCrateKg)
                        put("grossWeightKg", item.grossWeightKg)
                        put("tareWeightKg", item.tareWeightKg)
                        put("netWeightKg", item.netWeightKg)
                        put("pricePerKg", item.pricePerKg)
                        put("costPerKg", item.costPerKg)
                        put("lineTotal", item.lineTotal)
                    })
                }
            }.toString()
            appendLine(
                csvRow(
                    listOf(
                        "INVOICE", inv.id, inv.invoiceNumber, inv.invoiceKind, inv.saleType,
                        inv.customerId, inv.customerName, inv.paymentMethod, inv.status,
                        inv.totalBirds, inv.totalGrossKg, inv.totalTareKg, inv.totalNetKg,
                        inv.subtotal, inv.discount, inv.totalAmount, inv.paidAmount,
                        inv.remainingAmount, inv.previousDebt, inv.oldDebtPaid,
                        inv.estimatedCost, inv.notes, inv.createdAt?.toDate()?.time ?: 0L, itemsJson
                    )
                )
            )
        }
        expenses.forEach { e ->
            appendLine(
                csvRow(
                    listOf(
                        "EXPENSE", e.id, e.title, e.category, e.amount,
                        e.mortalityBirds, e.mortalityKg, e.notes,
                        e.createdAt?.toDate()?.time ?: 0L
                    )
                )
            )
        }
        payments.forEach { p ->
            appendLine(
                csvRow(
                    listOf(
                        "PAYMENT", p.id, p.customerId, p.customerName, p.amount,
                        p.paymentMethod, p.paymentKind, p.notes,
                        p.createdAt?.toDate()?.time ?: 0L
                    )
                )
            )
        }
    }

    private fun buildProductsCsv(products: List<PoultryProduct>): String = buildString {
        appendLine(csvRow(listOf("المعرف", "الصنف", "التصنيف", "سعر القطاعي", "سعر الجملة", "التكلفة", "عدد الطيور", "الوزن كجم", "حد التنبيه", "ملاحظات")))
        products.forEach { p ->
            appendLine(csvRow(listOf(p.id, p.name, p.category, p.retailPricePerKg, p.wholesalePricePerKg, p.costPerKg, p.stockBirds, p.stockKg, p.lowStockBirds, p.notes)))
        }
    }

    private fun buildCustomersCsv(customers: List<Customer>): String = buildString {
        appendLine(csvRow(listOf("المعرف", "الاسم", "الهاتف", "التصنيف", "الرصيد", "إجمالي التعاملات", "ملاحظات")))
        customers.forEach { c ->
            appendLine(csvRow(listOf(c.id, c.name, c.phone, c.customerType, c.debtBalance, c.totalPurchases, c.notes)))
        }
    }

    private fun buildInvoicesCsv(invoices: List<Invoice>): String = buildString {
        appendLine(csvRow(listOf("المعرف", "رقم الفاتورة", "النوع", "التسعير", "العميل", "طريقة الدفع", "الحالة", "الطيور", "صافي كجم", "الإجمالي", "المدفوع", "المتبقي", "التاريخ")))
        invoices.forEach { inv ->
            appendLine(csvRow(listOf(inv.id, inv.invoiceNumber, inv.invoiceKind, inv.saleType, inv.customerName, inv.paymentMethod, inv.status, inv.totalBirds, inv.totalNetKg, inv.totalAmount, inv.paidAmount, inv.remainingAmount, formatDateTime(inv.createdAt))))
        }
    }

    private fun buildExpensesCsv(expenses: List<Expense>): String = buildString {
        appendLine(csvRow(listOf("المعرف", "البيان", "التصنيف", "المبلغ", "طيور نافقة", "وزن نافق", "ملاحظات", "التاريخ")))
        expenses.forEach { e ->
            appendLine(csvRow(listOf(e.id, e.title, e.category, e.amount, e.mortalityBirds, e.mortalityKg, e.notes, formatDateTime(e.createdAt))))
        }
    }

    private fun buildPaymentsCsv(payments: List<CustomerPayment>): String = buildString {
        appendLine(csvRow(listOf("المعرف", "العميل", "المبلغ", "طريقة الدفع", "النوع", "ملاحظات", "التاريخ")))
        payments.forEach { p ->
            appendLine(csvRow(listOf(p.id, p.customerName, p.amount, p.paymentMethod, p.paymentKind, p.notes, formatDateTime(p.createdAt))))
        }
    }

    suspend fun generateCsvFile(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>,
        fileName: String = "cashier_backup_${formatFileStamp()}.csv"
    ): File = withContext(Dispatchers.IO) {
        val file = File(workDir(), sanitizeFileName(fileName))
        val csv = buildCombinedCsv(store, products, customers, invoices, expenses, payments)
        FileOutputStream(file).use { out ->
            out.write(UTF8_BOM)
            out.write(csv.toByteArray(Charsets.UTF_8))
        }
        file
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val clean = text.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < clean.length) {
            val ch = clean[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < clean.length && clean[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == ',' -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                }
                ch == '\n' -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                    if (currentRow.any { it.isNotBlank() }) rows.add(currentRow.toList())
                    currentRow.clear()
                }
                ch == '\r' -> Unit
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            if (currentRow.any { it.isNotBlank() }) rows.add(currentRow.toList())
        }
        return rows
    }

    private fun parseCsvToPayload(csvText: String): ImportedBackupPayload {
        val rows = parseCsvRows(csvText)
        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("app", "كاشير بلس للدواجن")
            put("triggerEvent", "استيراد ملف CSV")
        }
        val productsArr = JSONArray()
        val customersArr = JSONArray()
        val invoicesArr = JSONArray()
        val expensesArr = JSONArray()
        val paymentsArr = JSONArray()

        rows.forEach { r ->
            if (r.isEmpty()) return@forEach
            when (r[0].trim().uppercase(Locale.US)) {
                "STORE" -> {
                    root.put("store", JSONObject().apply {
                        put("storeName", r.getOrNull(2).orEmpty().ifBlank { "كاشير بلس للدواجن" })
                        put("phone", r.getOrNull(3).orEmpty())
                        put("currency", r.getOrNull(4).orEmpty().ifBlank { "ج.م" })
                        put("defaultCrateWeightKg", r.getOrNull(5)?.toDoubleOrNull() ?: 5.5)
                    })
                }
                "PRODUCT" -> {
                    productsArr.put(JSONObject().apply {
                        put("id", r.getOrNull(1).orEmpty())
                        put("name", r.getOrNull(2).orEmpty().ifBlank { "صنف" })
                        put("category", r.getOrNull(3).orEmpty().ifBlank { PoultryCategory.WHITE.name })
                        put("retailPricePerKg", r.getOrNull(4)?.toDoubleOrNull() ?: 0.0)
                        put("wholesalePricePerKg", r.getOrNull(5)?.toDoubleOrNull() ?: 0.0)
                        put("costPerKg", r.getOrNull(6)?.toDoubleOrNull() ?: 0.0)
                        put("stockBirds", r.getOrNull(7)?.toLongOrNull() ?: 0L)
                        put("stockKg", r.getOrNull(8)?.toDoubleOrNull() ?: 0.0)
                        put("lowStockBirds", r.getOrNull(9)?.toLongOrNull() ?: 10L)
                        put("notes", r.getOrNull(10).orEmpty())
                    })
                }
                "CUSTOMER" -> {
                    customersArr.put(JSONObject().apply {
                        put("id", r.getOrNull(1).orEmpty())
                        put("name", r.getOrNull(2).orEmpty().ifBlank { "عميل" })
                        put("phone", r.getOrNull(3).orEmpty())
                        put("customerType", r.getOrNull(4).orEmpty().ifBlank { CustomerType.WHOLESALE.name })
                        put("debtBalance", r.getOrNull(5)?.toDoubleOrNull() ?: 0.0)
                        put("totalPurchases", r.getOrNull(6)?.toDoubleOrNull() ?: 0.0)
                        put("notes", r.getOrNull(7).orEmpty())
                    })
                }
                "INVOICE" -> {
                    val itemsArr = runCatching { JSONArray(r.getOrNull(23).orEmpty()) }.getOrDefault(JSONArray())
                    invoicesArr.put(JSONObject().apply {
                        put("id", r.getOrNull(1).orEmpty())
                        put("invoiceNumber", r.getOrNull(2).orEmpty())
                        put("invoiceKind", r.getOrNull(3).orEmpty().ifBlank { InvoiceKind.SALE.name })
                        put("saleType", r.getOrNull(4).orEmpty().ifBlank { SaleType.RETAIL.name })
                        put("customerId", r.getOrNull(5).orEmpty())
                        put("customerName", r.getOrNull(6).orEmpty().ifBlank { "عميل نقدي" })
                        put("paymentMethod", r.getOrNull(7).orEmpty().ifBlank { PaymentMethod.CASH.name })
                        put("status", r.getOrNull(8).orEmpty().ifBlank { InvoiceStatus.COMPLETED.name })
                        put("totalBirds", r.getOrNull(9)?.toLongOrNull() ?: 0L)
                        put("totalGrossKg", r.getOrNull(10)?.toDoubleOrNull() ?: 0.0)
                        put("totalTareKg", r.getOrNull(11)?.toDoubleOrNull() ?: 0.0)
                        put("totalNetKg", r.getOrNull(12)?.toDoubleOrNull() ?: 0.0)
                        put("subtotal", r.getOrNull(13)?.toDoubleOrNull() ?: 0.0)
                        put("discount", r.getOrNull(14)?.toDoubleOrNull() ?: 0.0)
                        put("totalAmount", r.getOrNull(15)?.toDoubleOrNull() ?: 0.0)
                        put("paidAmount", r.getOrNull(16)?.toDoubleOrNull() ?: 0.0)
                        put("remainingAmount", r.getOrNull(17)?.toDoubleOrNull() ?: 0.0)
                        put("previousDebt", r.getOrNull(18)?.toDoubleOrNull() ?: 0.0)
                        put("oldDebtPaid", r.getOrNull(19)?.toDoubleOrNull() ?: 0.0)
                        put("estimatedCost", r.getOrNull(20)?.toDoubleOrNull() ?: 0.0)
                        put("notes", r.getOrNull(21).orEmpty())
                        put("createdAtMs", r.getOrNull(22)?.toLongOrNull() ?: 0L)
                        put("items", itemsArr)
                    })
                }
                "EXPENSE" -> {
                    expensesArr.put(JSONObject().apply {
                        put("id", r.getOrNull(1).orEmpty())
                        put("title", r.getOrNull(2).orEmpty())
                        put("category", r.getOrNull(3).orEmpty().ifBlank { ExpenseCategory.OTHER.name })
                        put("amount", r.getOrNull(4)?.toDoubleOrNull() ?: 0.0)
                        put("mortalityBirds", r.getOrNull(5)?.toLongOrNull() ?: 0L)
                        put("mortalityKg", r.getOrNull(6)?.toDoubleOrNull() ?: 0.0)
                        put("notes", r.getOrNull(7).orEmpty())
                        put("createdAtMs", r.getOrNull(8)?.toLongOrNull() ?: 0L)
                    })
                }
                "PAYMENT" -> {
                    paymentsArr.put(JSONObject().apply {
                        put("id", r.getOrNull(1).orEmpty())
                        put("customerId", r.getOrNull(2).orEmpty())
                        put("customerName", r.getOrNull(3).orEmpty())
                        put("amount", r.getOrNull(4)?.toDoubleOrNull() ?: 0.0)
                        put("paymentMethod", r.getOrNull(5).orEmpty().ifBlank { PaymentMethod.CASH.name })
                        put("paymentKind", r.getOrNull(6).orEmpty().ifBlank { PaymentKind.COLLECTION.name })
                        put("notes", r.getOrNull(7).orEmpty())
                        put("createdAtMs", r.getOrNull(8)?.toLongOrNull() ?: 0L)
                    })
                }
            }
        }

        val total = productsArr.length() + customersArr.length() + invoicesArr.length() + expensesArr.length() + paymentsArr.length()
        if (total == 0) {
            throw IllegalArgumentException("ملف CSV لا يحتوي على بيانات نسخة احتياطية صالحة.")
        }

        root.put("products", productsArr)
        root.put("customers", customersArr)
        root.put("invoices", invoicesArr)
        root.put("expenses", expensesArr)
        root.put("payments", paymentsArr)

        return ImportedBackupPayload(
            jsonContent = root.toString(2),
            formatLabel = "CSV",
            summary = "${productsArr.length()} صنف • ${customersArr.length()} عميل • ${invoicesArr.length()} فاتورة"
        )
    }

    // =========================================================
    // 3. SQL Dump (.sql) Export
    // =========================================================

    private fun sqlStr(value: String): String = "'${value.replace("'", "''")}'"

    fun buildSqlDump(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>
    ): String = buildString {
        appendLine("-- كاشير بلس للدواجن — نسخة قاعدة بيانات SQL")
        appendLine("-- Exported: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("BEGIN TRANSACTION;")
        appendLine("CREATE TABLE IF NOT EXISTS store_settings (id TEXT PRIMARY KEY, store_name TEXT, phone TEXT, currency TEXT, default_crate_weight_kg REAL);")
        appendLine("CREATE TABLE IF NOT EXISTS products (id TEXT PRIMARY KEY, name TEXT, category TEXT, retail_price_per_kg REAL, wholesale_price_per_kg REAL, cost_per_kg REAL, stock_birds INTEGER, stock_kg REAL, low_stock_birds INTEGER, notes TEXT);")
        appendLine("CREATE TABLE IF NOT EXISTS customers (id TEXT PRIMARY KEY, name TEXT, phone TEXT, customer_type TEXT, debt_balance REAL, total_purchases REAL, notes TEXT);")
        appendLine("CREATE TABLE IF NOT EXISTS invoices (id TEXT PRIMARY KEY, invoice_number TEXT, invoice_kind TEXT, sale_type TEXT, customer_id TEXT, customer_name TEXT, payment_method TEXT, status TEXT, total_birds INTEGER, total_gross_kg REAL, total_tare_kg REAL, total_net_kg REAL, subtotal REAL, discount REAL, total_amount REAL, paid_amount REAL, remaining_amount REAL, notes TEXT, created_at_ms INTEGER);")
        appendLine("CREATE TABLE IF NOT EXISTS expenses (id TEXT PRIMARY KEY, title TEXT, category TEXT, amount REAL, mortality_birds INTEGER, mortality_kg REAL, notes TEXT, created_at_ms INTEGER);")
        appendLine("CREATE TABLE IF NOT EXISTS payments (id TEXT PRIMARY KEY, customer_id TEXT, customer_name TEXT, amount REAL, payment_method TEXT, payment_kind TEXT, notes TEXT, created_at_ms INTEGER);")
        appendLine("INSERT OR REPLACE INTO store_settings VALUES ('store', ${sqlStr(store.storeName)}, ${sqlStr(store.phone)}, ${sqlStr(store.currency)}, ${store.defaultCrateWeightKg});")
        products.forEach { p ->
            appendLine("INSERT OR REPLACE INTO products VALUES (${sqlStr(p.id)}, ${sqlStr(p.name)}, ${sqlStr(p.category)}, ${p.retailPricePerKg}, ${p.wholesalePricePerKg}, ${p.costPerKg}, ${p.stockBirds}, ${p.stockKg}, ${p.lowStockBirds}, ${sqlStr(p.notes)});")
        }
        customers.forEach { c ->
            appendLine("INSERT OR REPLACE INTO customers VALUES (${sqlStr(c.id)}, ${sqlStr(c.name)}, ${sqlStr(c.phone)}, ${sqlStr(c.customerType)}, ${c.debtBalance}, ${c.totalPurchases}, ${sqlStr(c.notes)});")
        }
        invoices.forEach { inv ->
            appendLine("INSERT OR REPLACE INTO invoices VALUES (${sqlStr(inv.id)}, ${sqlStr(inv.invoiceNumber)}, ${sqlStr(inv.invoiceKind)}, ${sqlStr(inv.saleType)}, ${sqlStr(inv.customerId)}, ${sqlStr(inv.customerName)}, ${sqlStr(inv.paymentMethod)}, ${sqlStr(inv.status)}, ${inv.totalBirds}, ${inv.totalGrossKg}, ${inv.totalTareKg}, ${inv.totalNetKg}, ${inv.subtotal}, ${inv.discount}, ${inv.totalAmount}, ${inv.paidAmount}, ${inv.remainingAmount}, ${sqlStr(inv.notes)}, ${inv.createdAt?.toDate()?.time ?: 0L});")
        }
        expenses.forEach { e ->
            appendLine("INSERT OR REPLACE INTO expenses VALUES (${sqlStr(e.id)}, ${sqlStr(e.title)}, ${sqlStr(e.category)}, ${e.amount}, ${e.mortalityBirds}, ${e.mortalityKg}, ${sqlStr(e.notes)}, ${e.createdAt?.toDate()?.time ?: 0L});")
        }
        payments.forEach { p ->
            appendLine("INSERT OR REPLACE INTO payments VALUES (${sqlStr(p.id)}, ${sqlStr(p.customerId)}, ${sqlStr(p.customerName)}, ${p.amount}, ${sqlStr(p.paymentMethod)}, ${sqlStr(p.paymentKind)}, ${sqlStr(p.notes)}, ${p.createdAt?.toDate()?.time ?: 0L});")
        }
        appendLine("COMMIT;")
    }

    suspend fun generateSqlFile(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>,
        fileName: String = "cashier_backup_${formatFileStamp()}.sql"
    ): File = withContext(Dispatchers.IO) {
        val file = File(workDir(), sanitizeFileName(fileName))
        file.writeText(buildSqlDump(store, products, customers, invoices, expenses, payments), Charsets.UTF_8)
        file
    }

    // =========================================================
    // 4. Full All-Formats ZIP Archive Export
    // =========================================================

    suspend fun generateFullZipArchive(
        store: StoreSettings,
        products: List<PoultryProduct>,
        customers: List<Customer>,
        invoices: List<Invoice>,
        expenses: List<Expense>,
        payments: List<CustomerPayment>,
        triggerEvent: String,
        fileName: String = "cashier_full_backup_${formatFileStamp()}.zip"
    ): File = withContext(Dispatchers.IO) {
        val stamp = formatFileStamp()
        val json = backupManager.buildBackupJson(store, products, customers, invoices, expenses, payments, triggerEvent)
        val dbFile = generateSqliteDbFile(store, products, customers, invoices, expenses, payments, "database_$stamp.db")
        val xlsxFile = runCatching {
            excelExportManager.generateFullBackupExcel(store, products, customers, invoices, expenses, payments, triggerEvent, "report_$stamp.xlsx")
        }.getOrNull()
        val pdfFile = runCatching {
            pdfExportManager.generateFullBackupPdf(store, products, customers, invoices, expenses, payments, triggerEvent, "report_$stamp.pdf")
        }.getOrNull()
        val sqlDump = buildSqlDump(store, products, customers, invoices, expenses, payments)
        val combinedCsv = buildCombinedCsv(store, products, customers, invoices, expenses, payments)

        val zipFile = File(workDir(), sanitizeFileName(fileName))
        ZipOutputStream(FileOutputStream(zipFile)).use { zip ->
            fun putText(entryName: String, content: String, withBom: Boolean = false) {
                zip.putNextEntry(ZipEntry(entryName))
                if (withBom) zip.write(UTF8_BOM)
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            fun putFile(entryName: String, file: File) {
                if (!file.exists()) return
                zip.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }

            putText("database.json", json)
            putFile("database.db", dbFile)
            putText("database.sql", sqlDump)
            xlsxFile?.let { putFile("report.xlsx", it) }
            pdfFile?.let { putFile("report.pdf", it) }
            putText("csv/full_backup.csv", combinedCsv, withBom = true)
            putText("csv/products.csv", buildProductsCsv(products), withBom = true)
            putText("csv/customers.csv", buildCustomersCsv(customers), withBom = true)
            putText("csv/invoices.csv", buildInvoicesCsv(invoices), withBom = true)
            putText("csv/expenses.csv", buildExpensesCsv(expenses), withBom = true)
            putText("csv/payments.csv", buildPaymentsCsv(payments), withBom = true)
            putText(
                "README.txt",
                "نسخة احتياطية شاملة لتطبيق كاشير بلس للدواجن\n" +
                    "المحل: ${store.storeName}\n" +
                    "التاريخ: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n" +
                    "المحتويات:\n" +
                    "- database.json (للاستعادة الفورية داخل التطبيق)\n" +
                    "- database.db (قاعدة بيانات SQLite كاملة)\n" +
                    "- database.sql (سكريبت SQL قابل للاستيراد)\n" +
                    "- report.xlsx (ملف إكسل كامل باللغة العربية)\n" +
                    "- report.pdf (تقرير PDF كامل جاهز للطباعة)\n" +
                    "- csv/ (جداول CSV متوافقة مع Excel)\n"
            )
        }
        zipFile
    }

    // =========================================================
    // 5. Excel (.xlsx) Importer (Pure Kotlin OOXML Reader)
    // =========================================================

    private fun parseXlsxBytesToPayload(xlsxBytes: ByteArray): ImportedBackupPayload {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(xlsxBytes)).use { zis ->
            var count = 0
            while (count < MAX_ZIP_ENTRIES) {
                val entry = zis.nextEntry ?: break
                count++
                if (!entry.isDirectory && !entry.name.contains("..")) {
                    entries[entry.name] = readLimitedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                }
                zis.closeEntry()
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetNames = entries["xl/workbook.xml"]?.let { parseWorkbookSheetNames(it) } ?: emptyList()

        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("app", "كاشير بلس للدواجن")
            put("triggerEvent", "استيراد ملف Excel (.xlsx)")
        }
        val productsArr = JSONArray()
        val customersArr = JSONArray()

        sheetNames.forEachIndexed { idx, sheetName ->
            val xmlBytes = entries["xl/worksheets/sheet${idx + 1}.xml"] ?: return@forEachIndexed
            val rows = parseWorksheetRows(xmlBytes, sharedStrings)
            if (rows.size < 2) return@forEachIndexed
            val header = rows.first()

            when {
                sheetName.contains("ملخص") -> {
                    var storeName = "كاشير بلس للدواجن"
                    var phone = ""
                    var currency = "ج.م"
                    rows.drop(1).forEach { r ->
                        val k = r.getOrNull(0).orEmpty()
                        val v = r.getOrNull(1).orEmpty()
                        when {
                            k.contains("اسم المحل") && v.isNotBlank() -> storeName = v
                            k.contains("هاتف") && v != "-" -> phone = v
                            k.contains("العملة") && v.isNotBlank() -> currency = v
                        }
                    }
                    root.put("store", JSONObject().apply {
                        put("storeName", storeName)
                        put("phone", phone)
                        put("currency", currency)
                        put("defaultCrateWeightKg", 5.5)
                    })
                }
                sheetName.contains("الأصناف") || header.any { it.contains("الصنف") } -> {
                    rows.drop(1).forEach { r ->
                        val name = r.getOrNull(0).orEmpty().trim()
                        if (name.isBlank()) return@forEach
                        val categoryRaw = r.getOrNull(1).orEmpty()
                        val category = PoultryCategory.entries.firstOrNull {
                            it.labelAr == categoryRaw || it.name.equals(categoryRaw, ignoreCase = true)
                        }?.name ?: PoultryCategory.WHITE.name
                        productsArr.put(JSONObject().apply {
                            put("name", name)
                            put("category", category)
                            put("retailPricePerKg", r.getOrNull(2)?.toDoubleOrNull() ?: 0.0)
                            put("wholesalePricePerKg", r.getOrNull(3)?.toDoubleOrNull() ?: 0.0)
                            put("costPerKg", r.getOrNull(4)?.toDoubleOrNull() ?: 0.0)
                            put("stockBirds", r.getOrNull(5)?.toDoubleOrNull()?.toLong() ?: 0L)
                            put("stockKg", r.getOrNull(6)?.toDoubleOrNull() ?: 0.0)
                            put("lowStockBirds", r.getOrNull(7)?.toDoubleOrNull()?.toLong() ?: 10L)
                            put("notes", r.getOrNull(8).orEmpty())
                        })
                    }
                }
                sheetName.contains("العملاء") || header.any { it.contains("الاسم") && header.any { h -> h.contains("الرصيد") } } -> {
                    rows.drop(1).forEach { r ->
                        val name = r.getOrNull(0).orEmpty().trim()
                        if (name.isBlank()) return@forEach
                        val typeRaw = r.getOrNull(2).orEmpty()
                        val cType = CustomerType.entries.firstOrNull {
                            it.labelAr == typeRaw || it.badgeAr == typeRaw || it.name.equals(typeRaw, ignoreCase = true)
                        }?.name ?: CustomerType.WHOLESALE.name
                        customersArr.put(JSONObject().apply {
                            put("name", name)
                            put("phone", r.getOrNull(1).orEmpty())
                            put("customerType", cType)
                            put("totalPurchases", r.getOrNull(3)?.toDoubleOrNull() ?: 0.0)
                            put("debtBalance", r.getOrNull(4)?.toDoubleOrNull() ?: 0.0)
                            put("notes", r.getOrNull(5).orEmpty())
                        })
                    }
                }
            }
        }

        if (productsArr.length() == 0 && customersArr.length() == 0 && !root.has("store")) {
            throw IllegalArgumentException("ملف Excel لا يحتوي على أوراق الأصناف أو العملاء المتوافقة.")
        }

        root.put("products", productsArr)
        root.put("customers", customersArr)
        return ImportedBackupPayload(
            jsonContent = root.toString(2),
            formatLabel = "Excel (.xlsx)",
            summary = "${productsArr.length()} صنف • ${customersArr.length()} عميل"
        )
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var inT = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "si") current.setLength(0)
                    if (parser.name == "t") inT = true
                }
                XmlPullParser.TEXT -> if (inT) current.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (parser.name == "t") inT = false
                    if (parser.name == "si") list.add(current.toString())
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookSheetNames(bytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                val n = parser.getAttributeValue(null, "name").orEmpty()
                if (n.isNotBlank()) names.add(n)
            }
            event = parser.next()
        }
        return names
    }

    private fun colRefToIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') col = col * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') col = col * 26 + (ch - 'a' + 1)
            else break
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun parseWorksheetRows(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var currentRow: MutableMap<Int, String>? = null
        var cellType = ""
        var cellCol = 0
        var inVal = false
        val textBuf = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = sortedMapOf()
                    "c" -> {
                        cellType = parser.getAttributeValue(null, "t").orEmpty()
                        val ref = parser.getAttributeValue(null, "r").orEmpty()
                        cellCol = if (ref.isNotBlank()) colRefToIndex(ref) else (currentRow?.size ?: 0)
                    }
                    "v", "t" -> {
                        inVal = true
                        textBuf.setLength(0)
                    }
                }
                XmlPullParser.TEXT -> if (inVal) textBuf.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v", "t" -> {
                        if (inVal) {
                            val raw = textBuf.toString()
                            val value = if (cellType == "s") {
                                raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: raw
                            } else raw
                            currentRow?.put(cellCol, value)
                            inVal = false
                        }
                    }
                    "row" -> {
                        currentRow?.let { map ->
                            if (map.isNotEmpty()) {
                                val maxIdx = map.keys.maxOrNull() ?: 0
                                rows.add((0..maxIdx).map { map[it].orEmpty() })
                            }
                        }
                        currentRow = null
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    // =========================================================
    // 6. Universal Auto-Detect Importer
    // =========================================================

    private fun readLimitedBytes(stream: java.io.InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("حجم الملف أكبر من الحد المسموح للاستيراد.")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun isSqliteMagic(bytes: ByteArray): Boolean {
        val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        return bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }
    }

    private fun isZipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

    private fun isPdfMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()

    suspend fun extractBackupFromUri(uri: Uri): Result<ImportedBackupPayload> =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(IllegalStateException("تعذر فتح الملف المحدد."))
                val bytes = input.use { readLimitedBytes(it, MAX_IMPORT_BYTES) }
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(IllegalArgumentException("الملف المحدد فارغ."))
                }

                val payload = when {
                    isPdfMagic(bytes) -> throw IllegalArgumentException(
                        "ملفات PDF مخصصة للطباعة والعرض فقط. لاستيراد البيانات اختر ملف ZIP أو DB أو JSON أو Excel أو CSV."
                    )
                    isSqliteMagic(bytes) -> {
                        val tmpDb = File(workDir(), "import_tmp_${System.currentTimeMillis()}.db")
                        try {
                            tmpDb.writeBytes(bytes)
                            importSqliteDbFileToJson(tmpDb)
                        } finally {
                            runCatching { tmpDb.delete() }
                        }
                    }
                    isZipMagic(bytes) -> handleZipOrXlsxImport(bytes)
                    else -> {
                        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
                        if (text.startsWith("{")) {
                            val obj = JSONObject(text)
                            val summary = buildString {
                                append("${obj.optJSONArray("products")?.length() ?: 0} صنف")
                                append(" • ${obj.optJSONArray("customers")?.length() ?: 0} عميل")
                                append(" • ${obj.optJSONArray("invoices")?.length() ?: 0} فاتورة")
                            }
                            ImportedBackupPayload(text, "JSON", summary)
                        } else if (text.contains("RECORD_TYPE") || text.contains("PRODUCT,") || text.contains("CUSTOMER,")) {
                            parseCsvToPayload(text)
                        } else {
                            throw IllegalArgumentException(
                                "صيغة الملف غير مدعومة للاستيراد. الصيغ المدعومة: ZIP / DB / JSON / XLSX / CSV."
                            )
                        }
                    }
                }
                Result.success(payload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun handleZipOrXlsxImport(bytes: ByteArray): ImportedBackupPayload {
        var jsonEntry: String? = null
        var sqliteBytes: ByteArray? = null
        var csvEntry: String? = null
        var isXlsx = false

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var count = 0
            while (count < MAX_ZIP_ENTRIES) {
                val entry = zis.nextEntry ?: break
                count++
                val name = entry.name
                // Zip-slip guard
                if (entry.isDirectory || name.contains("..") || name.startsWith("/")) {
                    zis.closeEntry()
                    continue
                }
                val lower = name.lowercase(Locale.US)
                when {
                    lower == "xl/workbook.xml" -> {
                        isXlsx = true
                    }
                    lower.endsWith(".json") && (lower.contains("database") || lower.contains("backup") || jsonEntry == null) -> {
                        jsonEntry = readLimitedBytes(zis, MAX_ZIP_ENTRY_BYTES).toString(Charsets.UTF_8)
                    }
                    (lower.endsWith(".db") || lower.endsWith(".sqlite")) && sqliteBytes == null -> {
                        sqliteBytes = readLimitedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                    }
                    lower.endsWith(".csv") && (lower.contains("full_backup") || csvEntry == null) -> {
                        csvEntry = readLimitedBytes(zis, MAX_ZIP_ENTRY_BYTES).toString(Charsets.UTF_8)
                    }
                }
                zis.closeEntry()
            }
        }

        if (isXlsx) {
            return parseXlsxBytesToPayload(bytes)
        }

        jsonEntry?.let { raw ->
            val clean = raw.removePrefix("\uFEFF").trim()
            if (clean.startsWith("{")) {
                val obj = JSONObject(clean)
                return ImportedBackupPayload(
                    jsonContent = clean,
                    formatLabel = "ZIP (JSON)",
                    summary = "${obj.optJSONArray("products")?.length() ?: 0} صنف • ${obj.optJSONArray("customers")?.length() ?: 0} عميل • ${obj.optJSONArray("invoices")?.length() ?: 0} فاتورة"
                )
            }
        }

        sqliteBytes?.let { dbBytes ->
            val tmpDb = File(workDir(), "import_zip_${System.currentTimeMillis()}.db")
            return try {
                tmpDb.writeBytes(dbBytes)
                val res = importSqliteDbFileToJson(tmpDb)
                res.copy(formatLabel = "ZIP (SQLite .db)")
            } finally {
                runCatching { tmpDb.delete() }
            }
        }

        csvEntry?.let { csv ->
            return parseCsvToPayload(csv).copy(formatLabel = "ZIP (CSV)")
        }

        throw IllegalArgumentException("ملف ZIP لا يحتوي على قاعدة بيانات مدعومة (JSON أو DB أو CSV).")
    }
}
