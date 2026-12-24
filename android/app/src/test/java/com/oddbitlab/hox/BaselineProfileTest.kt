package com.oddbitlab.hox

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The baseline profile names Hox's keyboard and typing code; a moved package or class must not leave it behind. */
class BaselineProfileTest {
    private val rules get() = File("src/main/baseline-prof.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
    private val targets get() = rules.map { it.substringAfter('L').substringBefore("->").removeSuffix(";") }.toSet()

    @Test fun theKeyboardAndTypingCodeAreNamed() {
        assertTrue(targets.containsAll(listOf("com/oddbitlab/hox/keyboard/**", "com/oddbitlab/hox/typing/**")))
        // A class rule loads the class at start, a method rule compiles its code: each target has both.
        for (target in targets) {
            assertTrue(target, "L$target;" in rules)
            assertTrue(target, "HSPL$target->**(**)**" in rules)
        }
    }

    @Test fun everyRuleStillMatchesAClass() {
        for (target in targets) {
            val name = target.removeSuffix("**").removeSuffix("/").replace('/', '.')
            if (target.endsWith("/**")) assertTrue(name, File("src/main/java/" + target.removeSuffix("/**")).isDirectory)
            else assertNotNull(Class.forName(name, false, javaClass.classLoader))
        }
    }

    @Test fun onlyHoxCodeIsNamed() {
        assertFalse(targets.any { !it.startsWith("com/oddbitlab/hox/") })
    }
}
