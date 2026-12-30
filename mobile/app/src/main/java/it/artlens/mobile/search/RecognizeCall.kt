package it.artlens.mobile.search

import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.network.decode
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.time.Duration

/**
 * `POST /v1/recognize`, the same on the edges and on the cloud. Cancelling the coroutine closes the connection, so an
 * edge can avoid calling the cloud.
 *
 * @param jpeg see [uploadJpeg].
 */
suspend fun ApiClient.recognize(
    jpeg: ByteArray,
    request: SearchRequest,
    timeout: Duration,
    isMock: (Response) -> Boolean,
): SearchAnswer {
    val metadata = contractJson.encodeToString(request.toMetadata()).encodeToByteArray()
    val body = MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("image", "photo.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
        .addFormDataPart("metadata", null, metadata.toRequestBody("application/json".toMediaType()))
        .build()
    return execute(Request.Builder().url(url("v1/recognize").build()).post(body), timeout) { response ->
        response.decode<RecognitionResultDto>().toAnswer(request, isMock(response))
    }
}
