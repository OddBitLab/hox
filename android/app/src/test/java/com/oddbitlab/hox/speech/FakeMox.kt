package com.oddbitlab.hox.speech

import android.content.Context
import org.junit.Assert.assertTrue

/** A small model under Mox's name, imported and chosen: what Hox takes for an installed Mox. */
internal fun installFakeMox(context: Context): ImportedModel = installFakeModel(context, "Mox", "mox")
    .also { assertTrue("the stand-in is not taken for Mox: ${it.name}", Mox.isFamily(it)) }

/** A small imported model, chosen. */
internal fun installFakeModel(context: Context, file: String, variant: String): ImportedModel {
    val bytes = gguf("cohere_v2", variant)
    CustomModels.importStream(context, ModelSourceDetails(file, bytes.size.toLong())) { bytes.inputStream() }
    val model = CustomModels.list(context).first { it.variant == variant }
    CustomModels.select(context, model.id)
    return model
}
