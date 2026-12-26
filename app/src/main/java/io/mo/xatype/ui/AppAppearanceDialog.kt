package io.mo.xatype.ui

import android.content.Intent
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import io.mo.xatype.R
import io.mo.xatype.config.AppearanceProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.Collator

internal class AppAppearanceDialog(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences
) {
    private val kit = SettingsKit(activity)
    private val modes = AppearanceProfiles.appModes(prefs.getString(AppearanceProfiles.APP_MODES, null)).toMutableMap()
    private val choices = arrayOf("跟随全局", "浅色", "深色")
    private data class App(val name: String, val pkg: String)
    private var apps = emptyList<App>()
    private var visible = emptyList<App>()

    private fun selection(pkg: String) = when (modes[pkg]) {
        null -> 0
        false -> 1
        true -> 2
    }

    private inner class Row {
        val title = kit.rowTitle("")
        val mode = kit.rowValue("")
        val view = kit.row().apply {
            tag = this@Row
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(mode)
        }
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val app = getItem(position)
            val row = convertView?.tag as? Row ?: Row()
            row.title.text = app.name
            row.mode.text = choices[selection(app.pkg)]
            row.view.setOnClickListener { choose(app) }
            return row.view
        }
    }

    private fun choose(app: App) {
        AlertDialog.Builder(activity).setTitle(app.name)
            .setSingleChoiceItems(choices, selection(app.pkg)) { dialog, index ->
                if (index == 0) modes.remove(app.pkg) else modes[app.pkg] = index == 2
                prefs.edit().putString(AppearanceProfiles.APP_MODES,
                    if (modes.isEmpty()) null else JSONObject(modes).toString()).apply()
                adapter.notifyDataSetChanged()
                dialog.dismiss()
            }.setNegativeButton("取消", null).show()
    }

    fun show() {
        val search = AppCompatEditText(activity).apply {
            hint = "搜索应用或包名"
            setSingleLine()
        }
        val empty = kit.label("正在加载…", 15f, R.color.text_secondary).apply { gravity = Gravity.CENTER }
        val list = ListView(activity).apply {
            adapter = this@AppAppearanceDialog.adapter
            emptyView = empty
            divider = null
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(search, LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = kit.dp(20)
                marginEnd = marginStart
            })
            addView(list, LinearLayout.LayoutParams(-1, kit.dp(380), 1f))
            addView(empty, -1, kit.dp(100))
        }
        fun filter() {
            val query = search.text.toString().trim()
            visible = apps.filter { it.name.contains(query, true) || it.pkg.contains(query, true) }
            adapter.notifyDataSetChanged()
            list.setSelection(0)
        }
        search.doAfterTextChanged { filter() }
        val dialog = AlertDialog.Builder(activity).setTitle("按应用设置").setView(content)
            .setPositiveButton("完成", null).show()
        val configured = modes.keys.toSet()
        val job = activity.lifecycleScope.launch {
            apps = withContext(Dispatchers.IO) {
                val pm = activity.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val labels = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
                    .associate { info ->
                        val pkg = info.activityInfo.packageName
                        pkg to runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                    }
                val collator = Collator.getInstance()
                (labels.keys + configured).map { App(labels[it] ?: it, it) }
                    .sortedWith(compareByDescending<App> { it.pkg in configured }
                        .thenBy(collator) { it.name })
            }
            empty.text = "未找到应用"
            filter()
        }
        dialog.setOnDismissListener { job.cancel() }
    }
}
