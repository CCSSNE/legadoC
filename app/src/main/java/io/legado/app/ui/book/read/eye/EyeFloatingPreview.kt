// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/** 阅读界面上可拖动的实时预览小窗，显示与识别同源的摄像头帧。 */
internal class EyeFloatingPreview(
    context: Context,
    private val onClose: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private val image = ImageView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ).apply { bottomMargin = dp(20) }
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }
    private val status = TextView(context).apply {
        text = "等待画面…"
        gravity = Gravity.CENTER
        textSize = 11f
        setTextColor(0xFFEEEEEE.toInt())
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        )
    }
    private val close = TextView(context).apply {
        text = "×"
        gravity = Gravity.CENTER
        textSize = 16f
        setTextColor(0xFFFFFFFF.toInt())
        contentDescription = "关闭悬浮预览"
        setOnClickListener { onClose() }
    }

    val view: FrameLayout = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0xCC000000.toInt())
            setStroke(dp(1), 0x66FFFFFF)
        }
        clipToOutline = true
        elevation = dp(8).toFloat()
        addView(image)
        addView(status)
        addView(close, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END))
        setOnTouchListener(object : View.OnTouchListener {
            private var lastX = 0f
            private var lastY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - lastX
                        val dy = event.rawY - lastY
                        lastX = event.rawX
                        lastY = event.rawY
                        moveBy(dx, dy)
                    }
                    else -> return false
                }
                return true
            }
        })
    }

    fun attach(parent: ViewGroup) {
        if (view.parent != null) return
        val lp = FrameLayout.LayoutParams(dp(120), dp(160), Gravity.TOP or Gravity.START).apply {
            leftMargin = (parent.width - dp(120) - dp(8)).coerceAtLeast(0)
            topMargin = dp(96)
        }
        parent.addView(view, lp)
    }

    fun detach() {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    fun setFrame(bitmap: Bitmap) {
        image.setImageBitmap(bitmap)
        status.visibility = View.GONE
    }

    private fun moveBy(dx: Float, dy: Float) {
        val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return
        val parent = view.parent as? View ?: return
        val width = if (view.width > 0) view.width else dp(120)
        val height = if (view.height > 0) view.height else dp(160)
        val maxLeft = (parent.width - width).coerceAtLeast(0)
        val maxTop = (parent.height - height).coerceAtLeast(0)
        lp.leftMargin = (lp.leftMargin + dx).toInt().coerceIn(0, maxLeft)
        lp.topMargin = (lp.topMargin + dy).toInt().coerceIn(0, maxTop)
        view.layoutParams = lp
    }
}
