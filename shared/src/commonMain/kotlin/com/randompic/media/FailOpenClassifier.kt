package com.randompic.media

import kotlin.coroutines.cancellation.CancellationException

/**
 * Keeps the import going when [delegate] fails (decision D1, issue #36): the photo is kept, as if
 * nothing was found, and [onFirstFailure] runs once, so that the player is told once that photos
 * could not be sorted, not once per photo. That analysis is marked unreliable, so that no cache
 * keeps it and the photo is analyzed again next time (issue #37).
 */
class FailOpenClassifier(
    private val delegate: PhotoClassifier,
    private val onFirstFailure: (Throwable) -> Unit
) : PhotoClassifier {
    /** True once [delegate] has failed: the lobby then stops analyzing the gallery ahead. */
    var failed = false
        private set

    override val categories: Set<PhotoCategory> get() = delegate.categories

    override val version: String get() = delegate.version

    override suspend fun classify(photo: PhotoInfo): PhotoAnalysis =
        try {
            delegate.classify(photo)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (!failed) {
                failed = true
                onFirstFailure(failure)
            }
            PhotoAnalysis(emptySet(), reliable = false)
        }
}
