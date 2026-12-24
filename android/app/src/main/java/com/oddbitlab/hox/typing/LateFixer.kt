package com.oddbitlab.hox.typing

import java.util.concurrent.Executor

/** Runs the late-correction model beside typing: loading and deciding on [background] (one thread), everything else on
 * the typing thread ([main]), which never waits for it. One question is open at a time; it ends with the model's answer,
 * with the word pairs' own (the answer took longer than [WAIT_MS], or the next key came first: [settle]), or with no
 * change ([cancel]). */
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
) {
    fun here() = available()

    private class Open(var question: LateQuestion, val asked: Long, var done: (String?) -> Unit,
                       var last: Pair<LateQuestion, (String?) -> Unit>?)

    private var judge: LateJudge? = null
    // Belongs to the background thread; [prepared] says which languages it was asked to build.
    private val splits = LateSplits()
    private val prepared = HashSet<TypingModel>()
    private var loading = false
    private var epoch = 0
    private var errors = 0
    // Read by the background thread too, to skip a question already closed.
    @Volatile private var open: Open? = null

    /** The search that finds the model its candidates, or null while it can't be asked. */
    var search: LateSearch? = null
        private set

    val waiting get() = open != null

    /** Builds what reads a glued word as several in [model]'s language, once, before the first question needs it. */
    fun prepare(model: TypingModel) {
        if (errors >= MAX_ERRORS || !available() || !prepared.add(model)) return
        background.execute { try { splits.index(model) } catch (t: Throwable) { main.execute { failed("fixer_splits_failed", t) } } }
    }

    /** Loads the model, once, unless it is there, on its way, or has failed too often. */
    fun warm() {
        if (judge != null || loading || errors >= MAX_ERRORS || !available()) return
        loading = true
        val asked = epoch
        background.execute {
            val started = clock()
            var loaded: LateJudge? = null
            var failure: Throwable? = null
            try { loaded = load() } catch (t: Throwable) { failure = t }
            val line = if (log != null && loaded != null) "loaded ms=${clock() - started} ${memory()}" else null
            main.execute {
                loading = false
                // A load that failed after a release (the files deleted under it, say) is nobody's error.
                if (asked == epoch) failure?.let { failed("fixer_model_load_failed", it) }
                line?.let { log?.invoke(it) }
                val model = loaded ?: return@execute
                if (asked != epoch) background.execute { model.close() }
                else { judge = model; search = LateSearch.forModel(model.extra) }
            }
        }
    }

    /** Asks about [question]. [done] gets what to write over the word before (null: leave it), once, on [main], unless
     * the question is cancelled first. [last], about the word after it, is asked within the same wait when the model
     * leaves [question]'s word as it is: one mark changes one word at most. */
    fun ask(question: LateQuestion, last: Pair<LateQuestion, (String?) -> Unit>? = null, done: (String?) -> Unit) {
        settle()
        val model = judge ?: return done(question.stage1)
        val asking = Open(question, clock(), done, last)
        open = asking
        decide(asking, model)
        later(WAIT_MS, Runnable { if (open === asking) settle() })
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
                if (open === asking) {
                    val answer = choice
                    when {
                        answer == null -> close(asking, question.stage1, "pairs-missing", read)
                        clock() - asking.asked > WAIT_MS -> close(asking, question.stage1, "pairs-slow", read)
                        else -> {
                            val revised = question.revisedBy(answer)
                            val last = asking.last
                            if (revised != null || last == null || judge !== model) close(asking, revised, "model", read)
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

    /** The open question ends now with the word pairs' answer: the next key is about to go in. */
    fun settle() {
        val asking = open ?: return
        close(asking, asking.question.stage1, "pairs-slow", 0)
    }

    /** The open question ends with no change: the text it was about is being edited or left. */
    fun cancel() { open = null }

    /** A space found the model not there, so the word pairs answered at once. */
    fun missing() { log?.invoke("ms=0 tokens=0 source=pairs-missing") }

    /** The next question is about another field. */
    fun forget() {
        val model = judge ?: return
        background.execute { model.forget() }
    }

    /** Frees the model (memory is short, or late correction was turned off); [warm] loads it again. */
    fun release() {
        cancel()
        epoch++
        search = null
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

    // Three errors and the word pairs answer alone until the process restarts.
    private fun failed(reason: String, error: Throwable) {
        errors++
        problem(reason, error)
        if (errors >= MAX_ERRORS) release()
    }

    companion object {
        const val WAIT_MS = 120L
        const val MAX_ERRORS = 3
    }
}
