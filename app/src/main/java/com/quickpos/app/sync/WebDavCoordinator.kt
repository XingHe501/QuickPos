package com.quickpos.app.sync

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.quickpos.app.data.Repository
import com.quickpos.app.data.StoreFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

internal class WebDavCoordinator(
    private val scope: CoroutineScope,
    private val serial: CoroutineDispatcher,
    private val repo: Repository,
    private val files: StoreFiles,
    private val settings: WebDavSettings,
    private val seedJob: Job,
    private val isBusy: () -> Boolean,
    private val setBusy: (Boolean) -> Unit,
    private val isSavingKey: () -> Boolean,
    private val setSavingKey: (Boolean) -> Unit,
    private val isImportOrRestoreOpen: () -> Boolean,
    private val canShowAutoSyncNotice: () -> Boolean,
    private val notify: (String, Boolean) -> Unit,
    private val feedback: (Boolean) -> Unit,
    private val refreshRecentProducts: suspend () -> Unit,
    private val showSyncPreview: (SyncPlan) -> Unit,
    private val showRestorePanel: () -> Unit
) {
    private val webDavMutex = Mutex()
    private val localCatalogVersion = AtomicLong(0L)
    private var autoSyncDebounceJob: Job? = null
    private var lastAutoResumeCheckMs = 0L

    var autoSyncState by mutableStateOf(AutoSyncState.IDLE)
        private set
    var autoSyncMessage by mutableStateOf("")
        private set

    fun onLocalCatalogMutated() {
        localCatalogVersion.incrementAndGet()
        if (settings.configured) {
            settings.markPendingUpload(true)
            settings.markPendingQsbUpload(true)
            if (settings.autoSync) {
                scheduleAutoSync(delayMs = 1500L, expectUpload = true)
            }
        }
    }

    fun onLocalBackupDataMutated() {
        localCatalogVersion.incrementAndGet()
        if (settings.configured) {
            settings.markPendingQsbUpload(true)
            if (settings.autoSync) {
                scheduleAutoSync(delayMs = 2000L, expectUpload = false)
            }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        settings.updateAutoSync(enabled)
        if (enabled && settings.configured) {
            scheduleAutoSync(delayMs = 0L, expectUpload = settings.pendingUpload)
        } else if (!enabled) {
            autoSyncDebounceJob?.cancel()
            autoSyncState = AutoSyncState.IDLE
            autoSyncMessage = ""
        }
    }

    fun onAppForeground() {
        if (!settings.configured || !settings.autoSync) return
        val nowMs = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
        val hasPending = settings.pendingUpload || settings.pendingQsbUpload
        if (!hasPending && nowMs - lastAutoResumeCheckMs < 15_000L && lastAutoResumeCheckMs > 0L) {
            return
        }
        lastAutoResumeCheckMs = nowMs
        scheduleAutoSync(delayMs = 400L, expectUpload = settings.pendingUpload)
    }

    private fun scheduleAutoSync(delayMs: Long, expectUpload: Boolean) {
        autoSyncDebounceJob?.cancel()
        autoSyncDebounceJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            // Run sync in an independent child coroutine so later edits debounce cleanly
            // without cancelling an in-flight HTTP upload; webDavMutex serializes passes.
            scope.launch {
                runBidirectionalSync(manual = false, expectUpload = expectUpload)
            }
        }
    }

    fun syncNow() {
        if (isBusy() || !settings.configured) {
            if (!settings.configured) notify("请先保存 WebDAV 配置", true)
            return
        }
        autoSyncDebounceJob?.cancel()
        setBusy(true)
        scope.launch {
            try {
                val res = runBidirectionalSync(manual = true, expectUpload = true)
                if (res != null) {
                    feedback(true)
                    notify(res.summaryText(), false)
                }
            } finally {
                setBusy(false)
            }
        }
    }

    private suspend fun runBidirectionalSync(
        manual: Boolean,
        expectUpload: Boolean
    ): BidirectionalSyncResult? {
        if (!settings.configured || (!manual && !settings.autoSync)) return null
        if (!manual && isImportOrRestoreOpen()) {
            scheduleAutoSync(delayMs = 3000L, expectUpload = expectUpload)
            return null
        }
        return webDavMutex.withLock {
            if (!settings.configured || (!manual && !settings.autoSync)) return@withLock null
            autoSyncState = AutoSyncState.SYNCING
            autoSyncMessage = "正在与云端双向同步（JSON + .qsb）…"
            val versionBefore = localCatalogVersion.get()
            val hadJsonPending = expectUpload || settings.pendingUpload
            val hadQsbPending = expectUpload || settings.pendingQsbUpload
            try {
                seedJob.join()
                val pass = settings.readPassword()
                val cfg = settings.currentConfig()

                // Phase 0: On a completely blank device (fresh install / reinstall), auto-restore .qsb first
                // so historical orders, settings, and cache come back intact before merging latest JSON.
                var restoredQsb = false
                val blankBefore = withContext(serial) { files.isDatabaseBlank() }
                if (blankBefore && !hadJsonPending && !hadQsbPending) {
                    val pullQsbFile = files.tempCloudFile("cloud-auto-pull.qsb")
                    try {
                        val downloaded = withContext(Dispatchers.IO) {
                            pullQsbFromWebDavOrNull(pullQsbFile, cfg, pass)
                        }
                        if (downloaded) {
                            val didRestore = withContext(serial) {
                                files.restoreIfBlankFromFile(pullQsbFile)
                            }
                            if (didRestore) {
                                restoredQsb = true
                                val restoredSha = withContext(Dispatchers.IO) {
                                    files.snapshotSha256Hex(pullQsbFile)
                                }
                                settings.markQsbSynced(restoredSha)
                            }
                        }
                    } finally {
                        pullQsbFile.delete()
                    }
                }

                // Phase 1 & 2: Pull JSON sync payload and merge active products, tombstones, quick items, and barcode cache.
                val remoteJson = withContext(Dispatchers.IO) {
                    pullFromWebDavOrNull(cfg, pass)
                }
                val (plan, mergedPayload, shouldUploadJson) = withContext(serial) {
                    val remotePayload = remoteJson?.let(::parseSyncPayload)
                    val mergePlan = if (remotePayload != null) {
                        planSync(repo, remotePayload, remoteJson, overwriteOlder = false)
                    } else null
                    if (mergePlan != null && mergePlan.hasApplyWork) {
                        applySyncPlan(repo, mergePlan)
                    }
                    val merged = exportSyncPayload(repo)
                    val needPush = if (remotePayload == null) {
                        manual || hadJsonPending ||
                            !merged.products.isNullOrEmpty() ||
                            !merged.deleted_products.isNullOrEmpty() ||
                            !merged.barcode_cache.isNullOrEmpty() ||
                            !merged.quick_items.isNullOrEmpty()
                    } else {
                        !sameSyncState(remotePayload, merged)
                    }
                    Triple(mergePlan, merged, needPush)
                }
                if (plan != null && plan.hasApplyWork) {
                    refreshRecentProducts()
                }

                // Phase 3: Upload JSON if needed.
                var createdFolder = false
                if (shouldUploadJson) {
                    val jsonBytes = serializeSyncPayload(mergedPayload).toByteArray(Charsets.UTF_8)
                    createdFolder = withContext(Dispatchers.IO) {
                        uploadJsonToWebDav(jsonBytes, cfg, pass)
                    }
                }

                // Phase 4: Upload verified .qsb snapshot when local data changed or cloud lacks initial .qsb.
                var uploadedQsb = false
                val localStillBlank = withContext(serial) { files.isDatabaseBlank() }
                if (!localStillBlank || manual) {
                    val remoteQsbMissing = if (!manual && !shouldUploadJson && !hadQsbPending &&
                        !restoredQsb && settings.lastQsbSha256.isEmpty()
                    ) {
                        withContext(Dispatchers.IO) {
                            !remoteFileExistsOnWebDav(cfg.qsbFileUrl(), cfg, pass)
                        }
                    } else false
                    val shouldCheckUploadQsb = manual || shouldUploadJson || hadQsbPending || remoteQsbMissing
                    if (shouldCheckUploadQsb) {
                        val uploadQsbFile = files.tempCloudFile("cloud-auto-upload.qsb")
                        try {
                            val qsbSha = withContext(serial) {
                                files.writeSnapshotFile(uploadQsbFile)
                            }
                            if (manual || remoteQsbMissing || qsbSha != settings.lastQsbSha256) {
                                val createdForQsb = withContext(Dispatchers.IO) {
                                    uploadQsbFileToWebDav(
                                        file = uploadQsbFile,
                                        config = cfg,
                                        password = pass,
                                        ensureDirs = !shouldUploadJson
                                    )
                                }
                                createdFolder = createdFolder || createdForQsb
                                uploadedQsb = true
                                settings.markQsbSynced(qsbSha)
                            }
                        } finally {
                            uploadQsbFile.delete()
                        }
                    }
                }

                val result = BidirectionalSyncResult(
                    pulledRemote = remoteJson != null || restoredQsb,
                    added = plan?.added ?: 0,
                    updated = plan?.updated ?: 0,
                    deleted = plan?.deleted ?: 0,
                    quickAdded = plan?.quickAdded ?: 0,
                    quickUpdated = plan?.quickUpdated ?: 0,
                    quickDeleted = plan?.quickDeleted ?: 0,
                    cacheAdded = plan?.cacheAdded ?: 0,
                    cacheUpdated = plan?.cacheUpdated ?: 0,
                    uploaded = shouldUploadJson,
                    restoredQsb = restoredQsb,
                    uploadedQsb = uploadedQsb,
                    createdFolder = createdFolder,
                    uploadedProducts = mergedPayload.products?.size ?: 0,
                    uploadedCache = mergedPayload.barcode_cache?.size ?: 0
                )
                val syncedAt = System.currentTimeMillis()
                settings.markSynced(syncedAt)
                val mutatedDuringSync = localCatalogVersion.get() != versionBefore
                if (!mutatedDuringSync) {
                    settings.markPendingUpload(false)
                    settings.markPendingQsbUpload(false)
                }
                autoSyncState = AutoSyncState.OK
                autoSyncMessage = result.summaryText()
                if (!manual && result.pulledChanges > 0 && canShowAutoSyncNotice()) {
                    notify(result.summaryText(), false)
                }
                if (mutatedDuringSync && settings.autoSync) {
                    scheduleAutoSync(delayMs = 1000L, expectUpload = settings.pendingUpload)
                }
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = if (e is IllegalArgumentException) e.message ?: "云同步失败" else "云同步失败，请检查网络或配置"
                autoSyncState = AutoSyncState.ERROR
                autoSyncMessage = msg
                if (hadJsonPending) settings.markPendingUpload(true)
                if (hadQsbPending) settings.markPendingQsbUpload(true)
                if (manual) notify(msg, true)
                null
            }
        }
    }

    fun saveConfig(
        provider: WebDavProvider,
        serverUrl: String,
        user: String,
        pass: String,
        remoteRoot: String,
        profileName: String
    ) {
        if (isSavingKey()) return
        setSavingKey(true)
        scope.launch {
            try {
                settings.save(provider, serverUrl, user, pass, remoteRoot, profileName)
                notify("WebDAV 配置已保存", false)
                if (settings.autoSync) {
                    scheduleAutoSync(delayMs = 300L, expectUpload = settings.pendingUpload)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(if (e is IllegalArgumentException) e.message ?: "配置无效" else "保存失败，请重试", true)
            } finally {
                setSavingKey(false)
            }
        }
    }

    fun testConfig(
        provider: WebDavProvider,
        serverUrl: String,
        user: String,
        pass: String,
        remoteRoot: String,
        profileName: String
    ) {
        if (isBusy() || isSavingKey()) return
        setBusy(true)
        scope.launch {
            try {
                val effectivePass = pass.trim().ifEmpty {
                    if (settings.hasPassword) settings.readPassword() else ""
                }
                val cfg = WebDavConfig(provider, serverUrl, user, remoteRoot, profileName)
                withContext(Dispatchers.IO) { testWebDavConnection(cfg, effectivePass) }
                feedback(true)
                notify("WebDAV 连接测试成功", false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(if (e is IllegalArgumentException) e.message ?: "连接失败" else "连接测试失败，请检查配置", true)
            } finally {
                setBusy(false)
            }
        }
    }

    fun clearConfig() {
        if (isSavingKey()) return
        setSavingKey(true)
        autoSyncDebounceJob?.cancel()
        scope.launch {
            try {
                settings.clear()
                autoSyncState = AutoSyncState.IDLE
                autoSyncMessage = ""
                notify("已清除云同步配置", false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("清除失败，请重试", true)
            } finally {
                setSavingKey(false)
            }
        }
    }

    fun upload() {
        if (isBusy() || !settings.configured) {
            if (!settings.configured) notify("请先保存 WebDAV 配置", true)
            return
        }
        autoSyncDebounceJob?.cancel()
        setBusy(true)
        scope.launch {
            try {
                webDavMutex.withLock {
                    val versionBefore = localCatalogVersion.get()
                    val pass = settings.readPassword()
                    val cfg = settings.currentConfig()
                    val summary = withContext(Dispatchers.IO) {
                        uploadToWebDav(repo, cfg, pass)
                    }
                    val qsbFile = files.tempCloudFile("cloud-manual-upload.qsb")
                    val qsbSha = try {
                        val sha = withContext(serial) { files.writeSnapshotFile(qsbFile) }
                        withContext(Dispatchers.IO) {
                            uploadQsbFileToWebDav(qsbFile, cfg, pass, ensureDirs = false)
                        }
                        sha
                    } finally {
                        qsbFile.delete()
                    }
                    settings.markQsbSynced(qsbSha)
                    settings.markSynced(System.currentTimeMillis())
                    if (localCatalogVersion.get() == versionBefore) {
                        settings.markPendingUpload(false)
                        settings.markPendingQsbUpload(false)
                    }
                    autoSyncState = AutoSyncState.OK
                    val prefix = if (summary.createdFolder) "已自动创建云端目录并上传" else "上传完成"
                    val msg = "$prefix：${summary.products} 种商品，${summary.barcodeCache} 条条码缓存（JSON + .qsb）"
                    autoSyncMessage = msg
                    feedback(true)
                    notify(msg, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(if (e is IllegalArgumentException) e.message ?: "上传失败" else "上传失败，请检查网络或配置", true)
            } finally {
                setBusy(false)
            }
        }
    }

    fun pull() {
        if (isBusy() || !settings.configured) {
            if (!settings.configured) notify("请先保存 WebDAV 配置", true)
            return
        }
        autoSyncDebounceJob?.cancel()
        setBusy(true)
        scope.launch {
            try {
                val pass = settings.readPassword()
                val cfg = settings.currentConfig()
                val rawJson = withContext(Dispatchers.IO) {
                    pullFromWebDav(cfg, pass)
                }
                val plan = withContext(serial) { planSync(repo, rawJson, overwriteOlder = false) }
                if (plan.totalChanges == 0 && plan.skippedLocalNewer == 0 && plan.errors == 0) {
                    if (plan.hasApplyWork) withContext(serial) { applySyncPlan(repo, plan) }
                    settings.markSynced(System.currentTimeMillis())
                    feedback(true)
                    notify("拉取完成：本地商品与条码缓存已是最新", false)
                } else {
                    showSyncPreview(plan)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(if (e is IllegalArgumentException) e.message ?: "拉取失败" else "拉取失败，请检查网络或配置", true)
            } finally {
                setBusy(false)
            }
        }
    }

    fun pullQsb() {
        if (isBusy() || !settings.configured) {
            if (!settings.configured) notify("请先保存 WebDAV 配置", true)
            return
        }
        autoSyncDebounceJob?.cancel()
        setBusy(true)
        scope.launch {
            val qsbFile = files.tempCloudFile("cloud-manual-pull.qsb")
            try {
                webDavMutex.withLock {
                    val pass = settings.readPassword()
                    val cfg = settings.currentConfig()
                    val exists = withContext(Dispatchers.IO) {
                        pullQsbFromWebDavOrNull(qsbFile, cfg, pass)
                    }
                    if (!exists) {
                        notify("云端暂无「${cfg.profileName}.qsb」完整备份，请先上传", true)
                        return@withLock
                    }
                    withContext(serial) { files.prepareFromFile(qsbFile) }
                    showRestorePanel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(if (e is IllegalArgumentException) e.message ?: "拉取云端备份失败" else "拉取云端备份失败，请检查网络或配置", true)
            } finally {
                qsbFile.delete()
                setBusy(false)
            }
        }
    }
}
