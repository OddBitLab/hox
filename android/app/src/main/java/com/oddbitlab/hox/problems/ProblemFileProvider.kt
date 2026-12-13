package com.oddbitlab.hox.problems

import androidx.core.content.FileProvider

/** The problem report's own FileProvider class. Android keeps one provider per class, so a second
 * plain androidx FileProvider entry (the words one already uses it) was never reachable and Share failed. */
class ProblemFileProvider : FileProvider()
