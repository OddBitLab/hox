package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** The noun "point" after "tel"/"nouveau" stays a word: "à tel point que…" is an ordinary sentence,
 * not a dictated full stop. */
class SpokenTextFrNounPointTest {
    private fun options() = SpeechOptions(
        style = Style.Polished,
        spoken = DictationLanguage.French,
        clean = true,
        translate = false,
        lowercase = false,
        endWithPeriod = true,
        formatLists = true,
        spokenPunctuation = true,
    )

    private fun fr(text: String) = SpokenText.format(text, options())

    @Test fun telAndNouveauPointStayWords() {
        for (prose in listOf(
            "Je suis fatigué à tel point que je ne dors plus la nuit.",
            "Sur ce nouveau point on est tous d'accord.",
            "Elle était si contente à tel point qu'elle a crié dans le couloir.",
            "Ce nouveau point s'ajoute à la liste des courses.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun guardedPointPhrasesStayWords() {
        for (prose in listOf(
            "Passons au prochain point et on verra après.",
            "Ce nouveau point mérite une réponse détaillée.",
            "Le bruit est à tel point insupportable qu'on ne dort plus.",
            "Il a marqué deux points et gagné le match.",
            "Ce seul point que tu as soulevé compte.",
            "Un petit point que tu as soulevé compte.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun ordinarySentencesWithPointStayUnchanged() {
        for (prose in listOf(
            "Ce point est important pour la suite du projet.",
            "Nous aborderons plusieurs points durant la réunion de demain.",
            "Le point de départ de la randonnée est au village.",
            "Elle a marqué un point dans ce débat avec son argument.",
            "Il faut réparer ce point faible de la clôture.",
            "À ce point du récit, le héros disparaît dans la forêt.",
            "Le nouveau point de vente ouvre ses portes lundi.",
            "Cette nouvelle règle s'applique à tous les membres.",
        )) assertEquals(prose, fr(prose))
    }
}
