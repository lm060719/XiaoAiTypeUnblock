package io.mo.xatype.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.mo.xatype.config.AppearancePresetStore
import io.mo.xatype.config.AppearanceSchemeFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal class ThemeSubmission : ViewModel() {
    var scheme: AppearancePresetStore.Scheme? = null
    var file: Uri? = null
    var filename = ""
    var pictures = emptyList<Uri>()
    var title = ""
    var description = ""
    var tags = ""
    var busy = false
        private set
    val result = MutableLiveData<Result<String>?>()

    fun clearDraft() {
        scheme = null
        file = null
        filename = ""
        pictures = emptyList()
        title = ""
        description = ""
        tags = ""
    }

    fun submit(context: Context, client: ThemeStoreClient) {
        if (busy) return
        val app = context.applicationContext
        busy = true
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val theme = scheme?.let {
                        val output = ByteArrayOutputStream()
                        AppearanceSchemeFile.write(app, output, it)
                        output.toByteArray()
                    } ?: read(app, requireNotNull(file), ThemeStoreClient.MAX_PACKAGE, "主题包")
                    val images = pictures.map { read(app, it, 5 * 1024 * 1024, "预览图") }
                    client.submit(ThemeUpload(title, description, tags, theme, images)).getString("status")
                }
            }
            busy = false
            result.value = outcome
        }
    }

    private fun read(context: Context, uri: Uri, limit: Int, label: String): ByteArray {
        require(uri.scheme == "content") { "请选择有效的$label" }
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= limit) { "${label}不能超过 ${limit / 1024 / 1024} MB" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("无法读取$label")
    }
}
