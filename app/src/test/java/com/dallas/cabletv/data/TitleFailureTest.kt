package com.dallas.cabletv.data

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleFailureTest {

    @Test
    fun connectionAndServerErrorsAreNetworkFailures() {
        assertEquals(TitleFailure.NETWORK, titleFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(TitleFailure.NETWORK, titleFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals(TitleFailure.NETWORK, titleFailure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
    }

    @Test
    fun parsingAndDecodingErrorsAreFormatFailures() {
        assertEquals(TitleFailure.FORMAT, titleFailure(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(TitleFailure.FORMAT, titleFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(TitleFailure.FORMAT, titleFailure(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
    }

    @Test
    fun everythingElseIsOther() {
        assertEquals(TitleFailure.OTHER, titleFailure(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertEquals(TitleFailure.OTHER, titleFailure(PlaybackException.ERROR_CODE_UNSPECIFIED))
    }
}
