package com.oddbitlab.hox.speech

import org.junit.Test

/** "apostrophe", "hashtag" and "colon" after the other language's article are nouns, whatever Hox is set to. */
class SpokenTextMixedMarkNamesTest {
    @Test fun englishNounsStayInTheFrenchSetting() = DictatedPairs.check(french = true,
        "the apostrophe is missing" to "The apostrophe is missing.",
        "my apostrophe key is broken" to "My apostrophe key is broken.",
        "add the hashtag to the post" to "Add the hashtag to the post.",
        "an hashtag here" to "An hashtag here.",
        "this hashtag is popular" to "This hashtag is popular.",
        "my hashtag is popular" to "My hashtag is popular.",
        "the hashtag is popular" to "The hashtag is popular.",
        "the new hashtag is popular" to "The new hashtag is popular.",
    )

    @Test fun frenchNounsStayInTheEnglishSetting() = DictatedPairs.check(french = false,
        "une apostrophe est manquante" to "Une apostrophe est manquante.",
        "ajoute un hashtag au post" to "Ajoute un hashtag au post.",
        "le côlon est irrité" to "Le côlon est irrité.",
        "le colon est irrité" to "Le colon est irrité.",
        "mon colon est irrité" to "Mon colon est irrité.",
        "le hashtag symbol" to "Le hashtag symbol.",
    )

    @Test fun nounsOfTheSameLanguageStay() {
        DictatedPairs.check(french = true,
            "a hashtag here" to "A hashtag here.",
            "une apostrophe est manquante" to "Une apostrophe est manquante.",
            "l'apostrophe est manquante" to "L'apostrophe est manquante.",
            "le hashtag est populaire" to "Le hashtag est populaire.",
        )
        DictatedPairs.check(french = false,
            "the apostrophe is missing" to "The apostrophe is missing.",
            "add the hashtag to the post" to "Add the hashtag to the post.",
        )
    }

    @Test fun theCommandsStillConvert() {
        DictatedPairs.check(french = true,
            "belle photo hashtag paris" to "Belle photo #paris.",
            "je viens dans un an virgule promis" to "Je viens dans un an, promis.",
        )
        DictatedPairs.check(french = false,
            "nice picture hashtag sunset" to "Nice picture #sunset.",
            "mother apostrophe s day" to "Mother's day.",
            "bring this colon milk and eggs" to "Bring this colon milk and eggs.",
            "here is the list colon milk and eggs" to "Here is the list: milk and eggs.",
        )
    }
}
