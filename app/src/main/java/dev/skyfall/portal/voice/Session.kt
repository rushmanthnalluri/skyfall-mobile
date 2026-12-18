package dev.skyfall.portal.voice

import android.content.Context
import androidx.core.content.edit
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.skyfall.portal.service.SkyfallAccessibilityService
import dev.skyfall.portal.streaming.ScreenshotProvider
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** All state transitions run on main. Network, gestures and tree reads use one serial worker. */
internal class Session(
    private val service: SkyfallAccessibilityService,
    private val profile: Profile,
    private val voice: Boolean,
    private val onStop: () -> Unit,
) {
    private val phone = Phone(service)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val approval = Approval(SystemClock::elapsedRealtime)
    private val grid = VoiceGrid(service)
    private val pill = VoicePill(service, ::input)
    private var muted = false
    private var last = ""
    private var planner: Planner? = null
    private var task: Task? = null
    private var asking = false
    private var busy = false
    private var closed = false
    @Volatile private var epoch = 0
    private val history = Trajectory(service)
    private val speech = Speech(service, ::input, ::micFailed) {
        if (!busy) pill.show("Listening  ·  " + if (approval.waiting || asking) last else "Skyfall")
    }
    private val timeout = Runnable { close() }

    fun start(goal: String?) {
        pill.mic(voice,false)
        speech.enable(voice)
        resetTimer()
        if (goal == null) reply("Skyfall ready. Say help for commands.")
        else main.postDelayed({ if (!closed && epoch == 0) input("task $goal") },900)
    }

    private fun resetTimer() {
        main.removeCallbacks(timeout)
        main.postDelayed(timeout,300_000)
    }

    private fun reply(text: String) {
        last = text
        pill.show(if (voice && !muted) "Speaking  ·  $text" else text)
        if (voice && !muted) speech.say(text)
    }

    private fun micFailed(reason: String) {
        if (closed) return
        muted = true
        speech.enable(false)
        pill.mic(voice,true)
        pill.show(reason)
    }

    private fun input(raw: String) {
        if (closed) return
        resetTimer()
        if (voice && !muted && !pill.editing) speech.enable(true)
        val phrase = raw.trim().replaceFirst(Regex("^skyfall +",RegexOption.IGNORE_CASE),"")
        val command = normalize(phrase)
        when (command) {
            "stop", "stop listening", "exit", "stop skyfall" -> return close()
            "move" -> return pill.move()
            "keyboard" -> {
                speech.enable(false)
                return pill.keyboard()
            }
            "toggle mic", "mute", "pause" -> {
                if (!voice) return
                muted = !muted
                speech.enable(!muted)
                pill.mic(true,muted)
                pill.show(if (muted) "Muted  ·  tap Resume" else "Listening")
                return
            }
            "cancel", "no", "never mind" -> { grid.hide(); return end("Cancelled") }
            "repeat" -> return reply(last)
            "help" -> return reply("Try open Maps, show numbers, tap five, show grid, zoom five, touch two, hide grid, scroll down, type hello, read screen, home, move, cancel or stop. Say task before an AI request.")
            "" -> return
        }
        if (busy) return
        if (approval.waiting) {
            if (command != "confirm" && command != "confirm action") return reply("Say confirm or cancel.")
            return async({ phone.screen() }) { screen ->
                val step = approval.take(screen.stamp())
                if (step == null) end("Screen changed or approval expired. Cancelled.")
                else execute(step,screen)
            }
        }
        if (command == "confirm" || command == "confirm action") return reply("No action is waiting.")
        if (asking) {
            asking = false
            task?.clarification = phrase.take(500)
            return plan()
        }
        val step = Step.local(phrase) ?: return reply("Say help for commands, or say task before a request.")
        when (step.op) {
            Op.GRID -> {
                runCatching { grid.show() }.onFailure { return reply("Grid unavailable.") }
                return reply("Grid on. Say zoom or touch and a number from one to nine.")
            }
            Op.DISMISS -> { grid.hide(); return reply("Grid off.") }
            Op.ZOOM -> return reply(if (grid.select(step.target!!,true) != null) "Grid ready." else "Say show grid first.")
            Op.TOUCH -> if (grid.select(step.target!!,false) == null) return reply("Show grid, then choose one to nine.")
            else -> grid.hide()
        }
        if (step.op == Op.TASK) {
            if (profile.provider() == 0) return reply("Choose an AI provider in Voice settings first.")
            task = Task(step.value.take(1500),profile.steps())
            planner = Planner(profile)
            history.start(Profile.NAMES[profile.provider()])
            return plan()
        }
        history.start("Local")
        if (step.op in setOf(Op.READ,Op.TAP,Op.TYPE,Op.SWIPE,Op.TOUCH)) {
            async({ phone.screen() }) { review(step,it) }
        } else execute(step,null)
    }

    private fun plan() {
        val run = task ?: return
        val ai = planner ?: return
        if (run.performed.size >= run.limit) return end("Step limit reached.")
        pill.show("Planning  ·  ${run.performed.size+1} of ${run.limit}")
        async({
            val before = phone.screen()
            val image = if (profile.vision()) ScreenshotProvider.captureBase64Png(service) else null
            if (image != null && before.stamp() != phone.screen().stamp()) throw VoiceProblem("Screen changed during capture.")
            val step = ai.next(run,before.forModel(),image)
            val after = phone.screen()
            if (after.stamp() != before.stamp()) throw VoiceProblem("Screen changed. Task stopped.")
            step to after
        }) { (step,screen) ->
            history.add("${step.op} · proposed")
            if (runCatching { run.checkNext(step) }.isFailure) return@async end("Repeated step. Task stopped.")
            when (step.op) {
                Op.DONE -> end("Assistant: ${step.value}", "Provider finished")
                Op.ASK -> {
                    asking = true
                    run.performed.add(step)
                    reply(step.value)
                }
                else -> review(step,screen)
            }
        }
    }

    private fun review(step: Step, screen: Screen) {
        if (step.op == Op.TOUCH) {
            val cell = grid.select(step.target!!,false) ?: return end("Grid unavailable.")
            approval.offer(step.copy(value=cell.toString()),screen.stamp())
            history.add("Grid touch · awaiting confirmation")
            return reply("Touch cell ${step.target} in ${screen.pkg}. Say confirm or cancel.")
        }
        if (step.op == Op.READ) {
            val text = screen.controls.take(12).joinToString(". ") {
                "${it.index}, ${it.label().ifBlank { it.category.name.lowercase() }}"
            }.ifEmpty { screen.lines.take(6).joinToString(". ") }
            return end(text.ifBlank { "No readable controls." },"Read screen")
        }
        if (step.op == Op.TAP || step.op == Op.TYPE) {
            val target = screen.resolve(step)
            val label = target.label()
            if (step.review(task != null,label)) {
                approval.offer(step,screen.stamp())
                history.add("${step.op} #${target.index} · awaiting confirmation")
                val detail = if (step.op == Op.TYPE) "Replace text with ${step.value}" else "Tap"
                return reply("$detail on control ${target.index}, $label in ${screen.pkg}. Say confirm or cancel.")
            }
        }
        execute(step,screen)
    }

    private fun execute(step: Step, screen: Screen?) {
        val bounds = pill.bounds()
        val cell = if (step.op == Op.TOUCH) grid.select(step.target!!,false) else null
        if (step.op == Op.TOUCH && (cell == null || cell.toString() != step.value)) return end("Grid moved. Cancelled.")
        grid.hide()
        val id = step.target?.let { " #$it" }.orEmpty()
        history.add("${step.op}$id · dispatch")
        pill.show("Running  ·  ${step.op}$id")
        async({ phone.execute(step,screen,bounds,cell) }) { success ->
            if (!success) return@async end("Action failed. Check the screen.")
            history.add("${step.op}$id · dispatched")
            val run = task ?: return@async end(when (step.op) {
                Op.DIAL -> "Dialer opened. Check the number."
                Op.MESSAGE -> "Draft opened. Check the recipient and text before sending."
                else -> "Done."
            })
            run.performed.add(step)
            busy = true
            val ticket = epoch
            main.postDelayed({ if (ticket == epoch) plan() },1100)
        }
    }

    private fun <T> async(block: () -> T, done: (T) -> Unit) {
        busy = true
        val ticket = epoch
        worker.execute {
            if (ticket != epoch) return@execute
            val result = runCatching(block)
            main.post {
                if (ticket == epoch) {
                    busy = false
                    try {
                        done(result.getOrThrow())
                    } catch (e: Exception) {
                        end((e as? VoiceProblem)?.message ?: "Task failed. Check the screen, network and provider settings.")
                    }
                }
            }
        }
    }

    private fun end(message: String, outcome: String = message) {
        history.add(outcome)
        history.finish()
        reset()
        reply(message)
    }

    private fun reset() {
        epoch++
        planner?.cancel()
        planner = null
        task = null
        approval.clear()
        asking = false
        busy = false
    }

    fun close() {
        if (closed) return
        closed = true
        if (busy || approval.waiting || asking) history.add("Stopped")
        reset()
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        speech.close()
        grid.hide()
        pill.close()
        onStop()
    }
}

/** Keep operation metadata only, never prompts, screen contents, API keys or dictated text. */
internal class Trajectory(context: Context) {
    private val prefs = Profile.prefs(context)
    private val rows = JSONArray(prefs.getString("runs","[]"))
    private var active: JSONArray? = null
    fun start(mode: String) {
        if (rows.length() >= 30) rows.remove(0)
        val events = JSONArray()
        rows.put(JSONObject().put("title", DateFormat.getDateTimeInstance().format(Date())+" · "+mode).put("steps",events))
        active = events
        add("Started")
    }
    fun finish() { active = null }
    fun add(event: String) {
        val list = active ?: return
        list.put(event)
        prefs.edit { putString("runs",rows.toString()) }
    }
    fun render() = (rows.length()-1 downTo 0).joinToString("\n\n") { i ->
        val row = rows.getJSONObject(i)
        val steps = row.getJSONArray("steps")
        row.getString("title")+"\n"+(0 until steps.length()).joinToString("\n") { "  •  "+steps.getString(it) }
    }
}
