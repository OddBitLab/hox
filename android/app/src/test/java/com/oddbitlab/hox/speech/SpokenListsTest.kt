package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** English list and line-break tests focused on connector-only items, kept marks, and unchanged rules. */
class SpokenListsTest {
    private fun en(text: String) = SpokenLists.format(text, "en")

    @Test fun connectorOnlyItemsAreNotLists() {
        val sentences = listOf(
            "First, and second, please review.",
            "One, and two, make three.",
            "First, then second, press save.",
            "One, or two, options work.",
        )
        for (sentence in sentences) assertEquals(sentence, en(sentence))
    }

    @Test fun lastItemKeepsQuestionAndExclamationMarks() {
        assertEquals("1. Bread\n2. Are you coming ?\nThanks.", en("First bread, second are you coming ? Thanks."))
        assertEquals("1. Bread\n2. Watch out !\nThanks.", en("First bread, second watch out ! Thanks."))
        assertEquals("1. Bread\n2. Are you coming?\nThanks.", en("First bread, second are you coming? Thanks."))
    }

    @Test fun frenchAbbreviationsDoNotLeakIntoEnglish() {
        assertEquals("1. Call Bob\n2. Call me\nThanks.", en("First call Bob, second call me. Thanks."))
        assertEquals("1. Call Bob\n2. Talk to Max\nThanks.", en("First call Bob, second talk to Max. Thanks."))
        assertEquals("1. Read history\n2. Study art\nThanks.", en("First read history, second study art. Thanks."))
    }

    @Test fun existingEnglishRulesStayUnchanged() {
        assertEquals("1. Eggs\n2. Milk", en("First eggs, second milk."))
        assertEquals("1. Eggs\n2. Milk\n3. Bread", en("First eggs, second milk, finally bread."))
        assertEquals("Hello\nworld", en("Hello, new line, world"))
    }

