package com.oddbitlab.hox.typing

import java.util.concurrent.Executor

/** Runs the late-correction model beside typing: loading and deciding on [background] (one thread), everything else on
 * the typing thread ([main]), which never waits for it. One question is open at a time; it ends with the model's answer,
 * with the word pairs' own (the answer took longer than [WAIT_MS], or the next key came first: [settle]), or with no
 * change ([cancel]). */
internal class LateFixer(
    private val load: () -> LateJudge,
    private val background: Executor,
    private val main: Executor,
    private val later: (Long, Runnable) -> Unit,
    private val clock: () -> Long,
    private val problem: (String, Throwable) -> Unit = { _, _ -> },
    /** Debug builds: a line per load and per decision, never any text. */
    private val log: ((String) -> Unit)? = null,
    private val memory: () -> String = { "" },
) {
    private class Open(val question: LateQuestion, val asked: Long, val done: (String?) -> Unit)

    private var judge: LateJudge? = null
    private var loading = false
    private var epoch = 0
    private var errors = 0
    // Read by the background thread too, to skip a question already closed.
    @Volatile private var open: Open? = null

    /** The search that finds the model its candidates, or null while it can't be asked. */
    var search: LateSearch? = null
        private set

    val waiting get() = open != null

    /** Loads the model, once, unless it is there, on its way, or has failed too often. */
    fun warm() {
        if (judge != null || loading || errors >= MAX_ERRORS) return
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
                failure?.let { failed("fixer_model_load_failed", it) }
                line?.let { log?.invoke(it) }
                val model = loaded ?: return@execute
                if (asked != epoch) background.execute { model.close() }
                else { judge = model; search = LateSearch.forModel(model.extra) }
            }
        }
    }

    /** Asks about [question]. [done] gets what to write over the word before (null: leave it), once, on [main], unless
     * the question is cancelled first. */
    fun ask(question: LateQuestion, done: (String?) -> Unit) {
        settle()
        val model = judge ?: return done(question.stage1)
        val asking = Open(question, clock(), done)
        open = asking
        background.execute {
            if (open !== asking) return@execute
            var choice: String? = null
            var failure: Throwable? = null
            try { choice = model.decide(question.ask) } catch (t: Throwable) { failure = t; runCatching { model.forget() } }
            val read = model.newTokens
            main.execute {
                if (open === asking) {
                    val answer = choice
                    when {
                        answer == null -> close(asking, question.stage1, "pairs-missing", read)
                        clock() - asking.asked > WAIT_MS -> close(asking, question.stage1, "pairs-slow", read)
                        else -> close(asking, question.revisedBy(answer), "model", read)
                    }
                }
                failure?.let { failed("fixer_model_failed", it) }
            }
        }
        later(WAIT_MS, Runnable { if (open === asking) settle() })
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
