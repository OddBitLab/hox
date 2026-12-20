package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Regression tests for English dictated text: words eaten or mangled by the
 * pipeline. Each test pins the fixed behaviour; the inputs failed on the code before these fixes. */
class SpokenTextEnFixesTest {
    private fun options(lang: String, style: Style = Style.Polished) = SpeechOptions(
        style = style,
        spoken = if (lang == "fr") DictationLanguage.French else DictationLanguage.English,
        clean = true,
        translate = false,
        lowercase = false,
        endWithPeriod = true,
        formatLists = true,
        spokenPunctuation = true,
    )

    private fun en(text: String) = SpokenText.format(text, options("en"))
    private fun fr(text: String) = SpokenText.format(text, options("fr"))

    @Test fun errIsAWordNotAFiller() {
        assertEquals("To err is human.", en("To err is human"))
        assertEquals("I err on the side of caution.", en("I err on the side of caution"))
        assertEquals("Err on the side of caution when driving.", en("Err on the side of caution when driving"))
        assertEquals("He tends to err toward optimism.", en("He tends to err toward optimism"))
        // Real hesitations still go, and so does a longer stutter; "error" was never eaten.
        assertEquals("I think we should leave now.", en("Um, I think we should leave now"))
        assertEquals("What was that.", en("errr what was that"))
        assertEquals("The error message was clear.", en("The error message was clear"))
    }

    @Test fun correctionThatOmitsTheNounKeepsIt() {
        // The repair omits the repeated noun: the words stay as said rather than losing the noun.
        assertEquals("She's on the first floor, actually the second.",
            en("She's on the first floor, actually the second"))
        assertEquals("We met on the first day, actually the second.",
            en("We met on the first day, actually the second"))
        assertEquals("She lives on the third street, no, the fourth.",
            en("She lives on the third street, no, the fourth"))
        assertEquals("I'll take the first option, actually the second.",
            en("I'll take the first option, actually the second"))
        // With the noun repeated the correction still fires, and the pro-form "one" may still drop.
        assertEquals("She's on the second floor.", en("She's on the first floor, actually the second floor"))
        assertEquals("Pick the blue.", en("Pick the red one, actually the blue"))
    }

    @Test fun phoneGroupsWithSpokenSeparatorsStayWords() {
        // counts() must look back past a spoken separator to the number group before it.
        assertEquals("Call me at five five five, period, one two three, period, four five six seven",
            SpokenCleanup.counts("Call me at five five five, period, one two three, period, four five six seven", "en"))
        assertEquals("Call me at five five five dot one two three dot four five six seven",
            SpokenCleanup.counts("Call me at five five five dot one two three dot four five six seven", "en"))
        assertEquals("Dial five five five, then one two three, then four five six seven.",
            en("Dial five five five, then one two three, then four five six seven"))
        // The intended counts still fire, and the code guards still hold.
        assertEquals("Testing 1, 2, 3.", en("Testing one two three"))
        assertEquals("Dial one two three four.", en("Dial one two three four"))
        assertEquals("My pin is four eight one five.", en("My pin is four eight one five"))
        assertEquals("Call me at five five five, one two three, four five six seven.",
            en("Call me at five five five, one two three, four five six seven"))
    }

    @Test fun salutationsAndSignOffsKeepTheirComma() {
        assertEquals("Dear Sir or Madam,\nI am writing to complain about the service.",
            en("Dear Sir or Madam, new line, I am writing to complain about the service"))
        assertEquals("To whom it may concern,\nPlease find attached my resume.",
            en("To whom it may concern, new line, please find attached my resume"))
        assertEquals("Best wishes,\nMary.", en("Best wishes, new line, Mary"))
        assertEquals("Kind regards,\nJohn.", en("Kind regards, new line, John"))
        assertEquals("Cheers,\nMary.", en("Cheers, new line, Mary"))
        assertEquals("Madame, Monsieur,\nJe vous écris.", fr("Madame, Monsieur, nouvelle ligne, je vous écris"))
        assertEquals("À qui de droit,\nJe vous écris.", fr("À qui de droit, nouvelle ligne, je vous écris"))
        assertEquals("Meilleures salutations,\nMarie.", fr("Meilleures salutations, nouvelle ligne, Marie"))
        // Ordinary lines still get a full stop, and non-salutation openers keep theirs.
        assertEquals("Milk.\nEggs.", en("Milk, new line, eggs"))
        assertEquals("Hi Mark, I am here.\nCome in.", en("Hi Mark, I am here, new line, come in."))
        assertEquals("Dear.\nPlease call.", en("Dear, new line, please call."))
    }

