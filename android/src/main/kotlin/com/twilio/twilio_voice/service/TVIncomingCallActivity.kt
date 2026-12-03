package com.twilio.twilio_voice.service

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.twilio.twilio_voice.receivers.TVBroadcastReceiver
import com.twilio.twilio_voice.types.TVNativeCallActions
import com.twilio.twilio_voice.types.TVNativeCallEvents

/**
 * Full-screen incoming VoIP call UI shown over the lockscreen (via [FullScreenIntent]) when a
 * self-managed incoming call arrives.
 *
 * Tapping "Contestar" launches the host [MainActivity] directly with [TVConnectionService.EXTRA_ANSWER_CALL_HANDLE]
 * so the answer transition originates from a real foreground Activity tap (exempt from Android 14-17
 * Background Activity Launch restrictions and eligible for while-in-use microphone FGS).
 */
class TVIncomingCallActivity : Activity() {

    companion object {
        const val TAG = "TVIncomingCallActivity"
        const val EXTRA_CALLER_NAME = "EXTRA_CALLER_NAME"
    }

    private var callHandle: String? = null
    private var isReceiverRegistered = false
    private var isActionTaken = false

    private val callEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val eventHandle = intent.getStringExtra(TVBroadcastReceiver.EXTRA_CALL_HANDLE)
                ?: intent.getStringExtra(TVConnectionService.EXTRA_CALL_HANDLE)
            if (callHandle != null && eventHandle != null && eventHandle != callHandle) {
                return
            }
            Log.d(TAG, "Dismissing incoming call UI due to $action")
            finishSafely()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureLockscreenWindow()

        callHandle = intent?.getStringExtra(TVConnectionService.EXTRA_CALL_HANDLE)
            ?: TVConnectionService.getIncomingCallHandle()
        val callerName = intent?.getStringExtra(EXTRA_CALLER_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: "Llamada Segura de Mega Joya"

        if (!TVConnectionService.hasIncomingCallPending(callHandle)) {
            Log.d(TAG, "onCreate: no pending incoming call for handle=$callHandle; closing")
            finishSafely()
            return
        }

        registerCallReceivers()
        setContentView(buildContentView(callerName))
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newHandle = intent?.getStringExtra(TVConnectionService.EXTRA_CALL_HANDLE)
        if (!newHandle.isNullOrBlank()) {
            callHandle = newHandle
        }
        if (!TVConnectionService.hasIncomingCallPending(callHandle)) {
            finishSafely()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isActionTaken && !TVConnectionService.hasIncomingCallPending(callHandle)) {
            Log.d(TAG, "onResume: incoming call no longer pending; closing")
            finishSafely()
        }
    }

    override fun onDestroy() {
        unregisterCallReceivers()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun configureLockscreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun registerCallReceivers() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(TVConnectionService.ACTION_DISMISS_INCOMING_UI)
            addAction(TVBroadcastReceiver.ACTION_CALL_ENDED)
            addAction(TVNativeCallActions.ACTION_ANSWERED)
            addAction(TVNativeCallActions.ACTION_REJECTED)
            addAction(TVNativeCallEvents.EVENT_MISSED)
            addAction(TVNativeCallEvents.EVENT_DISCONNECTED_LOCAL)
            addAction(TVNativeCallEvents.EVENT_DISCONNECTED_REMOTE)
        }
        LocalBroadcastManager.getInstance(applicationContext).registerReceiver(callEventReceiver, filter)
        isReceiverRegistered = true
    }

    private fun unregisterCallReceivers() {
        if (!isReceiverRegistered) return
        try {
            LocalBroadcastManager.getInstance(applicationContext).unregisterReceiver(callEventReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "unregisterCallReceivers note: $e")
        }
        isReceiverRegistered = false
    }

    private fun buildContentView(callerName: String): LinearLayout {
        fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(28), dp(80), dp(28), dp(64))
        }

        val badge = TextView(this).apply {
            text = "LLAMADA ENTRANTE SEGURA"
            setTextColor(Color.parseColor("#93C5FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
        }
        root.addView(badge)

        val title = TextView(this).apply {
            text = callerName
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(12))
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Llamada de voz verificada"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
        }
        root.addView(subtitle)

        root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1f))

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun pillBackground(hexColor: String): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(32).toFloat()
            setColor(Color.parseColor(hexColor))
        }

        val declineButton = Button(this).apply {
            text = "Rechazar"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBackground("#DC2626")
            setPadding(dp(20), dp(16), dp(20), dp(16))
            layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                marginEnd = dp(12)
            }
            setOnClickListener { onDeclineTapped() }
        }
        buttonsRow.addView(declineButton)

        val answerButton = Button(this).apply {
            text = "Contestar"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillBackground("#16A34A")
            setPadding(dp(20), dp(16), dp(20), dp(16))
            layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                marginStart = dp(12)
            }
            setOnClickListener { onAnswerTapped() }
        }
        buttonsRow.addView(answerButton)

        root.addView(buttonsRow)
        return root
    }

    private fun onAnswerTapped() {
        if (isActionTaken) return
        isActionTaken = true
        val handle = callHandle ?: TVConnectionService.getIncomingCallHandle()
        Log.d(TAG, "onAnswerTapped: launching MainActivity to answer callHandle=$handle")

        // Immediately silence ringing and switch FGS notification toward answering state.
        TVConnectionService.onAnswerButtonTappedFromUi(applicationContext, handle)

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            if (!handle.isNullOrBlank()) {
                putExtra(TVConnectionService.EXTRA_ANSWER_CALL_HANDLE, handle)
            }
            putExtra(TVConnectionService.EXTRA_ANSWER_REQUEST_TIMESTAMP_MS, System.currentTimeMillis())
        }

        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to launch host Activity on answer tap: $e")
                Intent(applicationContext, TVConnectionService::class.java).apply {
                    action = TVConnectionService.ACTION_ANSWER
                    if (!handle.isNullOrBlank()) {
                        putExtra(TVConnectionService.EXTRA_CALL_HANDLE, handle)
                    }
                    startService(this)
                }
            }
        }
        finishSafely()
    }

    private fun onDeclineTapped() {
        if (isActionTaken) return
        isActionTaken = true
        val handle = callHandle ?: TVConnectionService.getIncomingCallHandle()
        Log.d(TAG, "onDeclineTapped: rejecting callHandle=$handle")
        Intent(applicationContext, TVConnectionService::class.java).apply {
            action = TVConnectionService.ACTION_REJECT_CALL
            if (!handle.isNullOrBlank()) {
                putExtra(TVConnectionService.EXTRA_CALL_HANDLE, handle)
            }
            startService(this)
        }
        finishSafely()
    }

    private fun finishSafely() {
        if (!isFinishing && !isDestroyed) {
            finish()
        }
    }
}
