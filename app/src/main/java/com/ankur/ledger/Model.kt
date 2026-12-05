package com.ankur.ledger

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.NumberFormat
import java.util.Locale

data class Tx(
    var id: Long = 0,
    var type: String = "exp",          // "exp" or "inc"
    var amt: Double = 0.0,
    var cur: String = "AED",           // "AED" or "INR"
    var cat: String = "Other",
    var date: String = "",             // yyyy-MM-dd
    var note: String = "",
    var acc: String = "",
    var src: String = "manual",        // "manual" or "sms"
    var hash: String? = null,
    var ts: Long = System.currentTimeMillis(),
    var raw: String = ""
)

object Cats {
    val ALL = listOf(
        "Groceries", "Food & dining", "Transport", "Fuel", "Bills & utilities", "Rent & housing",
        "Shopping", "Health", "Travel", "Entertainment", "Education", "Transfers & remittance",
        "Investments", "Cash", "Salary", "Other"
    )
    private val RULES = listOf(
        "carrefour|lulu|spinneys|choithrams|union coop|waitrose|bigbasket|blinkit|zepto|dmart|grofers|kibsons|instashop|viva" to "Groceries",
        "talabat|deliveroo|zomato|swiggy|noon food|careem food|restaurant|cafe|starbucks|mcdonald|kfc|domino|pizza|costa|tim hortons|eatigo" to "Food & dining",
        "careem|uber|\\brta\\b|\\bnol\\b|salik|metro|\\bola\\b|rapido|irctc|parkin|parking|fastag" to "Transport",
        "enoc|adnoc|eppco|emarat|petrol|fuel|indian oil|hpcl|bpcl" to "Fuel",
        "dewa|sewa|addc|etisalat|\\bdu\\b|\\be&|airtel|jio|vodafone|bsnl|electricity|water|empower|broadband|recharge|tabreed" to "Bills & utilities",
        "\\brent\\b|ejari|maintenance|society" to "Rent & housing",
        "amazon|\\bnoon\\b|flipkart|myntra|ajio|ikea|\\bmall\\b|centrepoint|max fashion|shein|namshi|sharaf dg|croma|apple\\.com" to "Shopping",
        "pharma|aster|medcare|hospital|clinic|apollo|life pharmacy|boots|1mg|netmeds|nmc" to "Health",
        "emirates airline|flydubai|air india|indigo|air ?arabia|booking\\.com|agoda|makemytrip|hotel|airbnb|cleartrip" to "Travel",
        "netflix|spotify|\\bvox\\b|reel cinema|cinema|bookmyshow|\\bosn\\b|shahid|prime video|hotstar|youtube" to "Entertainment",
        "school|tuition|udemy|coursera|university|college|fees" to "Education",
        "remit|al ansari|exchange house|lulu exchange|\\bwise\\b|western union|transfer|\\bimps\\b|\\bneft\\b|\\brtgs\\b|\\bupi\\b" to "Transfers & remittance",
        "zerodha|groww|\\bsip\\b|mutual fund|\\bnps\\b|\\bppf\\b|\\blic\\b|insurance" to "Investments",
        "\\batm\\b|cash withdraw" to "Cash",
        "salary|payroll|\\bwps\\b" to "Salary"
    ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }

    fun guess(text: String): String = RULES.firstOrNull { it.first.containsMatchIn(text) }?.second ?: "Other"
}

object Money {
    private val inr = NumberFormat.getNumberInstance(Locale("en", "IN"))
    private val aed = NumberFormat.getNumberInstance(Locale.US)

    fun conv(a: Double, from: String, to: String, rate: Double): Double =
        if (from == to) a else if (from == "AED") a * rate else a / rate

    fun fmt(a: Double, cur: String): String {
        val abs = Math.abs(a)
        val f = if (cur == "INR") inr else aed
        val frac = if (abs % 1.0 > 0.004 && abs < 100000) 2 else 0
        f.minimumFractionDigits = frac
        f.maximumFractionDigits = frac
        return (if (cur == "INR") "₹" else "AED ") + f.format(abs)
    }

