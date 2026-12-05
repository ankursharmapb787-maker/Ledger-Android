package com.ankur.ledger

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

class MainActivity : Activity() {

    companion object {
        const val EXTRA_EDIT = "edit_id"
        private const val REQ_PERMS = 7
        val BLUE = 0xFF1D2BD8.toInt()
        val INK = 0xFF14110F.toInt()
        val MUTE = 0xFF5F5C66.toInt()
        val LINE = 0xFFE6E4EE.toInt()
        val SOFT = 0xFFF3F3FB.toInt()
        val GREEN = 0xFF11734B.toInt()
        val RED = 0xFFB4232F.toInt()
        private val MN = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }

    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private var year = 0
    private var month = 0 // 1..12
    private var query = ""
    private var curFilter = ""
    private var monthTx: List<Tx> = emptyList()
    private var shown: List<Tx> = emptyList()

    private lateinit var list: ListView
    private lateinit var adapter: TxAdapter
    private lateinit var monBtn: Button
    private lateinit var aedBtn: Button
    private lateinit var inrBtn: Button
    private lateinit var spentTv: TextView
    private lateinit var altTv: TextView
    private lateinit var incTv: TextView
    private lateinit var netTv: TextView
    private lateinit var leftTv: TextView
    private lateinit var meter: ProgressBar
    private lateinit var meterTv: TextView
    private lateinit var chart: DayChart
    private lateinit var catBox: LinearLayout
    private lateinit var permBox: LinearLayout
    private lateinit var emptyTv: TextView

