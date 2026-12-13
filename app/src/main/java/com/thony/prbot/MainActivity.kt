package com.thony.prbot

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crash = try {
            CrashLog.readCrash()
        } catch (_: Throwable) {
            null
        }
        if (crash != null) {
            showCrash(crash)
            return
        }
        startUi()
    }

    private fun startUi() {
        try {
            setContent { PrBotTheme { AppRoot() } }
        } catch (e: Throwable) {
            CrashLog.write(e, "MainActivity.setContent")
            showCrash(CrashLog.readCrash() ?: e.toString())
        }
    }

    /** Écran sans Compose : montre l'erreur du dernier plantage pour qu'on puisse la copier. */
    private fun showCrash(message: String) {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F1A"))
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            this.text = "GhostPR a rencontré une erreur au dernier lancement"
            setTextColor(Color.parseColor("#F87171"))
            textSize = 18f
        })
        root.addView(TextView(this).apply {
            this.text = "Touche « Copier l'erreur » puis colle-la dans la conversation avec Claude."
            setTextColor(Color.parseColor("#8A94AD"))
            textSize = 13f
            setPadding(0, pad / 2, 0, pad / 2)
        })
        val row = LinearLayout(this).apply { gravity = Gravity.START }
        row.addView(Button(this).apply {
            this.text = "Copier l'erreur"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("GhostPR erreur", message))
                Toast.makeText(this@MainActivity, "Copié", Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(Button(this).apply {
            this.text = "Continuer"
            setOnClickListener {
                CrashLog.clearCrash()
                recreate()
            }
        })
        root.addView(row)
        val sv = ScrollView(this)
        sv.addView(TextView(this).apply {
            this.text = message
            setTextColor(Color.parseColor("#E6EAF5"))
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }
}
