# Applies an ordered list of unified diffs idempotently to the current working directory.
# SHA-256 stamps skip already-applied patches on incremental builds. Pre-stamp .cxx trees
# are detected by scanning backward with reverse dry-runs so overlapping earlier patches do
# not fail after a later patch modified the same lines.

if(NOT PATCH_EXE OR NOT PATCH_DIR OR NOT PATCHES)
    message(FATAL_ERROR "apply-patches.cmake requires -DPATCH_EXE, -DPATCH_DIR and -DPATCHES")
endif()

string(REPLACE "," ";" PATCH_LIST "${PATCHES}")
list(LENGTH PATCH_LIST PATCH_COUNT)
set(STAMP_FILE "${CMAKE_CURRENT_SOURCE_DIR}/.hex-applied-patches")

if(EXISTS "${STAMP_FILE}")
    file(STRINGS "${STAMP_FILE}" STAMP_LINES)
    foreach(LINE IN LISTS STAMP_LINES)
        if(LINE MATCHES "^([^ ]+) ([0-9a-f]+)$")
            string(MAKE_C_IDENTIFIER "${CMAKE_MATCH_1}" STAMP_KEY)
            set("STAMP_HASH_${STAMP_KEY}" "${CMAKE_MATCH_2}")
        endif()
    endforeach()
endif()

set(START_INDEX 0)
set(IDX 0)
foreach(NAME IN LISTS PATCH_LIST)
    set(PATCH_PATH "${PATCH_DIR}/${NAME}")
    if(NOT EXISTS "${PATCH_PATH}")
        message(FATAL_ERROR "Missing patch file: ${PATCH_PATH}")
    endif()
    file(SHA256 "${PATCH_PATH}" ACTUAL_HASH)
    set("HASH_${IDX}" "${ACTUAL_HASH}")
    string(MAKE_C_IDENTIFIER "${NAME}" NAME_KEY)
    if(DEFINED "STAMP_HASH_${NAME_KEY}")
        if(NOT "${STAMP_HASH_${NAME_KEY}}" STREQUAL "${ACTUAL_HASH}")
            message(FATAL_ERROR "Patch ${NAME} changed since it was applied; remove .cxx and rebuild.")
        endif()
        if(IDX EQUAL START_INDEX)
            math(EXPR START_INDEX "${IDX} + 1")
        endif()
    endif()
    math(EXPR IDX "${IDX} + 1")
endforeach()

if(START_INDEX LESS PATCH_COUNT)
    math(EXPR LAST_INDEX "${PATCH_COUNT} - 1")
    set(DETECTED_END "${START_INDEX}")
    foreach(REV_OFFSET RANGE 0 ${LAST_INDEX})
        math(EXPR CHECK_IDX "${LAST_INDEX} - ${REV_OFFSET}")
        if(CHECK_IDX LESS START_INDEX)
            break()
        endif()
        list(GET PATCH_LIST ${CHECK_IDX} NAME)
        set(PATCH_PATH "${PATCH_DIR}/${NAME}")
        execute_process(
            COMMAND "${PATCH_EXE}" -p1 -R --dry-run -s -f -F0 -i "${PATCH_PATH}"
            RESULT_VARIABLE REV_RC
            OUTPUT_QUIET
            ERROR_QUIET)
        if(REV_RC EQUAL 0)
            math(EXPR DETECTED_END "${CHECK_IDX} + 1")
            message(STATUS "Detected patches through ${NAME} already applied")
            break()
        endif()
    endforeach()
    set(START_INDEX "${DETECTED_END}")
endif()

if(START_INDEX LESS PATCH_COUNT)
    math(EXPR LAST_INDEX "${PATCH_COUNT} - 1")
    foreach(APPLY_IDX RANGE ${START_INDEX} ${LAST_INDEX})
        list(GET PATCH_LIST ${APPLY_IDX} NAME)
        set(PATCH_PATH "${PATCH_DIR}/${NAME}")
        execute_process(
            COMMAND "${PATCH_EXE}" -p1 -N -t -F0 -i "${PATCH_PATH}"
            RESULT_VARIABLE APPLY_RC
            OUTPUT_VARIABLE APPLY_OUT
            ERROR_VARIABLE APPLY_ERR)
        if(NOT APPLY_RC EQUAL 0)
            message(FATAL_ERROR "Failed to apply ${NAME} (exit ${APPLY_RC}):\n${APPLY_OUT}\n${APPLY_ERR}")
        endif()
        message(STATUS "Applied patch ${NAME}")
    endforeach()
endif()

set(STAMP_CONTENT "")
set(IDX 0)
foreach(NAME IN LISTS PATCH_LIST)
    set(STAMP_CONTENT "${STAMP_CONTENT}${NAME} ${HASH_${IDX}}\n")
    math(EXPR IDX "${IDX} + 1")
endforeach()
file(WRITE "${STAMP_FILE}" "${STAMP_CONTENT}")
