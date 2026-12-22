package com.quickpos.app

import android.app.Application
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quickpos.app.data.BarcodeCacheImportPlan
import com.quickpos.app.data.BatchDeletePlan
import com.quickpos.app.data.CatalogFilter
import com.quickpos.app.data.ImportPlan
import com.quickpos.app.data.Repository
import com.quickpos.app.data.StoreFiles
import com.quickpos.app.data.UNNAMED_PRODUCT
import com.quickpos.app.data.add
import com.quickpos.app.data.addManual
import com.quickpos.app.data.batch
import com.quickpos.app.data.cents
import com.quickpos.app.data.checkout
import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.ManualItem
import com.quickpos.app.data.db.Pending
import com.quickpos.app.data.db.Prefs
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.db.StoreDb
import com.quickpos.app.data.defaultName
import com.quickpos.app.data.enqueue
import com.quickpos.app.data.money
import com.quickpos.app.data.seedDefaultQuickItemsIfNeeded
import com.quickpos.app.data.validCode
import com.quickpos.app.lookup.LookupCoordinator
import com.quickpos.app.lookup.LookupItem
import com.quickpos.app.lookup.LookupLog
import com.quickpos.app.lookup.LookupResult
import com.quickpos.app.lookup.LookupSettings
import com.quickpos.app.lookup.LookupSource
import com.quickpos.app.lookup.toLookupItem
import com.quickpos.app.scanner.ScanGate
import com.quickpos.app.sync.AutoSyncState
import com.quickpos.app.sync.SyncPlan
import com.quickpos.app.sync.WebDavCoordinator
import com.quickpos.app.sync.WebDavProvider
import com.quickpos.app.sync.WebDavSettings
import com.quickpos.app.sync.applySyncPlan
import com.quickpos.app.sync.planSync
import com.quickpos.app.ui.catalog.GoodsSelectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Page { POS, GOODS, HISTORY, SETTINGS, ENTRY, BATCH, LOCATE, CATEGORIES, QUICK_ITEMS }
enum class Panel { NONE, EDIT, QUICK, MANUAL, SEARCH, QUANTITY, MANUAL_QTY, CLEAR, DELETE, BATCH_DELETE, IMPORT, CACHE_IMPORT, RESTORE, SYNC_IMPORT }

internal enum class ScanOutcome {
    ADD_TO_CART,
    OPEN_QUICK_ENTRY,
    POS_UNREGISTERED_NOTICE,
    OPEN_EDIT_EXISTING,
    OPEN_EDIT_NEW
}

internal fun resolveScanOutcome(
    page: Page,
    code: String,
    productExists: Boolean,
    posQuickEntry: Boolean
): ScanOutcome = when (page) {
    Page.POS -> when {
        productExists -> ScanOutcome.ADD_TO_CART
        posQuickEntry -> ScanOutcome.OPEN_QUICK_ENTRY
        else -> ScanOutcome.POS_UNREGISTERED_NOTICE
    }
    else -> if (productExists) ScanOutcome.OPEN_EDIT_EXISTING else ScanOutcome.OPEN_EDIT_NEW
}

class PosModel(app: Application) : AndroidViewModel(app) {
    val repo = Repository(StoreDb.open(app))
    val dao = repo.dao
    val files = StoreFiles(app, repo)
    val gate = ScanGate()
    private val serial = Dispatchers.IO.limitedParallelism(1)

    internal val lookupSettings = LookupSettings(app)
    internal val webDavSettings = WebDavSettings(app)

