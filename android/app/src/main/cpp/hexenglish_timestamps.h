#pragma once

#include "transcribe.h"

// The finest word timing request this model accepts, or NONE when it has no word-timing head. NONE is cheaper than
// SEGMENT here and assembles the same full text; the segment rows are never read. A model whose capability reaches
// WORD keeps today's exact request, Parakeet included.
static inline transcribe_timestamp_kind hexenglish_timestamps(const transcribe_session *session) {
    transcribe_capabilities capabilities;
    transcribe_capabilities_init(&capabilities);
    if (session == nullptr ||
        transcribe_model_get_capabilities(transcribe_get_model(session), &capabilities) != TRANSCRIBE_OK) {
        return TRANSCRIBE_TIMESTAMPS_NONE;
    }
    return capabilities.max_timestamp_kind >= TRANSCRIBE_TIMESTAMPS_WORD ? TRANSCRIBE_TIMESTAMPS_WORD
                                                                          : TRANSCRIBE_TIMESTAMPS_NONE;
}
