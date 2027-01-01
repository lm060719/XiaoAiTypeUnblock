package io.mo.xatype.ui

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager

/**
 * 净化设置页：仅保留「内容与隐私净化」「系统与机型解锁」两组开关，外加一个诊断开关。
 * 平台 Activity + 平台控件即可，不需要 AppCompat。
 */
class MainActivity : Activity() {

    private data class Feature(val key: String, val title: String)

    private data class FeatureGroup(val title: String, val features: List<Feature>)

    private val groups = listOf(
        FeatureGroup(
            "内容与隐私净化",
            listOf(
                Feature(ConfigManager.KEY_AI_SAFETY, "解除 AI 表达拦截"),
                Feature(ConfigManager.KEY_VOICE_MODERATION, "解除语音转写审查"),
                Feature(ConfigManager.KEY_CLOUD_BLACKLIST, "拦截云端黑名单下发"),
                Feature(ConfigManager.KEY_TELEMETRY_BLOCK, "拦截小米遥测与埋点")
            )
        ),
        FeatureGroup(
            "系统与机型解锁",
            listOf(
                Feature(ConfigManager.KEY_OS_VERSION_UNBLOCK, "解除澎湃 OS 4+ 限制"),
                Feature(ConfigManager.KEY_AI_ABILITY_UNLOCK, "解除 AI 功能机型限制")
            )
        ),
        // 没有这个入口时 isVerboseLogEnabled() 恒为 false，XposedUtils.logDebug 全是死代码，
        // 指纹未命中、云黑名单参数形状这些排障信息也就永远看不到。
        FeatureGroup(
            "诊断",
            listOf(Feature(ConfigManager.KEY_VERBOSE_LOG, "详细日志（排障用）"))
        )
    )

    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = ConfigManager.getLocalPrefs(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.background_light))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        scroll.addView(root, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(title())
        groups.forEachIndexed { index, group -> root.addView(groupCard(group, first = index == 0)) }
        root.addView(restartHint())

        setContentView(scroll)
    }

    private fun title(): TextView = TextView(this).apply {
        text = getString(R.string.app_name)
        setTextColor(getColor(R.color.text_primary))
        textSize = 24f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(20))
    }

    private fun groupCard(group: FeatureGroup, first: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        val header = TextView(this).apply {
            text = group.title
            setTextColor(getColor(R.color.text_secondary))
            textSize = 13f
            setPadding(0, dp(12), 0, dp(4))
        }
        card.addView(header)
        group.features.forEachIndexed { index, feature ->
            card.addView(switchRow(feature))
            if (index != group.features.lastIndex) {
                card.addView(divider())
            }
        }
        val margin = ViewGroup.MarginLayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = if (first) 0 else dp(16)
        }
        return LinearLayout(this).apply {
            addView(card, margin)
        }
    }

    private fun switchRow(feature: Feature): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
        }
        val label = TextView(this).apply {
            text = feature.title
            setTextColor(getColor(R.color.text_primary))
            textSize = 16f
        }
        val switch = Switch(this).apply {
            isChecked = prefs.getBoolean(feature.key, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(feature.key, checked).apply()
            }
        }
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(switch, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(getColor(R.color.card_stroke))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            marginStart = dp(4)
        }
        layoutParams = lp
    }

    /** The hooked process reads its switches once per process. */
    private fun restartHint(): TextView = TextView(this).apply {
        text = getString(R.string.restart_hint)
        setTextColor(getColor(R.color.text_secondary))
        textSize = 13f
        setPadding(0, dp(20), 0, 0)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