    internal var savingKey by mutableStateOf(false)
        private set
    var prefs by mutableStateOf(Prefs())
    var loaded by mutableStateOf(false)
    var page by mutableStateOf(Page.POS)
    var panel by mutableStateOf(Panel.NONE)
    var paused by mutableStateOf(false)
    var light by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var note by mutableStateOf("")
    var error by mutableStateOf(false)
    var noteMuted by mutableStateOf(false)
    var selected by mutableStateOf(Product())
    var quantityItem by mutableStateOf<Cart?>(null)
    var manualQtyItem by mutableStateOf<ManualItem?>(null)
    var lastId by mutableLongStateOf(0L)
    var lastManualId by mutableLongStateOf(0L)
    var lastAddSeq by mutableLongStateOf(0L)
    var count by mutableIntStateOf(0)
    var recent by mutableStateOf(listOf<Product>())
    var preview by mutableStateOf<ImportPlan?>(null)
    var cachePreview by mutableStateOf<BarcodeCacheImportPlan?>(null)
    var syncPreview by mutableStateOf<SyncPlan?>(null)
    var batchDeletePreview by mutableStateOf<BatchDeletePlan?>(null)
    internal var goodsSelection by mutableStateOf(GoodsSelectionState())
    var syncFromCloud by mutableStateOf(false)
    var calcInput by mutableStateOf("")
    var billDock by mutableIntStateOf(0)
    var lockPriceEnabled by mutableStateOf(false)
    var lockPriceText by mutableStateOf("2")
    var lockOverwriteExisting by mutableStateOf(false)
    var instantCapsuleSave by mutableStateOf(false)
    var inputFocused by mutableStateOf(false)
    private var hide: Job? = null
    private var backPage = Page.POS

