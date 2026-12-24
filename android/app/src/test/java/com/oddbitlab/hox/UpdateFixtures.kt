package com.oddbitlab.hox

import com.oddbitlab.hox.update.EngineSpec
import com.oddbitlab.hox.update.LocalizedChanges
import com.oddbitlab.hox.update.ModelUpdate
import com.oddbitlab.hox.update.ModelVariant
import com.oddbitlab.hox.update.PlatformUpdate
import com.oddbitlab.hox.update.UpdateCenter

/** A made-up 0.3.25, written the way the bundled changelogs are, for tests and pictures. */
internal object UpdateFixtures {
    const val SIZE = 35_000_000L

    private val en = mapOf(
        "New" to listOf(
            "Emoji search in your language: type a word in German, Spanish, Italian, Norwegian or Portuguese to find an emoji. You can turn it off in Keyboard, More options.",
            "The space bar moves the cursor like a trackpad, line by line too. Hold it, then slide.",
            "Choose what the small voice bar shows while you talk, such as a timer or the last words, in Dictation, Small voice bar."),
        "Better" to listOf(
            "Dictation starts faster on phones with 6 GB of memory or less.",
            "Swiping reads short words such as l'eau or d'un more reliably.",
            "Large clipboard images open without a pause."),
        "Fixed" to listOf(
            "The cursor no longer jumps to the end after you correct a word.",
            "Hox no longer stops listening when a notification sound plays.",
            "Copying a very long text no longer slows the keyboard.",
            "A deleted word is no longer suggested again the same day.",
            "The keyboard keeps its height when you rotate the phone."),
        "Changed" to listOf(
            "Hold time now has four steps, and Default is a little shorter than before."))

    private val fr = mapOf(
        "New" to listOf(
            "Recherche d'emoji dans votre langue : tapez un mot en allemand, espagnol, italien, norvégien ou portugais pour trouver un emoji. Vous pouvez désactiver cette option dans Clavier, Plus d'options.",
            "La barre d'espace déplace le curseur comme un pavé tactile, ligne par ligne aussi. Maintenez-la, puis glissez.",
            "Choisissez ce que montre la petite barre vocale pendant que vous parlez, comme un minuteur ou les derniers mots, dans Dictée, Petite barre vocale."),
        "Better" to listOf(
            "La dictée démarre plus vite sur les téléphones avec 6 Go de mémoire ou moins.",
            "Le glissement lit mieux les mots courts comme l'eau ou d'un.",
            "Les grandes images du presse-papiers s'ouvrent sans attente."),
        "Fixed" to listOf(
            "Le curseur ne saute plus à la fin quand vous corrigez un mot.",
            "Hox n'arrête plus d'écouter quand une notification sonne.",
            "Copier un texte très long ne ralentit plus le clavier.",
            "Un mot supprimé n'est plus proposé le même jour.",
            "Le clavier garde sa hauteur quand vous tournez le téléphone."),
        "Changed" to listOf(
            "La durée d'appui a maintenant quatre choix, et Par défaut est un peu plus court qu'avant."))

    fun update(english: Map<String, List<String>> = en, french: Map<String, List<String>> = fr) =
        PlatformUpdate("android", "0.3.25", 999_050, "https://oddbitlab.com/hox/hox-0.3.25.apk", SIZE,
            "a".repeat(64), "31", LocalizedChanges(english, french))

    fun offer(transfer: UpdateCenter.AppTransfer = UpdateCenter.AppTransfer.Idle, update: PlatformUpdate = update()) =
        UpdateCenter.Snapshot(appUpdate = update, transfer = transfer)

    val modelOffer = UpdateCenter.ModelOffer(
        ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1",
            listOf("Whispered speech is read more accurately.", "Names keep their capitals more often."),
            listOf("La voix chuchotée est mieux reconnue.", "Les noms gardent plus souvent leurs majuscules."), emptyList()),
        ModelVariant("mox-nano", listOf("android"), 1, "https://oddbitlab.com/model.gguf", 253_000_000, "0".repeat(64)))
}