    @Test fun dottedInitialismsDoNotStartANewSentence() {
        assertEquals("She has a Ph.D. in physics.", en("She has a Ph.D. in physics"))
        assertEquals("He has a Ph.D. from MIT.", en("He has a Ph.D. from MIT"))
        assertEquals("She has a B.Sc. in chemistry.", en("She has a B.Sc. in chemistry"))
        assertEquals("She has a M.Sc. in biology.", en("She has a M.Sc. in biology"))
        // One-letter initialisms and the French titles were already fine and stay fine.
        assertEquals("He has an M.D. from Johns Hopkins.", en("He has an M.D. from Johns Hopkins"))
        assertEquals("She works at the U.S. embassy.", en("She works at the U.S. embassy"))
        assertEquals("Il a rendez-vous avec le Dr. Martin demain.", fr("Il a rendez-vous avec le Dr. Martin demain"))
        assertEquals("Mme. Martin est partie.", fr("Mme. Martin est partie"))
        assertEquals("M. Dupont est arrivé.", fr("M. Dupont est arrivé"))
        // Notes style splits sentences into lines; an initialism or a French title ends no sentence.
        assertEquals("- She has a Ph.D. in physics\n- She loves it",
            SpokenText.format("She has a Ph.D. in physics. She loves it.", options("en", Style.Notes)))
        assertEquals("- Mme. Dupont est partie\n- Elle chante bien",
            SpokenText.format("Mme. Dupont est partie. Elle chante bien.", options("fr", Style.Notes)))
        assertEquals("Mme. Dupont est partie",
            SpokenText.format("Mme. Dupont est partie", options("fr", Style.Notes)))
        // A real sentence end after the degree still capitalizes.
        assertEquals("She has a Ph.D. Next year she teaches.", en("She has a Ph.D. Next year she teaches"))
    }

    @Test fun newLineAsTheFirstWordsIsHonored() {
        assertEquals("Milk.\nEggs.", en("New line milk, new line eggs"))
        assertEquals("Pain.\nLait.", fr("Nouvelle ligne pain, nouvelle ligne lait"))
        // A noun phrase at the start stays words when no later command proves otherwise.
        assertEquals("New line character in the string.", en("New line character in the string"))
        assertEquals("New line of shoes is what I said.", en("New line of shoes is what I said"))
        assertEquals("Retour à la ligne automatique.", fr("Retour à la ligne automatique"))
        // Mid-text commands are unchanged.
        assertEquals("Milk.\nEggs.\nBread.", en("Milk, new line, eggs, new line, bread"))
    }

    @Test fun contractionCommasAfterRemovedFillers() {
        assertEquals("He's my best friend.", en("He's, like, my best friend"))
        assertEquals("She's really tall.", en("She's, like, really tall"))
        assertEquals("It's far away.", en("It's, like, far away"))
    }

    @Test fun contractionRepeatsCollapse() {
        assertEquals("I'll call you back later.", en("I'll, um, I'll call you back later"))
        assertEquals("I've finished already.", en("I've, um, I've finished already"))
        assertEquals("We'll see.", en("We'll, um, we'll see"))
        assertEquals("I'd rather stay home.", en("I'd, um, I'd rather stay home"))
        assertEquals("She's arriving at five.", en("She's, she's arriving at five"))
        assertEquals("I'm ready now.", en("I'm, I'm, I'm ready now"))
    }

    @Test fun hesitationCorrectionLooksPastTheAndAt() {
        assertEquals("We meet at two.", en("We meet at noon, uh, at two"))
        assertEquals("It's on the fourth floor.", en("It's on the third floor, uh, the fourth floor"))
        assertEquals("The shop opens at ten.", en("The shop opens at nine, uh, at ten"))
        assertEquals("We meet at 6.", en("We meet at 5, uh, at 6"))
        // Without the determiner or preposition it already worked and still does.
        assertEquals("It's on the fourth floor.", en("It's on the third floor, uh, fourth floor"))
        // When no anchor matches, the cue is swept and the words stay as said.
        assertEquals("I'll come on Monday, the Tuesday.", en("I'll come on Monday, uh, the Tuesday"))
        assertEquals("She has two dogs, the three.", en("She has two dogs, uh, the three"))
        assertEquals("We meet at noon, two.", en("We meet at noon, uh, two"))
    }
}