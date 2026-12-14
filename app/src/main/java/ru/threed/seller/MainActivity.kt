package ru.threed.seller

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray

private val Bg = Color(0xFF101719)
private val Panel = Color(0xFF1B282B)
private val Accent = Color(0xFF37D6B0)
private val Muted = Color(0xFF9EB0B2)
private val Danger = Color(0xFFFF7777)

data class Product(
    val id: Long = 0, val name: String, val sku: String, val grams: Double,
    val spoolPrice: Double, val electricity: Double, val printHours: Double,
    val printerHour: Double, val packaging: Double, val labor: Double,
    val extra: Double, val salePrice: Double,
    val sellerDiscount: Double = 0.0, val commissionPercent: Double = 15.0,
    val logisticsCost: Double = 100.0, val otherOzonCosts: Double = 0.0,
    val ozonFundedDiscount: Double = 0.0, val taxPercent: Double = 4.0
) {
    val materialCost get() = grams / 1000.0 * spoolPrice
    val productionCost get() = materialCost + electricity + printHours * printerHour + packaging + labor + extra
    val beforeOzon get() = salePrice - productionCost
    val sellerPrice get() = (salePrice - sellerDiscount).coerceAtLeast(0.0)
    val forecastCommission get() = sellerPrice * commissionPercent.coerceAtLeast(0.0) / 100.0
    val forecastTax get() = sellerPrice * taxPercent.coerceAtLeast(0.0) / 100.0
    val forecastProfit get() = sellerPrice - forecastCommission - logisticsCost - otherOzonCosts - productionCost - forecastTax
}
data class Printer(val id: Long = 0, val name: String, val model: String, val purchasePrice: Double, val serviceCost: Double, val hours: Double)
data class Filament(val id: Long = 0, val material: String, val brand: String, val color: String, val spoolWeight: Double, val price: Double, val remaining: Double)
data class Expense(val id: Long, val title: String, val category: String, val amount: Double, val date: String, val note: String)
data class SaleRecord(val id: Long, val productName: String, val sku: String, val quantity: Int, val gross: Double, val ozonFee: Double, val logistics: Double, val ads: Double, val buyerType: String, val date: String)
data class ProductionJob(
    val id: Long, val productName: String, val printerName: String, val filamentName: String,
    val quantity: Int, val grams: Double, val hours: Double, val materialCost: Double,
    val machineCost: Double, val totalCost: Double, val createdAt: String, val sku: String
)
data class OzonCatalogProduct(
    val productId: Long, val offerId: String, val name: String, val sku: Long,
    val price: String, val archived: Boolean, val hasFbsStocks: Boolean, val hasFboStocks: Boolean, val syncedAt: String
)
data class OzonFinanceSku(
    val sku: String, val revenue: Double, val commission: Double, val delivery: Double,
    val itemServices: Double, val buyerPrice: Double, val discountBonus: Double,
    val coinvestment: Double, val netBeforeTax: Double
)
data class OzonFinanceTotals(
    val revenue: Double, val commission: Double, val delivery: Double,
    val itemServices: Double, val nonItemFees: Double, val compensation: Double,
    val buyerPrice: Double, val discountBonus: Double, val coinvestment: Double,
    val netBeforeTax: Double, val rows: Int, val bySku: List<OzonFinanceSku>
)
data class ProductProfit(
    val product: Product, val produced: Int, val sold: Int, val stock: Int,
    val revenue: Double, val ozonCosts: Double, val tax: Double, val averageUnitCost: Double,
    val costOfSales: Double, val netProfit: Double, val usesEstimate: Boolean
)