    private val changed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun tv(text: String = "", sp: Float = 16f, color: Int = INK, bold: Boolean = false, serif: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = sp; setTextColor(color)
            typeface = Typeface.create(if (serif) Typeface.SERIF else Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun btn(text: String, onCover: Boolean = false, primary: Boolean = false, click: () -> Unit) =
        Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 15f; minHeight = dp(44); minimumHeight = dp(44)
            stateListAnimator = null
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { click() }
            styleBtn(this, onCover, primary, false)
        }

    private fun styleBtn(b: Button, onCover: Boolean, primary: Boolean, on: Boolean) {
        val bg = GradientDrawable().apply { cornerRadius = dp(10).toFloat() }
        when {
            onCover && on -> { bg.setColor(Color.WHITE); b.setTextColor(BLUE) }
            onCover -> { bg.setColor(0x26FFFFFF); bg.setStroke(dp(1), 0x40FFFFFF); b.setTextColor(Color.WHITE) }
            primary || on -> { bg.setColor(BLUE); b.setTextColor(Color.WHITE) }
            else -> { bg.setColor(Color.WHITE); bg.setStroke(dp(1), LINE); b.setTextColor(INK) }
        }
        b.background = bg
    }

    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f,
                   top: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); marginEnd = dp(end) }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db.get(this)
        prefs = Prefs(this)
        val now = Calendar.getInstance()
        year = now.get(Calendar.YEAR); month = now.get(Calendar.MONTH) + 1

        list = ListView(this).apply {
            divider = null; setBackgroundColor(Color.WHITE)
            addHeaderView(buildHeader(), null, false)
            addFooterView(tv("", 8f).apply { setPadding(0, dp(80), 0, 0) }, null, false)
        }
        adapter = TxAdapter()
        list.adapter = adapter
        list.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            val i = pos - list.headerViewsCount
            if (i in shown.indices) openEditor(shown[i])
        }
        setContentView(list)

        refresh()
        handleIntent(intent)
        if (!hasSms()) askPerms() else if (!prefs.scanned) scanInbox(90)
        maybeUpdateRate(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val id = i?.getLongExtra(EXTRA_EDIT, -1L) ?: -1L
        if (id > 0) {
            i?.removeExtra(EXTRA_EDIT)
            db.get(id)?.let { t ->
                year = t.date.take(4).toIntOrNull() ?: year
                month = t.date.drop(5).take(2).toIntOrNull() ?: month
                refresh(); openEditor(t)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val f = IntentFilter(SmsReceiver.ACTION_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changed, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(changed, f)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(changed) } catch (_: Exception) { }
    }

    // ---------------- header (dashboard) ----------------

    private fun buildHeader(): View {
        val root = col()

        // Blue cover band
        val cover = col().apply { setBackgroundColor(BLUE); setPadding(dp(18), dp(18), dp(18), dp(20)) }
        val top = row()
        top.addView(tv("Ledger", 22f, Color.WHITE, bold = true, serif = true), lp(0, weight = 1f))
        top.addView(btn("Settings", onCover = true) { openSettings() })
        cover.addView(top)

        val ctrl = row()
        ctrl.addView(btn("‹", onCover = true) { shift(-1) }, lp(dp(48), end = 6))
        monBtn = btn("", onCover = true) { val c = Calendar.getInstance(); year = c.get(Calendar.YEAR); month = c.get(Calendar.MONTH) + 1; refresh() }
        ctrl.addView(monBtn, lp(0, weight = 1f, end = 6))
        ctrl.addView(btn("›", onCover = true) { shift(1) }, lp(dp(48), end = 12))
        aedBtn = btn("AED", onCover = true) { prefs.cur = "AED"; refresh() }
        inrBtn = btn("INR", onCover = true) { prefs.cur = "INR"; refresh() }
        ctrl.addView(aedBtn, lp(ViewGroup.LayoutParams.WRAP_CONTENT, end = 6))
        ctrl.addView(inrBtn, lp(ViewGroup.LayoutParams.WRAP_CONTENT))
        cover.addView(ctrl, lp(top = 12))

        cover.addView(tv("Spent this month", 14f, 0xCCFFFFFF.toInt()), lp(top = 18))
        spentTv = tv("–", 44f, Color.WHITE, bold = true, serif = true)
        cover.addView(spentTv)
        altTv = tv("", 16f, 0xD9FFFFFF.toInt(), serif = true)
        cover.addView(altTv)

        val stats = row()
        fun stat(label: String): TextView {
            val c = col()
            c.addView(tv(label, 13f, 0xCCFFFFFF.toInt()))
            val v = tv("–", 17f, Color.WHITE, bold = true, serif = true)
            c.addView(v); stats.addView(c, lp(0, weight = 1f)); return v
        }
        incTv = stat("Income"); netTv = stat("Net"); leftTv = stat("Budget left")
        cover.addView(stats, lp(top = 14))

        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x55FFFFFF)
        }
        cover.addView(meter, lp(h = dp(10), top = 14))
        meterTv = tv("", 12f, 0xBFFFFFFF.toInt())
        cover.addView(meterTv)

        cover.addView(tv("Daily spend", 12f, 0xBFFFFFFF.toInt()), lp(top = 14))
        chart = DayChart(this)
        cover.addView(chart, lp(h = dp(120), top = 4))
        root.addView(cover)

        // Actions
        val body = col().apply { setPadding(dp(16), dp(16), dp(16), 0) }
        val acts = row()
        acts.addView(btn("+ Add expense or income", primary = true) { openEditor(null) }, lp(0, weight = 1f, end = 8))
        acts.addView(btn("Scan SMS") { if (hasSms()) scanInbox(90) else askPerms() })
        body.addView(acts)

        permBox = col().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(SOFT); cornerRadius = dp(12).toFloat() }
            addView(tv("Turn on SMS access so bank messages are recorded automatically.", 15f))
            addView(btn("Allow SMS access", primary = true) { askPerms() }, lp(ViewGroup.LayoutParams.WRAP_CONTENT, top = 8))
        }
        body.addView(permBox, lp(top = 12))

        body.addView(tv("Where it went", 20f, bold = true, serif = true), lp(top = 22))
        catBox = col()
        body.addView(catBox, lp(top = 8))

        body.addView(tv("Transactions", 20f, bold = true, serif = true), lp(top = 22))
        val search = EditText(this).apply {
            hint = "Search merchant, category, card"; textSize = 16f; isSingleLine = true
            background = GradientDrawable().apply { setColor(Color.WHITE); setStroke(dp(1), LINE); cornerRadius = dp(10).toFloat() }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim()?.lowercase() ?: ""; applyFilter() }
            })
        }
        body.addView(search, lp(top = 8))
        val filt = row()
        val fBtns = ArrayList<Button>()
        for ((label, v) in listOf("All" to "", "AED" to "AED", "INR" to "INR")) {
            val b = btn(label) { curFilter = v; fBtns.forEachIndexed { i, x -> styleBtn(x, false, false, listOf("", "AED", "INR")[i] == v) }; applyFilter() }
            fBtns.add(b); filt.addView(b, lp(0, weight = 1f, end = 6))
        }
        styleBtn(fBtns[0], false, false, true)
        body.addView(filt, lp(top = 8))
        emptyTv = tv("", 15f, MUTE).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(8)) }
        body.addView(emptyTv)
        root.addView(body)
        return root
    }

    // ---------------- data + render ----------------

    private val monthKey get() = "%04d-%02d".format(year, month)

    private fun shift(n: Int) {
        month += n
        if (month < 1) { month = 12; year-- }
        if (month > 12) { month = 1; year++ }
        refresh()
    }

    private fun refresh() {
        if (!::list.isInitialized) return
        val c = prefs.cur
        val rate = prefs.rate
        monthTx = db.month(monthKey)
        monBtn.text = "${MN[month - 1]} $year"
        styleBtn(aedBtn, true, false, c == "AED"); styleBtn(inrBtn, true, false, c == "INR")
        permBox.visibility = if (hasSms()) View.GONE else View.VISIBLE

        var spent = 0.0; var inc = 0.0
        val byCat = LinkedHashMap<String, Double>()
        val days = Calendar.getInstance().apply { set(year, month - 1, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
        val byDay = DoubleArray(days)
        for (t in monthTx) {
            val v = Money.conv(t.amt, t.cur, c, rate)
            if (t.type == "inc") inc += v else {
                spent += v
                byCat[t.cat] = (byCat[t.cat] ?: 0.0) + v
                val d = t.date.takeLast(2).toIntOrNull() ?: 0
                if (d in 1..days) byDay[d - 1] += v
            }
        }
        val o = Money.other(c)
        spentTv.text = Money.fmt(spent, c)
        altTv.text = "≈ ${Money.fmt(Money.conv(spent, c, o, rate), o)}   ·   1 AED = ${"%.2f".format(rate)} INR"
        incTv.text = Money.fmt(inc, c)
        netTv.text = (if (inc - spent < 0) "−" else "") + Money.fmt(inc - spent, c)
        val budget = Money.conv(prefs.budget, "AED", c, rate)
        if (budget > 0) {
            val p = spent / budget
            leftTv.text = (if (budget - spent < 0) "−" else "") + Money.fmt(budget - spent, c)
            meter.progress = (minOf(1.0, p) * 1000).toInt()
            meter.progressTintList = android.content.res.ColorStateList.valueOf(if (p > 1) 0xFFFF9AA2.toInt() else Color.WHITE)
            meterTv.text = "${(p * 100).toInt()}% of ${Money.fmt(budget, c)} budget used"
        } else {
            leftTv.text = "Not set"; meter.progress = 0; meterTv.text = "Set a monthly budget in Settings"
        }
        chart.set(byDay, c)

        catBox.removeAllViews()
        val cats = byCat.entries.sortedByDescending { it.value }
        if (cats.isEmpty()) catBox.addView(tv("No spending recorded for this month yet.", 15f, MUTE))
        val mx = cats.firstOrNull()?.value ?: 1.0
        for ((name, v) in cats) {
            val r = row()
            r.addView(tv(name, 14f).apply { maxLines = 1 }, lp(dp(118), end = 8))
            r.addView(Bar(this, (v / mx).toFloat()), lp(0, dp(12), 1f, end = 8))
            r.addView(tv("${Money.fmt(v, c)}  ${(v / spent * 100).toInt()}%", 14f).apply { gravity = Gravity.END })
            catBox.addView(r, lp(top = 6))
        }
        applyFilter()
    }

    private fun applyFilter() {
        shown = monthTx.filter { t ->
            (curFilter.isEmpty() || t.cur == curFilter) &&
                (query.isEmpty() || "${t.note} ${t.cat} ${t.acc}".lowercase().contains(query))
        }
        emptyTv.text = when {
            shown.isNotEmpty() -> ""
            monthTx.isNotEmpty() -> "Nothing matches your search."
            else -> "No transactions this month. They appear here as soon as a bank SMS arrives."
        }
        emptyTv.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    inner class TxAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = shown[p].id
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val t = shown[p]
            val rate = prefs.rate
            val o = Money.other(t.cur)
            val r = col().apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
            val l1 = row()
            l1.addView(tv(t.note.ifEmpty { t.cat }, 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, weight = 1f, end = 8))
            val inc = t.type == "inc"
            l1.addView(tv((if (inc) "+" else "−") + Money.fmt(t.amt, t.cur), 17f, if (inc) GREEN else INK, bold = true, serif = true))
            r.addView(l1)
            val l2 = row()
            val d = t.date.takeLast(2) + " " + (t.date.drop(5).take(2).toIntOrNull()?.let { MN[it - 1] } ?: "")
            val meta = listOf(d, t.cat, t.acc, if (t.src == "sms") "SMS" else "").filter { it.isNotBlank() }.joinToString(" · ")
            l2.addView(tv(meta, 13f, MUTE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, weight = 1f, end = 8))
            l2.addView(tv("≈ " + Money.fmt(Money.conv(t.amt, t.cur, o, rate), o), 13f, MUTE))
            r.addView(l2)
            val line = View(this@MainActivity).apply { setBackgroundColor(LINE) }
            val wrap = col(); wrap.addView(r); wrap.addView(line, lp(h = dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
            return wrap
        }
    }

    // ---------------- editor ----------------

    private fun openEditor(existing: Tx?) {
        val t = existing?.copy() ?: Tx(cur = prefs.cur, date = SmsParser.dateOf(System.currentTimeMillis()), cat = "Groceries")
        val box = col().apply { setPadding(dp(20), dp(8), dp(20), 0) }

        val typeG = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rExp = RadioButton(this).apply { text = "Expense"; id = View.generateViewId() }
        val rInc = RadioButton(this).apply { text = "Income"; id = View.generateViewId() }
        typeG.addView(rExp); typeG.addView(rInc)
        typeG.check(if (t.type == "inc") rInc.id else rExp.id)
        box.addView(typeG)

        val amt = EditText(this).apply {
            hint = "Amount"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            if (t.amt > 0) setText(if (t.amt % 1.0 == 0.0) t.amt.toLong().toString() else t.amt.toString())
        }
        val curG = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val cA = RadioButton(this).apply { text = "AED"; id = View.generateViewId() }
        val cI = RadioButton(this).apply { text = "INR"; id = View.generateViewId() }
        curG.addView(cA); curG.addView(cI); curG.check(if (t.cur == "INR") cI.id else cA.id)
        val ar = row(); ar.addView(amt, lp(0, weight = 1f, end = 8)); ar.addView(curG)
        box.addView(ar)

        val cat = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Cats.ALL)
            setSelection(maxOf(0, Cats.ALL.indexOf(t.cat)))
        }
        box.addView(tv("Category", 13f, MUTE), lp(top = 8)); box.addView(cat)

        var date = t.date
        val dateBtn = btn(date) {}
        dateBtn.setOnClickListener {
            val y = date.take(4).toInt(); val m = date.drop(5).take(2).toInt() - 1; val d = date.takeLast(2).toInt()
            DatePickerDialog(this, { _, yy, mm, dd -> date = "%04d-%02d-%02d".format(yy, mm + 1, dd); dateBtn.text = date }, y, m, d).show()
        }
        box.addView(tv("Date", 13f, MUTE), lp(top = 8)); box.addView(dateBtn, lp(ViewGroup.LayoutParams.WRAP_CONTENT))

        val note = EditText(this).apply { hint = "Merchant or note"; setText(t.note); isSingleLine = true }
        val acc = EditText(this).apply { hint = "Account or card"; setText(t.acc); isSingleLine = true }
        note.setOnFocusChangeListener { _, has ->
            if (!has && existing == null) { val g = Cats.guess(note.text.toString()); if (g != "Other") cat.setSelection(Cats.ALL.indexOf(g)) }
        }
        box.addView(note, lp(top = 8)); box.addView(acc)
        if (t.raw.isNotEmpty()) box.addView(tv("SMS: " + t.raw, 12f, MUTE), lp(top = 8))

        val dlg = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add transaction" else "Edit transaction")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(if (existing == null) "Save" else "Update", null)
            .setNegativeButton("Cancel", null)
            .apply {
                if (existing != null) setNeutralButton("Delete") { _, _ ->
                    AlertDialog.Builder(this@MainActivity).setMessage("Delete this transaction?")
                        .setPositiveButton("Delete") { _, _ -> db.delete(existing.id); refresh() }
                        .setNegativeButton("Keep", null).show()
                }
            }
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = amt.text.toString().replace(",", "").toDoubleOrNull()
                if (a == null || a <= 0) { amt.error = "Enter an amount"; return@setOnClickListener }
                t.amt = a
                t.type = if (typeG.checkedRadioButtonId == rInc.id) "inc" else "exp"
                t.cur = if (curG.checkedRadioButtonId == cI.id) "INR" else "AED"
                t.cat = Cats.ALL[cat.selectedItemPosition]
                t.date = date
                t.note = note.text.toString().trim().take(120)
                t.acc = acc.text.toString().trim().take(60)
                if (existing == null) db.insert(t) else db.update(t)
                year = date.take(4).toInt(); month = date.drop(5).take(2).toInt()
                dlg.dismiss(); refresh()
            }
        }
        dlg.show()
    }

    // ---------------- settings ----------------

    private fun openSettings() {
        val box = col().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val rate = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText("%.4f".format(prefs.rate)) }
        box.addView(tv("1 AED = ? INR", 13f, MUTE)); box.addView(rate)
        val auto = CheckBox(this).apply { text = "Update the rate automatically each day"; isChecked = prefs.autoRate }
        box.addView(auto)
        box.addView(btn("Update rate now") {
            Toast.makeText(this, "Fetching today's rate…", Toast.LENGTH_SHORT).show()
            Thread {
                val r = Rates.fetchAedInr()
                runOnUiThread {
                    if (r != null) { prefs.rate = r; prefs.rateFetchedAt = System.currentTimeMillis(); rate.setText("%.4f".format(r)); refresh() }
                    Toast.makeText(this, if (r != null) "1 AED = ${"%.4f".format(r)} INR" else "No internet — rate not changed", Toast.LENGTH_SHORT).show()
                }
            }.start()
        }, lp(ViewGroup.LayoutParams.WRAP_CONTENT))
        val budget = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = "0 = no budget"; if (prefs.budget > 0) setText(prefs.budget.toLong().toString()) }
        box.addView(tv("Monthly budget (AED)", 13f, MUTE), lp(top = 12)); box.addView(budget)
        val notif = CheckBox(this).apply { text = "Notify me when a bank SMS is recorded"; isChecked = prefs.notify }
        box.addView(notif, lp(top = 8))
        box.addView(btn("Rescan SMS inbox (last 12 months)") { if (hasSms()) scanInbox(365) else askPerms() }, lp(top = 8))
        box.addView(btn("Share all as CSV") { shareCsv() }, lp(top = 8))

        AlertDialog.Builder(this).setTitle("Settings")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                rate.text.toString().toDoubleOrNull()?.takeIf { it > 0 }?.let { prefs.rate = it }
                prefs.budget = budget.text.toString().toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0
                prefs.autoRate = auto.isChecked; prefs.notify = notif.isChecked
                refresh()
            }
            .setNegativeButton("Close", null).show()
    }

    private fun maybeUpdateRate(force: Boolean) {
        if (!force && (!prefs.autoRate || System.currentTimeMillis() - prefs.rateFetchedAt < 12 * 3600_000L)) return
        Thread {
            val r = Rates.fetchAedInr() ?: return@Thread
            prefs.rate = r; prefs.rateFetchedAt = System.currentTimeMillis()
            runOnUiThread { refresh() }
        }.start()
    }

    private fun shareCsv() {
        val rate = prefs.rate
        val q = { v: Any -> "\"" + v.toString().replace("\"", "\"\"") + "\"" }
        val sb = StringBuilder("date,type,amount,currency,amount_AED,amount_INR,category,merchant,account,source\n")
        for (t in db.all().sortedBy { it.date }) {
            sb.append(listOf(t.date, if (t.type == "inc") "income" else "expense", t.amt, t.cur,
                "%.2f".format(Money.conv(t.amt, t.cur, "AED", rate)), "%.2f".format(Money.conv(t.amt, t.cur, "INR", rate)),
                t.cat, t.note, t.acc, t.src).joinToString(",") { q(it) }).append('\n')
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Ledger export"); putExtra(Intent.EXTRA_TEXT, sb.toString())
        }, "Export transactions"))
    }

    // ---------------- SMS permission + inbox scan ----------------

    private fun hasSms() = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun askPerms() {
        val p = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (hasSms()) { if (!prefs.scanned) scanInbox(90) else refresh() }
        else {
            refresh()
            AlertDialog.Builder(this).setTitle("SMS access is off")
                .setMessage("If Android said this is a restricted setting: open Settings › Apps › Ledger, tap ⋮ (top right) › Allow restricted settings, then come back and tap Allow SMS access again.")
                .setPositiveButton("Open app settings") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Later", null).show()
        }
    }

    private fun scanInbox(days: Int) {
        Toast.makeText(this, "Reading bank SMS from the last $days days…", Toast.LENGTH_SHORT).show()
        Thread {
            var added = 0
            try {
                val since = System.currentTimeMillis() - days * 86_400_000L
                contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                    "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} DESC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val tx = SmsParser.parse(c.getString(1) ?: continue, c.getString(0), c.getLong(2)) ?: continue
                        if (db.insert(tx) > 0) added++
                    }
                }
                prefs.scanned = true
            } catch (_: SecurityException) { }
            runOnUiThread {
                refresh()
                Toast.makeText(this, if (added > 0) "Added $added transactions from SMS" else "No new bank transactions found", Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}

/** A rounded progress bar for the category breakdown. */
class Bar(ctx: Context, private val frac: Float) : View(ctx) {
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MainActivity.SOFT }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MainActivity.BLUE }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, bg)
        c.drawRoundRect(RectF(0f, 0f, maxOf(height.toFloat(), width * frac), height.toFloat()), r, r, fg)
    }
}

/** Daily spend bars, drawn in white on the blue cover. */
class DayChart(ctx: Context) : View(ctx) {
    private var data = DoubleArray(30)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3FFFFFF.toInt(); textAlign = Paint.Align.CENTER; textSize = 11 * ctx.resources.displayMetrics.scaledDensity
    }

    fun set(d: DoubleArray, @Suppress("UNUSED_PARAMETER") cur: String) { data = d; invalidate() }

    override fun onDraw(c: Canvas) {
        if (data.isEmpty()) return
        val w = width.toFloat(); val base = height - txt.textSize - 6
        val mx = maxOf(1.0, data.maxOrNull() ?: 1.0)
        val bw = w / data.size
        for (i in data.indices) {
            val v = data[i]
            val h = maxOf(if (v > 0) 3f else 2f, (v / mx * (base - 4)).toFloat())
            bar.alpha = if (v > 0) 235 else 55
            c.drawRoundRect(RectF(i * bw + 1, base - h, (i + 1) * bw - 1, base), 3f, 3f, bar)
        }
        var d = 1
        while (d <= data.size) { c.drawText(d.toString(), (d - 0.5f) * bw, height - 2f, txt); d += 5 }
    }
}
