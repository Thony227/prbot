package com.thony.prbot

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Navigateur intégré : un profil = un processus + son propre stockage (cookies, connexion pr.social).
 * Les 4 profils peuvent donc rester connectés à 4 comptes différents en même temps.
 * Cette version lit la page directement (DOM) : état détecté en direct + export de la structure réelle de pr.social.
 */
open class WebProfileActivity(private val index: Int) : Activity() {
    private lateinit var web: WebView
    private lateinit var etat: TextView
    private val h = Handler(Looper.getMainLooper())
    private var actif = true

    constructor() : this(0)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 28) {
            try { WebView.setDataDirectorySuffix("profil$index") } catch (_: Throwable) {}
        }
        title = "Kaléidoscope · profil ${index + 1}"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#160B0E")); gravity = Gravity.CENTER_VERTICAL }
        fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; textSize = 11f; setOnClickListener { f() } }
        bar.addView(TextView(this).apply { text = " P${index + 1} "; setTextColor(Color.parseColor("#FF8A1F")); textSize = 14f })
        bar.addView(btn("Actualiser") { web.reload() })
        bar.addView(btn("Tâches IG") { web.loadUrl(Cfg.state.value.siteUrl) })
        bar.addView(btn("DUMP") { dump() })
        bar.addView(btn("Fermer") { finish() })
        etat = TextView(this).apply { setTextColor(Color.parseColor("#F6EAEA")); textSize = 12f; setPadding(16, 6, 16, 6); setBackgroundColor(Color.parseColor("#0D0709")); text = "…" }
        web = WebView(this)
        root.addView(bar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(etat, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = WebViewClient()
        web.loadUrl(Cfg.state.value.siteUrl)
        boucle()
    }

    /** Lecture de l'état en direct (toutes les 1,2 s) : jamais de position, seulement le contenu de la page. */
    private fun boucle() {
        if (!actif) return
        web.evaluateJavascript(JS_ETAT) { r ->
            try {
                val s = unq(r)
                val j = JSONObject(s)
                etat.text = "état : ${j.optString("etat")} · boutons : ${j.optString("boutons")}"
            } catch (_: Throwable) {
                etat.text = "état : illisible"
            }
        }
        h.postDelayed({ boucle() }, 1200)
    }

    private fun unq(r: String?): String = if (r != null && r.startsWith("\"")) org.json.JSONTokener(r).nextValue() as String else (r ?: "{}")

    private fun dump() {
        web.evaluateJavascript(JS_DUMP) { r ->
            try {
                val s = unq(r)
                shareText(this, "Kaléidoscope DUMP profil ${index + 1}\n" + s)
            } catch (e: Throwable) {
                etat.text = "dump impossible : ${e.message}"
            }
        }
    }

    override fun onDestroy() {
        actif = false
        h.removeCallbacksAndMessages(null)
        try { web.destroy() } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    companion object {
        private const val JS_ETAT = """(function(){
var t=(document.body?document.body.innerText:'').toLowerCase();
function vis(e){var r=e.getBoundingClientRect();var s=getComputedStyle(e);return r.width>0&&r.height>0&&s.visibility!='hidden'&&s.display!='none';}
var bs=[].slice.call(document.querySelectorAll('button,a,[role=button]')).filter(vis).map(function(e){return (e.innerText||e.getAttribute('aria-label')||'').trim().toLowerCase();}).filter(function(x){return x&&x.length<40;});
var etat='liste';
if(/limite horaire|une pause pour prot/.test(t))etat='limite horaire';
else if(/toutes les places sont d.j. prises/.test(t))etat='places prises';
else if(/plus aucun texte de commentaire/.test(t))etat='bug commentaire';
else if(/vous avez d.j. pris cette t.che/.test(t))etat='déjà prise';
else if(/un peu trop vite/.test(t))etat='trop vite';
else if(bs.some(function(x){return /^commencer/.test(x);}))etat='fiche : Commencer';
else if(bs.some(function(x){return /^v.rifier|^rev.rifier/.test(x);}))etat='fiche : Vérifier';
return JSON.stringify({etat:etat,boutons:bs.slice(0,8).join(' | ')});
})()"""

        private const val JS_DUMP = """(function(){
function vis(e){var r=e.getBoundingClientRect();var s=getComputedStyle(e);return r.width>0&&r.height>0&&s.visibility!='hidden'&&s.display!='none';}
var out=['URL: '+location.href,'TITRE: '+document.title,'--- BOUTONS ET LIENS VISIBLES ---'];
[].slice.call(document.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit]')).filter(vis).forEach(function(e,i){
out.push(i+' <'+e.tagName.toLowerCase()+'> "'+((e.innerText||e.value||e.getAttribute('aria-label')||'').trim().slice(0,60))+'" class='+String(e.className).slice(0,60)+(e.href?' href='+e.href.slice(0,120):'')+(e.disabled?' [désactivé]':''));});
out.push('--- TEXTE DE LA PAGE ---');
out.push((document.body?document.body.innerText:'').slice(0,5000));
return out.join('\n');})()"""
    }
}

class WebProfile0 : WebProfileActivity(0)
class WebProfile1 : WebProfileActivity(1)
class WebProfile2 : WebProfileActivity(2)
class WebProfile3 : WebProfileActivity(3)