class ProductDb(context: Context) : SQLiteOpenHelper(context, "seller_manager.db", null, 9) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE products (
            id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, sku TEXT NOT NULL,
            grams REAL NOT NULL, spoolPrice REAL NOT NULL, electricity REAL NOT NULL,
            printHours REAL NOT NULL, printerHour REAL NOT NULL, packaging REAL NOT NULL,
            labor REAL NOT NULL, extra REAL NOT NULL, salePrice REAL NOT NULL, sellerDiscount REAL NOT NULL DEFAULT 0, commissionPercent REAL NOT NULL DEFAULT 15, logisticsCost REAL NOT NULL DEFAULT 100, otherOzonCosts REAL NOT NULL DEFAULT 0, ozonFundedDiscount REAL NOT NULL DEFAULT 0, taxPercent REAL NOT NULL DEFAULT 4)""")
        createInventoryTables(db)
        createProductionTable(db)
        createFinanceTables(db)
        createOzonCatalogTable(db)
        createOzonFinanceTable(db)
    }
    private fun createProductionTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS production_jobs (id INTEGER PRIMARY KEY AUTOINCREMENT, productName TEXT NOT NULL, printerName TEXT NOT NULL, filamentName TEXT NOT NULL, quantity INTEGER NOT NULL, grams REAL NOT NULL, hours REAL NOT NULL, materialCost REAL NOT NULL, machineCost REAL NOT NULL, totalCost REAL NOT NULL, createdAt TEXT NOT NULL, sku TEXT NOT NULL DEFAULT '')""")
    }
    private fun createInventoryTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS printers (
            id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, model TEXT NOT NULL,
            purchasePrice REAL NOT NULL, serviceCost REAL NOT NULL, hours REAL NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS filaments (
            id INTEGER PRIMARY KEY AUTOINCREMENT, material TEXT NOT NULL, brand TEXT NOT NULL,
            color TEXT NOT NULL, spoolWeight REAL NOT NULL, price REAL NOT NULL, remaining REAL NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS print_assignments (
            id INTEGER PRIMARY KEY AUTOINCREMENT, productId INTEGER NOT NULL, printerId INTEGER NOT NULL,
            FOREIGN KEY(productId) REFERENCES products(id), FOREIGN KEY(printerId) REFERENCES printers(id))""")
    }
    private fun createFinanceTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS expenses (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, category TEXT NOT NULL, amount REAL NOT NULL, date TEXT NOT NULL, note TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS sales (id INTEGER PRIMARY KEY AUTOINCREMENT, productName TEXT NOT NULL, sku TEXT NOT NULL, quantity INTEGER NOT NULL, gross REAL NOT NULL, ozonFee REAL NOT NULL, logistics REAL NOT NULL, ads REAL NOT NULL, buyerType TEXT NOT NULL, date TEXT NOT NULL)""")
    }
    private fun createOzonFinanceTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS ozon_finance_accruals (
            accrualKey TEXT PRIMARY KEY, accrualDate TEXT NOT NULL, payload TEXT NOT NULL, syncedAt TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ozon_finance_date ON ozon_finance_accruals(accrualDate)")
    }
    private fun createOzonCatalogTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS ozon_catalog (
            productId INTEGER PRIMARY KEY, offerId TEXT NOT NULL, name TEXT NOT NULL,
            sku INTEGER NOT NULL, price TEXT NOT NULL, archived INTEGER NOT NULL,
            hasFbsStocks INTEGER NOT NULL, hasFboStocks INTEGER NOT NULL, syncedAt TEXT NOT NULL)""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createInventoryTables(db)
        if (oldVersion < 3) createProductionTable(db)
        if (oldVersion < 4) createFinanceTables(db)
        if (oldVersion < 5) {
            if (!hasColumn(db, "production_jobs", "sku")) {
                db.execSQL("ALTER TABLE production_jobs ADD COLUMN sku TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL("UPDATE production_jobs SET sku=COALESCE((SELECT sku FROM products WHERE products.name=production_jobs.productName LIMIT 1), '') WHERE sku=''")
        }
        if (oldVersion < 6) createOzonCatalogTable(db)
        if (oldVersion < 7) {
            db.execSQL("ALTER TABLE products ADD COLUMN sellerDiscount REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE products ADD COLUMN commissionPercent REAL NOT NULL DEFAULT 15")
            db.execSQL("ALTER TABLE products ADD COLUMN logisticsCost REAL NOT NULL DEFAULT 100")
            db.execSQL("ALTER TABLE products ADD COLUMN otherOzonCosts REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE products ADD COLUMN ozonFundedDiscount REAL NOT NULL DEFAULT 0")
        }
        if (oldVersion < 8 && !hasColumn(db, "products", "taxPercent")) {
            db.execSQL("ALTER TABLE products ADD COLUMN taxPercent REAL NOT NULL DEFAULT 4")
        }
        if (oldVersion < 9) createOzonFinanceTable(db)
    }
    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIndex = c.getColumnIndex("name")
            while (c.moveToNext()) if (nameIndex >= 0 && c.getString(nameIndex) == column) return true
        }
        return false
    }
    fun allProducts(): List<Product> {
        val out = mutableListOf<Product>()
        readableDatabase.rawQuery("SELECT * FROM products ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) out += Product(c.getLong(0), c.getString(1), c.getString(2),
                c.getDouble(3), c.getDouble(4), c.getDouble(5), c.getDouble(6), c.getDouble(7),
                c.getDouble(8), c.getDouble(9), c.getDouble(10), c.getDouble(11),
                c.getDouble(12), c.getDouble(13), c.getDouble(14), c.getDouble(15), c.getDouble(16), c.getDouble(17))
        }
        return out
    }
    fun saveProduct(p: Product) {
        val v = ContentValues().apply {
            put("name",p.name); put("sku",p.sku); put("grams",p.grams); put("spoolPrice",p.spoolPrice)
            put("electricity",p.electricity); put("printHours",p.printHours); put("printerHour",p.printerHour)
            put("packaging",p.packaging); put("labor",p.labor); put("extra",p.extra); put("salePrice",p.salePrice)
            put("sellerDiscount",p.sellerDiscount); put("commissionPercent",p.commissionPercent)
            put("logisticsCost",p.logisticsCost); put("otherOzonCosts",p.otherOzonCosts); put("ozonFundedDiscount",p.ozonFundedDiscount); put("taxPercent",p.taxPercent)
        }
        if (p.id == 0L) writableDatabase.insert("products", null, v)
        else writableDatabase.update("products",v,"id=?",arrayOf(p.id.toString()))
    }
    fun deleteProduct(id: Long) { writableDatabase.delete("print_assignments","productId=?",arrayOf(id.toString())); writableDatabase.delete("products","id=?",arrayOf(id.toString())) }
    fun allPrinters(): List<Printer> {
        val out=mutableListOf<Printer>()
        readableDatabase.rawQuery("SELECT * FROM printers ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += Printer(c.getLong(0),c.getString(1),c.getString(2),c.getDouble(3),c.getDouble(4),c.getDouble(5))
        }; return out
    }
    fun savePrinter(p: Printer) {
        val v=ContentValues().apply { put("name",p.name);put("model",p.model);put("purchasePrice",p.purchasePrice);put("serviceCost",p.serviceCost);put("hours",p.hours) }
        if(p.id==0L) writableDatabase.insert("printers",null,v) else writableDatabase.update("printers",v,"id=?",arrayOf(p.id.toString()))
    }
    fun deletePrinter(id: Long) { writableDatabase.delete("print_assignments","printerId=?",arrayOf(id.toString()));writableDatabase.delete("printers","id=?",arrayOf(id.toString())) }
    fun allFilaments(): List<Filament> {
        val out=mutableListOf<Filament>()
        readableDatabase.rawQuery("SELECT * FROM filaments ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += Filament(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getDouble(4),c.getDouble(5),c.getDouble(6))
        }; return out
    }
    fun saveFilament(f: Filament) {
        val v=ContentValues().apply { put("material",f.material);put("brand",f.brand);put("color",f.color);put("spoolWeight",f.spoolWeight);put("price",f.price);put("remaining",f.remaining) }
        if(f.id==0L) writableDatabase.insert("filaments",null,v) else writableDatabase.update("filaments",v,"id=?",arrayOf(f.id.toString()))
    }
    fun deleteFilament(id: Long) { writableDatabase.delete("filaments","id=?",arrayOf(id.toString())) }
    fun allJobs(): List<ProductionJob> {
        val out=mutableListOf<ProductionJob>()
        readableDatabase.rawQuery("SELECT * FROM production_jobs ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += ProductionJob(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),
                c.getInt(4),c.getDouble(5),c.getDouble(6),c.getDouble(7),c.getDouble(8),c.getDouble(9),c.getString(10),c.getString(11))
        }; return out
    }
    fun createProductionJob(product: Product, printer: Printer, filament: Filament, quantity: Int,
                            gramsPerUnit: Double, hoursPerUnit: Double): Boolean {
        val totalGrams=gramsPerUnit*quantity
        if(quantity<=0 || gramsPerUnit<=0 || hoursPerUnit<=0 || filament.remaining<totalGrams) return false
        val materialCost=totalGrams*(filament.price/filament.spoolWeight.coerceAtLeast(1.0))
        // Machine cost estimate: purchase price spread over 8,000 operating hours + service reserve.
        val machineRate=printer.purchasePrice/8000.0 + printer.serviceCost/1000.0
        val machineCost=hoursPerUnit*quantity*machineRate
        val totalCost=materialCost+machineCost+product.electricity*quantity+
            (product.packaging+product.labor+product.extra)*quantity
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE filaments SET remaining=remaining-? WHERE id=?",
                arrayOf(totalGrams,filament.id))
            db.execSQL("UPDATE printers SET hours=hours+? WHERE id=?",
                arrayOf(hoursPerUnit*quantity,printer.id))
            val v=ContentValues().apply {
                put("productName",product.name);put("printerName",printer.name+" "+printer.model)
                put("filamentName",filament.material+" "+filament.brand+" "+filament.color)
                put("quantity",quantity);put("grams",totalGrams);put("hours",hoursPerUnit*quantity)
                put("materialCost",materialCost);put("machineCost",machineCost);put("totalCost",totalCost)
                put("createdAt",java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",java.util.Locale("ru")).format(java.util.Date()))
                put("sku",product.sku)
            }
            db.insert("production_jobs",null,v)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return true
    }
    fun allExpenses(): List<Expense> {
        val out=mutableListOf<Expense>()
        readableDatabase.rawQuery("SELECT * FROM expenses ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += Expense(c.getLong(0),c.getString(1),c.getString(2),c.getDouble(3),c.getString(4),c.getString(5))
        }; return out
    }
    fun saveExpense(title:String,category:String,amount:Double,date:String,note:String) {
        writableDatabase.insert("expenses",null,ContentValues().apply { put("title",title);put("category",category);put("amount",amount);put("date",date);put("note",note) })
    }
    fun deleteExpense(id:Long) { writableDatabase.delete("expenses","id=?",arrayOf(id.toString())) }
    fun allSales(): List<SaleRecord> {
        val out=mutableListOf<SaleRecord>()
        readableDatabase.rawQuery("SELECT * FROM sales ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += SaleRecord(c.getLong(0),c.getString(1),c.getString(2),c.getInt(3),c.getDouble(4),c.getDouble(5),c.getDouble(6),c.getDouble(7),c.getString(8),c.getString(9))
        }; return out
    }
    fun saveSale(productName:String,sku:String,quantity:Int,gross:Double,ozonFee:Double,logistics:Double,ads:Double,buyerType:String,date:String) {
        writableDatabase.insert("sales",null,ContentValues().apply { put("productName",productName);put("sku",sku);put("quantity",quantity);put("gross",gross);put("ozonFee",ozonFee);put("logistics",logistics);put("ads",ads);put("buyerType",buyerType);put("date",date) })
    }
    fun deleteSale(id:Long) { writableDatabase.delete("sales","id=?",arrayOf(id.toString())) }
    fun upsertOzonCatalog(items: List<OzonCatalogProduct>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { item ->
                val values = ContentValues().apply {
                    put("productId", item.productId); put("offerId", item.offerId); put("name", item.name)
                    put("sku", item.sku); put("price", item.price); put("archived", if (item.archived) 1 else 0)
                    put("hasFbsStocks", if (item.hasFbsStocks) 1 else 0); put("hasFboStocks", if (item.hasFboStocks) 1 else 0)
                    put("syncedAt", item.syncedAt)
                }
                db.insertWithOnConflict("ozon_catalog", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun allOzonCatalog(): List<OzonCatalogProduct> {
        val out = mutableListOf<OzonCatalogProduct>()
        readableDatabase.rawQuery("SELECT * FROM ozon_catalog ORDER BY name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) out += OzonCatalogProduct(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getInt(7) == 1, c.getString(8))
        }
        return out
    }
    fun ozonCatalogCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM ozon_catalog", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Adds an imported Ozon card to the production catalog using its seller offerId as SKU. */
    fun addOzonProductToProduction(item: OzonCatalogProduct): Boolean {
        val sku = item.offerId.trim()
        if (sku.isBlank()) return false
        val exists = readableDatabase.rawQuery(
            "SELECT id FROM products WHERE sku=? LIMIT 1", arrayOf(sku)
        ).use { it.moveToFirst() }
        if (exists) return false
        val parsedPrice = item.price
            .replace(',', '.')
            .filter { it.isDigit() || it == '.' }
            .toDoubleOrNull() ?: 0.0
        saveProduct(Product(
            name = item.name.ifBlank { "Товар Ozon ${item.productId}" },
            sku = sku,
            grams = 0.0,
            spoolPrice = 0.0,
            electricity = 0.0,
            printHours = 0.0,
            printerHour = 0.0,
            packaging = 0.0,
            labor = 0.0,
            extra = 0.0,
            salePrice = parsedPrice
        ))
        return true
    }

    fun replaceOzonAccruals(date: String, rows: List<JSONObject>) {
        val db = writableDatabase
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(java.util.Date())
        db.beginTransaction()
        try {
            db.delete("ozon_finance_accruals", "accrualDate=?", arrayOf(date))
            rows.forEachIndexed { index, row ->
                val id = row.optString("accrual_id", "").ifBlank { row.toString().hashCode().toString() }
                val key = "$date:$id:$index"
                db.insertWithOnConflict("ozon_finance_accruals", null, ContentValues().apply {
                    put("accrualKey", key); put("accrualDate", date); put("payload", row.toString()); put("syncedAt", stamp)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun allOzonAccrualJson(from: String, to: String): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT payload FROM ozon_finance_accruals WHERE accrualDate>=? AND accrualDate<=? ORDER BY accrualDate, accrualKey",
            arrayOf(from, to)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }
    fun ozonAccrualDates(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT accrualDate FROM ozon_finance_accruals ORDER BY accrualDate DESC", null)
            .use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    fun assignPrinter(productId: Long, printerId: Long) {
        val c=readableDatabase.rawQuery("SELECT id FROM print_assignments WHERE productId=? AND printerId=?",arrayOf(productId.toString(),printerId.toString()))
        val exists=c.use { it.moveToFirst() }
        if(!exists) writableDatabase.insert("print_assignments",null,ContentValues().apply { put("productId",productId);put("printerId",printerId) })
    }
    fun printersForProduct(productId: Long): List<Long> {
        val out=mutableListOf<Long>()
        readableDatabase.rawQuery("SELECT printerId FROM print_assignments WHERE productId=?",arrayOf(productId.toString())).use { c -> while(c.moveToNext()) out+=c.getLong(0) }
        return out
    }
}

private object OzonSecureStorage {
    private const val PREFS = "ozon_secure"
    private const val ALIAS = "3d_seller_manager_ozon_key"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return try {
            val raw = Base64.decode(value, Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, 12)
            val data = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    fun load(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return decrypt(prefs.getString("client_id", null)) to decrypt(prefs.getString("api_key", null))
    }

    fun save(context: Context, clientId: String, apiKey: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("client_id", encrypt(clientId.trim()))
            .putString("api_key", encrypt(apiKey.trim())).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

private object OzonApi {
    private fun post(clientId: String, apiKey: String, path: String, body: JSONObject): JSONObject {
        val connection = (URL("https://api-seller.ozon.ru$path").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 30000
            connection.readTimeout = 60000
            connection.doOutput = true
            connection.setRequestProperty("Client-Id", clientId)
            connection.setRequestProperty("Api-Key", apiKey)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optString("message", response) } catch (_: Exception) { response }
                throw IllegalStateException("Ozon API HTTP $code: ${detail.take(350)}")
            }
            return JSONObject(response)
        } finally { connection.disconnect() }
    }

    fun testConnection(clientId: String, apiKey: String): String {
        val body = JSONObject().put("filter", JSONObject().put("visibility", "ALL")).put("last_id", "").put("limit", 1)
        val response = post(clientId, apiKey, "/v3/product/list", body)
        val result = response.optJSONObject("result")
        val count = result?.optJSONArray("items")?.length()
        return if (count != null) "Подключение успешно. API вернуло товаров в тестовой выборке: $count." else "Подключение успешно. Ozon принял запрос и вернул ответ."
    }

    /**
     * Ozon отключил /v3/finance/transaction/list с 08.09.2026.
     * Новый /v1/finance/accrual/by-day принимает одну дату и cursor last_id.
     */
    fun fetchFinanceDay(clientId: String, apiKey: String, date: String, progress: (String) -> Unit): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        var lastId = ""
        var page = 0
        while (true) {
            page++
            if (page > 200) throw IllegalStateException("Слишком много страниц начислений за $date; синхронизация остановлена.")
            progress("$date • страница $page")
            val response = post(clientId, apiKey, "/v1/finance/accrual/by-day",
                JSONObject().put("date", date).put("last_id", lastId))
            val items = response.optJSONArray("accruals") ?: JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                all += item
            }
            val next = response.optString("last_id", "")
            if (next.isBlank()) break
            if (!seen.add(next) || next == lastId) throw IllegalStateException("Ozon вернул повторяющийся курсор для $date. Повтори синхронизацию позже.")
            lastId = next
            Thread.sleep(350)
        }
        return all
    }

    fun fetchCatalog(clientId: String, apiKey: String, progress: (String) -> Unit): List<OzonCatalogProduct> {
        val ids = mutableListOf<Long>()
        val basic = linkedMapOf<Long, OzonCatalogProduct>()
        for (visibility in listOf("ALL", "ARCHIVED")) {
            var lastId = ""
            var page = 0
            do {
                page++
                progress("Получаю каталог ($visibility): страница $page…")
                val body = JSONObject().put("filter", JSONObject().put("visibility", visibility))
                    .put("last_id", lastId).put("limit", 1000)
                val response = post(clientId, apiKey, "/v3/product/list", body)
                val result = response.optJSONObject("result") ?: throw IllegalStateException("В ответе Ozon нет блока result")
                val items = result.optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val id = item.optLong("product_id", 0L)
                    if (id <= 0L) continue
                    ids += id
                    basic[id] = OzonCatalogProduct(
                        productId = id,
                        offerId = item.optString("offer_id", ""),
                        name = item.optString("offer_id", "Товар Ozon $id"),
                        sku = item.optLong("sku", 0L), price = "", archived = item.optBoolean("archived", visibility == "ARCHIVED"),
                        hasFbsStocks = item.optBoolean("has_fbs_stocks", false),
                        hasFboStocks = item.optBoolean("has_fbo_stocks", false), syncedAt = ""
                    )
                }
                val next = result.optString("last_id", "")
                if (items.length() == 0 || next.isBlank() || next == lastId || page >= 1000) break
                lastId = next
            } while (true)
        }

        val details = linkedMapOf<Long, OzonCatalogProduct>()
        val batches = ids.distinct().chunked(1000)
        batches.forEachIndexed { index, batch ->
            progress("Загружаю названия и цены: ${index + 1} из ${batches.size}…")
            val array = JSONArray()
            batch.forEach { array.put(it) }
            val detailResponse = post(clientId, apiKey, "/v3/product/info/list", JSONObject().put("product_id", array))
            val detailItems = detailResponse.optJSONArray("items")
                ?: detailResponse.optJSONObject("result")?.optJSONArray("items") ?: JSONArray()
            for (i in 0 until detailItems.length()) {
                val item = detailItems.optJSONObject(i) ?: continue
                val id = item.optLong("id", item.optLong("product_id", 0L))
                val old = basic[id] ?: continue
                val price = item.optString("price", item.optString("marketing_price", ""))
                details[id] = old.copy(
                    offerId = item.optString("offer_id", old.offerId),
                    name = item.optString("name", old.name),
                    sku = item.optLong("sku", old.sku),
                    price = price,
                    archived = item.optBoolean("is_archived", old.archived)
                )
            }
        }
        val syncedAt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(java.util.Date())
        return basic.values.map { (details[it.productId] ?: it).copy(syncedAt = syncedAt) }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
        val db=ProductDb(this)
        setContent { MaterialTheme(colorScheme=darkColorScheme(primary=Accent,background=Bg,surface=Panel,onBackground=Color.White,onSurface=Color.White)) { SellerApp(db, this) } }
    }
}

@Composable private fun SellerApp(db: ProductDb, context: Context) {
    var page by remember { mutableStateOf("Товары") }
    var jobs by remember { mutableStateOf(db.allJobs()) }
    var expenses by remember { mutableStateOf(db.allExpenses()) }
    var sales by remember { mutableStateOf(db.allSales()) }
    var products by remember { mutableStateOf(db.allProducts()) }
    var printers by remember { mutableStateOf(db.allPrinters()) }
    var filaments by remember { mutableStateOf(db.allFilaments()) }
    var productEdit by remember { mutableStateOf<Product?>(null) }
    var printerEdit by remember { mutableStateOf<Printer?>(null) }
    var filamentEdit by remember { mutableStateOf<Filament?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    fun refresh() { products=db.allProducts(); printers=db.allPrinters(); filaments=db.allFilaments(); jobs=db.allJobs(); expenses=db.allExpenses(); sales=db.allSales() }
    Column(Modifier.fillMaxSize().background(Bg).padding(16.dp)) {
        Text("3D SELLER MANAGER",color=Accent,fontSize=13.sp,fontWeight=FontWeight.Bold)
        Text("Производство и учет",color=Color.White,fontSize=26.sp,fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("Товары","Принтеры","Материалы","Производство","Финансы","Аналитика","Ozon API").forEach { tab ->
                FilterChip(selected=page==tab,onClick={page=tab},label={Text(tab)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Accent,selectedLabelColor=Bg))
            }
        }
        Spacer(Modifier.height(12.dp))
        when(page) {
            "Товары" -> {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { Metric("Товаров",products.size.toString(),Modifier.weight(1f)); Metric("Принтеров",printers.size.toString(),Modifier.weight(1f)); Metric("Катушек",filaments.size.toString(),Modifier.weight(1f)) }
                Button(onClick={productEdit=null;showEditor=true},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) { Text("+ Добавить товар") }
                LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    items(products,key={it.id}) { p ->
                        Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(13.dp)) {
                                Text(p.name,color=Color.White,fontWeight=FontWeight.Bold)
                                Text("${p.sku} • Себестоимость ${money(p.productionCost)}",color=Muted,fontSize=11.sp)
                                Text("Прогноз прибыли: ${money(p.forecastProfit)}",color=if(p.forecastProfit>=0) Accent else Danger,fontSize=12.sp,fontWeight=FontWeight.Bold)
                                Text("НПД ${p.taxPercent}% • Скидка Ozon ${money(p.ozonFundedDiscount)} (справочно)",color=Muted,fontSize=10.sp)
                                Text("Цена после скидки продавца ${money(p.sellerPrice)} • Комиссия ${money(p.forecastCommission)} • Логистика ${money(p.logisticsCost)}",color=Muted,fontSize=10.sp)
                                val assigned=db.printersForProduct(p.id)
                                Text("Назначено принтеров: ${assigned.size}",color=Accent,fontSize=11.sp)
                                Row(horizontalArrangement=Arrangement.End,modifier=Modifier.fillMaxWidth()) {
                                    TextButton(onClick={productEdit=p;showEditor=true}) { Text("Изменить",color=Accent) }
                                    TextButton(onClick={db.deleteProduct(p.id);refresh()}) { Text("Удалить",color=Danger) }
                                }
                            }
                        }
                    }
                }
            }
            "Принтеры" -> {
                Text("Можно добавить принтеры любых производителей. Один товар может быть связан с несколькими принтерами.",color=Muted,fontSize=12.sp)
                Button(onClick={printerEdit=null;showEditor=true},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) { Text("+ Добавить принтер") }
                LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    items(printers,key={it.id}) { p -> Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(13.dp)) {
                            Text(p.name,color=Color.White,fontWeight=FontWeight.Bold); Text(p.model,color=Muted,fontSize=12.sp)
                            Text("Покупка ${money(p.purchasePrice)} • Обслуживание ${money(p.serviceCost)} • Часы ${p.hours}",color=Muted,fontSize=11.sp)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                                TextButton(onClick={printerEdit=p;showEditor=true}) { Text("Изменить",color=Accent) }
                                TextButton(onClick={db.deletePrinter(p.id);refresh()}) { Text("Удалить",color=Danger) }
                            }
                        }
                    } }
                }
            }
            "Материалы" -> {
                Text("Учет катушек PETG, PLA и других материалов. Остаток хранится в граммах.",color=Muted,fontSize=12.sp)
                Button(onClick={filamentEdit=null;showEditor=true},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) { Text("+ Добавить катушку") }
                LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    items(filaments,key={it.id}) { f -> Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(13.dp)) {
                            Text("${f.material} • ${f.brand}",color=Color.White,fontWeight=FontWeight.Bold)
                            Text("Цвет: ${f.color} • Катушка: ${f.spoolWeight.toInt()} г",color=Muted,fontSize=12.sp)
                            Text("Цена ${money(f.price)} • Остаток ${f.remaining.toInt()} г",color=Accent,fontSize=12.sp)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                                TextButton(onClick={filamentEdit=f;showEditor=true}) { Text("Изменить",color=Accent) }
                                TextButton(onClick={db.deleteFilament(f.id);refresh()}) { Text("Удалить",color=Danger) }
                            }
                        }
                    } }
                }
            }
            "Производство" -> {
                ProductionScreen(products,printers,filaments,jobs,
                    onCreate={ product,printer,filament,qty,grams,hours ->
                        val ok=db.createProductionJob(product,printer,filament,qty,grams,hours)
                        refresh()
                        ok
                    })
            }
            "Финансы" -> FinanceScreen(products,sales,expenses, onAddSale={p,q,g,f,l,a,b -> db.saveSale(p.name,p.sku,q,g,f,l,a,b,today());refresh()}, onAddExpense={t,c,a,n -> db.saveExpense(t,c,a,today(),n);refresh()}, onDeleteSale={db.deleteSale(it);refresh()}, onDeleteExpense={db.deleteExpense(it);refresh()}, db=db, context=context)
            "Аналитика" -> ProfitabilityScreen(products,sales,jobs)
            "Ozon API" -> OzonConnectionScreen(context, db, onProductionCatalogChanged = { refresh() })
        }
    }
    if(showEditor) {
        when(page) {
            "Товары" -> ProductEditor(productEdit,printers,db, {showEditor=false;refresh()})
            "Принтеры" -> PrinterEditor(printerEdit,db,{showEditor=false;refresh()})
            else -> FilamentEditor(filamentEdit,db,{showEditor=false;refresh()})
        }
    }
}

