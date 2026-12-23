package org.wellshare.app

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import java.time.LocalDate

/** "Ask for more time": choose the minutes, add a reason, send. Used on the block screen and under Rules. */
class AskPanel(
    private val activity: Activity,
    private val ui: Ui,
    private val kind: String,
    private val target: String,
    private val name: String,
    private val onSent: () -> Unit,
) {
    private var minutes = 15
    private val choices = ui.row()
    private val reason = ui.input("Reason (optional)", maxLength = 140, sentences = true)
    private val status = ui.small("", ui.error).apply { visibility = View.GONE }
    private lateinit var send: View

    val view: LinearLayout = ui.column().apply {
        addView(ui.heading("Ask for more time"))
        addView(ui.gap(10))
        addView(choices, ui.fullWidth())
        addView(ui.gap(10))
        addView(reason, ui.fullWidth())
        addView(ui.gap(10))
        send = ui.button("Ask your mentor") { submit() }
        addView(send, ui.fullWidth())
        addView(status)
    }

    init { drawChoices() }

    private fun drawChoices() {
        choices.removeAllViews()
        val options = listOf(15 to "15 min", 30 to "30 min", 60 to "1 hour")
        options.forEachIndexed { i, (m, text) ->
            choices.addView(ui.choice(text, m == minutes) { minutes = m; drawChoices() },
                ui.weight().apply { if (i < options.lastIndex) marginEnd = ui.dp(8) })
        }
    }

    private fun submit() {
        val prefs = Prefs(activity)
        val token = prefs.token ?: return
        val device = prefs.deviceHash ?: return
        send.isEnabled = false
        status.visibility = View.VISIBLE
        status.setTextColor(ui.muted)
        status.text = "Sending…"
        val why = reason.text.toString().trim()
        val app = activity.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val error = try {
                RulesStore.save(app, Api.requestTime(token, device, kind, target, name, minutes, why, LocalDate.now().toString()))
                null
            } catch (e: Api.ApiError) {
                e.message
            } catch (e: Exception) {
                "Couldn't send the request. Try again."
            }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (error == null) onSent()
                else { send.isEnabled = true; status.setTextColor(ui.error); status.text = error }
            }
        }.start()
    }
}
