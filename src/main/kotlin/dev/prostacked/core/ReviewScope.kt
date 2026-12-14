package dev.prostacked.core

internal fun reviewScopeInstruction(strict: Boolean, instructions: String, hasAttachment: Boolean): String =
    if (strict && (instructions.isNotBlank() || hasAttachment)) {
        "STRICT SCOPE REVIEW ENABLED: Read the supplied instructions and attached reference before judging scope. " +
            "Compare every assigned change against their stated requirements. Flag clearly unrelated or explicitly excluded changes " +
            "as scope findings, even when the code is otherwise correct. Cite the relevant requirement and changed file/line, " +
            "explain why it falls outside scope, and suggest removing it or splitting it into a separate PR. " +
            "Allow necessary supporting implementation, tests, migrations and documentation. Do not treat an unmentioned file " +
            "as out of scope without evidence. If context is inaccessible, incomplete or ambiguous, state that limitation in " +
            "the summary and do not invent requirements or claim scope compliance. Continue checking bugs and regressions."
    } else {
        "STRICT SCOPE REVIEW DISABLED: Use supplied context to understand intent and correctness, but do not raise findings " +
            "solely because a change is outside or absent from the supplied scope."
    }
