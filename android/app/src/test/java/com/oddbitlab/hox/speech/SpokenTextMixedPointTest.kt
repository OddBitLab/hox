package com.oddbitlab.hox.speech

import org.junit.Test

/** Hox set to French, an English sentence: "the point" is the English noun, not a full stop. */
class SpokenTextMixedPointTest {
    @Test fun theEnglishNounStays() = DictatedPairs.check(french = true,
        "I do not see the point" to "I do not see the point.",
        "good point" to "Good point.",
        "I take your point" to "I take your point.",
        "you make a good point" to "You make a good point.",
        "on se call demain, what is the point" to "On se call demain, what is the point.",
        "good point, on se call demain" to "Good point, on se call demain.",
        "well, the point" to "Well, the point.",
        "the point. This is clear" to "The point. This is clear.",
        "that is the main point" to "That is the main point.",
        "that is the whole point" to "That is the whole point.",
        "this is the next point" to "This is the next point.",
        "that is my final point" to "That is my final point.",
        "one more point" to "One more point.",
        "she has a valid point" to "She has a valid point.",
        "there is no point" to "There is no point.",
    )

    @Test fun wordsKeptBeforeStayKept() = DictatedPairs.check(french = true,
        "the point is simple" to "The point is simple.",
        "what is the point of this meeting" to "What is the point of this meeting.",
        "she has a point there" to "She has a point there.",
        "point taken" to "Point taken.",
        "the points are clear" to "The points are clear.",
    )

    @Test fun theFrenchFullStopStillConverts() = DictatedPairs.check(french = true,
        "voici le budget point" to "Voici le budget.",
        "voilà la liste point" to "Voilà la liste.",
        "le total point" to "Le total.",
        "il a mangé point" to "Il a mangé.",
        "on a fait le meeting point on se call demain" to "On a fait le meeting. On se call demain.",
        "il boit un thé point je pars" to "Il boit un thé. Je pars.",
        "il fait ça une fois par an point" to "Il fait ça une fois par an.",
        "je me lave la main point" to "Je me lave la main.",
        "je vais à nice point" to "Je vais à nice.",
    )

    @Test fun englishSettingKeepsThem() = DictatedPairs.check(french = false,
        "I do not see the point" to "I do not see the point.",
        "good point" to "Good point.",
    )
}
