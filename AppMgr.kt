package com.vaibhav.jarvis

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Voice: "<app> install karo" / "<app> uninstall karo" (many ways of saying it, Hindi or English).
 * Install  : opens the Play Store page and taps the green Install button (free apps only).
 * Uninstall: opens Android's uninstall dialog and taps OK (never system apps, never Jarvis).
 * The taps are done by SendAcc (accessibility), which calls AppMgr.onEvent().
 *
 * v2: far more ways of saying the command, fuzzy app-name matching (e.g. "टेलीग्राम", "telegrm"),
 * several uninstall-dialog layouts, "not found" fallback to search, watchdog timers that always
 * tell you what went wrong, "ruko / cancel" to stop, and a log line for everything it hears.
 */
object AppMgr {
    private const val PLAY = "com.android.vending"
    private val main = Handler(Looper.getMainLooper())

    // ---- install job
    @Volatile private var inName = ""
    @Volatile private var inPk = ""
    @Volatile private var inAt = 0L
    @Volatile private var inStage = 0      // 0 = search results, 1 = app page
    @Volatile private var inJob = 0
    @Volatile private var inMiss = 0
    // ---- uninstall job
    @Volatile private var unPk = ""
    @Volatile private var unLabel = ""
    @Volatile private var unAt = 0L
    @Volatile private var unJob = 0
    private var lastAct = 0L
    private var jobSeq = 0

    // Popular apps: opened directly on their Play Store page (more reliable than search).
    private val KNOWN = mapOf(
        "whatsapp" to "com.whatsapp", "whatsapp business" to "com.whatsapp.w4b", "instagram" to "com.instagram.android",
        "youtube" to "com.google.android.youtube", "youtube music" to "com.google.android.apps.youtube.music",
        "facebook" to "com.facebook.katana", "messenger" to "com.facebook.orca", "telegram" to "org.telegram.messenger",
        "snapchat" to "com.snapchat.android", "spotify" to "com.spotify.music", "netflix" to "com.netflix.mediaclient",
        "chrome" to "com.android.chrome", "gmail" to "com.google.android.gm", "google maps" to "com.google.android.apps.maps",
        "maps" to "com.google.android.apps.maps", "hotstar" to "in.startv.hotstar", "amazon" to "in.amazon.mShop.android.shopping",
        "flipkart" to "com.flipkart.android", "phonepe" to "com.phonepe.app", "google pay" to "com.google.android.apps.nbu.paisa.user",
        "paytm" to "net.one97.paytm", "twitter" to "com.twitter.android", "x" to "com.twitter.android",
        "sharechat" to "in.mohalla.sharechat", "moj" to "in.mohalla.video", "truecaller" to "com.truecaller",
        "zomato" to "com.application.zomato", "swiggy" to "in.swiggy.android", "free fire" to "com.dts.freefireth",
        "bgmi" to "com.pubg.imobile", "pubg" to "com.pubg.imobile", "ludo king" to "com.ludo.king",
        "mx player" to "com.mxtech.videoplayer.ad", "shareit" to "com.lenovo.anyshare.gps", "zoom" to "us.zoom.videomeetings",
        "google drive" to "com.google.android.apps.docs", "drive" to "com.google.android.apps.docs",
        "google photos" to "com.google.android.apps.photos", "photos" to "com.google.android.apps.photos",
        "linkedin" to "com.linkedin.android", "pinterest" to "com.pinterest", "discord" to "com.discord",
        "reddit" to "com.reddit.frontpage", "uber" to "com.ubercab", "ola" to "com.olacabs.customer",
        "meesho" to "com.meesho.supply", "myntra" to "com.myntra.android", "jiocinema" to "com.jio.media.ondemand",
        "gpay" to "com.google.android.apps.nbu.paisa.user", "calculator" to "com.google.android.calculator",
        "google" to "com.google.android.googlequicksearchbox", "chatgpt" to "com.openai.chatgpt", "gemini" to "com.google.android.apps.bard",
        "canva" to "com.canva.editor", "capcut" to "com.lemon.lvoverseas", "inshot" to "com.camerasideas.instashot"
    )
    private val ALIAS = mapOf(
        "यूट्यूब" to "youtube", "यू ट्यूब" to "youtube", "व्हाट्सऐप" to "whatsapp", "व्हाट्सएप" to "whatsapp", "वॉट्सऐप" to "whatsapp",
        "वाट्सएप" to "whatsapp", "वाट्सऐप" to "whatsapp", "व्हाट्सएप बिज़नेस" to "whatsapp business",
        "इंस्टाग्राम" to "instagram", "इंस्टा" to "instagram", "फेसबुक" to "facebook", "गूगल" to "google", "क्रोम" to "chrome",
        "टेलीग्राम" to "telegram", "जीमेल" to "gmail", "स्नैपचैट" to "snapchat", "नेटफ्लिक्स" to "netflix", "स्पॉटिफाई" to "spotify",
        "मैप्स" to "maps", "गूगल मैप्स" to "google maps", "हॉटस्टार" to "hotstar", "अमेज़न" to "amazon", "अमेजन" to "amazon",
        "फोनपे" to "phonepe", "गूगल पे" to "google pay", "ट्विटर" to "twitter", "शेयरचैट" to "sharechat", "मोज" to "moj",
        "ज़ूम" to "zoom", "जूम" to "zoom", "पेटीएम" to "paytm", "फ्लिपकार्ट" to "flipkart", "ज़ोमैटो" to "zomato", "जोमैटो" to "zomato",
        "स्विगी" to "swiggy", "ट्रूकॉलर" to "truecaller", "डिस्कॉर्ड" to "discord", "लिंक्डइन" to "linkedin", "मैसेंजर" to "messenger",
        "कैनवा" to "canva", "चैटजीपीटी" to "chatgpt", "जेमिनी" to "gemini", "गूगल फोटोज" to "google photos", "फोटोज" to "photos",
        "गूगल ड्राइव" to "google drive", "ड्राइव" to "drive", "कैलकुलेटर" to "calculator", "उबर" to "uber", "ओला" to "ola"
    )

