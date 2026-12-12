package dev.prostacked.core

import java.nio.file.Path

/** Context reads are allowed, but only assigned paths count toward this batch's coverage. */
internal fun assignedReviewCoverage(root: Path, assigned: List<String>, reported: List<String>): Set<String> {
    val base = root.toAbsolutePath().normalize()
    val assignedPaths = assigned.associateBy { base.resolve(it).normalize() }
    return reported.mapNotNull { raw ->
        runCatching {
            val path = base.resolve(raw).normalize()
            if (path.startsWith(base)) assignedPaths[path] else null
        }.getOrNull()
    }.toSet()
}
