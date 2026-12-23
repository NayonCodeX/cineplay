package com.nayoncodex.cineplay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var allVideos: List<VideoItem> = emptyList()
    private var shown: List<VideoItem> = emptyList()
    private var tab = 0 // 0 all, 1 folders, 2 recent, 3 favorites
    private var folderFilter: String? = null
    private var query = ""

    private lateinit var listView: ListView
    private lateinit var statusText: TextView
    private lateinit var tabButtons: List<Button>
    // Bounded + synchronized: thumbnails load on background threads.
    private val thumbCache: MutableMap<String, Bitmap?> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Bitmap?>(64, 0.75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap?>?) = size > 80
        }
    )
    private var loadingLibrary = false
    // Single reusable adapters (no scroll reset / rebind storm on refresh).
    private val folderAdapter = FolderAdapter()
    private val videoAdapter = VideoAdapter()
    private val thumbsInFlight: MutableSet<String> =
        java.util.Collections.synchronizedSet(mutableSetOf())

    private val bg = Color.parseColor("#0B0B12")
    private val card = Color.parseColor("#171724")
    private val accent = Color.parseColor("#FF3D5A")
    private val textMain = Color.WHITE
    private val textDim = Color.parseColor("#9A9AB0")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        buildUi()
        ensurePermission()
        UpdateManager.check(this, manual = false)
    }

    override fun onResume() {
        super.onResume()
        if (hasPermission()) loadLibrary()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        // Header
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val title = TextView(this).apply {
            text = "CinePlay"
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_movie, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            compoundDrawables[0]?.setTint(accent)
            textSize = 26f; setTextColor(textMain); typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(title)
        header.addView(smallButton("আপডেট", R.drawable.ic_refresh) { UpdateManager.check(this, manual = true) })
        header.addView(smallButton("", R.drawable.ic_info) {
            startActivity(Intent(this, AboutActivity::class.java))
        })
        root.addView(header)

        val sub = TextView(this).apply {
            text = "HD Video Player • Hindi / English / Bangla audio select"
            textSize = 12f; setTextColor(textDim); setPadding(0, dp(2), 0, dp(10))
        }
        root.addView(sub)

        // Search + sort
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val search = EditText(this).apply {
            hint = "ভিডিও খুঁজুন…"
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            compoundDrawables[0]?.setTint(textDim)
            setHintTextColor(textDim); setTextColor(textMain); textSize = 15f
            background = rounded(card, 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; refresh() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        searchRow.addView(search)
        searchRow.addView(smallButton("Sort", R.drawable.ic_sort) { showSortDialog() })
        root.addView(searchRow)

        // Tabs
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(8))
        }
        val names = listOf("সব ভিডিও", "ফোল্ডার", "সাম্প্রতিক", "প্রিয়")
        val tabIcons = listOf(R.drawable.ic_movie, R.drawable.ic_folder, R.drawable.ic_history, R.drawable.ic_star)
        tabButtons = names.mapIndexed { i, n ->
            Button(this).apply {
                text = n; textSize = 13f; isAllCaps = false
                setCompoundDrawablesWithIntrinsicBounds(0, tabIcons[i], 0, 0)
                compoundDrawablePadding = dp(2)
                contentDescription = n
                layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    if (i > 0) leftMargin = dp(6)
                }
                setOnClickListener { tab = i; folderFilter = null; refresh() }
            }.also { tabs.addView(it) }
        }
        root.addView(tabs)

        statusText = TextView(this).apply {
            textSize = 13f; setTextColor(textDim); setPadding(0, 0, 0, dp(6))
        }
        root.addView(statusText)

        listView = ListView(this).apply {
            divider = null; dividerHeight = dp(8)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(listView)

        val credit = TextView(this).apply {
            text = "Made by Nayon Ahamed (NayonCodeX)"
            textSize = 11f; setTextColor(textDim); gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(credit)
        setContentView(root)
    }

    private fun smallButton(label: String, iconRes: Int, action: () -> Unit): Button = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false; setTextColor(textMain)
        setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
        compoundDrawablePadding = dp(6)
        contentDescription = if (label.isBlank()) "About" else label
        background = rounded(card, 14)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
        ).apply { leftMargin = dp(8) }
        setOnClickListener { action() }
    }

    private fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 34 &&
            checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
            PackageManager.PERMISSION_GRANTED
        ) return true // Android 14 partial access: selected videos are readable
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensurePermission() {
        if (hasPermission()) { loadLibrary(); return }
        val perms = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestPermissions(perms, 100)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasPermission()) loadLibrary() else {
            statusText.text = "ভিডিও দেখতে অনুমতি লাগবে। Settings → Apps → CinePlay → Permissions থেকে Video অনুমতি দিন।"
            listView.adapter = null
        }
    }

    private fun loadLibrary() {
        if (loadingLibrary) return
        loadingLibrary = true
        thread {
            val videos = Library.loadVideos(this)
            runOnUiThread {
                loadingLibrary = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                allVideos = videos; refresh()
            }
        }
    }

    private fun currentSort(): Logic.Sort =
        try { Logic.Sort.valueOf(prefs.sortName) } catch (e: Exception) { Logic.Sort.DATE_NEW }

    private fun showSortDialog() {
        val labels = arrayOf("নাম (A-Z)", "নতুন আগে", "পুরনো আগে", "বড় ফাইল আগে", "লম্বা ভিডিও আগে")
        val sorts = Logic.Sort.values()
        AlertDialog.Builder(this)
            .setTitle("Sort করুন")
            .setItems(labels) { _, which ->
                prefs.sortName = sorts[which].name; refresh()
            }.show()
    }

    private fun refresh() {
        tabButtons.forEachIndexed { i, b ->
            b.background = rounded(if (i == tab) accent else card, 14)
            b.setTextColor(textMain)
        }
        if (tab == 1 && folderFilter == null) {
            val folders = allVideos.groupBy { it.folder }
                .entries.sortedBy { it.key.lowercase() }
            statusText.text = "${folders.size}টি ফোল্ডার • মোট ${allVideos.size}টি ভিডিও"
            folderAdapter.folders = folders.map { it.key to it.value.size }
            if (listView.adapter !== folderAdapter) listView.adapter = folderAdapter
            folderAdapter.notifyDataSetChanged()
            listView.setOnItemClickListener { _, _, pos, _ ->
                folderFilter = folders[pos].key; refresh()
            }
            listView.setOnItemLongClickListener(null)
            return
        }
        var base = when (tab) {
            1 -> allVideos.filter { it.folder == folderFilter }
            2 -> {
                val byUri = allVideos.associateBy { it.uriString }
                prefs.recent().mapNotNull { byUri[it.first] }
            }
            3 -> allVideos.filter { prefs.isFavorite(it.uriString) }
            else -> allVideos
        }
        base = Logic.sortVideos(Logic.searchVideos(base, query), currentSort())
        shown = base
        statusText.text = when {
            allVideos.isEmpty() -> "কোনো ভিডিও পাওয়া যায়নি। ফোনে ভিডিও ডাউনলোড করে আবার খুলুন।"
            tab == 1 -> "$folderFilter • ${shown.size}টি ভিডিও (ফিরতে ফোল্ডার ট্যাব চাপুন)"
            tab == 2 && shown.isEmpty() -> "এখনো কিছু দেখা হয়নি।"
            tab == 3 && shown.isEmpty() -> "প্রিয় তালিকা খালি। ভিডিওতে লং-প্রেস করে প্রিয়তে যোগ করুন।"
            else -> "${shown.size}টি ভিডিও"
        }
        videoAdapter.videos = shown
        if (listView.adapter !== videoAdapter) listView.adapter = videoAdapter
        videoAdapter.notifyDataSetChanged()
        listView.setOnItemClickListener { _, _, pos, _ -> openPlayer(pos) }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            val v = shown[pos]
            val now = prefs.toggleFavorite(v.uriString)
            Toast.makeText(
                this,
                if (now) "প্রিয়তে যোগ হয়েছে" else "প্রিয় থেকে বাদ",
                Toast.LENGTH_SHORT
            ).show()
            if (tab == 3) refresh()
            true
        }
    }

    private fun openPlayer(index: Int) {
        if (shown.isEmpty()) return
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putStringArrayListExtra("uris", ArrayList(shown.map { it.uriString }))
            putStringArrayListExtra("titles", ArrayList(shown.map { it.title }))
            putExtra("index", index)
        }
        startActivity(intent)
    }

    // ViewHolder recycling: rows are reused while scrolling, so a library
    // with thousands of videos stays smooth and uses little memory.
    private class FolderHolder(val name: TextView, val count: TextView)
    private class VideoHolder(
        val thumb: ImageView, val title: TextView, val meta: TextView,
        val resume: TextView, val star: ImageView
    )

    inner class FolderAdapter : BaseAdapter() {
        var folders: List<Pair<String, Int>> = emptyList()
        override fun getCount() = folders.size
        override fun getItem(p: Int) = folders[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(pos: Int, convert: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            val holder: FolderHolder
            if (convert is LinearLayout && convert.tag is FolderHolder) {
                row = convert; holder = convert.tag as FolderHolder
            } else {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = rounded(card, 16)
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_folder)
                    setColorFilter(accent)
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    contentDescription = "ফোল্ডার"
                })
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), 0, 0, 0)
                }
                val name = TextView(this@MainActivity).apply {
                    textSize = 16f; setTextColor(textMain)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val count = TextView(this@MainActivity).apply {
                    textSize = 13f; setTextColor(textDim)
                }
                col.addView(name); col.addView(count)
                row.addView(col)
                holder = FolderHolder(name, count)
                row.tag = holder
            }
            holder.name.text = folders[pos].first
            holder.count.text = "${folders[pos].second}টি ভিডিও"
            return row
        }
    }

    inner class VideoAdapter : BaseAdapter() {
        var videos: List<VideoItem> = emptyList()
        override fun getCount() = videos.size
        override fun getItem(p: Int) = videos[p]
        override fun getItemId(p: Int) = videos[p].id
        override fun hasStableIds() = true
        override fun getView(pos: Int, convert: View?, parent: ViewGroup?): View {
            val v = videos[pos]
            val row: LinearLayout
            val holder: VideoHolder
            if (convert is LinearLayout && convert.tag is VideoHolder) {
                row = convert; holder = convert.tag as VideoHolder
            } else {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = rounded(card, 16)
                    setPadding(dp(10), dp(10), dp(12), dp(10))
                    gravity = Gravity.CENTER_VERTICAL
                }
                val thumb = ImageView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(104), dp(64))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(Color.parseColor("#23233A"), 10)
                }
                row.addView(thumb)
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                val title = TextView(this@MainActivity).apply {
                    textSize = 15f; setTextColor(textMain); maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val meta = TextView(this@MainActivity).apply {
                    textSize = 12f; setTextColor(textDim); setPadding(0, dp(4), 0, 0)
                }
                val resume = TextView(this@MainActivity).apply {
                    textSize = 12f; setTextColor(accent); setPadding(0, dp(3), 0, 0)
                }
                col.addView(title); col.addView(meta); col.addView(resume)
                row.addView(col)
                val star = ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_star)
                    setColorFilter(Color.parseColor("#FFB020"))
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                    contentDescription = "প্রিয়"
                }
                row.addView(star)
                holder = VideoHolder(thumb, title, meta, resume, star)
                row.tag = holder
            }
            // Bind (recycled rows get fully reset first).
            holder.title.text = v.title
            holder.meta.text = listOf(
                Logic.formatDuration(v.durationMs),
                Logic.resolutionLabel(v.width, v.height),
                if (v.width > 0) "${v.width}×${v.height}" else "",
                Logic.formatSize(v.size),
                v.folder
            ).filter { it.isNotBlank() }.joinToString(" • ")
            val resumePos = prefs.position(v.uriString)
            holder.resume.visibility = if (resumePos > 0) View.VISIBLE else View.GONE
            if (resumePos > 0) {
                holder.resume.text = "${Logic.formatDuration(resumePos)} থেকে শুরু হবে"
            }
            holder.star.visibility =
                if (prefs.isFavorite(v.uriString)) View.VISIBLE else View.GONE
            val thumb = holder.thumb
            thumb.tag = v.uriString
            val cached = thumbCache[v.uriString]
            if (cached != null) {
                thumb.clearColorFilter()
                thumb.setImageBitmap(cached)
            } else {
                thumb.setImageResource(R.drawable.ic_play)
                thumb.setColorFilter(accent)
                if (!thumbCache.containsKey(v.uriString) &&
                    thumbsInFlight.add(v.uriString)
                ) {
                    thread {
                        val bmp = Library.thumbnail(this@MainActivity, v.uriString)
                        thumbCache[v.uriString] = bmp
                        thumbsInFlight.remove(v.uriString)
                        if (bmp != null) runOnUiThread {
                            if (thumb.tag == v.uriString) {
                                thumb.clearColorFilter()
                                thumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
            return row
        }
    }
}
