package com.vaibhav.jarvis

import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract
import kotlin.math.max

/**
 * Picks the RIGHT contact for a spoken name.
 *
 * The old code searched "%name%" and took the first row, so "Shiva" could ring "Shivam".
 * Now every contact is scored and the best match wins:
 *   0 the whole name is exactly what you said        ("Shiva"  -> Shiva)
 *   1 what you said is a whole word of the name      ("Shiva"  -> Shiva Sharma)
 *   2 a word of the name starts with it              ("Shiva"  -> Shivam)
 *   3 the name contains it
 *   4 a close spelling (speech mistakes)             ("Shivaa" -> Shiva)
 * Spelling is compared by sound, so Hindi "शिवा" matches "Shiva", "sh/s", "ee/i", "w/v" etc.
 * If two different people tie, it asks for the full name instead of guessing.
 */
object Contacts {
    sealed class Res {
        class Found(val label: String, val number: String) : Res()
        class Many(val names: List<String>) : Res()
        object None : Res()
    }

    /** Filled by number(): who was chosen, or who it could not choose between. */
    @Volatile var lastLabel = ""
    @Volatile var lastMany: List<String> = emptyList()

    private fun latin(s: String): String {
        if (s.none { it in 'ऀ'..'ॿ' } || Build.VERSION.SDK_INT < 29) return s
        return try {
            android.icu.text.Transliterator.getInstance("Devanagari-Latin; NFD; [:Nonspacing Mark:] Remove; NFC").transliterate(s)
        } catch (e: Exception) { s }
    }

    /** One word -> a sound-alike key: "Shivam" -> "sivam", "शिवा" -> "siva", "Preeti" -> "priti". */
    private fun phon(w: String): String {
        var t = latin(w).lowercase().filter { it.isLetter() }
        t = t.replace("sh", "s").replace("ee", "i").replace("ii", "i").replace("oo", "u").replace("uu", "u").replace("aa", "a")
            .replace("w", "v").replace("ph", "f").replace("z", "j").replace("ck", "k")
        t = t.replace(Regex("([bcdgjkpt])h"), "$1")
        return t.replace(Regex("(.)\\1+"), "$1")
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    private class Row(val name: String, val number: String, val words: List<String>, val full: String)

    /** Pure matching, no Android needed. rows = (display name, number). */
    fun pick(query: String, rows: List<Pair<String, String>>): Res {
        val parts = query.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
        val qWords = parts.map { phon(it) }.filter { it.isNotEmpty() }
        val q = qWords.joinToString("")
        if (q.length < 2) return Res.None
        val list = rows.map { (n, p) ->
            val w = n.split(Regex("[\\s._-]+")).map { phon(it) }.filter { it.isNotEmpty() }
            Row(n, p, w, w.joinToString(""))
        }.filter { it.full.isNotEmpty() }.distinctBy { it.name.lowercase() }

        fun score(r: Row): Int {
            if (r.full == q) return 0
            if (qWords.all { it in r.words }) return 10
            if (q.length >= 3 && (r.words.any { it.startsWith(q) } || r.full.startsWith(q))) return 20
            if (q.length >= 3 && r.full.contains(q)) return 30
            if (q.length >= 4) {
                val lim = max(1, q.length / 4)
                val d = minOf(lev(r.full, q), r.words.minOfOrNull { lev(it, q) } ?: 99)
                if (d <= lim) return 40 + d
            }
            return 999
        }
        val scored = list.map { it to score(it) }.filter { it.second < 999 }
        if (scored.isEmpty()) return Res.None
        val best = scored.minOf { it.second }
        val top = scored.filter { it.second == best }.map { it.first }
        return if (top.size == 1) Res.Found(top[0].name, top[0].number) else Res.Many(top.take(4).map { it.name })
    }

    fun resolve(svc: JarvisService, name: String): Res {
        if (name.isBlank() || svc.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return Res.None
        val rows = ArrayList<Pair<String, String>>()
        try {
            svc.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val p = c.getString(1) ?: continue
                    rows.add(n to p)
                }
            }
        } catch (e: Exception) { JarvisService.lg("contacts: " + e) }
        return pick(name, rows)
    }

    /** Number for a spoken name (aliases like mummy/mom are tried only if the name itself finds nothing). */
    fun number(svc: JarvisService, name: String, aliases: List<String>): String? {
        lastLabel = ""; lastMany = emptyList()
        for (n in listOf(name) + aliases) {
            when (val r = resolve(svc, n)) {
                is Res.Found -> { lastLabel = r.label; lastMany = emptyList(); return r.number }
                is Res.Many -> { lastMany = r.names; return null }
                is Res.None -> {}
            }
        }
        return null
    }
}

/** Says why no contact was used: several people match, or none does. */
fun JarvisService.noContact(name: String) {
    val m = Contacts.lastMany
    if (m.isNotEmpty()) say(name + " नाम के कई कॉन्टैक्ट हैं: " + m.joinToString(", ") + "। पूरा नाम बोलो")
    else say("$name कॉन्टैक्ट में नहीं मिला")
}
