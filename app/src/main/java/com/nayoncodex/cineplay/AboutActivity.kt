package com.nayoncodex.cineplay

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class AboutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.parseColor("#0B0B12")
        val dim = Color.parseColor("#9A9AB0")
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(24), dp(28), dp(24), dp(24))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(110), dp(110))
        })
        col.addView(TextView(this).apply {
            text = "CinePlay"; textSize = 30f; setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        col.addView(TextView(this).apply {
            val ver = try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: ""
            } catch (e: Exception) { "" }
            text = "HD Video Player • v$ver"; textSize = 14f; setTextColor(dim)
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(18))
        })
        col.addView(TextView(this).apply {
            text = "• HD / 4K স্মুথ প্লে (Media3 ExoPlayer)\n" +
                "• Hindi / English / Bangla অডিও ট্র্যাক সিলেক্ট\n" +
                "• সাবটাইটেল সিলেক্ট + নিজের .srt/.vtt ফাইল\n" +
                "• ভলিউম বুস্ট ২০০% পর্যন্ত\n" +
                "• জেসচার: ভলিউম, ব্রাইটনেস, সিক, ডাবল-ট্যাপ ±১০ সেকেন্ড\n" +
                "• পিকচার-ইন-পিকচার, ব্যাকগ্রাউন্ড প্লে, স্ক্রিন লক\n" +
                "• যেখানে থামিয়েছেন সেখান থেকে শুরু\n" +
                "• অটো-আপডেট চেক"
            textSize = 15f; setTextColor(Color.WHITE); setLineSpacing(0f, 1.35f)
        })
        col.addView(TextView(this).apply {
            text = "\nMade by\nNayon Ahamed (NayonCodeX)"
            textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        })
        fun linkButton(label: String, url: String) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (e: Exception) { /* no browser */ }
            }
        }
        col.addView(linkButton("GitHub — NayonCodeX", "https://github.com/NayonCodeX"))
        col.addView(linkButton("Facebook — Nayon Ahamed", "https://www.facebook.com/NayonAhamedOfficial"))
        col.addView(linkButton("আপডেট চেক করুন", "").apply {
            setOnClickListener { UpdateManager.check(this@AboutActivity, manual = true) }
        })
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(col) })
    }
}
