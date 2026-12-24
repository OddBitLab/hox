package com.oddbitlab.hox.typing

import java.util.concurrent.Executor

/** Runs the late-correction model beside typing: loading and deciding on [background] (one thread), everything else on
 * the typing thread ([main]), which never waits for it. One question is open at a time, while the next word is typed too;
 * it ends with the model's answer, with the word pairs' own (none came within [WAIT_MS], or the next space or mark came
 * first: [settle]), or with no change ([cancel]). An answer that finds letters typed since ([typing]) waits for a pause of
 * [PAUSE_MS] or for that space or mark.
 *
 * The model is in memory only while someone types: [warm] loads it, and it goes [IDLE_MS] after the last key ([used]),
 * once the keyboard was hidden for [HIDDEN_MS] ([hidden]), or at once ([release]). */
internal class LateFixer(
    /** Null when there is no model to load after all. */
    private val load: () -> LateJudge?,
    private val background: Executor,
    private val main: Executor,
    private val later: (Long, Runnable) -> Unit,
    private val clock: () -> Long,
    private val problem: (String, Throwable) -> Unit = { _, _ -> },
    /** Debug builds: a line per load and per decision, never any text. */
    private val log: ((String) -> Unit)? = null,
    private val memory: () -> String = { "" },
    /** Whether the model's files are on the phone, from memory: asked on the typing thread, word after word. */
    private val available: () -> Boolean = { true },
    /** [broken] changed, on [main]. */
    private val brokenChanged: (Boolean) -> Unit = {},
) {
    fun here() = available()

    /** [typed]: letters were typed since it was asked. [ready]: what to write is known and waits for a pause. */
    private class Open(var question: LateQuestion, val asked: Long, var done: (String?) -> Unit,
                       var last: Pair<LateQuestion, (String?) -> Unit>?) {
        var typed = false
        var ready = false
        var revised: String? = null
        var source = ""
        var read = 0
    }

    private var judge: LateJudge? = null
    // Belongs to the background thread; [prepared] says which languages it was asked to build.
    private val splits = LateSplits()
    private val prepared = HashSet<TypingModel>()
    private var loading = false
    // Whether the model on its way is still wanted: not once it was released meanwhile.
    private var wanted = false
    private var errors = 0
    // A load the person asked for: one failure is enough to say so, and a success forgets the earlier ones.
    private var trying = false
    private var lastKey = 0L
    private var freeAt = 0L
    private var watching = false
    // Read by the background thread too, to skip a question already closed.
    @Volatile private var open: Open? = null
    // The last text to read ahead: an older one still queued is skipped, and [forget] and [release] stop it.
    @Volatile private var ahead = 0
    // What to read ahead once the model on its way is here.
    private var onceLoaded: (() -> Unit)? = null

    private val held get() = judge != null || (loading && wanted)

    /** The search that finds the model its candidates, or null while it can't be asked. A model on its way can be: the
     * question waits for it. The sound-alikes it brings are kept once read. */
    val search: LateSearch? get() = if (held) found else null
    private var found = LateSearch.forModel(LateWords.EXTRA.orEmpty())

    val waiting get() = open != null

    /** The model failed too often: nothing asks it until [retry]. */
    val broken get() = errors >= MAX_ERRORS

    /** It failed before: worth another try with the next word, not with every letter. */
    val stumbled get() = errors > 0

    /** Builds what reads a glued word as several in [model]'s language, once, before the first question needs it. */
    fun prepare(model: TypingModel) {
        if (broken || !available() || !prepared.add(model)) return
        background.execute { try { splits.index(model) } catch (t: Throwable) { main.execute { failed("fixer_splits_failed", t) } } }
    }

    /** Loads the model, once, unless it is there, on its way, or has failed too often. */
    fun warm() {
        if (held || broken || !available()) return
        // Released while it was on its way: it is taken after all.
        val onItsWay = loading
        wanted = true
        loading = true
        used()
        if (onItsWay) return
        background.execute {
            val started = clock()
            var loaded: LateJudge? = null
            var failure: Throwable? = null
            try { loaded = load() } catch (t: Throwable) { failure = t }
            val line = if (log != null && loaded != null) "loaded ms=${clock() - started} ${memory()}" else null
            main.execute { loaded(loaded, failure, line) }
        }
    }

    private fun loaded(model: LateJudge?, failure: Throwable?, line: String?) {
        loading = false
        val tried = trying
        trying = false
        val welcome = wanted
        wanted = false
        line?.let { log?.invoke(it) }
        if (model != null) {
            if (!welcome) { background.execute { model.close() }; return }
            judge = model
            found = LateSearch.forModel(model.extra)
            if (tried) forgive()
            open?.let { decide(it, model) }
            onceLoaded?.invoke()
            onceLoaded = null
            return
        }
        open?.let { answer(it, it.question.stage1, "pairs-missing", 0) }
        // A load that failed after a release (the files deleted under it, say) is nobody's error.
        if (!welcome || failure == null) return
        if (tried) errors = maxOf(errors, MAX_ERRORS - 1)
        failed("fixer_model_load_failed", failure)
    }

    /** What failed before no longer counts: the person tries again, or the files it failed with are gone. */
    fun forgive() {
        val was = broken
        errors = 0
        if (was) brokenChanged(false)
    }

    /** The person asks for another try: the model loads now, so whether it starts is known at once. */
    fun retry() {
        forgive()
        trying = judge == null
        warm()
    }

    /** A key was pressed: the model stays for [IDLE_MS] more. */
    fun used() {
        lastKey = clock()
        freeAt = lastKey + IDLE_MS
        watch()
    }

    /** The keyboard went away: the model goes too unless the keyboard is back ([shown]) within [HIDDEN_MS]. */
    fun hidden() {
        if (!held) return
        freeAt = minOf(freeAt, clock() + HIDDEN_MS)
        later(HIDDEN_MS, Runnable { freeIfIdle() })
    }

    fun shown() {
        freeAt = lastKey + IDLE_MS
        watch()
    }

    private fun freeIfIdle() { if (held && clock() >= freeAt) release() }

    // One timer at a time, however many keys come: it looks again when they moved the end.
    private fun watch() {
        if (watching || !held) return
        watching = true
        later(maxOf(1L, freeAt - clock()), Runnable { watching = false; freeIfIdle(); watch() })
    }

    /** Asks about [question]. [done] gets what to write over the word before (null: leave it), once, on [main], unless
     * the question is cancelled first. [last], about the word after it, is asked within the same wait when the model
     * leaves [question]'s word as it is: one mark changes one word at most. */
    fun ask(question: LateQuestion, last: Pair<LateQuestion, (String?) -> Unit>? = null, done: (String?) -> Unit) {
        settle()
        if (!held) return done(question.stage1)
        val asking = Open(question, clock(), done, last)
        open = asking
        judge?.let { decide(asking, it) }
        later(WAIT_MS, Runnable { if (open === asking && !asking.ready) answer(asking, asking.question.stage1, "pairs-slow", 0) })
    }

    private fun decide(asking: Open, model: LateJudge) {
        val question = asking.question
        background.execute {
            if (open !== asking) return@execute
            var choice: String? = null
            var failure: Throwable? = null
            try { choice = model.decide(splits.complete(question.ask)) } catch (t: Throwable) { failure = t; runCatching { model.forget() } }
            val read = model.newTokens
            main.execute {
                if (open === asking && !asking.ready) {
                    val answer = choice
                    when {
                        answer == null -> answer(asking, question.stage1, "pairs-missing", read)
                        clock() - asking.asked > WAIT_MS -> answer(asking, question.stage1, "pairs-slow", read)
                        else -> {
                            val revised = question.revisedBy(answer)
                            val last = asking.last
                            if (revised != null || last == null || judge !== model) answer(asking, revised, "model", read)
                            else {
                                asking.question = last.first; asking.done = last.second; asking.last = null
                                decide(asking, model)
                            }
                        }
                    }
                }
                failure?.let { failed("fixer_model_failed", it) }
            }
        }
    }

    // What to write is known: it goes in now, or in the next pause when letters are being typed. No change needs no pause.
    private fun answer(asking: Open, revised: String?, source: String, read: Int) {
        if (!asking.typed || revised == null) return close(asking, revised, source, read)
        asking.ready = true; asking.revised = revised; asking.source = source; asking.read = read
        inPause(asking)
    }

    private fun inPause(asking: Open) {
        if (open !== asking) return
        val left = lastKey + PAUSE_MS - clock()
        if (left <= 0) close(asking, asking.revised, asking.source, asking.read)
        else later(left, Runnable { inPause(asking) })
    }

    /** A letter of the next word is about to go in: the open question stays open. */
    fun typing() { open?.typed = true }

    /** The open question ends now, before the next space or mark goes in: with the answer that was waiting for a pause,
     * else with the word pairs' own. */
    fun settle() {
        val asking = open ?: return
        if (asking.ready) close(asking, asking.revised, asking.source, asking.read)
        else close(asking, asking.question.stage1, "pairs-slow", 0)
    }

    /** The model reads [left], the text before the word being typed, ahead of the question about its last word. It gives
     * way to any question, and changes no answer. */
    fun readAhead(language: String, left: String, cut: Boolean) {
        if (open != null) return
        val model = judge ?: run { if (held) onceLoaded = { readAhead(language, left, cut) }; return }
        val turn = ++ahead
        val stop = { open != null || turn != ahead }
        background.execute {
            if (stop()) return@execute
            try { model.readAhead(language, left, cut, stop) }
            catch (t: Throwable) { runCatching { model.forget() }; main.execute { failed("fixer_model_failed", t) } }
        }
    }

    /** The open question ends with no change: the text it was about is being edited or left. */
    fun cancel() { open = null }

    /** A space found the model not there, so the word pairs answered at once. */
    fun missing() { log?.invoke("ms=0 tokens=0 source=pairs-missing") }

    /** The next question is about another field. */
    fun forget() {
        ahead++; onceLoaded = null
        val model = judge ?: return
        background.execute { model.forget() }
    }

    /** Frees the model (a dictation starts, nobody types, memory is short, or late correction was turned off) on its own
     * thread, after what it is doing; [warm] loads it again. */
    fun release() {
        cancel()
        wanted = false
        ahead++; onceLoaded = null
        prepared.clear()
        background.execute { splits.clear() }
        val model = judge ?: return
        judge = null
        background.execute { model.close() }
    }

    private fun close(asking: Open, revised: String?, source: String, read: Int) {
        open = null
        log?.invoke("ms=${clock() - asking.asked} tokens=$read source=$source")
        asking.done(revised)
    }

    // Three errors and the word pairs answer alone until the process restarts or the person tries again.
    private fun failed(reason: String, error: Throwable) {
        val was = broken
        errors++
        problem(reason, error)
        if (!broken) return
        release()
        if (!was) brokenChanged(true)
    }

    companion object {
        /** How long a question stays open. */
        const val WAIT_MS = 2_000L
        /** No letter for this long is a pause: more than the time between two letters of someone typing on. */
        const val PAUSE_MS = 250L
        const val IDLE_MS = 60_000L
        const val HIDDEN_MS = 30_000L
        const val MAX_ERRORS = 3
    }
}