@Composable private fun OzonConnectionScreen(context: Context, db: ProductDb, onProductionCatalogChanged: () -> Unit) {
    val saved = remember { OzonSecureStorage.load(context) }
    var clientId by remember { mutableStateOf(saved.first) }
    var apiKey by remember { mutableStateOf(saved.second) }
    var status by remember { mutableStateOf(if (saved.first.isNotBlank() && saved.second.isNotBlank()) "Ключ сохранён на этом устройстве. Можно проверить соединение или загрузить каталог." else "Введи Client-Id и API-ключ из кабинета Ozon.") }
    var busy by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf(db.allOzonCatalog()) }
    var productionSkus by remember { mutableStateOf(db.allProducts().map { it.sku }.toSet()) }
    var addMessage by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Card(colors=CardDefaults.cardColors(containerColor=Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Подключение Ozon Seller", color=Color.White, fontSize=19.sp, fontWeight=FontWeight.Bold)
                Text("Seller API с правами только на чтение. Ключ хранится на телефоне в зашифрованном виде.", color=Muted, fontSize=12.sp)
                OutlinedTextField(value=clientId,onValueChange={clientId=it},label={Text("Client-Id")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(value=apiKey,onValueChange={apiKey=it},label={Text("API-ключ")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    if (clientId.isBlank() || apiKey.isBlank()) status="Заполни оба поля."
                    else {
                        OzonSecureStorage.save(context,clientId,apiKey)
                        status="Ключи сохранены. Проверяю соединение…"; busy=true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                try { OzonApi.testConnection(clientId.trim(),apiKey.trim()) }
                                catch (e: Exception) { "Ошибка подключения: ${e.message ?: "проверь интернет и права API"}" }
                            }
                            status=result; busy=false
                        }
                    }
                },enabled=!busy,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) {
                    Text(if (busy) "Проверка…" else "Сохранить и проверить соединение")
                }
                Button(onClick={
                    if (clientId.isBlank() || apiKey.isBlank()) status="Сначала введи Client-Id и API-ключ."
                    else {
                        OzonSecureStorage.save(context,clientId,apiKey)
                        busy=true; status="Подготовка импорта каталога…"
                        scope.launch {
                            try {
                                val imported = withContext(Dispatchers.IO) {
                                    OzonApi.fetchCatalog(clientId.trim(),apiKey.trim()) { message -> status = message }
                                }
                                withContext(Dispatchers.IO) { db.upsertOzonCatalog(imported) }
                                catalog = db.allOzonCatalog()
                                status = "Синхронизация завершена. Получено товаров: ${imported.size}. Сохранено в каталоге: ${catalog.size}."
                            } catch (e: Exception) {
                                status = "Импорт не завершён: ${e.message ?: "неизвестная ошибка"}. Уже загруженные ранее данные сохранены."
                            } finally { busy=false }
                        }
                    }
                },enabled=!busy,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) {
                    Text(if (busy) "Загрузка каталога…" else "Загрузить весь каталог Ozon")
                }
                OutlinedButton(onClick={
                    OzonSecureStorage.clear(context); clientId=""; apiKey=""; status="Сохранённые данные подключения удалены с этого устройства."
                },enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Удалить сохранённые ключи") }
            }
        }
        Card(colors=CardDefaults.cardColors(containerColor=Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("Статус", color=Accent, fontWeight=FontWeight.Bold)
                Text(status,color=Color.White,fontSize=13.sp)
                Text("В локальном каталоге: ${catalog.size} товаров", color=Muted, fontSize=12.sp)
            }
        }
        if (catalog.isNotEmpty()) {
            Text("Каталог Ozon", color=Color.White, fontWeight=FontWeight.Bold, fontSize=17.sp)
            catalog.take(100).forEach { item ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel), modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(11.dp), verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(item.name.ifBlank { "Без названия" }, color=Color.White, fontWeight=FontWeight.SemiBold)
                        Text("Артикул: ${item.offerId} • Ozon ID: ${item.productId}", color=Muted, fontSize=11.sp)
                        Text("SKU: ${item.sku} • Цена: ${item.price.ifBlank { "не получена" }} • ${if (item.archived) "Архив" else "Активная карточка"}", color=Muted, fontSize=11.sp)
                        Text("Остатки FBS: ${if (item.hasFbsStocks) "есть" else "нет"} • FBO: ${if (item.hasFboStocks) "есть" else "нет"}", color=Accent, fontSize=11.sp)
                        val alreadyAdded = item.offerId in productionSkus
                        Button(
                            onClick = {
                                val added = db.addOzonProductToProduction(item)
                                productionSkus = db.allProducts().map { it.sku }.toSet()
                                addMessage = if (added) "Товар «${item.name}» добавлен в производственный каталог. Заполни расход пластика и время печати в разделе «Товары»."
                                    else "Товар с артикулом ${item.offerId} уже есть в производственном каталоге или у него пустой артикул."
                                if (added) onProductionCatalogChanged()
                            },
                            enabled = !alreadyAdded,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor=Accent, contentColor=Bg, disabledContainerColor=Panel, disabledContentColor=Muted)
                        ) { Text(if (alreadyAdded) "Уже в производстве" else "Добавить в производство") }
                    }
                }
            }
            if (catalog.size > 100) Text("Показаны первые 100 из ${catalog.size} товаров. Полный список сохранён локально.", color=Muted, fontSize=11.sp)
            if (addMessage.isNotBlank()) Text(addMessage, color=Accent, fontSize=12.sp)
        }
        Text("Импорт читает карточки и основные сведения. Он не меняет товары в кабинете Ozon. Для полной синхронизации остатков, FBS-отправлений и финансов будут отдельные этапы.",color=Muted,fontSize=11.sp)
    }
}