    @Test fun spokenBulletBeforeItemsMakesAList() {
        val cases = listOf(
            ("bullet buy milk, bullet call mom" to "- Buy milk\n- Call mom"),
            ("bullet book the flight, bullet pack the bags" to "- Book the flight\n- Pack the bags"),
            ("Before the trip, bullet buy milk, bullet call mom." to
                "Before the trip:\n- Buy milk\n- Call mom"),
            ("Errands, bullet post office, bullet pharmacy." to
                "Errands:\n- Post office\n- Pharmacy"),
            ("bullet water the plants, bullet feed the cat, bullet take out the bins" to
                "- Water the plants\n- Feed the cat\n- Take out the bins"),
            ("For the morning, bullet water the plants, bullet feed the cat. Then leave." to
                "For the morning:\n- Water the plants\n- Feed the cat\nThen leave."),
            ("bullet call the plumber, bullet check the boiler" to
                "- Call the plumber\n- Check the boiler"),
            ("Bullet: buy milk, bullet call mom." to "- Buy milk\n- Call mom"),
            ("bullet wash the car, bullet mow the lawn, bullet pay the bills" to
                "- Wash the car\n- Mow the lawn\n- Pay the bills"),
            ("Shopping, bullet eggs, bullet milk." to "Shopping:\n- Eggs\n- Milk"),
            ("Before leaving, bullet lock the door, bullet turn off the lights." to
                "Before leaving:\n- Lock the door\n- Turn off the lights"),
            ("bullet reply to the email, bullet send the report." to
                "- Reply to the email\n- Send the report"),
        )
        assertEquals(12, cases.size)
        val failures = cases.mapNotNull { (input, expected) ->
            val actual = en(input)
            if (actual == expected) null else "input=<$input> expected=<$expected> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun bulletAsANounStaysUnchanged() {
        val sentences = listOf(
            "Bullet holes in the wall. Bullet casings on the floor.",
            "A bullet hit the wall. A bullet flew past.",
            "The bullet train arrived before noon.",
            "Bullet points make the list clear.",
            "The bullet journal is on the desk.",
            "Bullet proof vest.",
            "Bullet-proof vests are required. Bullet-proof glass is expensive.",
            "The bullet is a typographic mark.",
            "Bullet lists are useful.",
            "He was hit by a bullet.",
            "Use a bullet to mark the item.",
            "Bullet shells were found in the yard.",
            "A bullet wound was treated quickly.",
            "The bullet casing was on the floor.",
            "Bullet ants bite hard.",
        )
        assertEquals(15, sentences.size)
        val failures = sentences.mapNotNull { sentence ->
            val actual = en(sentence)
            if (actual == sentence) null else "input=<$sentence> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    private fun polishedEn(text: String, lists: Boolean = true, period: Boolean = true) =
        SpokenText.format(text, SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false,
            endWithPeriod = period, formatLists = lists))

    @Test fun englishGreetingsAndSignOffsKeepCommaAtLineBreak() {
        assertEquals("Hi Mark,\nI will be late.", polishedEn("Hi Mark, new line, I will be late."))
        assertEquals("Hi Mark,\nI will be late.", polishedEn("Hi Mark new line I will be late."))
        assertEquals("Hi Mark,\n\nI will be late.", polishedEn("Hi Mark, new paragraph, I will be late."))
        assertEquals("Hello,\nQuick update.", polishedEn("Hello, new line, quick update."))
        assertEquals("Dear team,\nHere is the plan.", polishedEn("Dear team, new line, here is the plan."))
        assertEquals("Dear Mr. Smith,\nThank you.", polishedEn("Dear Mr. Smith, new line, thank you."))
        assertEquals("Hi Will,\nGood morning.", polishedEn("Hi Will, new line, good morning."))
        assertEquals("Best regards,\nSam.", polishedEn("Best regards, new line, Sam."))
        assertEquals("Thanks,\nAlex.", polishedEn("Thanks, new line, Alex."))
        assertEquals("Sincerely,\nJordan.", polishedEn("Sincerely, new line, Jordan."))
        assertEquals("Hi Mark,\nI will be late", polishedEn("Hi Mark, new line, I will be late.", period = false))
    }

    @Test fun englishGreetingsKeepExplicitMarksAndOrdinaryLinesKeepFullStop() {
        assertEquals("Hi Mark.\nWelcome.", polishedEn("Hi Mark. New line, welcome."))
        assertEquals("Hi Mark!\nWelcome.", polishedEn("Hi Mark! New line, welcome."))
        assertEquals("Hi Mark?\nAre you free?", polishedEn("Hi Mark? New line, are you free?"))
        assertEquals("Hi Mark, I am here.\nCome in.", polishedEn("Hi Mark, I am here, new line, come in."))
        assertEquals("Thanks for your help.\nSee you Monday.", polishedEn("Thanks for your help, new line, see you Monday."))
        assertEquals("Hello from Paris.\nMiss you.", polishedEn("Hello from Paris, new line, miss you."))
        assertEquals("Hi, will call later.\nBye.", polishedEn("Hi, will call later, new line, bye."))
        assertEquals("Dear.\nPlease call.", polishedEn("Dear, new line, please call."))
        assertEquals("Hi Alice, Bob, Carol, Dave and Eve.\nWelcome.",
            polishedEn("Hi Alice, Bob, Carol, Dave and Eve, new line, welcome."))
        assertEquals("Sincerely hope this works.\nBye.", polishedEn("Sincerely hope this works, new line, bye."))
        assertEquals("Best regards from London.\nSam.", polishedEn("Best regards from London, new line, Sam."))
        assertEquals("Hello.", polishedEn("Hello"))
        assertEquals("Il pleut, à la ligne, on rentre.", en("Il pleut, à la ligne, on rentre."))
    }

    private fun polishedEnWithPunctuation(text: String) =
        SpokenText.format(text, SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false,
            formatLists = true, spokenPunctuation = true))

    @Test fun writtenOrdinaryEnglishSentencesStayOrdinary() {
        val sentences = listOf(
            "Step 1 finished. Step 2 is in progress.",
            "Number 1 in sales leads France. Number 2 leads Europe.",
            "One, it's too few. Two, it's perfect.",
            "The first point after lunch is pricing.",
            "We will discuss the second point after the vote.",
            "The bullet train arrived before noon.",
            "A bullet hole marked the window.",
            "Use the return key for a new line.",
            "The line break setting is disabled.",
            "Add a space after line break.",
            "He fished with a line all afternoon.",
            "First, I think the plan is risky.",
            "Second, the answer depends on context.",
            "The 1st version is short.",
            "Meet at 10:30.",
            "The recipe uses 2.5 grams of salt.",
            "First place matters to Mia.",
            "A new line of shoes arrived.",
            "The next item on the agenda is lunch.",
            "The second point of the match came late.",
        )
        assertEquals(20, sentences.size)
        val failures = sentences.mapNotNull { sentence ->
            val actual = polishedEnWithPunctuation(sentence)
            if (actual == sentence) null else "input=<$sentence> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

}
