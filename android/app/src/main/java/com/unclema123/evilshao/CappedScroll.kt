package com.unclema123.evilshao

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/**
 * 有最大高度的 ScrollView。
 *
 * 她的回复放在悬浮气泡里，回答长了不能把整块顶到屏幕外面去，
 * 所以这里限一个高度，超了就内部滚动。
 */
class CappedScroll @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    var maxHeightPx: Int = 0
        set(value) {
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (maxHeightPx > 0) {
            val spec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, spec)
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}