@Composable private fun ProductionScreen(
    products: List<Product>, printers: List<Printer>, filaments: List<Filament>, jobs: List<ProductionJob>,
    onCreate: (Product,Printer,Filament,Int,Double,Double)->Boolean
) {
    var show by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Text("Фиксируй выпуск партии: пластик спишется со склада, часы добавятся к принтеру.",color=Muted,fontSize=12.sp)
        Spacer(Modifier.height(8.dp))
        Button(onClick={show=true},enabled=products.isNotEmpty()&&printers.isNotEmpty()&&filaments.isNotEmpty(),
            modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)) {
            Text("+ Производственное задание")
        }
        if(products.isEmpty()||printers.isEmpty()||filaments.isEmpty())
            Text("Для создания задания нужны хотя бы один товар, принтер и катушка.",color=Muted,fontSize=11.sp)
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(jobs,key={it.id}) { j ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(j.productName,color=Color.White,fontWeight=FontWeight.Bold)
                        Text("${j.createdAt} • ${j.quantity} шт.",color=Muted,fontSize=11.sp)
                        Text("Принтер: ${j.printerName}",color=Muted,fontSize=11.sp)
                        Text("Материал: ${j.filamentName}",color=Muted,fontSize=11.sp)
                        Text("Списано ${j.grams.toInt()} г • ${j.hours} ч • Себестоимость партии ${money(j.totalCost)}",
                            color=Accent,fontSize=12.sp,fontWeight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if(show) ProductionJobDialog(products,printers,filaments,{show=false}) { product,printer,filament,qty,grams,hours ->
        val ok=onCreate(product,printer,filament,qty,grams,hours)
        if(ok) show=false
        ok
    }
}

@Composable private fun ProductionJobDialog(
    products:List<Product>, printers:List<Printer>, filaments:List<Filament>,
    onDismiss:()->Unit, onSave:(Product,Printer,Filament,Int,Double,Double)->Boolean
) {
    var productId by remember { mutableStateOf(products.first().id) }
    var printerId by remember { mutableStateOf(printers.first().id) }
    var filamentId by remember { mutableStateOf(filaments.first().id) }
    var qty by remember { mutableStateOf("1") }
    var grams by remember { mutableStateOf("180") }
    var hours by remember { mutableStateOf("6") }
    var error by remember { mutableStateOf("") }
    val product=products.first { it.id==productId }
    val printer=printers.first { it.id==printerId }
    val filament=filaments.first { it.id==filamentId }
    fun n(v:String)=v.replace(',','.').toDoubleOrNull()?:0.0
    AlertDialog(onDismissRequest=onDismiss,containerColor=Panel,
        title={Text("Новое производство",color=Color.White)},
        text={Column(Modifier.heightIn(max=570.dp).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("Товар",color=Accent,fontWeight=FontWeight.Bold)
            products.forEach { p -> Row(verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected=productId==p.id,onClick={productId=p.id})
                Text(p.name,color=Color.White,fontSize=12.sp)
            } }
            Divider(color=Muted)
            Text("Принтер",color=Accent,fontWeight=FontWeight.Bold)
            printers.forEach { p -> Row(verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected=printerId==p.id,onClick={printerId=p.id})
                Text("${p.name} ${p.model}",color=Color.White,fontSize=12.sp)
            } }
            Divider(color=Muted)
            Text("Катушка",color=Accent,fontWeight=FontWeight.Bold)
            filaments.forEach { f -> Row(verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected=filamentId==f.id,onClick={filamentId=f.id})
                Text("${f.material} ${f.brand} ${f.color} • остаток ${f.remaining.toInt()} г",color=Color.White,fontSize=11.sp)
            } }
            EditField("Количество изделий",qty,{qty=it})
            EditField("Пластик на одно изделие, г",grams,{grams=it})
            EditField("Время печати одного изделия, ч",hours,{hours=it})
            val total=n(qty)*n(grams)
            Text("Будет списано: ${total.toInt()} г • доступно: ${filament.remaining.toInt()} г",color=Accent,fontSize=12.sp)
            if(error.isNotBlank()) Text(error,color=Danger,fontSize=12.sp)
        }},
        confirmButton={TextButton(onClick={
            val q=n(qty).toInt()
            if(q<=0||n(grams)<=0||n(hours)<=0) error="Укажи положительные значения."
            else if(!onSave(product,printer,filament,q,n(grams),n(hours))) error="Недостаточно пластика или неверные данные."
        }){Text("Запустить и списать",color=Accent)}},
        dismissButton={TextButton(onClick=onDismiss){Text("Отмена",color=Muted)}}
    )
}

