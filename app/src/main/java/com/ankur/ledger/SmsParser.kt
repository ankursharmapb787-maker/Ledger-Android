package com.ankur.ledger

import java.security.MessageDigest
import java.util.Calendar

/** Turns a bank SMS into a transaction. Pure Kotlin, no Android APIs, so it can be unit tested. */
object SmsParser {
    private val IC = RegexOption.IGNORE_CASE
    private val OTP = Regex("""\botp\b|one[- ]time password|verification code|\bpasscode\b""", IC)
    private val PROMO = Regex("""\b(offer|win|apply now|pre-?approved|eligible for|get upto|get up to|click here|limited period|t&c)\b""", IC)
    private val STRONG = Regex("""debited|credited|spent|purchase|withdrawn|was used|has been used""", IC)
    private val AMT = Regex("""(AED|INR|Rs\.?|₹|Dhs?\.?)\s*([\d,]+(?:\.\d{1,2})?)|([\d,]+(?:\.\d{1,2})?)\s*(AED|INR|Dhs?\b)""", IC)
    private val SKIP_BEFORE = Regex("""bal|avl|avail|limit|outstanding|\bdue\b|min\.? amt|minimum""", IC)
    private val DEB = Regex("""debit|spent|purchase|paid|payment|withdrawn|withdrawal|\bsent\b|txn of|transaction of|charged|\bused\b""", IC)
    private val CRE = Regex("""credited|received|deposited|refund|reversal|cashback""", IC)
    private val DEB_FIRST = Regex("""debit|spent|purchase|paid|withdrawn|\bsent\b|\bused\b""", IC)
    private val CRE_FIRST = Regex("""credited|received|deposited|refund""", IC)
    private val MER = Regex(
        """(?:\bat|\bto|\btowards|\bfrom|\bInfo:?|\bVPA)\s+([A-Za-z0-9@&*'._\- ]{2,40}?)(?=\s+(?:on|at|via|ref|using|dated|thru|for|with|avl|avail|is|has|bal|by|to|towards|from)\b|[.,;:]|\s*\(|$)""",
        IC
    )
    private val ACC = Regex("""(card|a/c|acct|account)[^0-9]{0,22}?[xX*]*(\d{3,4})\b""", IC)
    private val BANK = Regex(
        """\b(ENBD|Emirates NBD|ADCB|FAB|Mashreq|RAKBANK|CBD|DIB|ADIB|HSBC|Citi|Liv|Wio|HDFC|ICICI|SBI|Axis|Kotak|IndusInd|Yes Bank|IDFC|PNB|BOB|Federal)\b""",
        IC
    )
    private val SENDER_BANK = Regex("""ENBD|ADCB|FAB|MASHREQ|RAK|CBD|DIB|ADIB|HSBC|CITI|LIV|WIO|HDFC|ICICI|SBI|AXIS|KOTAK|INDUS|YES|IDFC|PNB|BOB|FEDBNK""", IC)
    private val MON = mapOf("jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12)

    /** Bank and alert senders are alphanumeric ("ENBD", "AX-HDFCBK"); people are phone numbers. */
    fun looksLikeBankSender(sender: String?): Boolean {
        if (sender.isNullOrBlank()) return true
        val s = sender.trim()
        return !Regex("""^\+?[\d\s\-]{6,}$""").matches(s)
    }

    fun hash(sender: String?, body: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(((sender ?: "") + "|" + body.trim()).toByteArray())
        return "sms_" + d.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun parse(body: String, sender: String? = null, receivedAt: Long? = null): Tx? {
        val s = body.replace(Regex("""\s+"""), " ").trim()
        if (s.isEmpty() || !looksLikeBankSender(sender)) return null
        if (OTP.containsMatchIn(s)) return null
        if (PROMO.containsMatchIn(s) && !STRONG.containsMatchIn(s)) return null

        val m = AMT.findAll(s).firstOrNull { mm ->
            val before = s.substring(maxOf(0, mm.range.first - 28), mm.range.first)
            !SKIP_BEFORE.containsMatchIn(before)
        } ?: return null

        val curRaw = (m.groups[1]?.value ?: m.groups[4]?.value ?: "").uppercase()
        val cur = if (curRaw.contains("AED") || curRaw.startsWith("DH")) "AED" else "INR"
        val amt = (m.groups[2]?.value ?: m.groups[3]?.value ?: "").replace(",", "").toDoubleOrNull() ?: return null
        if (amt <= 0) return null

        val deb = DEB.containsMatchIn(s)
        val cre = CRE.containsMatchIn(s)
        if (!deb && !cre) return null
        val di = DEB_FIRST.find(s)?.range?.first ?: -1
        val ci = CRE_FIRST.find(s)?.range?.first ?: -1
        val type = if (cre && !(deb && di < ci)) "inc" else "exp"

        val notMer = Regex("""^(your|a/c|ac\b|account|card|xx|the\b|you\b|bank\b)""", IC)
        var mer = MER.findAll(s).map { it.groupValues[1].replace(Regex("""\s+"""), " ").trim() }
            .firstOrNull { it.isNotEmpty() && !notMer.containsMatchIn(it) } ?: ""
        if (mer.isEmpty() && Regex("""salary|\bwps\b|payroll""", IC).containsMatchIn(s)) mer = "Salary"

        val ac = ACC.find(s)
        val bank = BANK.find(s)?.groups?.get(1)?.value
            ?: sender?.let { SENDER_BANK.find(it)?.value?.uppercase() } ?: ""
        val accTxt = ac?.let { (if (it.groupValues[1].lowercase().startsWith("card")) "card " else "a/c ") + it.groupValues[2] } ?: ""

        val cat = if (type == "inc" && !Regex("refund|reversal", IC).containsMatchIn(s)) {
            if (Regex("""salary|\bwps\b|payroll""", IC).containsMatchIn(s)) "Salary" else Cats.guess(s).let { if (it == "Transfers & remittance") it else "Other" }
        } else Cats.guess("$mer $s")

        return Tx(
            type = type, amt = amt, cur = cur, cat = cat,
            date = parseDate(s) ?: dateOf(receivedAt ?: System.currentTimeMillis()),
            note = mer.take(60).ifEmpty { if (type == "inc") "Credit" else "Bank debit" },
            acc = listOf(bank, accTxt).filter { it.isNotEmpty() }.joinToString(" "),
            src = "sms", hash = hash(sender, body), raw = body.trim()
        )
    }

    fun dateOf(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    private fun parseDate(s: String): String? {
        Regex("""\b(\d{1,2})[-/ ]([A-Za-z]{3})[a-z]*[-/ ,]*(\d{2,4})\b""").find(s)?.let { m ->
            val mo = MON[m.groupValues[2].lowercase()]
            if (mo != null) return mk(m.groupValues[3], mo, m.groupValues[1])
        }
        Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""").find(s)?.let { m ->
            return mk(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3])
        }
        Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b""").find(s)?.let { m ->
            return mk(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1])
        }
        return null
    }

    private fun mk(yS: String, mo: Int, dS: String): String? {
        var y = yS.toIntOrNull() ?: return null
        val d = dS.toIntOrNull() ?: return null
        if (y < 100) y += 2000
        if (mo !in 1..12 || d !in 1..31 || y !in 2000..2100) return null
        return "%04d-%02d-%02d".format(y, mo, d)
    }
}
