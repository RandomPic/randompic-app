package com.randompic.android.ui

/** Tags the Compose tests find nodes by, where no visible text is stable enough. */
object TestTags {
    const val NAME_FIELD = "name_field"
    const val ROUND_PHOTO = "round_photo"
    const val PHOTO_LOADING = "photo_loading"
    const val FEWER_PHOTOS = "fewer_photos"
    const val MORE_PHOTOS = "more_photos"
    const val FEWER_ROUNDS = "fewer_rounds"
    const val MORE_ROUNDS = "more_rounds"
    const val END_GAME = "end_game"
    const val LEAVE = "leave"
    const val CONFIRM = "confirm"
    const val FILTERS_BUTTON = "filters_button"
    const val SCREENSHOTS_SWITCH = "screenshots_switch"
    const val ANALYSIS_STATUS = "analysis_status"
    const val ANALYZE_AGAIN = "analyze_again"
    const val CLEAR_ANALYSIS = "clear_analysis"
    const val REVIEW_THUMBNAIL = "review_thumbnail"
    const val ENLARGED_PHOTO = "enlarged_photo"
    const val ENLARGED_IMAGE = "enlarged_image"
    const val RENEWAL_OFFER = "renewal_offer"
    const val REPORT_DESCRIPTION = "report_description"
    const val REPORT_PAYLOAD = "report_payload"
    const val INVITE_EVERYONE = "invite_everyone"

    /** The photo at [index] of the review, counted from 0. */
    fun reviewPhoto(index: Int) = "review_photo_$index"

    fun category(category: com.randompic.media.PhotoCategory) = "category_${category.name}"
}