    val unknown get() = panel == Panel.QUICK
    val cart = dao.cart().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val manualCart = dao.manualCart().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val quickItems = dao.quickItems().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories = dao.categories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val barcodeCacheCount = dao.barcodeCacheCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val goodsCount = dao.count().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    private val tone = lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 75) }.getOrNull() }

    private val seedJob: Job = viewModelScope.launch {
        runCatching {
            withContext(serial) {
                repo.seedDefaultQuickItemsIfNeeded()
                repo.backfillPinyinIfNeeded()
            }
        }
    }

    private val lookupCoordinator = LookupCoordinator(
        scope = viewModelScope,
        serial = serial,
        repo = repo,
        settings = lookupSettings,
        onProductEnriched = { enriched ->
            recent = recent.map { if (it.id == enriched.id) enriched else it }
        },
        onCatalogMutated = { onLocalCatalogMutated() }
    )

    private val webDavCoordinator = WebDavCoordinator(
        scope = viewModelScope,
        serial = serial,
        repo = repo,
        files = files,
        settings = webDavSettings,
        seedJob = seedJob,
        isBusy = { busy },
        setBusy = { busy = it },
        isSavingKey = { savingKey },
        setSavingKey = { savingKey = it },
        isImportOrRestoreOpen = { panel in listOf(Panel.RESTORE, Panel.SYNC_IMPORT, Panel.IMPORT, Panel.CACHE_IMPORT) },
        canShowAutoSyncNotice = { note.isBlank() && panel == Panel.NONE },
        notify = { msg, bad -> notify(msg, bad) },
        feedback = { ok -> feedback(ok) },
        refreshRecentProducts = {
            if (recent.isNotEmpty()) {
                recent = withContext(serial) {
                    recent.mapNotNull { item -> dao.byId(item.id)?.takeUnless { it.deleted } }
                }
            }
        },
        showSyncPreview = { plan ->
            syncFromCloud = true
            syncPreview = plan
            panel = Panel.SYNC_IMPORT
        },
        showRestorePanel = { panel = Panel.RESTORE }
    )

    val autoSyncState: AutoSyncState get() = webDavCoordinator.autoSyncState
    val autoSyncMessage: String get() = webDavCoordinator.autoSyncMessage

    init {
        viewModelScope.launch {
            dao.observePrefs().catch { notify("无法读取本地数据库，请勿卸载应用", true) }.collect {
                val next = it ?: Prefs()
                if (!loaded || prefs.torch != next.torch) light = next.torch
                prefs = next
                loaded = true
            }
        }
    }

    override fun onCleared() {
        if (tone.isInitialized()) tone.value?.release()
    }

    internal fun updateAppCode(input: String) {
        if (savingKey) return
        savingKey = true
        viewModelScope.launch {
            try {
                lookupSettings.saveAppCode(input)
                notify(if (input.isBlank()) "AppCode 已清除" else "AppCode 已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LookupLog.e("[Settings] failed to save AppCode", e)
                notify("AppCode 保存失败，请重试", true)
            } finally {
                savingKey = false
            }
        }
    }

    internal fun updateLookupEndpoint(input: String) {
        if (savingKey) return
        runCatching { lookupSettings.saveEndpoint(input) }
            .onSuccess {
                notify(if (lookupSettings.isCustomEndpoint) "接口地址已保存" else "已恢复默认接口地址")
            }
            .onFailure { e ->
                notify(if (e is IllegalArgumentException) e.message ?: "接口地址无效" else "接口地址保存失败", true)
            }
    }

    internal fun resetLookupEndpoint() {
        if (savingKey) return
        runCatching { lookupSettings.resetEndpoint() }
            .onSuccess { notify("已恢复默认接口地址") }
            .onFailure { notify("恢复默认地址失败", true) }
    }

    internal suspend fun localProductName(code: String): String? = lookupCoordinator.localProductName(code)
    internal suspend fun cachedLookup(raw: String): LookupItem? = lookupCoordinator.cachedLookup(raw)
    internal suspend fun lookupWithCache(raw: String, source: LookupSource): LookupResult =
        lookupCoordinator.lookupWithCache(raw, source)

    fun notify(text: String, bad: Boolean = false) {
        hide?.cancel()
        note = text
        error = bad
        noteMuted = false
        hide = viewModelScope.launch {
            delay(if (bad) 4500 else 1900)
            note = ""
            error = false
            noteMuted = false
        }
    }

    fun notifyMuted(text: String) {
        hide?.cancel()
        note = text
        error = false
        noteMuted = true
        hide = viewModelScope.launch {
            delay(1800)
            note = ""
            error = false
            noteMuted = false
        }
    }

    fun blocked() = busy || !loaded || panel != Panel.NONE
    fun canRead() = !paused && !blocked() && page in listOf(Page.POS, Page.ENTRY, Page.BATCH, Page.LOCATE)
    fun acceptsHidScan() = prefs.hidScanner && loaded && !busy && panel == Panel.NONE && !inputFocused &&
        page in listOf(Page.POS, Page.ENTRY, Page.BATCH, Page.LOCATE)

    fun go(to: Page) {
        if (busy) return
        if (to == Page.QUICK_ITEMS && page != Page.QUICK_ITEMS) backPage = page
        if (to == Page.ENTRY && page != Page.BATCH) {
            count = 0
            recent = emptyList()
        }
        if (to != page) {
            gate.reset()
            note = ""
            error = false
            noteMuted = false
            inputFocused = false
            if (to != Page.GOODS && goodsSelection.active) {
                goodsSelection = goodsSelection.exit()
                batchDeletePreview = null
            }
            if (to in listOf(Page.POS, Page.ENTRY, Page.BATCH, Page.LOCATE)) light = prefs.torch
        }
        panel = Panel.NONE
        page = to
        paused = false
    }

    fun close() {
        if (busy) return
        if (panel != Panel.NONE) {
            panel = Panel.NONE
            preview = null
            cachePreview = null
            syncPreview = null
            batchDeletePreview = null
            syncFromCloud = false
            gate.interrupt()
            note = ""
            error = false
            noteMuted = false
            return
        }
        if (page == Page.GOODS && goodsSelection.active) {
            exitGoodsBatchMode()
            return
        }
        go(
            when (page) {
                Page.LOCATE, Page.CATEGORIES -> Page.GOODS
                Page.BATCH -> Page.ENTRY
                Page.QUICK_ITEMS -> backPage
                else -> Page.POS
            }
        )
    }

    fun <T> task(work: () -> T, success: (T) -> Unit = {}) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val result = withContext(serial) { work() }
                success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(
                    if (e is IllegalArgumentException) e.message ?: "数据无效"
                    else "操作未完成，请检查文件、存储空间或数据后重试",
                    true
                )
            } finally {
                busy = false
            }
        }
    }

    fun setting(change: (Prefs) -> Prefs) = task({ repo.settings(change) }) { onLocalBackupDataMutated() }
    fun changeLight() { light = !light }

    fun feedback(ok: Boolean) {
        if (prefs.sound) {
            runCatching {
                tone.value?.startTone(
                    if (ok) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_NACK,
                    if (ok) 85 else 200
                )
            }
        }
        if (prefs.vibrate) {
            runCatching {
                getApplication<Application>().getSystemService(Vibrator::class.java)?.vibrate(
                    VibrationEffect.createOneShot(if (ok) 35 else 85, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        }
    }

    fun blank(code: String = "") =
        Product(barcode = code, unit = prefs.lastUnit.ifBlank { prefs.defaultUnit }, category_id = prefs.lastCategory)

    fun edit(p: Product) {
        selected = p
        panel = Panel.EDIT
    }

    fun confirmDelete(p: Product) {
        selected = p
        panel = Panel.DELETE
    }

    internal fun enterGoodsBatchMode(initialId: Long? = null) {
        if (busy) return
        goodsSelection = goodsSelection.enter(initialId)
        batchDeletePreview = null
    }

    internal fun exitGoodsBatchMode() {
        goodsSelection = goodsSelection.exit()
        batchDeletePreview = null
    }

    internal fun clearGoodsSelection() {
        goodsSelection = goodsSelection.clear()
        batchDeletePreview = null
    }

    internal fun toggleGoodsItem(id: Long) {
        if (busy) return
        goodsSelection = goodsSelection.toggleItem(id)
    }

    internal fun toggleGoodsPage(pageIds: List<Long>) {
        if (busy) return
        goodsSelection = goodsSelection.togglePage(pageIds)
    }

    internal fun selectAllMatchingGoods() {
        if (busy) return
        goodsSelection = goodsSelection.selectAllMatching()
    }

    internal fun onGoodsFilterChanged() {
        if (goodsSelection.selectAllMatched) {
            goodsSelection = goodsSelection.onFilterChanged()
            batchDeletePreview = null
        }
    }

    internal fun prepareBatchDelete(filter: CatalogFilter) {
        val sel = goodsSelection
        if (!sel.active || busy) return
        if (!sel.selectAllMatched && sel.selectedIds.isEmpty()) {
            notify("请先选择要删除的商品", true)
            return
        }
        task({
            if (sel.selectAllMatched) repo.planBatchDeleteForFilter(filter, sel.excludedIds)
            else repo.planBatchDelete(sel.selectedIds)
        }) { plan ->
            when {
                plan.deletable.isEmpty() && plan.inCartSkipped.isNotEmpty() ->
                    notify("所选商品均在算账清单中，请先移除或结账", true)
                plan.deletable.isEmpty() -> {
                    goodsSelection = goodsSelection.clear()
                    notify("未找到可删除的商品", true)
                }
                else -> {
                    batchDeletePreview = plan
                    panel = Panel.BATCH_DELETE
                }
            }
        }
    }

    internal fun confirmBatchDelete() {
        val plan = batchDeletePreview ?: return
        val targetIds = plan.deletable.map { it.id }
        task({ repo.deleteBatch(targetIds) }) { res ->
            val deletedSet = res.deletedIds.toSet()
            if (deletedSet.isNotEmpty()) {
                recent = recent.filterNot { it.id in deletedSet }
                if (selected.id in deletedSet) selected = blank()
            }
            batchDeletePreview = null
            panel = Panel.NONE
            if (res.deletedIds.isEmpty()) {
                notify(
                    if (res.skippedInCartCount > 0) "所选商品均在算账清单中，请先移除或结账" else "未删除任何商品",
                    true
                )
                return@task
            }
            goodsSelection = goodsSelection.exit()
            val totalSkipped = res.skippedInCartCount + plan.inCartSkipped.size
            val msg = if (totalSkipped > 0) {
                "已删除 ${res.deletedIds.size} 种商品，$totalSkipped 种在算账清单中已跳过"
            } else {
                "已从商品列表移除 ${res.deletedIds.size} 种商品（条码缓存已保留）"
            }
            notify(msg)
            onLocalCatalogMutated()
        }
    }

    private fun added(row: Cart) {
        lastId = row.product_id
        lastManualId = 0L
        lastAddSeq++
        feedback(true)
        notify("${row.name}  ${money(row.sale_price)} × ${row.quantity}")
    }

    fun read(raw: String, camera: Boolean = false) {
        if (busy || (camera && !canRead())) return
        val code = raw.trim()
        LookupLog.i("[Scan] read page=$page camera=$camera code=$code")
        if (!validCode(code)) {
            LookupLog.w("[Scan] rejected invalid code='$code'")
            notify("请输入有效条码", true)
            return
        }
        val mode = page
        val nowMs = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
        if (!camera) gate.hold(code, nowMs)
        val shouldPause = camera && !prefs.continuous
        if (mode == Page.BATCH) {
            if (shouldPause) paused = true
            task({ repo.enqueue(code) }) { fresh ->
                panel = Panel.NONE
                feedback(fresh)
                notify(if (fresh) "已采集 $code" else "已在列表中，已跳过")
            }
            return
        }
        if (mode == Page.ENTRY && lockPriceEnabled) {
            if (shouldPause) paused = true
            val lockedCents = cents(lockPriceText)
            if (lockedCents == null) {
                feedback(false)
                notify("请先输入或点选有效的锁定售价", true)
                return
            }
            val overwrite = lockOverwriteExisting
            task({
                val existing = dao.lookup(code)?.takeUnless { it.deleted }
                when {
                    existing == null -> {
                        val cached = dao.barcodeCache(code)?.toLookupItem()
                        val base = blank(code)
                        val resolvedCat = if (base.category_id == null && !cached?.category.isNullOrBlank()) {
                            repo.matchCategoryId(cached.category)
                        } else base.category_id
                        val saved = repo.save(
                            base.copy(
                                name = cached?.name?.ifBlank { UNNAMED_PRODUCT } ?: UNNAMED_PRODUCT,
                                specification = cached?.spec.orEmpty(),
                                remark = cached?.notes().orEmpty(),
                                category_id = resolvedCat,
                                sale_price = lockedCents
                            ),
                            remember = true
                        )
                        Triple(saved, true, cached == null)
                    }
                    overwrite -> {
                        val saved = repo.save(existing.copy(sale_price = lockedCents), remember = false)
                        Triple(saved, false, true)
                    }
                    else -> Triple(existing, false, false)
                }
            }) { (saved, created, flag) ->
                panel = Panel.NONE
                paused = false
                feedback(true)
                when {
                    created -> {
                        count++
                        recent = (listOf(saved) + recent.filterNot { it.id == saved.id }).take(20)
                        val label = if (flag) code else saved.name
                        notify("已同价建档 ${money(saved.sale_price)} · $label")
                        onLocalCatalogMutated()
                        if (flag) lookupCoordinator.enrichFromAliyun(code)
                    }
                    flag -> {
                        count++
                        recent = (listOf(saved) + recent.filterNot { it.id == saved.id }).take(20)
                        notify("已改价 ${saved.name} → ${money(saved.sale_price)}")
                        onLocalCatalogMutated()
                    }
                    else -> notify("已有 ${saved.name} (${money(saved.sale_price)})，已跳过")
                }
            }
            return
        }
        task({
            val product = dao.lookup(code)?.takeUnless { it.deleted }
            val row = if (mode == Page.POS && product != null) repo.add(product) else null
            product to row
        }) { (product, row) ->
            panel = Panel.NONE
            when (resolveScanOutcome(mode, code, product != null, prefs.posQuickEntry)) {
                ScanOutcome.ADD_TO_CART -> {
                    if (shouldPause) paused = true
                    selected = product ?: blank(code)
                    if (row != null) added(row)
                }
                ScanOutcome.OPEN_QUICK_ENTRY -> {
                    if (shouldPause) paused = true
                    selected = blank(code)
                    feedback(false)
                    panel = Panel.QUICK
                    notify("未建档 · $code")
                }
                ScanOutcome.POS_UNREGISTERED_NOTICE -> {
                    if (shouldPause) paused = true
                    selected = blank(code)
                    feedback(false)
                    notify("未录入商品 · $code", true)
                }
                ScanOutcome.OPEN_EDIT_EXISTING -> {
                    if (shouldPause) paused = true
                    selected = product!!
                    feedback(true)
                    panel = Panel.EDIT
                }
                ScanOutcome.OPEN_EDIT_NEW -> {
                    if (shouldPause) paused = true
                    selected = blank(code)
                    feedback(true)
                    panel = Panel.EDIT
                }
            }
        }
    }

    fun saveProduct(p: Product) {
        val quick = unknown
        val entry = page == Page.ENTRY
        val normalized = p.copy(name = defaultName(p.name))
        task({
            repo.tx {
                val saved = repo.save(normalized, remember = entry || quick)
                val row = if (quick) repo.add(saved) else null
                saved to row
            }
        }) { (saved, row) ->
            panel = Panel.NONE
            paused = false
            val nowMs = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
            if (row != null) {
                gate.hold(saved.barcode, nowMs)
                added(row)
            } else {
                if (entry) {
                    gate.hold(saved.barcode, nowMs)
                    count++
                    recent = (listOf(saved) + recent.filterNot { it.id == saved.id }).take(20)
                } else if (recent.any { it.id == saved.id }) {
                    recent = recent.map { if (it.id == saved.id) saved else it }
                }
                feedback(true)
                notify("已保存 ${saved.name} · ${money(saved.sale_price)}")
            }
            onLocalCatalogMutated()
        }
    }

    fun deleteSelectedProduct() {
        val target = selected
        task({ repo.delete(target); target }) { removed ->
            recent = recent.filterNot { it.id == removed.id }
            panel = Panel.NONE
            notify("已从商品列表移除（条码缓存已保留）")
            onLocalCatalogMutated()
        }
    }

    fun tapQuickItem(item: QuickItem) {
        if (busy) return
        task({ repo.addManual(item.price, item.name, item.id) }) { row ->
            lastId = 0L
            lastManualId = row.id
            lastAddSeq++
            feedback(true)
            notify("${row.name}  ${money(row.unit_price)} × ${row.quantity}")
        }
    }

    fun pressCalcKey(key: String) {
        when (key) {
            "C" -> calcInput = ""
            "⌫" -> if (calcInput.isNotEmpty()) calcInput = calcInput.dropLast(1)
            "." -> {
                if (calcInput.isEmpty()) calcInput = "0."
                else if ("." !in calcInput && calcInput.length < 9) calcInput += "."
            }
            ".5" -> {
                calcInput = when {
                    calcInput.isEmpty() -> "0.5"
                    "." !in calcInput && calcInput.length < 9 -> "$calcInput.5"
                    calcInput.endsWith(".") -> "${calcInput}5"
                    else -> calcInput
                }
            }
            else -> {
                if (key.length == 1 && key[0] in '0'..'9') {
                    val hasDot = "." in calcInput
                    if (hasDot && calcInput.substringAfter('.').length >= 2) return
                    if (!hasDot && calcInput.length >= 7) return
                    calcInput = if (calcInput == "0") key else calcInput + key
                }
            }
        }
    }

    fun commitCalcInput() {
        val raw = calcInput.trim()
        if (raw.isEmpty()) return
        val amount = cents(raw)
        if (amount == null || amount <= 0L) {
            feedback(false)
            notify("请输入有效金额", true)
            return
        }
        calcInput = ""
        task({ repo.addManual(amount, "商品") }) { row ->
            lastId = 0L
            lastManualId = row.id
            lastAddSeq++
            feedback(true)
            notify("已加 ${money(amount)}（×${row.quantity}）")
        }
    }

    fun saveDraft(p: Pending) {
        viewModelScope.launch {
            try {
                withContext(serial) { dao.edit(p) }
            } catch (_: Exception) {
                notify("草稿保存失败，请重试", true)
            }
        }
    }

    fun batch(code: String?) = task({ repo.batch(code) }) { list ->
        recent = (list + recent).take(20)
        count += list.size
        notify("已保存 ${list.size} 种商品")
        onLocalCatalogMutated()
    }

    fun checkout(rows: List<Cart>, extras: List<ManualItem> = emptyList()) {
        if (page != Page.POS || blocked()) return
        val pendingAmount = if (calcInput.isNotBlank()) cents(calcInput)?.takeIf { it > 0L } else null
        if (rows.isEmpty() && extras.isEmpty() && pendingAmount == null) return
        task({
            repo.tx {
                val actualExtras = if (pendingAmount != null) {
                    repo.addManual(pendingAmount, "商品")
                    dao.manualBasket()
                } else extras
                repo.checkout(rows, actualExtras)
            }
        }) { sale ->
            calcInput = ""
            lastId = 0
            lastManualId = 0
            paused = false
            gate.reset()
            notify("已结账 " + money(sale.payable_amount) + " · 共 " + sale.total_quantity + " 件")
            feedback(true)
            onLocalBackupDataMutated()
        }
    }

    fun prepareJsonSync(rawJson: String, overwriteOlder: Boolean = false, fromCloud: Boolean = syncFromCloud) {
        task({ planSync(repo, rawJson, overwriteOlder) }) { plan ->
            syncFromCloud = fromCloud
            syncPreview = plan
            panel = Panel.SYNC_IMPORT
        }
    }

    fun applyJsonSync(plan: SyncPlan) {
        val fromCloud = syncFromCloud
        task({ applySyncPlan(repo, plan) }) {
            if (fromCloud) webDavSettings.markSynced(System.currentTimeMillis())
            syncPreview = null
            syncFromCloud = false
            panel = Panel.NONE
            val parts = buildList {
                val addCount = plan.added + plan.quickAdded
                val updCount = plan.updated + plan.quickUpdated
                val delCount = plan.deleted + plan.quickDeleted
                val cacheCount = plan.cacheAdded + plan.cacheUpdated
                if (addCount > 0) add("新增 $addCount")
                if (updCount > 0) add("更新 $updCount")
                if (delCount > 0) add("删除 $delCount")
                if (cacheCount > 0) add("条码缓存 +$cacheCount")
            }
            notify(if (parts.isEmpty()) "同步完成" else "同步完成：${parts.joinToString("，")}")
            if (!fromCloud) onLocalCatalogMutated()
        }
    }

    fun onLocalCatalogMutated() = webDavCoordinator.onLocalCatalogMutated()
    fun onLocalBackupDataMutated() = webDavCoordinator.onLocalBackupDataMutated()
    fun setWebDavAutoSync(enabled: Boolean) = webDavCoordinator.setAutoSync(enabled)
    fun onAppForeground() = webDavCoordinator.onAppForeground()
    fun syncNowWebDav() = webDavCoordinator.syncNow()
    fun saveWebDav(provider: WebDavProvider, serverUrl: String, user: String, pass: String, remoteRoot: String, profileName: String) =
        webDavCoordinator.saveConfig(provider, serverUrl, user, pass, remoteRoot, profileName)
    fun testWebDav(provider: WebDavProvider, serverUrl: String, user: String, pass: String, remoteRoot: String, profileName: String) =
        webDavCoordinator.testConfig(provider, serverUrl, user, pass, remoteRoot, profileName)
    fun clearWebDav() = webDavCoordinator.clearConfig()
    fun uploadWebDav() = webDavCoordinator.upload()
    fun pullWebDav() = webDavCoordinator.pull()
    fun pullQsbWebDav() = webDavCoordinator.pullQsb()
}