@Composable private fun FinanceScreen(
    products:List<Product>, sales:List<SaleRecord>, expenses:List<Expense>,
    onAddSale:(Product,Int,Double,Double,Double,Double,String)->Unit,
    onAddExpense:(String,String,Double,String)->Unit, onDeleteSale:(Long)->Unit, onDeleteExpense:(Long)->Unit,
    db: ProductDb, context: Context
) {
    var dialog by remember { mutableStateOf("") }
    val revenue=sales.sumOf { it.gross }
    val fees=sales.sumOf { it.ozonFee+it.logistics+it.ads }
    val tax=sales.sumOf { it.gross*(if(it.buyerType=="Физлицо") 0.04 else 0.06) }
    val expenseTotal=expenses.sumOf { it.amount }
    val profit=revenue-fees-tax-expenseTotal
    Column(Modifier.fillMaxSize()) {
        Text("Финансовый учет • суммы вводятся по отчетам Ozon и фактическим расходам",color=Muted,fontSize=11.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Metric("Выручка",money(revenue),Modifier.weight(1f)); Metric("Прибыль*",money(profit),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Metric("Ozon и реклама",money(fees),Modifier.weight(1f)); Metric("НПД расчетно",money(tax),Modifier.weight(1f))
        }
        Metric("Прочие расходы",money(expenseTotal),Modifier.fillMaxWidth())
        Text("* Ручной учет — отдельно. Ниже загружаются реальные начисления Ozon; их не складываем автоматически с ручными продажами, чтобы не задвоить.",color=Muted,fontSize=10.sp)
        OzonFinancePanel(db, context)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(onClick={dialog="sale"},enabled=products.isNotEmpty(),modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Bg)){Text("+ Продажа")}
            OutlinedButton(onClick={dialog="expense"},modifier=Modifier.weight(1f)){Text("+ Расход")}
        }
        Text("Продажи",color=Accent,fontWeight=FontWeight.Bold)
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            items(sales,key={it.id}) { x ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp)) {
                    Text("${x.productName} • ${x.quantity} шт.",color=Color.White,fontWeight=FontWeight.Bold)
                    Text("${x.date} • ${x.sku}",color=Muted,fontSize=10.sp)
                    Text("Выручка ${money(x.gross)} • Ozon ${money(x.ozonFee)} • логистика ${money(x.logistics)} • реклама ${money(x.ads)}",color=Muted,fontSize=10.sp)
                    Text("Покупатель: ${x.buyerType}",color=Muted,fontSize=10.sp)
                    TextButton(onClick={onDeleteSale(x.id)}){Text("Удалить запись",color=Danger)}
                } }
            }
            item { Text("Расходы",color=Accent,fontWeight=FontWeight.Bold) }
            items(expenses,key={it.id}) { x ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) { Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(x.title,color=Color.White,fontWeight=FontWeight.Bold);Text("${x.category} • ${x.date}",color=Muted,fontSize=10.sp);if(x.note.isNotBlank()) Text(x.note,color=Muted,fontSize=10.sp) }
                    Column(horizontalAlignment=Alignment.End) { Text(money(x.amount),color=Accent);TextButton(onClick={onDeleteExpense(x.id)}){Text("Удалить",color=Danger)} }
                } }
            }
        }
    }
    if(dialog=="sale") SaleDialog(products,{dialog=""}) { p,q,g,f,l,a,b -> onAddSale(p,q,g,f,l,a,b);dialog="" }
    if(dialog=="expense") ExpenseDialog({dialog=""}) { t,c,a,n -> onAddExpense(t,c,a,n);dialog="" }
}



private fun accrualMoney(value: JSONObject?): Double =
    value?.optString("amount", "0")?.replace(",", ".")?.toDoubleOrNull() ?: 0.0

