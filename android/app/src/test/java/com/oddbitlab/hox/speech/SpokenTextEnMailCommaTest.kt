package com.oddbitlab.hox.speech

import org.junit.Test

/** The greeting and the sign-off of a mail end with a comma, also when the name is heard in lowercase. */
class SpokenTextEnMailCommaTest {
    @Test fun greetingsAndSignOffsKeepTheirComma() = DictatedPairs.check(french = false,
        "dear hiring manager, new line, i am writing about the open position" to
            "Dear hiring manager,\nI am writing about the open position.",
        "hi tom, new line, the report is ready" to "Hi tom,\nThe report is ready.",
        "dear mr smith, new line, thank you" to "Dear mr smith,\nThank you.",
        "good morning, new line, here is the report you asked for" to
            "Good morning,\nHere is the report you asked for.",
        "best, new line, john" to "Best,\nJohn.",
    )

    @Test fun linesThatWereRightStayRight() = DictatedPairs.check(french = false,
        "dear Mr Smith, new line, thank you" to "Dear Mr Smith,\nThank you.",
        "dear team, new line, here is the plan" to "Dear team,\nHere is the plan.",
        "dear sir or madam, new line, i am writing" to "Dear sir or madam,\nI am writing.",
        "dear dr Evans, new line, thank you" to "Dear dr Evans,\nThank you.",
        "best regards, new line, Sam" to "Best regards,\nSam.",
        "yes, new line, no" to "Yes.\nNo.",
        "grocery run, new line, pasta, new line, sauce" to "Grocery run.\nPasta.\nSauce.",
        "Best Buy, new line, milk" to "Best Buy.\nMilk.",
        "hey dinner's ready, new line, come down" to "Hey dinner's ready.\nCome down.",
        "hi running late, new line, sorry" to "Hi running late.\nSorry.",
    )
}
