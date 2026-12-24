package io.mo.xatype.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.core.content.FileProvider
import io.mo.xatype.config.AppearancePresetStore
import io.mo.xatype.config.AppearanceSchemeFile
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Keeps document I/O and its pending result alive while the activity is recreated. */
class AppearanceSchemeTransfer : ViewModel() {
    sealed class Result {
        data class Imported(val document: AppearanceSchemeFile.Document, val source: AppearancePresetStore.ForkSource? = null) : Result()
        object Exported : Result()
        data class Shared(val uri: Uri, val mimeType: String) : Result()
        data class Failed(val action: String, val message: String) : Result()
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val outcome = MutableLiveData<Result?>()
    val result: LiveData<Result?> get() = outcome
    var busy = false
        private set

    fun importFile(context: Context, uri: Uri) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        submit("导入") {
            val input = resolver.openInputStream(uri) ?: error("无法读取所选文件")
            Result.Imported(input.use { AppearanceSchemeFile.read(app, it) })
        }
    }

    fun importTheme(context: Context, id: String, source: AppearancePresetStore.ForkSource? = null, hash: String? = null) {
        val app = context.applicationContext
        submit("下载") { Result.Imported(ThemeStoreClient(app).download(id, hash), source) }
    }

    fun exportFile(context: Context, uri: Uri, scheme: AppearancePresetStore.Scheme) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        submit("导出") {
            val output = resolver.openOutputStream(uri, "wt") ?: error("无法写入所选文件")
            output.use { AppearanceSchemeFile.write(app, it, scheme) }
            Result.Exported
        }
    }

    fun shareFile(context: Context, scheme: AppearancePresetStore.Scheme) {
        val app = context.applicationContext
        submit("分享") {
            val images = AppearanceSchemeFile.imageIds(scheme.snapshot).isNotEmpty()
            val root = File(app.cacheDir, "appearance-share")
            val expired = System.currentTimeMillis() - SHARE_RETENTION_MS
            root.listFiles()?.filter { it.lastModified() < expired }?.forEach { it.deleteRecursively() }
            val folder = File(root, UUID.randomUUID().toString())
            check(folder.mkdirs()) { "无法创建分享文件" }
            val file = File(folder, AppearanceSchemeFile.fileName(scheme.name, images))
            try {
                file.outputStream().use { AppearanceSchemeFile.write(app, it, scheme) }
                Result.Shared(FileProvider.getUriForFile(app, "${app.packageName}.diagnostics.files", file),
                    if (images) "application/zip" else "application/json")
            } catch (failure: Exception) {
                folder.deleteRecursively()
                throw failure
            }
        }
    }

    fun consumeResult() {
        outcome.value = null
        busy = false
    }

    private fun submit(action: String, work: () -> Result) {
        check(!busy)
        busy = true
        worker.execute {
            val result = runCatching(work).getOrElse { Result.Failed(action, it.message ?: "请重试") }
            outcome.postValue(result)
        }
    }

    override fun onCleared() {
        worker.shutdownNow()
    }

    private companion object {
        const val SHARE_RETENTION_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