private fun buildOzonFinanceTotals(rows: List<String>): OzonFinanceTotals {
    data class MutableSku(var revenue: Double = 0.0, var commission: Double = 0.0, var delivery: Double = 0.0, var services: Double = 0.0, var buyerPrice: Double = 0.0, var discountBonus: Double = 0.0, var coinvestment: Double = 0.0)
    val skuMap = linkedMapOf<String, MutableSku>()
    var revenue = 0.0
    var commission = 0.0
    var delivery = 0.0
    var itemServices = 0.0
    var nonItem = 0.0
    var compensation = 0.0
    var buyerPrice = 0.0
    var discountBonus = 0.0
    var coinvestment = 0.0
    var count = 0

    fun sku(key: String): MutableSku = skuMap.getOrPut(key) { MutableSku() }
    fun addFee(typeId: Int, amount: Double, target: MutableSku? = null) {
        if (target != null) target.services += amount
        itemServices += amount
        if (typeId == 10 || typeId == 25) compensation += amount
    }

    rows.forEach { raw ->
        val accrual = try { JSONObject(raw) } catch (_: Exception) { return@forEach }
        count++
        val posting = accrual.optJSONObject("posting")
        val products = posting?.optJSONArray("products") ?: JSONArray()
        for (i in 0 until products.length()) {
            val product = products.optJSONObject(i) ?: continue
            val skuText = product.opt("sku")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: "Без SKU"
            val bucket = sku(skuText)
            val commissionBlock = product.optJSONObject("commission")
            val sale = accrualMoney(commissionBlock?.optJSONObject("seller_price"))
            val fee = accrualMoney(commissionBlock?.optJSONObject("sale_commission"))
            val paidByBuyer = accrualMoney(commissionBlock?.optJSONObject("sale_price"))
            val points = accrualMoney(commissionBlock?.optJSONObject("bonus"))
            val coInvestment = accrualMoney(commissionBlock?.optJSONObject("coinvestment"))
            bucket.revenue += sale
            bucket.commission += fee
            bucket.buyerPrice += paidByBuyer
            bucket.discountBonus += points
            bucket.coinvestment += coInvestment
            revenue += sale
            commission += fee
            buyerPrice += paidByBuyer
            discountBonus += points
            coinvestment += coInvestment

            val deliveryBlock = product.optJSONObject("delivery")
            val deliveryServices = deliveryBlock?.optJSONArray("services") ?: JSONArray()
            if (deliveryServices.length() > 0) {
                for (j in 0 until deliveryServices.length()) {
                    val service = deliveryServices.optJSONObject(j) ?: continue
                    val amount = accrualMoney(service.optJSONObject("accrued"))
                    bucket.delivery += amount
                    delivery += amount
                }
            } else {
                val amount = accrualMoney(deliveryBlock?.optJSONObject("total_accrued"))
                bucket.delivery += amount
                delivery += amount
            }
        }

        val itemGroups = accrual.optJSONObject("item_fees")?.optJSONArray("fees") ?: JSONArray()
        for (i in 0 until itemGroups.length()) {
            val group = itemGroups.optJSONObject(i) ?: continue
            val skuText = group.opt("sku")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: "Без SKU"
            val bucket = sku(skuText)
            val fees = group.optJSONArray("fees") ?: JSONArray()
            for (j in 0 until fees.length()) {
                val fee = fees.optJSONObject(j) ?: continue
                addFee(fee.optInt("type_id", -1), accrualMoney(fee.optJSONObject("accrued")), bucket)
            }
        }

        val nonItemFee = accrual.optJSONObject("non_item_fee")
        if (nonItemFee != null) {
            val amount = accrualMoney(nonItemFee.optJSONObject("accrued"))
            nonItem += amount
            if (nonItemFee.optInt("type_id", -1) == 10 || nonItemFee.optInt("type_id", -1) == 25) compensation += amount
        }

        // Ozon added container_fees to the daily accrual response. Count only explicit accrued amounts.
        val containerFees = accrual.optJSONArray("container_fees") ?: JSONArray()
        for (i in 0 until containerFees.length()) {
            val fee = containerFees.optJSONObject(i) ?: continue
            val amount = accrualMoney(fee.optJSONObject("accrued"))
            nonItem += amount
            if (fee.optInt("type_id", -1) == 10 || fee.optInt("type_id", -1) == 25) compensation += amount
        }
    }

    val baseNet = revenue + commission + delivery + itemServices + nonItem
    val skuRevenueTotal = skuMap.values.sumOf { it.revenue }
    val resultRows = skuMap.map { (key, value) ->
        val allocated = if (skuRevenueTotal > 0.0) nonItem * value.revenue / skuRevenueTotal else 0.0
        OzonFinanceSku(key, value.revenue, value.commission, value.delivery, value.services,
            value.buyerPrice, value.discountBonus, value.coinvestment,
            value.revenue + value.commission + value.delivery + value.services + allocated)
    }.sortedByDescending { it.netBeforeTax }
    return OzonFinanceTotals(revenue, commission, delivery, itemServices, nonItem, compensation,
        buyerPrice, discountBonus, coinvestment, baseNet, count, resultRows)
}

