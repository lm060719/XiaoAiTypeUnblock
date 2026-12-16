package io.mo.xatype.ui

import android.content.Context
import android.util.Log
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.mo.xatype.BuildConfig
import io.mo.xatype.compat.AdaptationStatus
import io.mo.xatype.compat.RepairRequest
import io.mo.xatype.compat.LocalRepair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal object ModuleReload : XposedServiceHelper.OnServiceListener {
    const val KEY = "retry_stale_module"
    private val service = MutableStateFlow<XposedService?>(null)

    init { XposedServiceHelper.registerListener(this) }

    override fun onServiceBind(service: XposedService) { this.service.value = service }
    override fun onServiceDied(service: XposedService) { this.service.compareAndSet(service, null) }

    // Run once on entry to settings. Reports may arrive later than the framework callback.
    suspend fun retry(context: Context, onRestart: () -> Unit): String? {
        val reports = context.getSharedPreferences(AdaptationStatus.PREFS_NAME, Context.MODE_PRIVATE)
        val apk = context.applicationInfo.sourceDir
        val version = BuildConfig.VERSION_CODE
        val stamp = AdaptationStatus.moduleStamp(version, apk)
        val stale = listOf(AdaptationStatus.IME_PACKAGE, AdaptationStatus.PHRASE_PACKAGE).any { pkg ->
            val report = reports.getString(pkg, null) ?: return@any false
            val old = runCatching { JSONObject(report).getString(AdaptationStatus.EXTRA_MODULE_STAMP) }.getOrNull()
            RepairRequest.outdated(old, stamp)
        }
        if (stale) {
            val ticket = RepairRequest.create()
            try {
                if (LocalDebug.repair(context, stamp, ticket)) {
                    onRestart()
                    return "正在等待输入法和剪贴板上报"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LocalRepair.AuthorizationDenied) {
                Log.i("XatypeRepair", "check $version $ticket")
                return if (android.os.Build.VERSION.SDK_INT >= 30 && !LocalDebug.paired(context))
                    "LSPosed 拒绝了应用直接使用 Root。请在下方配对本机无线调试，或手动重新启用模块"
                else "LSPosed 拒绝操作，请在管理器中重新启用本模块后重启输入法"
            } catch (e: LocalRepair.Problem) {
                return e.message
            } catch (e: Exception) {
                Log.w("XatypeRepair", "Local check failed: ${e.javaClass.simpleName}")
                return e.message?.takeIf { e is IllegalStateException && it.any { ch -> ch in '一'..'鿿' } }
                    ?: "本机修复失败，请检查无线调试连接、Root 授权和 LSPosed 开发者模式"
            }
        }
        return retryHotReload(context)
    }

    private suspend fun retryHotReload(context: Context): String? = withContext(Dispatchers.IO) {
        val framework = withTimeoutOrNull(3000) { service.filterNotNull().first() }
            ?: return@withContext "未连接到框架服务，请检查 LSPosed 中的模块启用状态和作用域"
        try {
            val messages = mutableListOf<String>()
            for (target in framework.runningTargets) {
                val name = target.processName
                if (name != AdaptationStatus.IME_PACKAGE && name != AdaptationStatus.PHRASE_PACKAGE) continue
                if (context.packageManager.getPackageUid(name, 0) != target.uid) continue
                currentCoroutineContext().ensureActive()
                val label = if (name == AdaptationStatus.IME_PACKAGE) "输入法" else "剪贴板"
                val issue = when {
                    target.state == HookedTarget.State.RELOADING -> "框架正在重载"
                    target.state == HookedTarget.State.UP_TO_DATE ->
                        if (target.loadedVersionCode in 1L until BuildConfig.VERSION_CODE.toLong())
                            "框架仍将旧版本标为最新，请在 LSPosed 重新启用模块" else null
                    else -> request(framework, target)
                }
                if (issue != null) messages += "$label：$issue"
            }
            messages.joinToString("\n").ifEmpty { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnsupportedOperationException) {
            "当前框架不支持手动热重载，请在 LSPosed 重新启用模块"
        } catch (_: Exception) {
            "框架查询或重载请求失败，请检查 LSPosed 模块日志"
        }
    }

    private suspend fun request(framework: XposedService, target: HookedTarget): String? {
        val result = CompletableDeferred<HotReloadResult.Status>()
        framework.hotReloadModule(target, null) { _, reply -> result.complete(reply.status()) }
        return when (withTimeoutOrNull(8000) { result.await() }) {
            HotReloadResult.Status.SUCCEEDED -> null
            HotReloadResult.Status.IN_PROGRESS -> "框架正在重载"
            HotReloadResult.Status.PROCESS_DIED -> "进程已退出，请重新打开"
            HotReloadResult.Status.UNSUPPORTED -> "框架无法提供新版模块，请在 LSPosed 重新启用模块"
            HotReloadResult.Status.FAILED -> "热重载失败，请结束输入后重启输入法"
            null -> "等待框架重载结果超时"
        }
    }
}
