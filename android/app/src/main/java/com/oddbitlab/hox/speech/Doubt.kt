package com.oddbitlab.hox.speech

/** When Hox is not sure it heard a person, the dictation is offered instead of typed. One number
 * decides it, computed at the end of the recording (measured;
 * the number lives here so tuning later touches one place): the raw-softmax log-probability of the
 * end-of-text token at the first decode step after the prompt, how much the model wanted to stop
 * immediately before writing anything. Invented text (noise with nobody speaking) wants to stop at
 * once, so its value sits high; real speech, whispered or very short, does not. A missing value
 * (another model family, an older engine) means the rule does not apply. Pieces of one dictation are
 * joined by the lowest value (LivePieces), so one part that is clearly speech protects the whole. */
internal object DoubtRule {
    /** Doubtful when the value is above this limit (fixed from the bench tables, not tuned here). */
    const val EOT_FIRST_MAX = -11.0

    fun doubtful(eotFirst: Double?): Boolean = eotFirst != null && eotFirst > EOT_FIRST_MAX
}
