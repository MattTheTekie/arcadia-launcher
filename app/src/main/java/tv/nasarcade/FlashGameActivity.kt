package tv.nasarcade

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class FlashGameActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var pointer: TextView
    private var pointerX = 0f
    private var pointerY = 0f
    private var leftHeld = false
    private var rightHeld = false
    private var middleHeld = false
    private var slowPointer = false
    private var lastMove = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val title = intent.getStringExtra("title") ?: "Flash Game"
        val path = intent.getStringExtra("swfPath") ?: run { finish(); return }
        val swf = File(path)
        if (!swf.isFile) { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.allowFileAccessFromFileURLs = true
            settings.allowUniversalAccessFromFileURLs = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webChromeClient = WebChromeClient()
            isFocusable = true
            isFocusableInTouchMode = true
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        pointer = TextView(this).apply {
            text = "●"
            textSize = 23f
            setTextColor(Color.rgb(63, 232, 211))
            setShadowLayer(5f, 1f, 1f, Color.BLACK)
            isClickable = false
        }
        root.addView(pointer, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.START
        })
        setContentView(root)
        pointer.post {
            pointerX = web.width / 2f
            pointerY = web.height / 2f
            updatePointer()
        }
        val base = swf.parentFile?.toURI()?.toString() ?: "file:///"
        val safeSwfName = swf.name.replace("\\", "").replace("\"", "")
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
            <style>html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#000}#game{width:100%;height:100%;display:flex;align-items:center;justify-content:center}</style>
            <script src="https://unpkg.com/@ruffle-rs/ruffle"></script></head>
            <body><div id="game"></div><script>
            window.RufflePlayer=window.RufflePlayer||{};
            window.addEventListener("load",function(){
              const r=window.RufflePlayer.newest();
              const p=r.createPlayer(); p.style.width="100%";p.style.height="100%";
              document.getElementById("game").appendChild(p);
              p.load({url:"${safeSwfName}"});
            });
            </script></body></html>
        """.trimIndent()
        web.loadDataWithBaseURL(base, html, "text/html", "UTF-8", null)
        web.requestFocus()
    }

    private fun updatePointer() {
        pointer.translationX = pointerX
        pointer.translationY = pointerY
    }

    private fun sendMouse(action: Int, button: Int) {
        if (!::web.isInitialized) return
        val now = android.os.SystemClock.uptimeMillis()
        val mouseAction = when (action) {
            MotionEvent.ACTION_DOWN -> MotionEvent.ACTION_BUTTON_PRESS
            MotionEvent.ACTION_UP -> MotionEvent.ACTION_BUTTON_RELEASE
            else -> MotionEvent.ACTION_HOVER_MOVE
        }
        val event = MotionEvent.obtain(now, now, mouseAction, pointerX, pointerY, 0).apply {
            source = android.view.InputDevice.SOURCE_MOUSE
            actionButton = button
        }
        web.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun sendClickDown(button: Int) {
        when (button) {
            MotionEvent.BUTTON_PRIMARY -> leftHeld = true
            MotionEvent.BUTTON_SECONDARY -> rightHeld = true
            MotionEvent.BUTTON_TERTIARY -> middleHeld = true
        }
        sendMouse(MotionEvent.ACTION_DOWN, button)
    }

    private fun sendClickUp(button: Int) {
        when (button) {
            MotionEvent.BUTTON_PRIMARY -> leftHeld = false
            MotionEvent.BUTTON_SECONDARY -> rightHeld = false
            MotionEvent.BUTTON_TERTIARY -> middleHeld = false
        }
        sendMouse(MotionEvent.ACTION_UP, button)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_MOVE &&
            (event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) ||
             event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
            val now = android.os.SystemClock.uptimeMillis()
            val elapsed = if (lastMove == 0L) 16L else (now - lastMove).coerceIn(8L, 50L)
            lastMove = now
            val speed = if (slowPointer) 7f else 15f
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            pointerX = (pointerX + x * speed * elapsed / 16f).coerceIn(0f, (web.width - 2).coerceAtLeast(1).toFloat())
            pointerY = (pointerY + y * speed * elapsed / 16f).coerceIn(0f, (web.height - 2).coerceAtLeast(1).toFloat())
            updatePointer()
            if (leftHeld) sendMouse(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY)
            else if (rightHeld) sendMouse(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_SECONDARY)
            else if (middleHeld) sendMouse(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_TERTIARY)
            val rx = event.getAxisValue(MotionEvent.AXIS_RX).takeIf { kotlin.math.abs(it) > 0.01f }
                ?: event.getAxisValue(MotionEvent.AXIS_Z)
            val ry = event.getAxisValue(MotionEvent.AXIS_RY).takeIf { kotlin.math.abs(it) > 0.01f }
                ?: event.getAxisValue(MotionEvent.AXIS_RZ)
            if (kotlin.math.abs(rx) > 0.15f || kotlin.math.abs(ry) > 0.15f) {
                val scroll = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, pointerX, pointerY, 0)
                scroll.source = android.view.InputDevice.SOURCE_MOUSE
                scroll.setAxisValue(MotionEvent.AXIS_VSCROLL, -ry * 3f)
                scroll.setAxisValue(MotionEvent.AXIS_HSCROLL, rx * 3f)
                web.dispatchGenericMotionEvent(scroll)
                scroll.recycle()
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun mappedMouseButton(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_BUTTON_R1 -> MotionEvent.BUTTON_PRIMARY
        KeyEvent.KEYCODE_BUTTON_L1 -> MotionEvent.BUTTON_SECONDARY
        KeyEvent.KEYCODE_BUTTON_R3 -> MotionEvent.BUTTON_TERTIARY
        else -> null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_THUMBL) { slowPointer = true; return true }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_L2) {
            val scroll = MotionEvent.obtain(android.os.SystemClock.uptimeMillis(), android.os.SystemClock.uptimeMillis(),
                MotionEvent.ACTION_SCROLL, pointerX, pointerY, 0)
            scroll.source = android.view.InputDevice.SOURCE_MOUSE
            scroll.setAxisValue(MotionEvent.AXIS_VSCROLL, -3f)
            web.dispatchGenericMotionEvent(scroll); scroll.recycle()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_R2) {
            val scroll = MotionEvent.obtain(android.os.SystemClock.uptimeMillis(), android.os.SystemClock.uptimeMillis(),
                MotionEvent.ACTION_SCROLL, pointerX, pointerY, 0)
            scroll.source = android.view.InputDevice.SOURCE_MOUSE
            scroll.setAxisValue(MotionEvent.AXIS_VSCROLL, 3f)
            web.dispatchGenericMotionEvent(scroll); scroll.recycle()
            return true
        }
        val button = mappedMouseButton(keyCode) ?: return if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); true } else super.onKeyDown(keyCode, event)
        if (event?.repeatCount == 0) sendClickDown(button)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_THUMBL) { slowPointer = false; return true }
        val button = mappedMouseButton(keyCode) ?: return super.onKeyUp(keyCode, event)
        sendClickUp(button)
        return true
    }

    override fun onPause() {
        if (leftHeld) sendClickUp(MotionEvent.BUTTON_PRIMARY)
        if (rightHeld) sendClickUp(MotionEvent.BUTTON_SECONDARY)
        if (middleHeld) sendClickUp(MotionEvent.BUTTON_TERTIARY)
        super.onPause()
    }

    override fun onDestroy() {
        if (::web.isInitialized) { web.stopLoading(); web.destroy() }
        super.onDestroy()
    }
}
