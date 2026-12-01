package top.kiespro.stdu.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import top.kiespro.stdu.widget.service.WidgetService

class ServiceWidgetPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val demo = intent.getBooleanExtra("demo", false)
        val screenshot = intent.getBooleanExtra("screenshot", false)
        val compact = intent.getBooleanExtra("compact", false)
        val root = ScrollView(this).apply { setBackgroundColor(0xFFF6F7F9.toInt()) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(24), dp(24), dp(24)) }
        root.addView(column)
        setContentView(root)
        column.addView(TextView(this).apply { text = "喝水桌面组件"; textSize = 26f; setTextColor(0xFF202124.toInt()); setPadding(0, 0, 0, dp(12)) })
        column.addView(TextView(this).apply { text = "添加后，点击组件绑定常用饮水机"; textSize = 15f; setTextColor(0xFF59616C.toInt()); setPadding(0, 0, 0, dp(24)) })
        column.addView(TextView(this).apply { text = "喝水 · 2×2"; textSize = 16f; setTextColor(0xFF202124.toInt()); setPadding(0, dp(8), 0, dp(12)) })
        val slot = FrameLayout(this)
        column.addView(slot, LinearLayout.LayoutParams(dp(if (compact) 144 else 180), dp(if (compact) 144 else 180)))
        val visual = if (demo) ServiceWidgetVisual(WidgetService.WATER, "教学楼一层 · 饮水机", "", "启动饮水", "")
        else ServiceWidgetVisual(WidgetService.WATER, null)
        slot.addView(ServiceWidgetUpdater.render(this, visual).apply(this, slot))
        if (!screenshot) column.addView(Button(this).apply {
            text = "添加喝水组件"
            setOnClickListener {
                val manager = getSystemService(AppWidgetManager::class.java)
                if (manager?.isRequestPinAppWidgetSupported == true) manager.requestPinAppWidget(
                    ComponentName(this@ServiceWidgetPreviewActivity, WaterControlWidgetProvider::class.java), null, null,
                ) else Toast.makeText(this@ServiceWidgetPreviewActivity, "请在桌面的小组件列表中添加", Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
