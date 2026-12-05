package com.welland.a1.health

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

class HealthPermissionsRationaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "健康互联隐私说明"
        val information = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(TextView(context).apply {
                text = "健康互联隐私说明"
                setTextAppearance(android.R.style.TextAppearance_Material_Headline)
                setAccessibilityHeading(true)
            })
            addView(TextView(context).apply {
                text = PRIVACY_TEXT
                setTextAppearance(android.R.style.TextAppearance_Material_Body1)
                setPadding(0, dp(16), 0, dp(16))
                setLineSpacing(dp(4).toFloat(), 1f)
            })
            addView(Button(context).apply {
                text = "返回"
                setOnClickListener { finish() }
            }, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val page = ScrollView(this).apply { addView(information) }
        ViewCompat.setOnApplyWindowInsetsListener(page) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(page)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val PRIVACY_TEXT = "本应用在手机上保存体脂秤的测量记录和用户资料。\n\n" +
            "选择单人模式、开启健康互联并授权后，本应用可将该用户此后保存的体重和估算体脂率写入 Android 健康互联。" +
            "您可以分开授权这两项。每条写入的测量数据包含测量时间、时区偏移和体脂秤型号。\n\n" +
            "您可以在应用内关闭同步，在健康互联设置中撤销权限、管理已写入的记录，以及决定哪些应用可以访问这些数据。" +
            "应用内的称重和历史记录始终可在本机使用。"
    }
}