    fun other(c: String) = if (c == "AED") "INR" else "AED"
}

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "ledger.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT, amt REAL, cur TEXT, cat TEXT, " +
                "date TEXT, note TEXT, acc TEXT, src TEXT, hash TEXT UNIQUE, ts INTEGER, raw TEXT)"
        )
        db.execSQL("CREATE INDEX tx_date ON tx(date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    private fun values(t: Tx) = ContentValues().apply {
        put("type", t.type); put("amt", t.amt); put("cur", t.cur); put("cat", t.cat)
        put("date", t.date); put("note", t.note); put("acc", t.acc); put("src", t.src)
        put("hash", t.hash); put("ts", t.ts); put("raw", t.raw)
    }

    /** Returns the new id, or -1 if a transaction with the same SMS hash already exists. */
    fun insert(t: Tx): Long =
        writableDatabase.insertWithOnConflict("tx", null, values(t), SQLiteDatabase.CONFLICT_IGNORE)

    fun update(t: Tx) {
        writableDatabase.update("tx", values(t), "id=?", arrayOf(t.id.toString()))
    }

    fun delete(id: Long) {
        writableDatabase.delete("tx", "id=?", arrayOf(id.toString()))
    }

    fun get(id: Long): Tx? =
        readableDatabase.query("tx", null, "id=?", arrayOf(id.toString()), null, null, null).use {
            if (it.moveToFirst()) read(it) else null
        }

    fun month(prefix: String): List<Tx> = list("date LIKE ?", arrayOf("$prefix%"))

    fun all(): List<Tx> = list(null, null)

    private fun list(where: String?, args: Array<String>?): List<Tx> {
        val out = ArrayList<Tx>()
        readableDatabase.query("tx", null, where, args, null, null, "date DESC, ts DESC").use {
            while (it.moveToNext()) out.add(read(it))
        }
        return out
    }

    private fun read(c: Cursor) = Tx(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        type = c.getString(c.getColumnIndexOrThrow("type")) ?: "exp",
        amt = c.getDouble(c.getColumnIndexOrThrow("amt")),
        cur = c.getString(c.getColumnIndexOrThrow("cur")) ?: "AED",
        cat = c.getString(c.getColumnIndexOrThrow("cat")) ?: "Other",
        date = c.getString(c.getColumnIndexOrThrow("date")) ?: "",
        note = c.getString(c.getColumnIndexOrThrow("note")) ?: "",
        acc = c.getString(c.getColumnIndexOrThrow("acc")) ?: "",
        src = c.getString(c.getColumnIndexOrThrow("src")) ?: "manual",
        hash = c.getString(c.getColumnIndexOrThrow("hash")),
        ts = c.getLong(c.getColumnIndexOrThrow("ts")),
        raw = c.getString(c.getColumnIndexOrThrow("raw")) ?: ""
    )

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(ctx.applicationContext).also { inst = it }
        }
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("ledger", Context.MODE_PRIVATE)
    var rate: Double
        get() = p.getString("rate", "26.0")!!.toDoubleOrNull() ?: 26.0
        set(v) = p.edit().putString("rate", v.toString()).apply()
    var budget: Double
        get() = p.getString("budget", "0")!!.toDoubleOrNull() ?: 0.0
        set(v) = p.edit().putString("budget", v.toString()).apply()
    var cur: String
        get() = p.getString("cur", "AED")!!
        set(v) = p.edit().putString("cur", v).apply()
    var autoRate: Boolean
        get() = p.getBoolean("autoRate", true)
        set(v) = p.edit().putBoolean("autoRate", v).apply()
    var rateFetchedAt: Long
        get() = p.getLong("rateAt", 0)
        set(v) = p.edit().putLong("rateAt", v).apply()
    var notify: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()
    var scanned: Boolean
        get() = p.getBoolean("scanned", false)
        set(v) = p.edit().putBoolean("scanned", v).apply()
}
