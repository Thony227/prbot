package com.venice.prbot

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class CrashActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val trace = intent.getStringExtra("trace") ?: "(aucune trace)"
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(24, 48, 24, 24)
        val title = TextView(this)
        title.text = "PR Bot a plante. Fais une capture d'ecran de cette page."
        title.textSize = 16f
        val btn = Button(this)
        btn.text = "Copier l'erreur"
        btn.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("erreur", trace))
        }
        val tv = TextView(this)
        tv.text = trace
        tv.textSize = 10f
        val sc = ScrollView(this)
        sc.addView(tv)
        root.addView(title)
        root.addView(btn)
        root.addView(sc)
        setContentView(root)
    }
}
