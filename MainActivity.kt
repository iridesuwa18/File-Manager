package com.isaac.filemanager

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private val colPrimary = Color.parseColor("#1F3A5F")
    private val colSel = Color.parseColor("#2E6DA4")
    private val colSelRow = Color.parseColor("#D6E8FA")

    private val root: File = Environment.getExternalStorageDirectory()
    private var currentDir: File = root
    private var items: List<File> = emptyList()
    private val selected = LinkedHashSet<String>()

    private var sortMode = 0 // 0 name, 1 date, 2 size, 3 type
    private var sortAsc = true
    private var showHidden = false
    private var filter = ""

    private var clip: List<File> = emptyList()
    private var clipMove = false

    private val dateFmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())

    private lateinit var content: LinearLayout
    private lateinit var permView: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var selBar: HorizontalScrollView
    private lateinit var selCount: TextView
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private lateinit var pasteBar: LinearLayout
    private lateinit var pasteText: TextView
    private lateinit var adapter: FileAdapter

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = colPrimary
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        val ok = hasAccess()
        permView.visibility = if (ok) View.GONE else View.VISIBLE
        content.visibility = if (ok) View.VISIBLE else View.GONE
        if (ok) refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selected.isNotEmpty()) {
            clearSelection()
        } else if (canGoUp()) {
            goUp()
        } else {
            super.onBackPressed()
        }
    }

    // ---------------------------------------------------------------- permission

    private fun hasAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ), 1
            )
        }
    }

    // ---------------------------------------------------------------- UI helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun ripple(): Drawable? {
        val ta = theme.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        val d = ta.getDrawable(0)
        ta.recycle()
        return d
    }

    private fun tbtn(
        label: String,
        size: Float = 14f,
        color: Int = Color.WHITE,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = size
            setTextColor(color)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ripple()
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi() {
        val rootLayout = FrameLayout(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        // ---- top bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colPrimary)
        }
        topBar.addView(tbtn("⬆", 18f) { goUp() })
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.START
        }
        topBar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f))
        topBar.addView(tbtn("⇅", 18f) { sortDialog() })
        val menuBtn = tbtn("⋮", 20f) {}
        menuBtn.setOnClickListener { showMenu(menuBtn) }
        topBar.addView(menuBtn)
        content.addView(topBar, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- selection bar
        selBar = HorizontalScrollView(this).apply {
            setBackgroundColor(colSel)
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
        }
        val selRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selRow.addView(tbtn("✕", 16f) { clearSelection() })
        selCount = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(4), 0, dp(10), 0)
        }
        selRow.addView(selCount)
        selRow.addView(tbtn("Copy") { startClip(false) })
        selRow.addView(tbtn("Move") { startClip(true) })
        selRow.addView(tbtn("Delete") { confirmDelete() })
        selRow.addView(tbtn("Rename") { renameSingle() })
        selRow.addView(tbtn("Batch rename") { batchRenameDialog() })
        selRow.addView(tbtn("Share") { shareSelected() })
        selRow.addView(tbtn("All") { selectAll() })
        selBar.addView(selRow)
        content.addView(selBar, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- list
        val frame = FrameLayout(this)
        listView = ListView(this).apply {
            divider = ColorDrawable(Color.parseColor("#E6E6E6"))
            dividerHeight = 1
            isFastScrollEnabled = true
        }
        adapter = FileAdapter()
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ ->
            if (pos in items.indices) onRowClick(items[pos])
        }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            if (pos in items.indices) toggle(items[pos])
            true
        }
        emptyView = TextView(this).apply {
            text = "Empty folder"
            gravity = Gravity.CENTER
            setTextColor(Color.GRAY)
            visibility = View.GONE
        }
        frame.addView(listView, FrameLayout.LayoutParams(MATCH, MATCH))
        frame.addView(emptyView, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(frame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // ---- paste bar
        pasteBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FFE9A8"))
            setPadding(dp(12), 0, 0, 0)
            visibility = View.GONE
        }
        pasteText = TextView(this).apply {
            setTextColor(Color.BLACK)
            textSize = 14f
        }
        pasteBar.addView(pasteText, LinearLayout.LayoutParams(0, WRAP, 1f))
        pasteBar.addView(tbtn("Paste here", color = Color.BLACK) { doPaste() })
        pasteBar.addView(tbtn("Cancel", color = Color.BLACK) {
            clip = emptyList()
            updatePasteBar()
        })
        content.addView(pasteBar, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- permission screen
        permView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        permView.addView(TextView(this).apply {
            text = "File Manager needs access to all files on your device so it can browse, move and rename them."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setPadding(0, 0, 0, dp(20))
        })
        permView.addView(Button(this).apply {
            text = "Grant access"
            setOnClickListener { requestAccess() }
        })

        rootLayout.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        rootLayout.addView(permView, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(rootLayout)
    }

    // ---------------------------------------------------------------- list adapter

    private inner class FileAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val f = items[position]
            val row = (convertView as? LinearLayout) ?: makeRow()
            val icon = row.getChildAt(0) as TextView
            val col = row.getChildAt(1) as LinearLayout
            val name = col.getChildAt(0) as TextView
            val info = col.getChildAt(1) as TextView
            val cb = row.getChildAt(2) as CheckBox

            val isSel = selected.contains(f.absolutePath)
            val selecting = selected.isNotEmpty()

            icon.text = iconFor(f)
            name.text = f.name
            val date = dateFmt.format(Date(f.lastModified()))
            info.text = if (f.isDirectory) {
                val n = f.list()?.size ?: 0
                "$n items  ·  $date"
            } else {
                "${fmtSize(f.length())}  ·  $date"
            }
            cb.visibility = if (selecting) View.VISIBLE else View.GONE
            cb.isChecked = isSel
            row.setBackgroundColor(if (isSel) colSelRow else Color.TRANSPARENT)
            return row
        }
    }

    private fun makeRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        row.addView(TextView(this).apply {
            textSize = 26f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(44), WRAP))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            textSize = 16f
            setTextColor(Color.BLACK)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            textSize = 12f
            setTextColor(Color.GRAY)
        })
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))

        row.addView(CheckBox(this).apply {
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        })
        return row
    }

    private fun iconFor(f: File): String {
        if (f.isDirectory) return "📁"
        return when (f.extension.lowercase()) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic" -> "🖼️"
            "mp4", "mkv", "mov", "avi", "webm", "3gp" -> "🎬"
            "mp3", "wav", "m4a", "flac", "ogg", "aac" -> "🎵"
            "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx" -> "📄"
            "zip", "rar", "7z", "tar", "gz" -> "🗜️"
            "apk" -> "📦"
            else -> "📃"
        }
    }

    private fun fmtSize(b: Long): String {
        if (b < 1024) return "$b B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = b.toDouble()
        var i = -1
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024
            i++
        }
        return String.format(Locale.US, "%.1f %s", v, units[i])
    }

    // ---------------------------------------------------------------- listing / navigation

    private fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var si = i
                while (si < a.length && a[si].isDigit()) si++
                var sj = j
                while (sj < b.length && b[sj].isDigit()) sj++
                val na = a.substring(i, si).trimStart('0')
                val nb = b.substring(j, sj).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = si
                j = sj
            } else {
                if (ca != cb) return ca.compareTo(cb)
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    private fun refresh() {
        val all = currentDir.listFiles()?.toList() ?: emptyList()
        var list = all.filter { showHidden || !it.name.startsWith(".") }
        if (filter.isNotEmpty()) list = list.filter { it.name.contains(filter, ignoreCase = true) }

        val base: Comparator<File> = when (sortMode) {
            1 -> compareBy<File> { it.lastModified() }
            2 -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
            3 -> compareBy<File>({ it.extension.lowercase() }, { it.name.lowercase() })
            else -> Comparator<File> { a, b -> naturalCompare(a.name.lowercase(), b.name.lowercase()) }
        }
        val dirsFirst = compareByDescending<File> { it.isDirectory }
        items = list.sortedWith(dirsFirst.then(if (sortAsc) base else base.reversed()))

        val paths = items.map { it.absolutePath }.toSet()
        selected.retainAll(paths)

        val p = currentDir.absolutePath.replaceFirst(root.absolutePath, "Internal storage")
        titleView.text = if (filter.isNotEmpty()) "$p   🔎 $filter" else p
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        updateSelUi()
        updatePasteBar()
    }

    private fun openDir(d: File) {
        currentDir = d
        selected.clear()
        filter = ""
        refresh()
        listView.setSelection(0)
    }

    private fun canGoUp(): Boolean {
        if (currentDir.absolutePath == root.absolutePath) return false
        val p = currentDir.parentFile ?: return false
        return p.listFiles() != null
    }

    private fun goUp() {
        if (canGoUp()) openDir(currentDir.parentFile!!) else toast("Top of storage")
    }

    private fun onRowClick(f: File) {
        if (selected.isNotEmpty()) {
            toggle(f)
        } else if (f.isDirectory) {
            openDir(f)
        } else {
            openFile(f)
        }
    }

    private fun openFile(f: File) {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        try {
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uriFor(f), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            toast("No app can open this file")
        }
    }

    private fun uriFor(f: File): Uri =
        FileProvider.getUriForFile(this, "$packageName.fileprovider", f)

    // ---------------------------------------------------------------- selection

    private fun toggle(f: File) {
        val p = f.absolutePath
        if (!selected.remove(p)) selected.add(p)
        updateSelUi()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selected.clear()
        updateSelUi()
        adapter.notifyDataSetChanged()
    }

    private fun selectAll() {
        items.forEach { selected.add(it.absolutePath) }
        updateSelUi()
        adapter.notifyDataSetChanged()
    }

    private fun selectedFiles(): List<File> = items.filter { selected.contains(it.absolutePath) }

    private fun updateSelUi() {
        val sel = selected.isNotEmpty()
        topBar.visibility = if (sel) View.GONE else View.VISIBLE
        selBar.visibility = if (sel) View.VISIBLE else View.GONE
        selCount.text = "${selected.size} selected"
    }

    private fun updatePasteBar() {
        if (clip.isEmpty()) {
            pasteBar.visibility = View.GONE
        } else {
            pasteBar.visibility = View.VISIBLE
            pasteText.text = "${clip.size} item(s) to ${if (clipMove) "move" else "copy"}"
        }
    }

    // ---------------------------------------------------------------- menus & dialogs

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "New folder")
        pm.menu.add(0, 2, 1, "Select all")
        pm.menu.add(0, 3, 2, "Go to…")
        pm.menu.add(0, 4, 3, "Filter this folder…")
        pm.menu.add(0, 5, 4, if (showHidden) "Hide hidden files" else "Show hidden files")
        pm.menu.add(0, 6, 5, "Refresh")
        pm.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> newFolder()
                2 -> selectAll()
                3 -> gotoDialog()
                4 -> filterDialog()
                5 -> {
                    showHidden = !showHidden
                    refresh()
                }
                6 -> refresh()
            }
            true
        }
        pm.show()
    }

    private fun sortDialog() {
        val names = arrayOf("Name", "Date modified", "Size", "Type")
        AlertDialog.Builder(this)
            .setTitle("Sort by (tap again to reverse)")
            .setSingleChoiceItems(names, sortMode) { d, which ->
                if (which == sortMode) {
                    sortAsc = !sortAsc
                } else {
                    sortMode = which
                    sortAsc = (which == 0 || which == 3)
                }
                d.dismiss()
                refresh()
            }
            .show()
    }

    private fun gotoDialog() {
        val places = ArrayList<Pair<String, File>>()
        places.add("Internal storage" to root)
        listOf("Download", "DCIM", "Pictures", "Movies", "Music", "Documents").forEach {
            places.add(it to File(root, it))
        }
        File("/storage").listFiles()
            ?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() }
            ?.forEach { places.add("SD card / USB (${it.name})" to it) }

        AlertDialog.Builder(this)
            .setTitle("Go to")
            .setItems(places.map { it.first }.toTypedArray()) { _, w ->
                val d = places[w].second
                if (d.isDirectory) openDir(d) else toast("Folder not found")
            }
            .show()
    }

    private fun filterDialog() {
        promptText("Filter by name (empty = clear)", filter) { t ->
            filter = t
            refresh()
        }
    }

    private fun promptText(title: String, initial: String, selEnd: Int = -1, ok: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(initial)
            setSingleLine(true)
        }
        if (selEnd >= 0) et.setSelection(0, selEnd.coerceAtMost(initial.length))
        else et.setSelection(initial.length)
        val pad = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(et)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(pad)
            .setPositiveButton("OK") { _, _ -> ok(et.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun newFolder() {
        promptText("New folder", "") { n ->
            if (n.isEmpty() || n.contains('/')) {
                toast("Invalid name")
            } else {
                val d = File(currentDir, n)
                if (d.exists()) toast("Already exists")
                else if (d.mkdirs()) refresh()
                else toast("Could not create folder")
            }
        }
    }

    // ---------------------------------------------------------------- background work

    private fun runBg(msg: String, work: () -> String) {
        val dlg = AlertDialog.Builder(this).setMessage(msg).setCancelable(false).create()
        dlg.show()
        Thread {
            val result = try {
                work()
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
            runOnUiThread {
                try {
                    dlg.dismiss()
                } catch (e: Exception) {
                }
                toast(result)
                selected.clear()
                refresh()
            }
        }.start()
    }

    // ---------------------------------------------------------------- copy / move / delete

    private fun startClip(move: Boolean) {
        clip = selectedFiles()
        clipMove = move
        selected.clear()
        updateSelUi()
        adapter.notifyDataSetChanged()
        updatePasteBar()
        toast("Open the destination folder, then tap Paste here")
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (f.exists()) {
            f = File(dir, "$base ($n)$ext")
            n++
        }
        return f
    }

    private fun copyRec(src: File, dst: File) {
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { copyRec(it, File(dst, it.name)) }
        } else {
            src.copyTo(dst, overwrite = false)
        }
        dst.setLastModified(src.lastModified())
    }

    private fun doPaste() {
        val toPaste = clip
        val move = clipMove
        val dest = currentDir
        clip = emptyList()
        updatePasteBar()
        runBg(if (move) "Moving…" else "Copying…") {
            var ok = 0
            var fail = 0
            for (src in toPaste) {
                try {
                    val srcPath = src.canonicalPath
                    val destPath = dest.canonicalPath
                    if (src.isDirectory && (destPath + "/").startsWith(srcPath + "/")) {
                        fail++
                        continue
                    }
                    if (move && src.parentFile?.canonicalPath == destPath) continue
                    val target = uniqueFile(dest, src.name)
                    if (move) {
                        if (!src.renameTo(target)) {
                            copyRec(src, target)
                            src.deleteRecursively()
                        }
                    } else {
                        copyRec(src, target)
                    }
                    ok++
                } catch (e: Exception) {
                    fail++
                }
            }
            "$ok done" + (if (fail > 0) ", $fail failed" else "")
        }
    }

    private fun confirmDelete() {
        val fs = selectedFiles()
        if (fs.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Delete ${fs.size} item(s)?")
            .setMessage("This can't be undone.")
            .setPositiveButton("Delete") { _, _ ->
                runBg("Deleting…") {
                    var ok = 0
                    for (f in fs) {
                        if (f.deleteRecursively()) ok++
                    }
                    "Deleted $ok of ${fs.size}"
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shareSelected() {
        val fs = selectedFiles().filter { it.isFile }
        if (fs.isEmpty()) {
            toast("Select files to share")
            return
        }
        try {
            val uris = ArrayList<Uri>(fs.map { uriFor(it) })
            val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share"))
        } catch (e: Exception) {
            toast("Could not share: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- rename

    private fun renameSingle() {
        val fs = selectedFiles()
        if (fs.size != 1) {
            toast("Select exactly one item (use Batch rename for many)")
            return
        }
        val f = fs.first()
        val stem = if (f.isFile) f.nameWithoutExtension else f.name
        promptText("Rename", f.name, stem.length) { n ->
            if (n.isEmpty() || n.contains('/')) {
                toast("Invalid name")
            } else {
                val t = File(f.parentFile, n)
                if (t.exists() && n != f.name) {
                    toast("Name already exists")
                } else if (f.renameTo(t)) {
                    toast("Renamed")
                    selected.clear()
                    refresh()
                } else {
                    toast("Rename failed")
                }
            }
        }
    }

    private fun EditText.onChange(cb: () -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                cb()
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    private fun batchRenameDialog() {
        val files = selectedFiles()
        if (files.isEmpty()) return
        val ctx = this

        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        fun label(t: String) {
            col.addView(TextView(ctx).apply {
                text = t
                textSize = 12f
                setTextColor(Color.GRAY)
                setPadding(0, dp(10), 0, 0)
            })
        }

        fun field(initial: String, numeric: Boolean): EditText {
            val e = EditText(ctx).apply {
                setText(initial)
                setSingleLine(true)
            }
            if (numeric) e.inputType = InputType.TYPE_CLASS_NUMBER
            col.addView(e)
            return e
        }

        label("New name (same for all)")
        val baseEt = field(files.first().nameWithoutExtension, false)
        label("Separator between name and number (can be empty)")
        val sepEt = field("_", false)
        label("Start at")
        val startEt = field("1", true)
        label("Minimum digits (3 gives 001, 002, ...)")
        val digitsEt = field("3", true)
        label("Order")
        val orderSp = Spinner(ctx)
        orderSp.adapter = ArrayAdapter(
            ctx, android.R.layout.simple_spinner_dropdown_item,
            arrayOf("As listed", "Name (A-Z)", "Date, oldest first", "Date, newest first", "Size, smallest first")
        )
        col.addView(orderSp)
        val keepCb = CheckBox(ctx).apply {
            text = "Keep file extension"
            isChecked = true
        }
        col.addView(keepCb)
        label("Preview")
        val preview = TextView(ctx).apply {
            textSize = 13f
            setTextColor(Color.BLACK)
            typeface = Typeface.MONOSPACE
        }
        col.addView(preview)

        fun plan(): List<Pair<File, String>> {
            val base = baseEt.text.toString()
            val sep = sepEt.text.toString()
            val start = startEt.text.toString().toIntOrNull() ?: 1
            val digits = digitsEt.text.toString().toIntOrNull() ?: 3
            val ordered: List<File> = when (orderSp.selectedItemPosition) {
                1 -> files.sortedWith(Comparator<File> { a, b ->
                    naturalCompare(a.name.lowercase(), b.name.lowercase())
                })
                2 -> files.sortedBy { it.lastModified() }
                3 -> files.sortedByDescending { it.lastModified() }
                4 -> files.sortedBy { it.length() }
                else -> files
            }
            val width = maxOf(digits, (start + ordered.size - 1).toString().length)
            return ordered.mapIndexed { i, f ->
                val num = (start + i).toString().padStart(width, '0')
                val ext = if (keepCb.isChecked && f.isFile && f.extension.isNotEmpty()) "." + f.extension else ""
                f to (base + sep + num + ext)
            }
        }

        fun updatePreview() {
            val p = plan()
            val sb = StringBuilder()
            p.take(3).forEach { sb.append(it.first.name).append("\n  -> ").append(it.second).append("\n") }
            if (p.size > 4) sb.append("...\n")
            if (p.size > 3) {
                val l = p.last()
                sb.append(l.first.name).append("\n  -> ").append(l.second)
            }
            preview.text = sb.toString().trimEnd()
        }

        baseEt.onChange { updatePreview() }
        sepEt.onChange { updatePreview() }
        startEt.onChange { updatePreview() }
        digitsEt.onChange { updatePreview() }
        keepCb.setOnCheckedChangeListener { _, _ -> updatePreview() }
        orderSp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                updatePreview()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        updatePreview()

        val sv = ScrollView(ctx).apply { addView(col) }
        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Batch rename ${files.size} items")
            .setView(sv)
            .setPositiveButton("Rename", null)
            .setNegativeButton("Cancel", null)
            .create()
        dlg.show()

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = plan()
            if (p.any { it.second.isBlank() || it.second.contains('/') }) {
                toast("Invalid name")
                return@setOnClickListener
            }
            val dir = files.first().parentFile
            if (dir == null) {
                toast("Cannot rename here")
                return@setOnClickListener
            }
            val selPaths = files.map { it.absolutePath }.toSet()
            val clash = p.firstOrNull {
                val t = File(dir, it.second)
                t.exists() && !selPaths.contains(t.absolutePath)
            }
            if (clash != null) {
                toast("\"${clash.second}\" already exists in this folder")
                return@setOnClickListener
            }
            dlg.dismiss()
            runBg("Renaming…") { applyBatchRename(dir, p) }
        }
    }

    // Two-phase rename (via hidden temp names) so overlapping names never collide.
    // If anything fails, everything is put back the way it was.
    private fun applyBatchRename(dir: File, p: List<Pair<File, String>>): String {
        val temps = ArrayList<File>()
        var finalDone = 0
        try {
            val stamp = System.nanoTime()
            p.forEachIndexed { i, pr ->
                val t = File(dir, ".rn_${stamp}_$i")
                if (!pr.first.renameTo(t)) throw Exception("Could not rename ${pr.first.name}")
                temps.add(t)
            }
            p.forEachIndexed { i, pr ->
                val target = File(dir, pr.second)
                if (!temps[i].renameTo(target)) throw Exception("Could not rename to ${pr.second}")
                finalDone++
            }
            return "Renamed ${p.size} items"
        } catch (e: Exception) {
            for (i in 0 until finalDone) {
                File(dir, p[i].second).renameTo(p[i].first)
            }
            for (i in finalDone until temps.size) {
                if (temps[i].exists()) temps[i].renameTo(p[i].first)
            }
            return "Failed: ${e.message}. Nothing was changed."
        }
    }
}
