package com.cliproid.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cliproid.app.R
import com.cliproid.app.data.ClipCategory
import com.cliproid.app.data.ClipClassifier
import com.cliproid.app.data.ClipDatabase
import com.cliproid.app.data.ClipItem
import com.cliproid.app.data.Prefs
import com.cliproid.app.databinding.ActivityMainBinding
import com.cliproid.app.export.ClipExporter
import com.cliproid.app.service.ClipboardMonitorService
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: ClipDatabase
    private lateinit var prefs: Prefs
    private lateinit var adapter: ClipAdapter

    private var selectedCategory: ClipCategory = ClipCategory.ALL
    private var searchQuery: String = ""
    private var searchJob: Job? = null

    private val loadedItems = ArrayList<ClipItem>()
    private var isLoadingPage = false
    private var hasMorePages = true

    private var pendingSaveCategory: ClipCategory = ClipCategory.ALL
    private var pendingSaveFormat: ClipExporter.Format = ClipExporter.Format.TXT

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        ClipboardMonitorService.start(this)
    }

    private val saveDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri != null) {
            exportToDocumentUri(uri, pendingSaveCategory, pendingSaveFormat)
        }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importFromJsonUri(uri)
        }
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_CODE) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    toast("تم تفعيل صلاحية Shizuku بنجاح")
                    ClipboardMonitorService.start(this, reattach = true)
                } else {
                    toast("تم رفض صلاحية Shizuku")
                }
                updateShizukuBanner()
            }
        }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            updateShizukuBanner()
            ClipboardMonitorService.start(this, reattach = true)
        }
    }

    private val shizukuDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { updateShizukuBanner() }
    }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ClipboardMonitorService.ACTION_CLIP_SAVED -> reloadAll()
                ClipboardMonitorService.ACTION_STATE_CHANGED -> updateShizukuBanner()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = ClipDatabase.getInstance(this)
        prefs = Prefs(this)

        setupRecyclerView()
        setupSearch()
        setupHeaderActions()

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
        Shizuku.addBinderDeadListener(shizukuDeadListener)

        ensureNotificationAndStartService()
        updateShizukuBanner()
        reloadAll()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(ClipboardMonitorService.ACTION_CLIP_SAVED)
            addAction(ClipboardMonitorService.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            serviceReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        updateShizukuBanner()
        reloadAll()
    }

    override fun onResume() {
        super.onResume()
        updateShizukuBanner()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(serviceReceiver) }
        super.onStop()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        Shizuku.removeBinderDeadListener(shizukuDeadListener)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // Extra safety net: grab current clipboard when app is opened even if Shizuku wasn't started yet
            captureForegroundClipboard()
        }
    }

    private fun setupRecyclerView() {
        adapter = ClipAdapter(
            onCopy = { item -> copyToClipboard(item.content) },
            onOpenDetail = { item -> showItemDetailDialog(item) },
            onOpenLink = { url -> openUrl(url) },
            onTogglePin = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.togglePin(item.id)
                    withContext(Dispatchers.Main) { reloadAll() }
                }
            },
            onDelete = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.delete(item.id)
                    withContext(Dispatchers.Main) { reloadAll() }
                }
            }
        )

        val lm = LinearLayoutManager(this)
        binding.recyclerClips.layoutManager = lm
        binding.recyclerClips.adapter = adapter
        binding.recyclerClips.itemAnimator = null // Snappier on slow Galaxy A13

        binding.recyclerClips.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingPage || !hasMorePages) return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (lastVisible >= total - 10) {
                    loadNextPage()
                }
            }
        })
    }

    private fun setupSearch() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(180)
                    searchQuery = q
                    reloadListOnly()
                }
            }
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
        }
    }

    private fun setupHeaderActions() {
        binding.btnExport.setOnClickListener { showExportDialog() }
        binding.btnMore.setOnClickListener { anchor -> showMoreMenu(anchor) }
    }

    private fun ensureNotificationAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ClipboardMonitorService.start(this)
        }
    }

    private fun updateShizukuBanner() {
        val shizukuInstalled = isPackageInstalled(SHIZUKU_PACKAGE)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val hasPermission = binderAlive && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val serviceState = ClipboardMonitorService.currentState

        when {
            !shizukuInstalled -> {
                setBannerStyle(R.color.status_err_bg, R.color.status_err_text)
                binding.tvShizukuStatus.text = "تطبيق شيزوكو غير مثبت — ثبّته لتشغيل النسخ التلقائي"
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "تحميل"
                binding.btnShizukuAction.setOnClickListener {
                    openUrl("https://shizuku.rikka.app/download/")
                }
            }

            !binderAlive -> {
                setBannerStyle(R.color.status_warn_bg, R.color.status_warn_text)
                binding.tvShizukuStatus.text = "شيزوكو متوقف — افتحه واضغط تشغيل لتفعيل الخلفية"
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "فتح شيزوكو"
                binding.btnShizukuAction.setOnClickListener {
                    val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                    if (launch != null) startActivity(launch)
                }
            }

            !hasPermission -> {
                setBannerStyle(R.color.status_warn_bg, R.color.status_warn_text)
                binding.tvShizukuStatus.text = "شيزوكو شغال — اضغط للسماح للتطبيق بالعمل"
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "السماح"
                binding.btnShizukuAction.setOnClickListener {
                    runCatching { Shizuku.requestPermission(SHIZUKU_PERMISSION_CODE) }
                        .onFailure { toast("فشل طلب الصلاحية: ${it.message}") }
                }
            }

            serviceState == ClipboardMonitorService.MonitorState.ERROR -> {
                setBannerStyle(R.color.status_err_bg, R.color.status_err_text)
                binding.tvShizukuStatus.text =
                    "خطأ في الاتصال: ${ClipboardMonitorService.currentError ?: "غير معروف"}"
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "إعادة"
                binding.btnShizukuAction.setOnClickListener {
                    ClipboardMonitorService.start(this, reattach = true)
                }
            }

            else -> {
                setBannerStyle(R.color.status_ok_bg, R.color.status_ok_text)
                binding.tvShizukuStatus.text = "● شيزوكو متصل — المراقبة التلقائية شغالة في الخلفية"
                binding.btnShizukuAction.visibility = View.GONE
                if (serviceState != ClipboardMonitorService.MonitorState.ACTIVE) {
                    ClipboardMonitorService.start(this, reattach = true)
                }
            }
        }
    }

    private fun setBannerStyle(bgRes: Int, textRes: Int) {
        binding.bannerShizuku.backgroundTintList =
            ContextCompat.getColorStateList(this, bgRes)
        binding.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, textRes))
    }

    private fun captureForegroundClipboard() {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount <= 0) return

        if (prefs.skipSensitive) {
            val isSensitive = clip.description?.extras?.getBoolean(
                "android.content.extra.IS_SENSITIVE",
                false
            ) == true
            if (isSensitive) return
        }

        val text = clip.getItemAt(0)?.text?.toString()
            ?: runCatching { clip.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return

        lifecycleScope.launch(Dispatchers.IO) {
            val saved = db.insertOrBump(trimmed, prefs.deduplicate)
            if (saved) {
                withContext(Dispatchers.Main) { reloadAll() }
            }
        }
    }

    private fun reloadAll() {
        lifecycleScope.launch {
            val counts = withContext(Dispatchers.IO) { db.getCategoryCounts() }
            val total = counts[ClipCategory.ALL] ?: 0
            binding.tvTotalCount.text = total.toString()
            rebuildCategoryChips(counts)
            reloadListOnly()
        }
    }

    private fun rebuildCategoryChips(counts: Map<ClipCategory, Int>) {
        // If current selected category became empty, fall back to ALL
        if (selectedCategory != ClipCategory.ALL && (counts[selectedCategory] ?: 0) == 0) {
            selectedCategory = ClipCategory.ALL
        }

        val group = binding.chipGroupCategories
        group.setOnCheckedStateChangeListener(null)
        group.removeAllViews()

        val ordered = ClipCategory.entries.filter { cat ->
            cat == ClipCategory.ALL || (counts[cat] ?: 0) > 0
        }

        for (cat in ordered) {
            val count = counts[cat] ?: 0
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = "${cat.label} ($count)"
                tag = cat
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = (cat == selectedCategory)
                setChipBackgroundColorResource(
                    if (cat == selectedCategory) R.color.accent_soft else R.color.bg_surface
                )
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setChipStrokeColorResource(
                    if (cat == selectedCategory) R.color.accent else R.color.stroke_subtle
                )
                chipStrokeWidth = resources.displayMetrics.density
            }
            group.addView(chip)
        }

        group.setOnCheckedStateChangeListener { chipGroup, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val chip = chipGroup.findViewById<Chip>(checkedId) ?: return@setOnCheckedStateChangeListener
            val cat = chip.tag as? ClipCategory ?: return@setOnCheckedStateChangeListener
            if (cat != selectedCategory) {
                selectedCategory = cat
                updateChipStyles(chipGroup)
                reloadListOnly()
            }
        }
    }

    private fun updateChipStyles(group: com.google.android.material.chip.ChipGroup) {
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip ?: continue
            val isSelected = chip.tag == selectedCategory
            chip.setChipBackgroundColorResource(
                if (isSelected) R.color.accent_soft else R.color.bg_surface
            )
            chip.setChipStrokeColorResource(
                if (isSelected) R.color.accent else R.color.stroke_subtle
            )
        }
    }

    private fun reloadListOnly() {
        loadedItems.clear()
        hasMorePages = true
        isLoadingPage = false
        loadNextPage(scrollToTop = true)
    }

    private fun loadNextPage(scrollToTop: Boolean = false) {
        if (isLoadingPage || !hasMorePages) return
        isLoadingPage = true
        val offset = loadedItems.size
        val cat = selectedCategory
        val query = searchQuery

        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                db.query(cat, query, PAGE_SIZE, offset)
            }
            if (cat != selectedCategory || query != searchQuery) {
                isLoadingPage = false
                return@launch
            }

            if (page.size < PAGE_SIZE) {
                hasMorePages = false
            }
            loadedItems.addAll(page)
            adapter.submitList(loadedItems.toList()) {
                if (scrollToTop && loadedItems.isNotEmpty()) {
                    binding.recyclerClips.scrollToPosition(0)
                }
            }
            binding.emptyView.visibility = if (loadedItems.isEmpty()) View.VISIBLE else View.GONE
            isLoadingPage = false
        }
    }

    private fun copyToClipboard(text: String) {
        ClipboardMonitorService.markSelfCopied(text)
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Cliproid", text))
        toast("تم النسخ")
    }

    private fun showItemDetailDialog(item: ClipItem) {
        val url = ClipClassifier.extractFirstUrl(item.content)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(item.category.label)
            .setMessage(item.content)
            .setPositiveButton("نسخ") { _, _ -> copyToClipboard(item.content) }
            .setNeutralButton("مشاركة") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, item.content)
                }
                startActivity(Intent.createChooser(share, "مشاركة النسخة"))
            }

        if (url != null) {
            builder.setNegativeButton("فتح الرابط") { _, _ -> openUrl(url) }
        } else {
            builder.setNegativeButton("إغلاق", null)
        }

        val dialog = builder.show()
        dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun showExportDialog() {
        val currentCat = selectedCategory
        val scopes = if (currentCat == ClipCategory.ALL) {
            arrayOf("كل الهيستوري")
        } else {
            arrayOf("كل الهيستوري", "التصنيف الحالي فقط (${currentCat.label})")
        }
        var chosenScope = 0

        val formats = ClipExporter.Format.entries.toTypedArray()
        val formatLabels = formats.map { it.label }.toTypedArray()

        if (scopes.size > 1) {
            MaterialAlertDialogBuilder(this)
                .setTitle("تصدير وإرسال الهيستوري")
                .setSingleChoiceItems(scopes, 0) { _, which -> chosenScope = which }
                .setPositiveButton("التالي") { _, _ ->
                    val targetCat = if (chosenScope == 0) ClipCategory.ALL else currentCat
                    showFormatAndActionDialog(targetCat, formats, formatLabels)
                }
                .setNegativeButton("إلغاء", null)
                .show()
        } else {
            showFormatAndActionDialog(ClipCategory.ALL, formats, formatLabels)
        }
    }

    private fun showFormatAndActionDialog(
        category: ClipCategory,
        formats: Array<ClipExporter.Format>,
        formatLabels: Array<String>
    ) {
        var chosenFormatIndex = 0
        MaterialAlertDialogBuilder(this)
            .setTitle("اختر صيغة التصدير (${category.label})")
            .setSingleChoiceItems(formatLabels, 0) { _, which -> chosenFormatIndex = which }
            .setPositiveButton("مشاركة مباشرة") { _, _ ->
                shareExportFile(category, formats[chosenFormatIndex])
            }
            .setNeutralButton("حفظ على الموبايل") { _, _ ->
                pendingSaveCategory = category
                pendingSaveFormat = formats[chosenFormatIndex]
                saveDocumentLauncher.launch(
                    ClipExporter.suggestedFileName(category, pendingSaveFormat)
                )
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun shareExportFile(category: ClipCategory, format: ClipExporter.Format) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ClipExporter.exportToCacheFile(this@MainActivity, db, category, format) }
            }
            result.onSuccess { (file, count) ->
                if (count == 0) {
                    toast("مفيش نسخ للتصدير")
                    return@onSuccess
                }
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    file
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = format.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Cliproid Export ($count)")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "إرسال $count نسخة"))
            }.onFailure {
                toast("فشل التصدير: ${it.message}")
            }
        }
    }

    private fun exportToDocumentUri(
        uri: Uri,
        category: ClipCategory,
        format: ClipExporter.Format
    ) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        ClipExporter.exportToStream(db, category, format, os)
                    } ?: 0
                }
            }
            result.onSuccess { count ->
                toast("تم حفظ $count نسخة بنجاح")
            }.onFailure {
                toast("فشل الحفظ: ${it.message}")
            }
        }
    }

    private fun importFromJsonUri(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val items = contentResolver.openInputStream(uri)?.use {
                        ClipExporter.parseJsonBackup(it)
                    }.orEmpty()
                    db.importItems(items)
                }
            }
            result.onSuccess { imported ->
                toast("تم استيراد $imported نسخة جديدة")
                reloadAll()
            }.onFailure {
                toast("فشل الاستيراد: تأكد إن الملف JSON من Cliproid")
            }
        }
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val skipMark = if (prefs.skipSensitive) "✓ " else ""
        val dedupMark = if (prefs.deduplicate) "✓ " else ""

        menu.menu.add(0, 1, 0, "استيراد نسخة احتياطية (JSON)")
        menu.menu.add(0, 2, 1, "${skipMark}تجاهل الباسوردات الحساسة")
        menu.menu.add(0, 3, 2, "${dedupMark}منع التكرار")
        menu.menu.add(0, 4, 3, "استثناء البطارية (مهم لسامسونج)")
        menu.menu.add(0, 5, 4, "إعادة تصنيف الكل")
        menu.menu.add(0, 6, 5, "مسح الكل")

        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                2 -> {
                    prefs.skipSensitive = !prefs.skipSensitive
                    toast(if (prefs.skipSensitive) "سيتم تجاهل الباسوردات الحساسة" else "سيتم حفظ كل النصوص")
                }
                3 -> {
                    prefs.deduplicate = !prefs.deduplicate
                    toast(if (prefs.deduplicate) "تم تفعيل منع التكرار" else "تم إيقاف منع التكرار")
                }
                4 -> openBatteryOptimizationSettings()
                5 -> {
                    lifecycleScope.launch {
                        val updated = withContext(Dispatchers.IO) { db.reclassifyAll() }
                        toast("تم تحديث تصنيف $updated عنصر")
                        reloadAll()
                    }
                }
                6 -> confirmClearAll()
            }
            true
        }
        menu.show()
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(intent) }.onFailure { openAppSettings() }
        } else {
            toast("التطبيق مستثنى بالفعل من توفير البطارية ✓")
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }
    }

    private fun confirmClearAll() {
        val target = selectedCategory
        val msg = if (target == ClipCategory.ALL) {
            "هل أنت متأكد من مسح كل هيستوري الكليببورد نهائياً؟"
        } else {
            "هل أنت متأكد من مسح كل العناصر داخل (${target.label})؟"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تأكيد المسح")
            .setMessage(msg)
            .setPositiveButton("مسح") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.clearCategory(target)
                    withContext(Dispatchers.Main) {
                        toast("تم المسح")
                        reloadAll()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            toast("تعذر فتح الرابط")
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return runCatching {
            packageManager.getPackageInfo(pkg, 0)
            true
        }.getOrDefault(false)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PERMISSION_CODE = 1001
        private const val PAGE_SIZE = 50
    }
}
