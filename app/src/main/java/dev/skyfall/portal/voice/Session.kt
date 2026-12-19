package dev.skyfall.portal.voice

import android.content.Context
import androidx.core.content.edit
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.skyfall.portal.BuildConfig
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
    private val restartPractice = RestartPractice()
    private val recoveryCheck = RecoveryCheck(service)
    private val speechPreferences = SpeechPreferences.load(service)
    private val draftStore = RecoverableDraftStore(service)
    private val tutorial = FirstSession(Profile.prefs(service).getBoolean("verifiedClockTab", false))
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val approval = Approval(SystemClock::elapsedRealtime)
    private val grid = VoiceGrid(service)
    private val pill = VoicePill(service) { input(it, false) }
    private var muted = false
    private var standby = false
    private val recipients = RecipientReview(SystemClock::elapsedRealtime)
    private var guided: GuidedTask? = null
    private var draft: Dictation? = null
    private var draftStamp: String? = null
    private var applyingLocalDraft = false
    private var draftSaveError = false
    private var pendingGesture: GridGesture? = null
    private val spokenTargets = SpokenTargets()
    private var readingStamp: String? = null
    private var readingText = false
    private var page = 0
    private var last = ""
    private var reviewPrompt = ""
    private var planner: Planner? = null
    private var task: Task? = null
    private var asking = false
    private var busy = false
    private var closed = false
    @Volatile private var epoch = 0
    private val history = Trajectory(service)
    private val speech = Speech(service, { input(it, true) }, ::micFailed,
        micInterrupted = { recoveryCheck.observed(RecoveryCheck.Case.MIC) }) {
        if (recoveryCheck.micReady()) {
            reply(RecoveryCheck.REPORT_PROMPT)
        } else if (!busy) pill.show(when {
            standby -> "Standby  ·  Say Skyfall wake up"
            guided != null -> "Listening  ·  $last"
            draft != null -> "Dictating  ·  Say finish dictation"
            approval.waiting || asking || recipients.waiting -> "Listening  ·  $last"
            else -> "Listening  ·  Skyfall"
        })
    }
    private val timeout = Runnable {
        if (voice) recoveryCheck.observed(RecoveryCheck.Case.IDLE)
        close()
    }

    fun start(goal: String?, paused: Boolean = false) {
        standby = paused
        if (voice && paused) recoveryCheck.reopenedFromShortcut()
        pill.mic(voice,false)
        speech.enable(voice)
        resetTimer()
        if (paused) reply("Say Skyfall wake up to start, or stop to close.")
        else if (goal == null) reply(if (recoveryCheck.awaitingAssistedReport())
            RecoveryCheck.ASSISTED_PROMPT else welcome())
        else main.postDelayed({ if (!closed && epoch == 0) input("task $goal", false) },900)
    }

    /** An explicit Android launcher invocation brings a muted session back in standby only. */
    fun recover(): Boolean {
        if (!voice || closed || !phone.ready()) return false
        if (!muted && !standby) return true
        if (muted) restartPractice.reopenedFromShortcut()
        recoveryCheck.reopenedFromShortcut()
        clearReading()
        reset()
        history.finish()
        grid.hide()
        pill.dismissEditor()
        muted = false
        standby = true
        pill.mic(true, false)
        speech.enable(true)
        resetTimer()
        reply("Microphone on. Say Skyfall wake up or stop.")
        return true
    }

    private fun welcome(): String =
        tutorial.welcome() + if (VoiceShortcut.enabled(service) &&
            RestartPractice.result(service) != RestartPractice.Result.NO_TOUCH_REPORTED) {
            " Say practice restart to check recovery after mute."
        } else ""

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
        restartPractice.cancel()
        clearReading()
        reset()
        history.finish()
        muted = true
        speech.enable(false)
        pill.mic(voice,true)
        val restart = if (VoiceShortcut.enabled(service)) "Ask your assistant to open Skyfall Voice."
            else "Restart voice from Skyfall or use Resume."
        val message = "Mic off. $reason $restart"
        pill.show(message)
        speech.say(message)
    }

    private fun input(raw: String, spoken: Boolean) {
        if (closed) return
        if (!spoken) {
            tutorial.opened(null)
            restartPractice.cancel()
        }
        val phrase = raw.trim().replaceFirst(Regex("^skyfall[, ]+", RegexOption.IGNORE_CASE), "")
        val command = normalize(phrase)
        if (command in setOf("stop", "stop listening", "exit", "stop skyfall")) {
            if (spoken) recoveryCheck.observed(RecoveryCheck.Case.STOP)
            return close()
        }
        if (standby && command != "toggle mic") {
            if (spoken && isWakePhrase(raw)) {
                standby = false
                resetTimer()
                if (recoveryCheck.wokeByVoice()) {
                    reply(RecoveryCheck.REPORT_PROMPT)
                } else if (restartPractice.wakeByVoice()) {
                    reply("Did you reopen Skyfall without touch or help? Say no touch used, or I used help.")
                } else reply(welcome())
            }
            return
        }
        resetTimer()
        if (voice && !muted && !pill.editing) speech.enable(true)
        val availableForPractice = spoken && voice && !muted && !busy && !asking && !approval.waiting &&
            !recipients.waiting && task == null && draft == null && guided == null && !pill.editing
        val recoveryCase = RecoveryCheck.caseFor(command)
        if (recoveryCase != null && availableForPractice) {
            if (recoveryCase != RecoveryCheck.Case.MIC && !VoiceShortcut.enabled(service)) {
                return reply("Enable the Skyfall Voice shortcut first and keep a backup way to control your phone.")
            }
            restartPractice.cancel()
            return reply(recoveryCheck.begin(recoveryCase))
        }
        if (availableForPractice && command in setOf("report recovery no touch", "report recovery needed help")) {
            val noTouch = command == "report recovery no touch"
            val checked = recoveryCheck.report(noTouch)
                ?: return reply("This recovery check did not reach the report step. Try practice restart again.")
            return reply("Recorded: ${checked.spokenName}. " +
                if (noTouch) "You reported recovery without touch or help."
                else "You reported needing help. Keep a backup way to control your phone.")
        }
        when (command) {
            "practice restart" -> if (!busy && !approval.waiting && !recipients.waiting &&
                !asking && task == null && draft == null && guided == null && !pill.editing) {
                if (!spoken || !voice || muted || !VoiceShortcut.enabled(service)) {
                    return reply("Enable the Skyfall Voice shortcut, then say practice restart while listening.")
                }
                recoveryCheck.cancel()
                RestartPractice.save(service, null)
                restartPractice.begin()
                return reply("Keep a backup way to control your phone ready. When ready, say mute. " +
                    "Then ask your phone assistant to open Skyfall Voice and say Skyfall wake up. To skip, say cancel.")
            }
            "no touch used", "i used help" -> if (spoken) {
                val answer = if (command == "no touch used") RestartPractice.Result.NO_TOUCH_REPORTED
                    else RestartPractice.Result.HELP_USED
                val result = restartPractice.resultAfterWake(answer)
                if (result != null && VoiceShortcut.enabled(service)) {
                    RestartPractice.save(service, result)
                    return reply(if (result == RestartPractice.Result.NO_TOUCH_REPORTED) {
                        "Recorded: you restarted after mute without touch or help. " +
                            "Check stop, idle timeout and screen off separately before relying on voice control."
                    } else "Recorded: help was needed after mute. Keep a backup way to control your phone.")
                }
            }
            "move" -> return pill.move()
            "keyboard" -> {
                speech.enable(false)
                return pill.keyboard()
            }
            "pause", "standby", "go to sleep" -> {
                if (!voice || muted) return reply("Start voice to use standby.")
                restartPractice.cancel()
                clearReading()
                standby = true
                grid.hide()
                return end("Paused. Microphone still on. Say Skyfall wake up.")
            }
            "toggle mic", "mute" -> {
                if (!voice) return
                muted = !muted
                val practicing = muted && spoken && command == "mute" &&
                    VoiceShortcut.enabled(service) && restartPractice.mutedByVoice()
                if (!practicing) restartPractice.cancel()
                if (muted) {
                    grid.hide()
                    clearReading()
                    reset()
                    history.finish()
                }
                speech.enable(!muted)
                pill.mic(true, muted)
                if (muted) {
                    val guidance = if (practicing) {
                        "Mic off. Ask your phone assistant to open Skyfall Voice. Then say Skyfall wake up."
                    } else if (VoiceShortcut.enabled(service)) service.getString(dev.skyfall.portal.R.string.voice_return)
                        else "Mic off. Use Resume, or reopen Skyfall to start a new session."
                    pill.show(guidance)
                    speech.say(guidance)
                } else pill.show("Listening")
                return
            }
            "cancel", "never mind" -> {
                recoveryCheck.cancel()
                restartPractice.cancel()
                grid.hide()
                return end("Cancelled")
            }
            "what can i do here", "help here" -> {
                if (busy) return reply("Wait for the current command to finish.")
                if (approval.waiting) return reply(reviewPrompt)
                if (recipients.waiting) return reply(recipients.prompt())
                if (guided != null) return reply(guided!!.prompt)
                if (asking) return reply(last)
                if (draft != null) return reply("A Skyfall draft is open. Say read draft, edit a sentence, save this for later, or finish dictation.")
                return async({ phone.screen() }) { screen -> reply(ContextualHelp.describe(screen)) }
            }
            "repeat" -> return reply(last)
            "help" -> return reply(when {
                guided != null -> guided!!.prompt
                draft != null -> "Say read draft, change the second sentence to new words, save this for later, or finish dictation."
                recipients.waiting -> recipients.prompt()
                approval.waiting -> reviewPrompt
                else -> "Try open Maps, read screen, tap five, dictate, show grid, or call a contact. " +
                    (if (BuildConfig.VOICE_ONLY) "" else "Say order food, stock quote, or task before an AI request. ") +
                    "Say pause for standby or stop to finish. Say what can I do here for suggestions. For recovery, say practice restart, practice restart stop, practice restart idle, practice restart screen off, or practice restart microphone."
            })
            "" -> return
        }
        val mayUseAlias = spoken && voice && !muted && !busy && task == null && guided == null &&
            draft == null && !asking && !approval.waiting && !recipients.waiting && !pill.editing &&
            !restartPractice.active() && !recoveryCheck.active()
        restartPractice.cancel()
        if (command == "no" && !asking && draft == null && guided == null) { grid.hide(); return end("Cancelled") }
        if (busy) return
        if (recipients.waiting) {
            if (command in setOf("spell the contact name", "spell contact name")) {
                return try { reply(recipients.spellName()) }
                catch (problem: VoiceProblem) { reply(problem.message ?: "Contact selection expired.") }
            }
            return answerDelivery(command)
        }
        guided?.let { guide ->
            if (phrase.length > 200) return reply("Please give a shorter answer.")
            val request = guide.answer(phrase) ?: return reply(guide.prompt)
            guided = null
            return startTask(request)
        }
        draft?.let { buffer ->
            if (command == "save this for later" || command == "save draft") {
                if (!draftStore.enabled) return reply("Turn on recoverable drafts in Voice settings first. This draft is still open.")
                if (buffer.text.isBlank()) return reply("Draft empty.")
                val text = buffer.text
                return draftOperation({ draftStore.checkpoint(text, text) }) { result ->
                    when (result) {
                        RecoverableDraftStore.WriteResult.SAVED -> end("Draft saved on this phone. Nothing was sent.")
                        RecoverableDraftStore.WriteResult.DIFFERENT_DRAFT ->
                            reply("Another draft is already saved. This draft is still open. Say discard saved draft before saving this one.")
                        RecoverableDraftStore.WriteResult.FAILED -> reply("Could not save the draft. It is still open.")
                    }
                }
            }
            if (command == "discard saved draft") {
                return draftOperation({ draftStore.clear() }) { removed ->
                    if (removed) draftSaveError = false
                    reply(if (removed) "Saved Skyfall draft cleared. The open draft was kept." else "Could not clear the saved draft.")
                }
            }
            if (command != "finish dictation") {
                val before = buffer.text
                val feedback = buffer.edit(phrase)
                if (before != buffer.text && draftStore.enabled) checkpointDraft(buffer.text, before)
                return reply(if (draftSaveError) "$feedback The last local backup failed. Say save this for later to retry." else feedback)
            }
            if (buffer.text.isBlank()) return reply("Draft empty. Dictate or cancel.")
            return async({ phone.screen() }) { screen ->
                if (draftStamp != screen.stamp()) {
                    return@async reply("The text field changed. Your draft is still open. Say save this for later or cancel.")
                }
                // Review, not send; a failed review keeps the draft in memory.
                draft = null
                applyingLocalDraft = true
                review(Step(Op.TYPE, buffer.text), screen, forceApproval = true)
            }
        }
        if (!approval.waiting && !asking && task == null) {
            if (command in setOf("recover saved draft", "restore saved draft")) {
                if (!draftStore.enabled) return reply("Turn on recoverable drafts in Voice settings first.")
                return draftOperation({
                    val screen = phone.screen()
                    screen.resolve(Step(Op.TYPE))
                    screen to draftStore.load()
                }) { (screen, saved) ->
                    if (saved.isNullOrBlank()) return@draftOperation reply("No saved draft is available.")
                    draft = Dictation(saved)
                    draftStamp = screen.stamp()
                    draftSaveError = false
                    reply("Draft recovered in Skyfall. It has not been pasted or sent. Say read draft or finish dictation.")
                }
            }
            if (command == "discard saved draft") {
                return draftOperation({ draftStore.clear() }) { removed ->
                    reply(if (removed) "Saved Skyfall draft cleared." else "Could not clear the saved Skyfall draft.")
                }
            }
        }
        if (task != null && command.startsWith("change plan ")) {
            approval.clear()
            asking = false
            task?.clarify("Updated instruction: " + phrase.substringAfter(' ').substringAfter(' '))
            history.add("Request revised")
            return plan()
        }
        if (approval.waiting) {
            if (command != "confirm" && command != "confirm action") return reply(reviewPrompt)
            return async({ phone.screen() }) { screen ->
                val step = approval.take(screen.stamp())
                if (step == null) end("Screen changed or approval expired. Cancelled.")
                else execute(step, screen)
            }
        }
        if (command.startsWith("confirm")) return reply("No action is waiting.")
        if (asking) {
            asking = false
            task?.clarify(phrase)
            return plan()
        }
        Guide.forCommand(command)?.let { guide ->
            if (BuildConfig.VOICE_ONLY) return reply("AI tasks are not available in this edition. Say help for voice commands.")
            if (profile.provider() == 0) return reply("Choose an AI provider in Voice settings first.")
            grid.hide()
            guided = GuidedTask(guide)
            return reply(guided!!.prompt)
        }
        val step = Step.local(phrase) ?: run {
            if (!mayUseAlias) return reply("Say help for commands, or say task before a request.")
            // Built-in commands always win. A personal phrase can dispatch only read-only actions.
            when (speechPreferences.expandAlias(phrase)) {
                "help" -> return input("help", true)
                "read screen" -> Step(Op.READ)
                "read text" -> Step(Op.READ_TEXT)
                else -> return reply("Say help for commands, or say task before a request.")
            }
        }
        when (step.op) {
            Op.GRID -> {
                runCatching { grid.show() }.onFailure { return reply("Grid unavailable.") }
                return reply("Grid on. Try zoom five, touch two, hold six, or drag seven to nine.")
            }
            Op.DISMISS -> { grid.hide(); return reply("Grid off.") }
            Op.ZOOM -> return reply(if (grid.select(step.target!!, true) != null) "Grid ready." else "Show grid or choose a larger area.")
            in gridActions -> if (grid.gesture(step) == null) return reply("Show grid, then choose one to nine.")
            else -> grid.hide()
        }
        if (step.op == Op.APP || step.op == Op.TASK) tutorial.opened(null)
        if (step.op == Op.TASK) return startTask(step.value)
        history.start("Local")
        when (step.op) {
            in communicationActions -> async({
                if (!phone.ready()) throw VoiceProblem("Unlock your phone first.")
                Communication.prepare(service, step)
            }) {
                history.add("Recipient review")
                reply(recipients.begin(it))
            }
            in gridActions, Op.READ, Op.READ_MORE, Op.READ_TEXT, Op.TAP, Op.TYPE, Op.SWIPE,
            Op.APPEND, Op.CLEAR, Op.DICTATE -> async({ phone.screen() }) { screen ->
                if (spoken && step.op == Op.TAP && step.target != null &&
                    !spokenTargets.matches(screen, step.target)) {
                    clearReading()
                    return@async end("That number is no longer available. Say read screen and try again.")
                }
                review(step, screen)
            }
            else -> {
                clearReading()
                execute(step, null, spoken)
            }
        }
    }

    private fun answerDelivery(command: String) {
        val selected = try {
            recipients.answer(command)
        } catch (problem: VoiceProblem) {
            return end(problem.message.orEmpty())
        }
        if (selected == null) return reply(recipients.prompt())
        history.add("Recipient confirmed")
        async({
            if (!phone.ready()) throw VoiceProblem("Phone locked. Cancelled.")
            try {
                Communication.dispatch(service, selected)
            } catch (problem: VoiceProblem) {
                throw problem
            } catch (_: Exception) {
                throw VoiceProblem("Could not verify the request. Check your phone before trying again.")
            }
        }) { outcome ->
            if (selected.direct && !selected.sms) {
                history.add("Call requested")
                close() // give the microphone to the call
            } else end(outcome)
        }
    }

    private fun startTask(request: String) {
        if (BuildConfig.VOICE_ONLY) return reply("AI tasks are not available in this edition. Say help for voice commands.")
        if (profile.provider() == 0) return reply("Choose an AI provider in Voice settings first.")
        task = Task(request.take(1500), profile.steps())
        planner = Planner(profile)
        history.start(Profile.NAMES[profile.provider()])
        plan()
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

    private fun review(step: Step, screen: Screen, forceApproval: Boolean = false) {
        if (step.op in gridActions) {
            val gesture = grid.gesture(step) ?: return end("Grid unavailable.")
            pendingGesture = gesture
            approval.offer(step, screen.stamp())
            history.add("Grid gesture · awaiting confirmation")
            reviewPrompt = "${gesture.description(step)} in ${screen.pkg}. Say confirm or cancel."
            return reply(reviewPrompt)
        }
        if (step.op in setOf(Op.READ, Op.READ_MORE, Op.READ_TEXT)) {
            spokenTargets.clear()
            if (step.op == Op.READ_MORE) {
                if (readingStamp != screen.stamp()) return end("Screen changed. Say read screen again.")
                page++
            } else {
                readingStamp = screen.stamp()
                readingText = step.op == Op.READ_TEXT
                page = 0
            }
            val pages = screen.reading(readingText)
            val content = pages.getOrNull(page) ?: return end(if (page == 0) "Nothing readable." else "End of page.")
            val hint = if (page < pages.lastIndex) ". Say read more." else "."
            val guide = if (!readingText) {
                spokenTargets.announce(screen, page)
                tutorial.afterReading(screen, page)
            } else ""
            return end(content + hint + guide, "Read screen")
        }
        if (step.op in setOf(Op.DICTATE, Op.APPEND, Op.CLEAR)) {
            val target = screen.resolve(Step(Op.TYPE))
            if (step.op == Op.DICTATE) {
                draft = Dictation()
                draftStamp = screen.stamp()
                draftSaveError = false
                return reply("Dictating. Say read draft, undo, finish dictation or cancel.")
            }
            val value = if (step.op == Op.CLEAR) "" else (target.text.trimEnd() + " " + step.value).trimStart()
            if (value.length > 700) return end("Text too long for spoken review.")
            return review(Step(Op.TYPE, value, target.index), screen, forceApproval = true)
        }
        if (step.op == Op.TAP || step.op == Op.TYPE) {
            val target = screen.resolve(step)
            val label = target.label()
            if (task != null && step.isTransaction(label + " " + target.resourceId)) {
                return end("Stopped before a transaction. Check the details and use a direct voice command to continue.")
            }
            if (forceApproval || step.op == Op.TYPE || step.review(task != null, label) || step.isTransaction(target.resourceId)) {
                approval.offer(step, screen.stamp())
                history.add("${step.op} #${target.index} · awaiting confirmation")
                val detail = when {
                    step.op == Op.TAP -> "Tap"
                    step.value.isEmpty() -> "Clear text"
                    else -> "Replace text with ${step.value}"
                }
                reviewPrompt = "$detail on control ${target.index}, $label in ${screen.pkg}. Say confirm or cancel."
                return reply(reviewPrompt)
            }
        }
        execute(step, screen)
    }

    private fun execute(step: Step, screen: Screen?, spoken: Boolean = false) {
        clearReading()
        val bounds = pill.bounds()
        val gesture = if (step.op in gridActions) grid.gesture(step) else null
        if (step.op in gridActions && (gesture == null || gesture != pendingGesture)) return end("Grid moved. Cancelled.")
        grid.hide()
        val id = step.target?.let { " #$it" }.orEmpty()
        history.add("${step.op}$id · dispatch")
        pill.show("Running  ·  ${step.op}$id")
        val actionEpoch = epoch
        async({ phone.execute(step,screen,bounds,gesture) { epoch == actionEpoch } }) { success ->
            if (!success) return@async end("Action failed. Check the screen.")
            if (applyingLocalDraft && step.op == Op.TYPE) {
                draftWorker.execute {
                    runCatching { draftStore.clearIfMatches(step.value) }
                }
            }
            history.add("${step.op}$id · dispatched")
            val run = task
            if (run == null) {
                if (spoken && step.op == Op.APP && step.value == "clock") {
                    tutorial.opened(phone.launchedPackage)
                    return@async end("Say read screen to hear the numbered controls.", "Dispatched")
                }
                val tab = tutorial.target(step, screen)
                if (tab != null) return@async verifyTab(tab)
                return@async end("Done.", "Dispatched")
            }
            run.performed.add(step)
            busy = true
            val ticket = epoch
            main.postDelayed({ if (ticket == epoch) plan() },1100)
        }
    }

    // Gesture dispatch precedes the accessibility update. Poll off the main thread, with a deadline.
    private fun awaitScreen(accept: (Screen) -> Boolean, done: (Screen?) -> Unit) {
        val ticket = epoch
        async({
            var found: Screen? = null
            for (attempt in 1..10) {
                Thread.sleep(200)
                if (ticket != epoch) break
                val next = try { phone.screen() } catch (_: VoiceProblem) { continue }
                if (accept(next)) {
                    found = next
                    break
                }
            }
            found
        }, done)
    }

    private fun verifyTab(tab: ClockTab) {
        awaitScreen(tab::matches) { result ->
            if (result == null) {
                end("I could not verify ${tab.label}. Say read screen and try another tab.", "Tab unverified")
            } else {
                tutorial.verified()
                Profile.prefs(service).edit { putBoolean("verifiedClockTab", true) }
                val controls = result.reading(false).firstOrNull().orEmpty()
                val next = if (VoiceShortcut.enabled(service) &&
                    RestartPractice.result(service) != RestartPractice.Result.NO_TOUCH_REPORTED) {
                    " Next, say practice restart to check recovery after mute."
                } else ""
                end("${tab.label} selected. Clock lesson complete. $controls$next", "Tab verified")
            }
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

    private fun checkpointDraft(text: String, previous: String) {
        draftWorker.execute {
            val ok = runCatching {
                draftStore.checkpoint(previous, text) == RecoverableDraftStore.WriteResult.SAVED
            }.getOrDefault(false)
            main.post { if (!closed) draftSaveError = !ok }
        }
    }

    /** A serial process-wide queue makes the last checkpoint visible to a freshly started session. */
    private fun <T> draftOperation(block: () -> T, done: (T) -> Unit) {
        busy = true
        val ticket = epoch
        draftWorker.execute {
            if (ticket != epoch) return@execute
            val result = runCatching(block)
            main.post {
                if (!closed && ticket == epoch) {
                    busy = false
                    result.fold(done) { e ->
                        reply((e as? VoiceProblem)?.message ?: "Could not access the saved draft.")
                    }
                }
            }
        }
    }

    private fun clearReading() {
        readingStamp = null
        spokenTargets.clear()
    }

    private fun reset() {
        epoch++
        planner?.cancel()
        planner = null
        task = null
        recipients.clear()
        draft = null
        applyingLocalDraft = false
        guided = null
        draftStamp = null
        pendingGesture = null
        reviewPrompt = ""
        approval.clear()
        asking = false
        busy = false
    }

    companion object {
        private val draftWorker = Executors.newSingleThreadExecutor()
    }

    fun close() {
        if (closed) return
        closed = true
        if (busy || approval.waiting || asking || recipients.waiting || draft != null) history.add("Stopped")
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
