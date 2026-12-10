package com.randompic.media

import kotlin.coroutines.cancellation.CancellationException

/**
 * Keeps the import going when [delegate] fails (decision D1, issue #36): the photo is kept, as if
 * nothing was found, and [onFirstFailure] runs once, so that the player is told once that photos
 * could not be sorted, not once per photo.
 */
class FailOpenClassifier(
    private val delegate: PhotoClassifier,
    private val onFirstFailure: (Throwable) -> Unit
) : PhotoClassifier {
    private var failed = false

    override val categories: Set<PhotoCategory> get() = delegate.categories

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
            PhotoAnalysis(emptySet())
        }
}
