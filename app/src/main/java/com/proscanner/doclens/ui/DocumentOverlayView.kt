package com.proscanner.doclens.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

class DocumentOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var corners: MutableList<PointF>? = null
    private var draggingIndex = -1
    var isEditable = false

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3300E5FF")
        style = Paint.Style.FILL
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00B8D4")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    fun updateCorners(newCorners: List<PointF>?) {
        if (isEditable) return
        if (newCorners == null) {
            corners = null
            postInvalidate()
            return
        }
        val current = corners
        if (current == null || current.size != 4) {
            corners = newCorners.map { PointF(it.x, it.y) }.toMutableList()
        } else {
            val alpha = 0.35f
            for (i in 0..3) {
                current[i].x += (newCorners[i].x - current[i].x) * alpha
                current[i].y += (newCorners[i].y - current[i].y) * alpha
            }
        }
        postInvalidate()
    }

    fun setManualCorners(initialCorners: List<PointF>?) {
        corners = (initialCorners ?: listOf(
            PointF(0.12f, 0.15f), PointF(0.88f, 0.15f),
            PointF(0.88f, 0.85f), PointF(0.12f, 0.85f)
        )).map { PointF(it.x, it.y) }.toMutableList()
        isEditable = true
        invalidate()
    }

    fun getCurrentNormalizedCorners(): List<PointF> {
        return corners?.map { PointF(it.x, it.y) } ?: listOf(
            PointF(0.08f, 0.1f), PointF(0.92f, 0.1f),
            PointF(0.92f, 0.9f), PointF(0.08f, 0.9f)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pts = corners ?: return
        if (pts.size != 4) return

        val path = Path().apply {
            moveTo(pts[0].x * width, pts[0].y * height)
            lineTo(pts[1].x * width, pts[1].y * height)
            lineTo(pts[2].x * width, pts[2].y * height)
            lineTo(pts[3].x * width, pts[3].y * height)
            close()
        }

        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, linePaint)

        val radius = if (isEditable) 24f else 12f
        for (p in pts) {
            val cx = p.x * width
            val cy = p.y * height
            canvas.drawCircle(cx, cy, radius, handlePaint)
            canvas.drawCircle(cx, cy, radius, handleStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEditable) return false
        val pts = corners ?: return false

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                draggingIndex = pts.indexOfFirst { p ->
                    hypot(p.x * width - event.x, p.y * height - event.y) < 90f
                }
                return draggingIndex != -1
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingIndex != -1) {
                    pts[draggingIndex].x = (event.x / width).coerceIn(0.01f, 0.99f)
                    pts[draggingIndex].y = (event.y / height).coerceIn(0.01f, 0.99f)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingIndex = -1
            }
        }
        return super.onTouchEvent(event)
    }
}
