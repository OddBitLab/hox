package com.oddbitlab.hox.keyboard

/** Identity checks for Android's restarting-input notifications. WebViews can report the same restart while focus
 * moves between web inputs, so typing state trusts only a positive native field id whose selection also agrees. */
internal object InputRestart {
    fun sameInput(restarting: Boolean, inField: Boolean, typeChanged: Boolean, packageName: String?,
                  previousPackage: String?, fieldId: Int, previousFieldId: Int, secure: Boolean): Boolean =
        restarting && inField && !typeChanged && packageName != null && packageName == previousPackage &&
            fieldId == previousFieldId && !secure

    fun typing(sameInput: Boolean, selectionAgrees: Boolean, fieldId: Int, initialSelStart: Int, initialSelEnd: Int): Boolean =
        sameInput && selectionAgrees && fieldId > 0 && initialSelStart >= 0 && initialSelEnd >= 0

    /** A selection the restart reports and that disagrees with ours means the field may have changed, whatever its
     * field id: its text is kept to offer. With no selection to compare, a positive native field id is still the same
     * editor restarting in place; anonymous web inputs need the agreeing selection. */
    fun dictation(sameInput: Boolean, captureActive: Boolean, selectionAgrees: Boolean, fieldId: Int,
                  selectionKnown: Boolean = true): Boolean =
        sameInput && captureActive && (selectionAgrees || (fieldId > 0 && !selectionKnown))
}