    // Words that mean this is NOT an app name (so other Jarvis commands keep working).
    private val NOT_APP = Regex("update|अपडेट|song|gaana|गाना|music|video|वीडियो|photo|फोटो|file|फाइल|pdf|message|मैसेज|chat|चैट|history|हिस्ट्री|contact|कॉन्टैक्ट|number|नंबर|^$")
    private val EDGE = setOf(
        "please", "plz", "pls", "na", "yaar", "jaldi", "abhi", "bhai", "boss", "sir", "ji", "zara", "thoda", "ek", "mera", "mere",
        "mujhe", "ab", "haan", "ok", "okay", "chalo", "aur", "bhi", "kripya", "jarvis", "friday",
        "कृपया", "जल्दी", "अभी", "भाई", "यार", "ज़रा", "जरा", "ना", "जी", "एक", "मेरा", "मेरे", "मुझे", "अब", "हाँ", "हां", "चलो", "और", "भी", "जार्विस"
    )
    // "karo / kar do / dijiye ..." and small joining words are dropped from the app name.
    private val DROP = setOf(
        "karo", "kro", "kar", "kr", "do", "de", "dijiye", "kijiye", "karna", "krna", "dena", "kardo",
        "करो", "कर", "दो", "दे", "दीजिए", "कीजिए", "करना", "देना", "कर्दो",
        "ko", "app", "apps", "ye", "yeh", "is", "isko", "iss", "wo", "woh", "usko", "play", "store", "playstore", "se", "pe", "par", "the", "ka", "ki", "ke",
        "ऐप", "ऐप्प", "एप", "एप्प", "ऐप्स", "को", "इसको", "उसको", "प्ले", "स्टोर", "प्लेस्टोर", "से", "पर", "का", "की", "के"
    )
    private val UNV = Regex("(?:^|\\s)(uninstall|uninstal|un install|un-install|अनइंस्टॉल|अनइंस्टाल|अनइन्स्टॉल|अनइन्स्टाल|अन इंस्टॉल|अन इंस्टाल|अन-इंस्टॉल|delete|डिलीट|remove|रिमूव|हटा|हटाओ|हटाइए|मिटा|मिटाओ|उड़ा|उडा|uda|hata|hatao|hatado|mita|mitao)(?=\\s|$)")
    private val INV = Regex("(?:^|\\s)(install|instal|इंस्टॉल|इन्स्टॉल|इंस्टाल|इन्स्टाल|download|डाउनलोड|डाउन लोड|डाऊनलोड)(?=\\s|$)")
    private val CANCEL = Regex("^(ruko|ruk jao|ruk|cancel|stop|rehne do|rahne do|mat karo|रुको|रुक जाओ|रुक|कैंसिल|रहने दो|मत करो)$")

