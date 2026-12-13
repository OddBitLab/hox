package com.oddbitlab.hox.keyboard

/** One line the strip shows in place of the hint and suggestions until the person types, taps it or its ✕.
 * Hox Preview's updater (src/preview) and Labs › Diagnostics' keyboard speed test (Hox Preview and debug builds) use it;
 * Play builds never show one. */
internal class StripNotice(val text: String, val dismissLabel: String, val tap: () -> Unit, val dismiss: () -> Unit)