@Composable private fun OzonFinancePanel(db: ProductDb, context: Context) {
    val credentials = remember { OzonSecureStorage.load(context) }
    val cal = remember { java.util.Calendar.getInstance() }
    val endDefault = remember { java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time) }
    val startDefault = remember {
        cal.add(java.util.Calendar.DAY_OF_YEAR, -6)
        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }
    var from by remember { mutableStateOf(startDefault) }
    var to by remember { mutableStateOf(endDefault) }
    var status by remember { mutableStateOf("Выбери период и загрузи начисления из Ozon.") }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val totals = remember(from, to, revision) {
        buildOzonFinanceTotals(db.allOzonAccrualJson(from, to))
    }
    val datesCount = remember(from, to, revision) { db.ozonAccrualDates().count { it >= from && it <= to } }

    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp).heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Фактические начисления Ozon", color = Accent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Загрузка по новому API Ozon: /v1/finance/accrual/by-day. Данные сохраняются на телефоне.", color = Muted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(from, { from = it }, label = { Text("С даты") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(to, { to = it }, label = { Text("По дату") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Button(onClick = {
                val c = credentials
                if (c.first.isBlank() || c.second.isBlank()) {
                    status = "Сначала сохрани Client-Id и API-ключ во вкладке «Ozon API»."
                } else {
                    val valid = try {
                        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
                        val a = fmt.parse(from); val b = fmt.parse(to)
                        a != null && b != null && !b.before(a) &&
                            ((b.time - a.time) / 86400000L) <= 30L
                    } catch (_: Exception) { false }
                    if (!valid) status = "Проверь даты. Формат ГГГГ-ММ-ДД, период — не более 31 дня."
                    else {
                        busy = true
                        status = "Начинаю загрузку…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                    val start = fmt.parse(from)!!
                                    val finish = fmt.parse(to)!!
                                    val cursor = java.util.Calendar.getInstance().apply { time = start }
                                    var days = 0
                                    var records = 0
                                    while (!cursor.time.after(finish)) {
                                        val day = fmt.format(cursor.time)
                                        val rows = OzonApi.fetchFinanceDay(c.first, c.second, day) { msg ->
                                            scope.launch { status = "Загружаю $msg" }
                                        }
                                        db.replaceOzonAccruals(day, rows)
                                        days++
                                        records += rows.size
                                        cursor.add(java.util.Calendar.DAY_OF_YEAR, 1)
                                        if (cursor.time.before(finish) || cursor.time == finish) Thread.sleep(350)
                                    }
                                    "Готово: дней $days, записей начислений $records."
                                } catch (e: Exception) {
                                    "Ошибка синхронизации: ${e.message ?: "неизвестная ошибка"}"
                                }
                            }
                            status = result
                            busy = false
                            revision++
                        }
                    }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg)) {
                Text(if (busy) "Загрузка…" else "Загрузить начисления Ozon")
            }
            Text(status, color = Muted, fontSize = 11.sp)
            Text("Загружено дней в выбранном периоде: $datesCount • начислений: ${totals.rows}", color = Muted, fontSize = 10.sp)
            Divider(color = Muted.copy(alpha = 0.35f))
            Text("Сводка за период", color = Color.White, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Продажи продавца", money(totals.revenue), Modifier.weight(1f))
                Metric("Комиссия", money(totals.commission), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Доставка", money(totals.delivery), Modifier.weight(1f))
                Metric("Услуги по товарам", money(totals.itemServices), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Услуги без SKU", money(totals.nonItemFees), Modifier.weight(1f))
                Metric("Компенсации*", money(totals.compensation), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Цена продажи в API", money(totals.buyerPrice), Modifier.weight(1f))
                Metric("Баллы / бонусы", money(totals.discountBonus), Modifier.weight(1f))
            }
            Metric("Софинансирование Ozon", money(totals.coinvestment), Modifier.fillMaxWidth())
            Text("Итого после начислений Ozon: ${money(totals.netBeforeTax)}", color = if (totals.netBeforeTax >= 0) Accent else Danger, fontWeight = FontWeight.Bold)
            Text("* Компенсации уже входят в итог, отдельная строка справочная. Итог — до НПД и себестоимости производства. Услуги без SKU распределены по товарам только в таблице ниже, в общей сумме учтены один раз.", color = Muted, fontSize = 10.sp)
            if (totals.bySku.isNotEmpty()) {
                Text("По артикулам / SKU Ozon", color = Color.White, fontWeight = FontWeight.Bold)
                totals.bySku.take(30).forEach { row ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("SKU ${row.sku}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(money(row.netBeforeTax), color = if (row.netBeforeTax >= 0) Accent else Danger, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        Text("Начислено ${money(row.revenue)} • комиссия ${money(row.commission)} • доставка ${money(row.delivery)} • услуги ${money(row.itemServices)}", color = Muted, fontSize = 10.sp)
                        Text("Цена продажи ${money(row.buyerPrice)} • баллы ${money(row.discountBonus)} • софинансирование ${money(row.coinvestment)}", color = Muted, fontSize = 10.sp)
                    }
                    Divider(color = Muted.copy(alpha = 0.2f))
                }
            }
        }
    }
}

@Composable private fun ProfitabilityScreen(products:List<Product>, sales:List<SaleRecord>, jobs:List<ProductionJob>) {
    val rows = products.map { p ->
        val productJobs = jobs.filter { it.sku == p.sku || (it.sku.isBlank() && it.productName == p.name) }
        val productSales = sales.filter { it.sku == p.sku }
        val produced = productJobs.sumOf { it.quantity }
        val sold = productSales.sumOf { it.quantity }
        val batchCost = productJobs.sumOf { it.totalCost }
        val estimated = produced == 0
        val unitCost = if (produced > 0) batchCost / produced else p.productionCost
        val revenue = productSales.sumOf { it.gross }
        val ozon = productSales.sumOf { it.ozonFee + it.logistics + it.ads }
        val tax = productSales.sumOf { it.gross * (if (it.buyerType == "Физлицо") 0.04 else 0.06) }
        val cogs = unitCost * sold
        ProductProfit(p,produced,sold,produced-sold,revenue,ozon,tax,unitCost,cogs,revenue-ozon-tax-cogs,estimated)
    }.sortedByDescending { it.netProfit }
    val revenue = rows.sumOf { it.revenue }
    val profit = rows.sumOf { it.netProfit }
    val sold = rows.sumOf { it.sold }
    val produced = rows.sumOf { it.produced }
    Column(Modifier.fillMaxSize()) {
        Text("Прибыльность по артикулам • за всё время",color=Muted,fontSize=11.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Metric("Продано",sold.toString(),Modifier.weight(1f))
            Metric("Произведено",produced.toString(),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Metric("Выручка",money(revenue),Modifier.weight(1f))
            Metric("Прибыль*",money(profit),Modifier.weight(1f))
        }
        Text("Остаток = произведено − продано. Себестоимость партии рассчитывается по сохраненным заданиям производства; если партий нет, используется расчет из карточки товара и помечается как оценка.",color=Muted,fontSize=10.sp)
        Spacer(Modifier.height(8.dp))
        if(rows.isEmpty()) {
            Text("Сначала добавь товары, производственные партии и продажи — здесь появится аналитика.",color=Muted)
        } else LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(rows,key={it.product.id}) { r ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(r.product.name,color=Color.White,fontWeight=FontWeight.Bold)
                        Text("Артикул: ${r.product.sku}",color=Muted,fontSize=11.sp)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Произведено ${r.produced}",color=Muted,fontSize=11.sp)
                            Text("Продано ${r.sold}",color=Muted,fontSize=11.sp)
                            Text("Остаток ${r.stock}",color=if(r.stock<0)Danger else Accent,fontSize=11.sp)
                        }
                        Text("Выручка ${money(r.revenue)} • Удержания Ozon ${money(r.ozonCosts)} • НПД* ${money(r.tax)}",color=Muted,fontSize=10.sp)
                        Text("Себестоимость/шт. ${money(r.averageUnitCost)}${if(r.usesEstimate) " (оценка)" else " (по партиям)"}",color=Muted,fontSize=10.sp)
                        Text("Себестоимость проданного: ${money(r.costOfSales)}",color=Muted,fontSize=10.sp)
                        Text("Прибыль после удержаний и производства: ${money(r.netProfit)}",color=if(r.netProfit>=0)Accent else Danger,fontWeight=FontWeight.Bold,fontSize=13.sp)
                    }
                }
            }
        }
        Text("* Не включены общие расходы бизнеса из журнала расходов. НПД расчетный; сверяй налог с «Мой налог». Остаток может стать отрицательным, если продажи внесены раньше партий или часть выпуска не занесена.",color=Muted,fontSize=10.sp)
    }
}

@Composable private fun SaleDialog(products:List<Product>,dismiss:()->Unit,save:(Product,Int,Double,Double,Double,Double,String)->Unit) {
    var productId by remember { mutableStateOf(products.first().id) };var qty by remember { mutableStateOf("1") }
    var gross by remember { mutableStateOf("") };var fee by remember { mutableStateOf("0") };var logistics by remember { mutableStateOf("0") };var ads by remember { mutableStateOf("0") };var buyer by remember { mutableStateOf("Физлицо") }
    fun n(s:String)=s.replace(',','.').toDoubleOrNull()?:0.0
    AlertDialog(onDismissRequest=dismiss,containerColor=Panel,title={Text("Добавить продажу",color=Color.White)},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        products.forEach { p -> Row(verticalAlignment=Alignment.CenterVertically){RadioButton(productId==p.id,{productId=p.id});Text("${p.name} (${p.sku})",color=Color.White,fontSize=12.sp)} }
        EditField("Количество",qty,{qty=it});EditField("Выручка по продаже, ₽",gross,{gross=it});EditField("Комиссия Ozon, ₽",fee,{fee=it});EditField("Логистика и услуги Ozon, ₽",logistics,{logistics=it});EditField("Реклама, ₽",ads,{ads=it})
        Text("Тип покупателя (для расчетного НПД)",color=Accent,fontSize=12.sp)
        Row(verticalAlignment=Alignment.CenterVertically){RadioButton(buyer=="Физлицо",{buyer="Физлицо"});Text("Физлицо",color=Color.White);RadioButton(buyer=="Юрлицо/ИП",{buyer="Юрлицо/ИП"});Text("Юрлицо/ИП",color=Color.White)}
        Text("НПД ориентировочно: ${money(n(gross)*(if(buyer=="Физлицо")0.04 else 0.06))}",color=Accent,fontSize=12.sp)
    }},confirmButton={TextButton(onClick={val p=products.first{it.id==productId};if(n(qty)>0&&n(gross)>0)save(p,n(qty).toInt(),n(gross),n(fee),n(logistics),n(ads),buyer)}){Text("Сохранить",color=Accent)}},dismissButton={TextButton(onClick=dismiss){Text("Отмена",color=Muted)}})
}

@Composable private fun ExpenseDialog(dismiss:()->Unit,save:(String,String,Double,String)->Unit) {
    var title by remember { mutableStateOf("") };var category by remember { mutableStateOf("Оборудование") };var amount by remember { mutableStateOf("") };var note by remember { mutableStateOf("") }
    val categories=listOf("Оборудование","Ремонт","Аренда","Электричество","Упаковка","Доставка","Прочее")
    fun n(s:String)=s.replace(',','.').toDoubleOrNull()?:0.0
    AlertDialog(onDismissRequest=dismiss,containerColor=Panel,title={Text("Новый расход",color=Color.White)},text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        EditField("Название расхода",title,{title=it},false)
        categories.forEach { c -> Row(verticalAlignment=Alignment.CenterVertically){RadioButton(category==c,{category=c});Text(c,color=Color.White,fontSize=12.sp)} }
        EditField("Сумма, ₽",amount,{amount=it});EditField("Комментарий",note,{note=it},false)
    }},confirmButton={TextButton(onClick={if(title.isNotBlank()&&n(amount)>0)save(title,category,n(amount),note)}){Text("Сохранить",color=Accent)}},dismissButton={TextButton(onClick=dismiss){Text("Отмена",color=Muted)}})
}
private fun today():String = java.text.SimpleDateFormat("dd.MM.yyyy",java.util.Locale("ru")).format(java.util.Date())

