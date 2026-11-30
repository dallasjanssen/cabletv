package com.dallas.cabletv.data

/** What went wrong with an on-demand title, which decides the message the viewer sees and whether Try again is offered. */
enum class TitleFailure {
    /** The server could not be reached, or it answered with an error. Trying again may work. */
    NETWORK,

    /** The file is in a format this TV cannot read or decode. Trying again will not change that. */
    FORMAT,

    /** Anything else, such as an audio output problem. Trying again may work. */
    OTHER
}

/**
 * Sorts a player error code (see androidx.media3.common.PlaybackException) into a [TitleFailure].
 * Input and loading errors are in the 2000s, parsing and decoding in the 3000s and 4000s.
 */
fun titleFailure(errorCode: Int): TitleFailure = when (errorCode) {
    in 2000..2999 -> TitleFailure.NETWORK
    in 3000..4999 -> TitleFailure.FORMAT
    else -> TitleFailure.OTHER
}