    private fun log(t: String) = JarvisService.lg("App: $t")
    private fun say(t: String) { JarvisService.inst?.say(t) }

    // ---------------------------------------------------------------- name helpers
    private fun latin(s: String): String {
        if (s.none { it in 'ऀ'..'ॿ' } || Build.VERSION.SDK_INT < 29) return s
        return try {
            android.icu.text.Transliterator.getInstance("Devanagari-Latin; NFD; [:Nonspacing Mark:] Remove; NFC").transliterate(s)
        } catch (e: Exception) { s }
    }
    /** letters+digits only, Latin: "WhatsApp Business" -> "whatsappbusiness", "टेलीग्राम" -> "teligram" */
    private fun key(s: String) = latin(s).lowercase().filter { it.isLetterOrDigit() }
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

    private class App(val label: String, val pk: String, val k: String)
    private fun launchers(svc: JarvisService): List<App> {
        val pm = svc.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != svc.packageName }
            .map { val l = it.loadLabel(pm).toString(); App(l.lowercase(), it.activityInfo.packageName, key(l)) }
            .distinctBy { it.pk }
    }
    private fun installed(svc: JarvisService, pk: String) = try { svc.packageManager.getPackageInfo(pk, 0); true } catch (e: Exception) { false }

    private sealed class Hit {
        class One(val app: App) : Hit()
        object Many : Hit()
        object None : Hit()
    }
    /** exact name -> name inside a label -> (optional) close spelling. Never guesses between two apps. */
    private fun findApp(svc: JarvisService, name: String, fuzzy: Boolean): Hit {
        val nk = key(name)
        if (nk.length < 2) return Hit.None
        val apps = launchers(svc)
        fun pick(l: List<App>): Hit? = when { l.size == 1 -> Hit.One(l[0]); l.size > 1 -> Hit.Many; else -> null }
        pick(apps.filter { it.k == nk })?.let { return it }
        if (nk.length >= 3) pick(apps.filter { it.k.length >= 3 && it.k.contains(nk) })?.let { return it }
        if (fuzzy && nk.length >= 4) {
            val lim = maxOf(1, nk.length / 4)
            val sc = apps.filter { it.k.length >= 3 }.map { it to lev(it.k, nk) }.filter { it.second <= lim }.sortedBy { it.second }
            if (sc.size == 1 || (sc.size > 1 && sc[1].second > sc[0].second)) return Hit.One(sc[0].first)
            if (sc.size > 1) return Hit.Many
        }
        return Hit.None
    }

    // ---------------------------------------------------------------- voice entry
    /** Called from JarvisService.handle(). Returns true if the sentence was handled here. */
    fun voice(svc: JarvisService, s0: String): Boolean {
        val s = s0.lowercase().replace(Regex("[,.!?।\"'“”]"), " ").replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) return false
        if ((inName.isNotEmpty() || unPk.isNotEmpty()) && CANCEL.matches(s)) {
            inName = ""; unPk = ""; inJob = 0; unJob = 0
            log("cancel"); say("ठीक है, रोक दिया"); return true
        }
        val un = UNV.find(s)
        val ins = if (un == null) INV.find(s) else null
        val m = un ?: ins ?: return false
        if (s.split(" ").size > 10) return false // a long normal sentence, not a command
        val verb = m.groupValues[1]
        val rest = s.removeRange(m.range).trim().split(" ").filter { it.isNotBlank() && it !in DROP }.toMutableList()
        while (rest.isNotEmpty() && rest.first() in EDGE) rest.removeAt(0)
        while (rest.isNotEmpty() && rest.last() in EDGE) rest.removeAt(rest.size - 1)
        val name0 = rest.joinToString(" ")
        val name = ALIAS[name0] ?: name0
        log("suna: \"$s\" -> ${if (un != null) "uninstall" else "install"} '$name'")
        if (name.isEmpty() || rest.size > 4 || NOT_APP.containsMatchIn(name)) return false
        if (un != null) {
            val strong = verb.contains("install") || verb.contains("instal") || verb.contains("स्टॉल") || verb.contains("स्टाल")
            return uninstall(svc, name, strong)
        }
        return install(svc, name)
    }

    // ---------------------------------------------------------------- uninstall
    private fun uninstall(svc: JarvisService, n: String, strong: Boolean): Boolean {
        when (val hit = findApp(svc, n, true)) {
            is Hit.None -> {
                if (!strong) return false // "delete ..." might be some other command
                say("$n नाम का ऐप नहीं मिला"); log("uninstall: '$n' nahi mila"); return true
            }
            is Hit.Many -> { say("$n नाम के कई ऐप हैं, पूरा नाम बोलो"); return true }
            is Hit.One -> {
                val app = hit.app
                val ai = try { svc.packageManager.getApplicationInfo(app.pk, 0) } catch (e: Exception) { null }
                val isSystem = ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                if (isSystem) { say("${app.label} सिस्टम ऐप है, इसे हटा नहीं सकता"); return true }
                val job = ++jobSeq
                unPk = app.pk; unLabel = app.label; unAt = System.currentTimeMillis(); unJob = job
                log("uninstall ${app.pk} (${app.label})")
                say("${app.label} हटा रहा हूँ")
                val ok = svc.go(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pk}")))
                if (!ok) { unPk = ""; log("uninstall dialog khul nahi paya (REQUEST_DELETE_PACKAGES permission?)"); return true }
                main.postDelayed({
                    if (unJob == job && unPk.isNotEmpty()) {
                        val label = unLabel; unPk = ""
                        log("uninstall timeout"); say("$label नहीं हट पाया, डायलॉग में OK नहीं दबा")
                    }
                }, 30000)
                return true
            }
        }
    }

    // ---------------------------------------------------------------- install
    private fun install(svc: JarvisService, n: String): Boolean {
        if (n.length > 40) return false
        val pk = KNOWN[n] ?: ""
        val have = if (pk.isNotEmpty() && installed(svc, pk)) true else findApp(svc, n, false) is Hit.One
        if (have) { say("$n पहले से इंस्टॉल है"); return true }
        val job = ++jobSeq
        inName = n; inPk = pk; inAt = System.currentTimeMillis(); inStage = if (pk.isNotEmpty()) 1 else 0; inJob = job; inMiss = 0
        log("install $n ${pk.ifEmpty { "(search)" }}")
        say("$n इंस्टॉल कर रहा हूँ")
        openPlay(svc, pk, n)
        main.postDelayed({
            if (inJob == job && inName.isNotEmpty()) {
                val nm = inName; inName = ""
                log("install timeout (stage $inStage, miss $inMiss)"); say("$nm इंस्टॉल नहीं हो पाया, Play Store में बटन नहीं मिला")
            }
        }, 50000)
        return true
    }
    private fun openPlay(svc: JarvisService, pk: String, n: String) {
        val uri = if (pk.isNotEmpty()) Uri.parse("market://details?id=$pk") else Uri.parse("market://search?q=" + Uri.encode(n) + "&c=apps")
        svc.go(Intent(Intent.ACTION_VIEW, uri).setPackage(PLAY))
    }

    // ---------------------------------------------------------------- accessibility side
    private fun up(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var p = n
        while (p != null && !p.isClickable) p = p.parent
        return p
    }
    private fun dump(n: AccessibilityNodeInfo?, sb: StringBuilder, d: Int) {
        if (n == null || d > 25 || sb.length > 2500) return
        val s = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
        if (s.isNotBlank()) sb.append(s.lowercase()).append(' ')
        for (i in 0 until n.childCount) dump(n.getChild(i), sb, d + 1)
    }
    private fun txt(n: AccessibilityNodeInfo) = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).trim().lowercase()
    private fun find(n: AccessibilityNodeInfo?, d: Int, ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null || d > 25) return null
        if (ok(n)) return n
        for (i in 0 until n.childCount) { val r = find(n.getChild(i), d + 1, ok); if (r != null) return r }
        return null
    }

    /** Returns true while an install/uninstall job is using this window (so other handlers stay out of the way). */
    fun onEvent(acc: android.accessibilityservice.AccessibilityService, root: AccessibilityNodeInfo, pkg: String, now: Long): Boolean {
        if (unPk.isNotEmpty()) {
            if (now - unAt > 30000) { unPk = "" }
            else if (pkg.contains("packageinstaller") || pkg == "android" || pkg.contains("permissioncontroller")) { uninstallClick(root, now); return true }
        }
        if (inName.isNotEmpty()) {
            if (now - inAt > 50000) { inName = ""; return false }
            if (pkg == PLAY) { installClick(acc, root, now); return true }
        }
        return false
    }

    private val OK_IDS = listOf("android:id/button1", "com.android.packageinstaller:id/ok_button", "com.google.android.packageinstaller:id/ok_button",
        "com.miui.packageinstaller:id/ok_button", "com.samsung.android.packageinstaller:id/ok_button")
    private val OK_TXT = Regex("^(ok|uninstall|yes|ठीक है|ओके|अनइंस्टॉल करें|अनइंस्टॉल|हटाएं|हटाएँ|हाँ|हां)$", RegexOption.IGNORE_CASE)

    private fun uninstallClick(root: AccessibilityNodeInfo, now: Long) {
        val svc = JarvisService.inst
        val pk = unPk; val label = unLabel
        if (svc != null && !installed(svc, pk)) { finishUninstall(label, true); return }
        if (now - lastAct < 600) return
        lastAct = now
        // Safety: press OK only if the dialog names the app we meant -- or if we opened this very dialog seconds ago.
        val sb = StringBuilder(); dump(root, sb, 0)
        val all = sb.toString()
        val named = all.contains(label) || all.contains(pk)
        if (!named && now - unAt > 10000) { log("dialog me app ka naam nahi, click nahi kiya"); return }
        var btn: AccessibilityNodeInfo? = null
        for (id in OK_IDS) { btn = root.findAccessibilityNodeInfosByViewId(id).firstOrNull(); if (btn != null) break }
        if (btn == null) btn = find(root, 0) { n -> n.isClickable && OK_TXT.matches(txt(n)) }
        val b = up(btn) ?: return
        b.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        log("uninstall OK dabaya: $pk")
        // keep the job open: some phones show a second confirmation, and we verify the app is really gone
        main.postDelayed({ checkGone(unJob) }, 2500)
    }
    private fun checkGone(job: Int) {
        if (unJob != job || unPk.isEmpty()) return
        val svc = JarvisService.inst ?: return
        if (!installed(svc, unPk)) finishUninstall(unLabel, true)
        else if (System.currentTimeMillis() - unAt < 28000) main.postDelayed({ checkGone(job) }, 2000)
    }
    private fun finishUninstall(label: String, ok: Boolean) {
        if (unPk.isEmpty()) return
        unPk = ""
        log("uninstall done: $label"); say(if (ok) "$label हटा दिया" else "$label नहीं हट पाया")
    }

    private val INSTALL_TXT = Regex("^(install|इंस्टॉल करें|इंस्टॉल|इन्स्टॉल करें)$", RegexOption.IGNORE_CASE)
    private val NOT_FOUND = Regex("item not found|couldn't find|could not find|no results|नहीं मिला|नहीं मिली|कोई परिणाम नहीं")

    private fun installClick(acc: android.accessibilityservice.AccessibilityService, root: AccessibilityNodeInfo, now: Long) {
        if (now - lastAct < 900) return
        lastAct = now
        val n = inName
        val nk = key(n)
        if (inStage == 0) {
            val h = acc.resources.displayMetrics.heightPixels
            // 1) an Install button that sits on the card of this app (search results show one for the first hit)
            val inst = find(root, 0) { x ->
                if (!INSTALL_TXT.matches(txt(x)) || up(x) == null) false
                else {
                    var p = x.parent; var hit = false; var k = 0
                    while (p != null && k < 6 && !hit) { val sb = StringBuilder(); dump(p, sb, 0); hit = key(sb.toString()).contains(nk); p = p.parent; k++ }
                    hit
                }
            }
            if (inst != null) { up(inst)?.performAction(AccessibilityNodeInfo.ACTION_CLICK); log("search: card ka Install dabaya"); finishInstall(n, inPk); return }
            // 2) otherwise open the first result that mentions the app name (skip the search bar at the top)
            val hit = find(root, 0) { x ->
                val r = Rect(); x.getBoundsInScreen(r)
                x.className?.toString() != "android.widget.EditText" && !x.isEditable && r.top > h * 0.15 && key(txt(x)).contains(nk) && up(x) != null
            }
            val c = up(hit)
            if (c != null) { c.performAction(AccessibilityNodeInfo.ACTION_CLICK); inStage = 1; inMiss = 0; log("search: pehla result dabaya") }
            else {
                inMiss++; log("search: result nahi mila ($inMiss)")
                if (inMiss >= 8) { inName = ""; say("$n Play Store में नहीं मिला") }
            }
            return
        }
        // App page
        val sb = StringBuilder(); dump(root, sb, 0)
        val all = sb.toString()
        val btn = find(root, 0) { x -> INSTALL_TXT.matches(txt(x)) && up(x) != null }
        if (btn != null) {
            up(btn)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            log("Install dabaya: $n")
            finishInstall(n, inPk)
            return
        }
        if (inPk.isNotEmpty() && NOT_FOUND.containsMatchIn(all)) {
            // the direct page does not exist any more: fall back to a normal search
            log("direct page nahi mila, search kar raha hoon")
            inPk = ""; inStage = 0; inMiss = 0
            JarvisService.inst?.let { openPlay(it, "", n) }
            return
        }
        val open = find(root, 0) { x -> Regex("^(open|play|खोलें|खोलिए)$", RegexOption.IGNORE_CASE).matches(txt(x)) }
        if (open != null) { say("$n पहले से इंस्टॉल है"); inName = ""; return }
        val paid = find(root, 0) { x -> x.isClickable && Regex("^[₹$€£]\\s?\\d").containsMatchIn(txt(x)) }
        if (paid != null) { say("$n पेड ऐप है, मैं इसे नहीं खरीदूँगा"); inName = ""; log("paid app, skip"); return }
        val upd = find(root, 0) { x -> Regex("^(update|अपडेट करें|अपडेट)$", RegexOption.IGNORE_CASE).matches(txt(x)) }
        if (upd != null) { say("$n पहले से इंस्टॉल है"); inName = ""; return }
        inMiss++
    }

    private fun finishInstall(n: String, pk0: String) {
        inName = ""
        say("$n इंस्टॉल हो रहा है")
        // Tell the user when it is done (check every 5s for up to 4 minutes).
        val svc = JarvisService.inst ?: return
        var tries = 0
        val chk = object : Runnable {
            override fun run() {
                tries++
                val done = if (pk0.isNotEmpty()) installed(svc, pk0) else findApp(svc, n, false) is Hit.One
                if (done) { say("$n इंस्टॉल हो गया"); log("install done: $n") }
                else if (tries < 48) main.postDelayed(this, 5000)
                else { log("install: 4 min me nahi dikha: $n"); say("$n इंस्टॉल होने में बहुत देर लग रही है, Play Store देख लो") }
            }
        }
        main.postDelayed(chk, 6000)
    }
}
