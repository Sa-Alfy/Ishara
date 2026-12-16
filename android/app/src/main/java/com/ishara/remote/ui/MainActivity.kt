package com.ishara.remote.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ishara.remote.R
import com.ishara.remote.input.TouchpadController
import com.ishara.remote.net.TcpInputClient

class MainActivity : AppCompatActivity() {

    private lateinit var ipInput: EditText
    private lateinit var connectButton: Button
    private lateinit var statusText: TextView
    private lateinit var touchpadView: View
    private lateinit var leftClickButton: Button

    private var isConnectedOrConnecting = false

    private val client by lazy {
        TcpInputClient { state ->
            runOnUiThread { renderState(state) }
        }
    }

    private val touchpadController by lazy {
        TouchpadController(
            onMove = { dx, dy -> client.sendMove(dx, dy) },
            onTapClick = {
                client.sendLeftButton(true)
                client.sendLeftButton(false)
            }
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ipInput = findViewById(R.id.ipInput)
        connectButton = findViewById(R.id.connectButton)
        statusText = findViewById(R.id.statusText)
        touchpadView = findViewById(R.id.touchpadView)
        leftClickButton = findViewById(R.id.leftClickButton)

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        ipInput.setText(prefs.getString(KEY_LAST_IP, ""))

        connectButton.setOnClickListener {
            if (isConnectedOrConnecting) {
                client.disconnect()
            } else {
                val ip = ipInput.text.toString().trim()
                prefs.edit().putString(KEY_LAST_IP, ip).apply()
                client.connect(ip)
            }
        }

        touchpadView.setOnTouchListener { _, event ->
            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> TouchpadController.Action.DOWN
                MotionEvent.ACTION_MOVE -> TouchpadController.Action.MOVE
                MotionEvent.ACTION_UP -> TouchpadController.Action.UP
                MotionEvent.ACTION_CANCEL -> TouchpadController.Action.CANCEL
                else -> null
            }
            if (action != null) {
                touchpadController.onTouch(action, event.x, event.y, event.eventTime)
            }
            true
        }

        leftClickButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    client.sendLeftButton(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    client.sendLeftButton(false)
                }
            }
            true
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        client.disconnect()
    }

    private fun renderState(state: TcpInputClient.State) {
        when (state) {
            TcpInputClient.State.Disconnected -> {
                isConnectedOrConnecting = false
                connectButton.setText(R.string.connect)
                statusText.setText(R.string.status_disconnected)
            }
            TcpInputClient.State.Connecting -> {
                isConnectedOrConnecting = true
                connectButton.setText(R.string.disconnect)
                statusText.setText(R.string.status_connecting)
            }
            TcpInputClient.State.Connected -> {
                isConnectedOrConnecting = true
                connectButton.setText(R.string.disconnect)
                statusText.setText(R.string.status_connected)
            }
            is TcpInputClient.State.Error -> {
                isConnectedOrConnecting = false
                connectButton.setText(R.string.connect)
                statusText.text = state.message
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "ishara_prefs"
        private const val KEY_LAST_IP = "last_ip"
    }
}
