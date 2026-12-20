package com.mytamil.kb

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

class TamilIME : InputMethodService() {

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        return TamilKeyboardView(
            this,
            onText = { s -> currentInputConnection?.commitText(s, 1) },
            onDelete = { deleteOne() },
            onEnter = { pressEnter() },
            onPicker = {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        )
    }

    private fun deleteOne() {
        val ic = currentInputConnection ?: return
        val sel = ic.getSelectedText(0)
        if (sel.isNullOrEmpty()) ic.deleteSurroundingText(1, 0) else ic.commitText("", 1)
    }

    private fun pressEnter() {
        val ei = currentInputEditorInfo
        val action = if (ei != null) ei.imeOptions and EditorInfo.IME_MASK_ACTION else EditorInfo.IME_ACTION_NONE
        val noAction = ei != null && (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            currentInputConnection?.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }
}

enum class KType { CHAR, DEL, SPACE, ENTER, SYMBOLS, TAMIL, PICKER }

class Key(
    val label: String,
    val type: KType = KType.CHAR,
    val weight: Float = 1f,
    val popup: Boolean = false,
    val text: String = label
)

private fun letters(s: String, popup: Boolean): List<Key> =
    s.split(" ").map { Key(it, popup = popup) }

private fun bottomRow(first: Key): List<Key> = listOf(
    first,
    Key("\uD83C\uDF10", KType.PICKER),
    Key(","),
    Key("தமிழ்", KType.SPACE, 3f, text = " "),
    Key("."),
    Key("\u232B", KType.DEL, 1.4f),
    Key("\u21B5", KType.ENTER, 1.4f)
)

private val tamilRows: List<List<Key>> = listOf(
    letters("அ ஆ இ ஈ உ ஊ எ ஏ ஐ", false),
    letters("ஒ ஓ ஔ ஃ", false) + letters("ஜ ஷ ஸ ஹ க்ஷ", true),
    letters("க ங ச ஞ ட ண த ந ப", true),
    letters("ம ய ர ல வ ழ ள ற ன", true),
    bottomRow(Key("123", KType.SYMBOLS, 1.4f))
)

private val symbolRows: List<List<Key>> = listOf(
    letters("1 2 3 4 5 6 7 8 9 0", false),
    letters("₹ @ # % & - + ( ) /", false),
    letters("* \" ' : ; ! ? _ = ~", false),
    letters("< > [ ] { } | \\ ^ `", false),
    bottomRow(Key("அஆ", KType.TAMIL, 1.4f))
)

class TamilKeyboardView(
    context: Context,
    private val onText: (String) -> Unit,
    private val onDelete: () -> Unit,
    private val onEnter: () -> Unit,
    private val onPicker: () -> Unit
) : View(context) {

    private val d = resources.displayMetrics.density
    private val keyRowH = 40f * d
    private val popupRowH = 36f * d
    private val popupRows = 2
    private val popupCols = 7
    private val gap = 3f * d

    private var rows: List<List<Key>> = tamilRows
    private val hit = ArrayList<RectF>()
    private val flat = ArrayList<Key>()

    private var activeIdx = -1
    private var active: Key? = null
    private var items: List<String> = emptyList()
    private var selected = -1

    private val uiHandler = Handler(Looper.getMainLooper())
    private val repeatDel = object : Runnable {
        override fun run() {
            onDelete()
            uiHandler.postDelayed(this, 60)
        }
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val ink = Color.parseColor("#212121")

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = (popupRowH * popupRows + keyRowH * 5).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutKeys()
    }

    private fun layoutKeys() {
        hit.clear()
        flat.clear()
        val w = width.toFloat()
        var top = popupRowH * popupRows
        for (row in rows) {
            val total = row.sumOf { it.weight.toDouble() }.toFloat()
            var x = 0f
            for (k in row) {
                val kw = w * k.weight / total
                hit.add(RectF(x, top, x + kw, top + keyRowH))
                flat.add(k)
                x += kw
            }
            top += keyRowH
        }
    }

    private fun switchPage(symbols: Boolean) {
        rows = if (symbols) symbolRows else tamilRows
        layoutKeys()
    }

    private fun variants(c: String): List<String> = listOf(
        c, c + "\u0BBE", c + "\u0BBF", c + "\u0BC0", c + "\u0BC1", c + "\u0BC2",
        c + "\u0BC6", c + "\u0BC7", c + "\u0BC8", c + "\u0BCA", c + "\u0BCB",
        c + "\u0BCC", c + "\u0BCD"
    )

    private fun drawCentered(c: Canvas, s: String, r: RectF, size: Float, color: Int) {
        textPaint.textSize = size
        textPaint.color = color
        val fm = textPaint.fontMetrics
        val y = r.centerY() - (fm.ascent + fm.descent) / 2f
        c.drawText(s, r.centerX(), y, textPaint)
    }

    private fun cellRect(i: Int, cellW: Float): RectF {
        val col = i % popupCols
        val row = i / popupCols
        return RectF(
            col * cellW + gap / 2, row * popupRowH + gap / 2,
            (col + 1) * cellW - gap / 2, (row + 1) * popupRowH - gap / 2
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.parseColor("#ECEFF1"))

        val area = RectF(0f, 0f, width.toFloat(), popupRowH * popupRows)
        fillPaint.color = Color.parseColor("#CFD8DC")
        canvas.drawRect(area, fillPaint)

        if (items.isNotEmpty()) {
            val cellW = width / popupCols.toFloat()
            for (i in items.indices) {
                val r = cellRect(i, cellW)
                fillPaint.color = if (i == selected) Color.parseColor("#FFB300") else Color.WHITE
                canvas.drawRoundRect(r, 6f * d, 6f * d, fillPaint)
                drawCentered(canvas, items[i], r, 22f * d, ink)
            }
        } else {
            drawCentered(
                canvas, "எழுத்தைத் தொட்டு மேலே நகர்த்தவும்", area,
                14f * d, Color.parseColor("#607D8B")
            )
        }

        for (i in flat.indices) {
            val k = flat[i]
            val r = RectF(hit[i])
            r.inset(gap / 2f, gap / 2f)
            val special = k.type != KType.CHAR && k.type != KType.SPACE
            fillPaint.color = when {
                i == activeIdx -> Color.parseColor("#90CAF9")
                special -> Color.parseColor("#B0BEC5")
                else -> Color.WHITE
            }
            canvas.drawRoundRect(r, 6f * d, 6f * d, fillPaint)
            val size = if (k.type == KType.CHAR) 20f * d else 15f * d
            drawCentered(canvas, k.label, r, size, ink)
        }
    }

    private fun keyAt(x: Float, y: Float): Int {
        for (i in hit.indices) if (hit[i].contains(x, y)) return i
        return -1
    }

    private fun popupIndexAt(x: Float, y: Float): Int {
        if (y >= popupRowH * popupRows) return -1
        val cellW = width / popupCols.toFloat()
        val col = (x / cellW).toInt().coerceIn(0, popupCols - 1)
        val row = (y / popupRowH).toInt().coerceIn(0, popupRows - 1)
        val idx = row * popupCols + col
        return if (idx < items.size) idx else -1
    }

    private fun pressKey(i: Int) {
        val k = flat[i]
        activeIdx = i
        active = k
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        items = if (k.popup) variants(k.text) else emptyList()
        selected = -1
        if (k.type == KType.DEL) {
            onDelete()
            uiHandler.postDelayed(repeatDel, 400)
        }
        invalidate()
    }

    private fun resetState() {
        activeIdx = -1
        active = null
        items = emptyList()
        selected = -1
        invalidate()
    }

    private fun releaseKey(x: Float, y: Float) {
        uiHandler.removeCallbacks(repeatDel)
        val k = active
        if (k != null) {
            if (k.popup && selected >= 0 && selected < items.size) {
                onText(items[selected])
            } else {
                val inKey = activeIdx in hit.indices && hit[activeIdx].contains(x, y)
                val fire = if (k.popup) y >= popupRowH * popupRows else inKey
                if (fire) {
                    when (k.type) {
                        KType.CHAR, KType.SPACE -> onText(k.text)
                        KType.ENTER -> onEnter()
                        KType.PICKER -> onPicker()
                        KType.SYMBOLS -> switchPage(true)
                        KType.TAMIL -> switchPage(false)
                        KType.DEL -> {}
                    }
                }
            }
        }
        resetState()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = keyAt(e.x, e.y)
                if (i >= 0) pressKey(i)
            }
            MotionEvent.ACTION_MOVE -> {
                if (active?.popup == true) {
                    selected = popupIndexAt(e.x, e.y)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> releaseKey(e.x, e.y)
            MotionEvent.ACTION_CANCEL -> {
                uiHandler.removeCallbacks(repeatDel)
                resetState()
            }
        }
        return true
    }
}