@Composable private fun Metric(label:String,value:String,modifier:Modifier=Modifier) {
    Card(modifier,colors=CardDefaults.cardColors(containerColor=Panel)) { Column(Modifier.padding(10.dp)) { Text(label,color=Muted,fontSize=10.sp);Text(value,color=Color.White,fontWeight=FontWeight.Bold,fontSize=18.sp) } }
}
@Composable private fun ProductEditor(initial:Product?, printers:List<Printer>, db:ProductDb, done:()->Unit) {
    var name by remember { mutableStateOf(initial?.name?:"") }; var sku by remember { mutableStateOf(initial?.sku?:"") }
    var grams by remember { mutableStateOf((initial?.grams?:180.0).toString()) }; var spool by remember { mutableStateOf((initial?.spoolPrice?:1800.0).toString()) }
    var elec by remember { mutableStateOf((initial?.electricity?:15.0).toString()) }; var hours by remember { mutableStateOf((initial?.printHours?:6.0).toString()) }
    var rate by remember { mutableStateOf((initial?.printerHour?:35.0).toString()) }; var pack by remember { mutableStateOf((initial?.packaging?:30.0).toString()) }
    var labor by remember { mutableStateOf((initial?.labor?:50.0).toString()) }; var extra by remember { mutableStateOf((initial?.extra?:0.0).toString()) }; var price by remember { mutableStateOf((initial?.salePrice?:1490.0).toString()) }
    var sellerDiscount by remember { mutableStateOf((initial?.sellerDiscount?:0.0).toString()) }
    var commission by remember { mutableStateOf((initial?.commissionPercent?:15.0).toString()) }
    var logistics by remember { mutableStateOf((initial?.logisticsCost?:100.0).toString()) }
    var otherOzon by remember { mutableStateOf((initial?.otherOzonCosts?:0.0).toString()) }
    var ozonDiscount by remember { mutableStateOf((initial?.ozonFundedDiscount?:0.0).toString()) }
    var taxPercent by remember { mutableStateOf((initial?.taxPercent?:4.0).toString()) }
    val selected=remember { mutableStateListOf<Long>().apply { if(initial!=null) addAll(db.printersForProduct(initial.id)) } }
    fun n(s:String)=s.replace(',','.').toDoubleOrNull()?:0.0
    val cost=n(grams)/1000*n(spool)+n(elec)+n(hours)*n(rate)+n(pack)+n(labor)+n(extra)
    val sellerNet=(n(price)-n(sellerDiscount)).coerceAtLeast(0.0)
    val forecast=sellerNet - sellerNet*n(commission)/100.0 - n(logistics) - n(otherOzon) - cost - sellerNet*n(taxPercent)/100.0
    AlertDialog(onDismissRequest=done,containerColor=Panel,title={Text(if(initial==null)"Новый товар" else "Карточка товара",color=Color.White)},
        text={ Column(Modifier.heightIn(max=560.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            EditField("Название",name,{name=it},false);EditField("Артикул",sku,{sku=it},false)
            EditField("Расход пластика, г",grams,{grams=it});EditField("Цена катушки 1 кг, ₽",spool,{spool=it})
            EditField("Электричество, ₽",elec,{elec=it});EditField("Время печати, ч",hours,{hours=it});EditField("Амортизация за час, ₽",rate,{rate=it})
            EditField("Упаковка, ₽",pack,{pack=it});EditField("Работа, ₽",labor,{labor=it});EditField("Доп. расходы, ₽",extra,{extra=it});EditField("Цена продажи до скидки продавца, ₽",price,{price=it})
            Divider(color=Muted); Text("Расходы Ozon — прогноз",color=Accent,fontWeight=FontWeight.Bold)
            EditField("Скидка за счёт продавца, ₽",sellerDiscount,{sellerDiscount=it})
            EditField("Комиссия Ozon, %",commission,{commission=it})
            EditField("Логистика и доставка, ₽",logistics,{logistics=it})
            EditField("Прочие удержания Ozon, ₽",otherOzon,{otherOzon=it})
            EditField("Скидка за счёт Ozon (для справки), ₽",ozonDiscount,{ozonDiscount=it})
            EditField("НПД, % (4 — физлицо; 6 — юрлицо/ИП)",taxPercent,{taxPercent=it})
            Text("Скидка Ozon не вычитается из прибыли автоматически: её финансирование нужно сверять с начислениями.",color=Muted,fontSize=10.sp)
            Divider(color=Muted)
            Text("Себестоимость производства: ${money(cost)}",color=Muted,fontWeight=FontWeight.Bold)
            Text("Прогноз чистой прибыли: ${money(forecast)}",color=if(forecast>=0)Accent else Danger,fontWeight=FontWeight.Bold,fontSize=16.sp)
            Text("Это расчёт по введённым тарифам, не фактическое начисление Ozon. Скидка за счёт Ozon показана отдельно и не вычитается повторно.",color=Muted,fontSize=10.sp)
            Text("В расчёте заложен НПД 4% как ориентир для продажи физлицу. Фактический налог зависит от покупателя и отражается отдельно.",color=Muted,fontSize=10.sp)
            if(printers.isNotEmpty()) {
                Divider(color=Muted);Text("На каких принтерах можно печатать этот товар",color=Accent,fontWeight=FontWeight.Bold)
                printers.forEach { p -> Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=selected.contains(p.id),onCheckedChange={ checked -> if(checked) selected.add(p.id) else selected.remove(p.id) })
                    Text("${p.name} ${p.model}",color=Color.White,fontSize=12.sp)
                } }
            } else Text("Сначала добавь принтеры во вкладке «Принтеры».",color=Muted,fontSize=11.sp)
        } },
        confirmButton={TextButton(onClick={if(name.isNotBlank()&&sku.isNotBlank()){
            val saved=Product(initial?.id?:0,name,sku,n(grams),n(spool),n(elec),n(hours),n(rate),n(pack),n(labor),n(extra),n(price),n(sellerDiscount),n(commission),n(logistics),n(otherOzon),n(ozonDiscount),n(taxPercent))
            db.saveProduct(saved)
            val id=if(saved.id==0L) db.allProducts().firstOrNull { it.sku==sku }?.id?:0L else saved.id
            selected.forEach { db.assignPrinter(id,it) }
            done()
        }}) { Text("Сохранить",color=Accent) } },
        dismissButton={TextButton(onClick=done){Text("Отмена",color=Muted)}}
    )
}
@Composable private fun PrinterEditor(initial:Printer?,db:ProductDb,done:()->Unit) {
    var name by remember { mutableStateOf(initial?.name?:"") };var model by remember { mutableStateOf(initial?.model?:"") }
    var purchase by remember { mutableStateOf((initial?.purchasePrice?:0.0).toString()) };var service by remember { mutableStateOf((initial?.serviceCost?:0.0).toString()) };var hours by remember { mutableStateOf((initial?.hours?:0.0).toString()) }
    fun n(s:String)=s.replace(',','.').toDoubleOrNull()?:0.0
    AlertDialog(onDismissRequest=done,containerColor=Panel,title={Text(if(initial==null)"Новый принтер" else "Изменить принтер",color=Color.White)},
        text={Column(verticalArrangement=Arrangement.spacedBy(7.dp)){EditField("Название / инвентарный номер",name,{name=it},false);EditField("Производитель и модель",model,{model=it},false);EditField("Стоимость покупки, ₽",purchase,{purchase=it});EditField("Расходы на обслуживание, ₽",service,{service=it});EditField("Наработка, часов",hours,{hours=it})}},
        confirmButton={TextButton(onClick={if(name.isNotBlank()) { db.savePrinter(Printer(initial?.id?:0,name,model,n(purchase),n(service),n(hours)));done() }}){Text("Сохранить",color=Accent)}},
        dismissButton={TextButton(onClick=done){Text("Отмена",color=Muted)}}
    )
}
@Composable private fun FilamentEditor(initial:Filament?, db:ProductDb, done:()->Unit) {
    var material by remember { mutableStateOf(initial?.material?:"PETG") };var brand by remember { mutableStateOf(initial?.brand?:"") };var color by remember { mutableStateOf(initial?.color?:"") }
    var weight by remember { mutableStateOf((initial?.spoolWeight?:1000.0).toString()) };var price by remember { mutableStateOf((initial?.price?:1800.0).toString()) };var remaining by remember { mutableStateOf((initial?.remaining?:1000.0).toString()) }
    fun n(s:String)=s.replace(',','.').toDoubleOrNull()?:0.0
    AlertDialog(onDismissRequest=done,containerColor=Panel,title={Text(if(initial==null)"Новая катушка" else "Изменить катушку",color=Color.White)},
        text={Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(selected=material=="PETG",onClick={material="PETG"},label={Text("PETG")});FilterChip(selected=material=="PLA",onClick={material="PLA"},label={Text("PLA")})}
            EditField("Производитель",brand,{brand=it},false);EditField("Цвет",color,{color=it},false);EditField("Вес новой катушки, г",weight,{weight=it});EditField("Цена катушки, ₽",price,{price=it});EditField("Текущий остаток, г",remaining,{remaining=it})
        }},
        confirmButton={TextButton(onClick={if(brand.isNotBlank()) { db.saveFilament(Filament(initial?.id?:0,material,brand,color,n(weight),n(price),n(remaining)));done() }}){Text("Сохранить",color=Accent)}},
        dismissButton={TextButton(onClick=done){Text("Отмена",color=Muted)}}
    )
}
@Composable private fun EditField(label:String,value:String,onValue:(String)->Unit,numeric:Boolean=true) {
    OutlinedTextField(value,onValue,label={Text(label)},modifier=Modifier.fillMaxWidth(),singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=if(numeric)KeyboardType.Decimal else KeyboardType.Text))
}
private fun money(v:Double)=String.format(Locale("ru","RU"),"%.2f ₽",v)
