package dev.prostacked.ui

import dev.prostacked.core.ReviewThread

internal val ReviewThread.eligibleForBulkAnalysis: Boolean
    get() = !outdated && comments.isNotEmpty()
