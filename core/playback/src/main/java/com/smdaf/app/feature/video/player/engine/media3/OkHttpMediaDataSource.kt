package com.smdaf.app.feature.video.player.engine.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

internal data class MediaHttpRequestSpec(
    val url: String,
    val position: Long = 0L,
    val length: Long = C.LENGTH_UNSET.toLong(),
    val method: String = "GET",
    val body: ByteArray? = null,
    val allowGzip: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

internal sealed interface MediaHttpOpenResult {
    data class Opened(val bytesToRead: Long) : MediaHttpOpenResult
    data class HttpError(
        val code: Int,
        val message: String,
        val headers: Map<String, List<String>>,
        val errorBody: ByteArray,
    ) : MediaHttpOpenResult
    data object InvalidUrl : MediaHttpOpenResult
}

@OptIn(UnstableApi::class)
internal class OkHttpMediaStream(
    private val callFactory: Call.Factory,
    private val onHostSuccess: (host: String, latencyMs: Long) -> Unit = { _, _ -> },
    private val onHostFailure: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
) {
    private var activeCall: Call? = null
    private var response: Response? = null
    private var responseByteStream: InputStream? = null
    private var bytesToRead = 0L
    private var bytesRead = 0L
    private var currentHost = ""

    val resolvedUrl: String? get() = response?.request?.url?.toString()
    val responseCode: Int get() = response?.code ?: -1
    val responseHeaders: Map<String, List<String>> get() = response?.headers?.toMultimap() ?: emptyMap()

    fun open(spec: MediaHttpRequestSpec): MediaHttpOpenResult {
        bytesRead = 0L
        bytesToRead = 0L
        val parsedUrl = spec.url.toHttpUrlOrNull() ?: return MediaHttpOpenResult.InvalidUrl
        val builder = Request.Builder().url(parsedUrl)
        spec.headers.forEach { (key, value) -> builder.header(key, value) }
        HttpUtil.buildRangeRequestHeader(spec.position, spec.length)?.let { range ->
            builder.header("Range", range)
        }
        if (!spec.allowGzip) {
            builder.header("Accept-Encoding", "identity")
        }
        val body = when {
            spec.body != null -> spec.body.toRequestBody(null)
            spec.method == "POST" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        builder.method(spec.method, body)
        val request = builder.build()

        currentHost = request.url.host.trimEnd('.').lowercase()
        val call = callFactory.newCall(request)
        activeCall = call

        val startNs = System.nanoTime()
        val executed = try {
            call.execute()
        } catch (error: IOException) {
            if (!call.isCanceled() && error !is InterruptedIOException) {
                onHostFailure(currentHost, null)
            }
            throw error
        }
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        response = executed
        val responseBody = executed.body
        val code = executed.code

        if (!executed.isSuccessful) {
            if (code == 416) {
                val documentSize = HttpUtil.getDocumentSize(executed.header("Content-Range"))
                if (spec.position == documentSize) {
                    bytesToRead = 0L
                    return MediaHttpOpenResult.Opened(
                        if (spec.length != C.LENGTH_UNSET.toLong()) spec.length else 0L,
                    )
                }
            }
            val errorBytes = runCatching { responseBody?.bytes() }.getOrNull() ?: ByteArray(0)
            val headers = executed.headers.toMultimap()
            val message = executed.message
            close()
            onHostFailure(currentHost, code)
            return MediaHttpOpenResult.HttpError(code, message, headers, errorBytes)
        }

        onHostSuccess(currentHost, elapsedMs)
        responseByteStream = responseBody?.byteStream()

        val bytesToSkip = if (code == 200 && spec.position != 0L) spec.position else 0L
        bytesToRead = if (spec.length != C.LENGTH_UNSET.toLong()) {
            spec.length
        } else {
            val contentLength = responseBody?.contentLength() ?: -1L
            if (contentLength != -1L) (contentLength - bytesToSkip).coerceAtLeast(0L)
            else C.LENGTH_UNSET.toLong()
        }

        if (bytesToSkip > 0L) {
            try {
                skipFully(bytesToSkip)
            } catch (error: IOException) {
                close()
                throw error
            }
        }
        return MediaHttpOpenResult.Opened(bytesToRead)
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var readLength = length
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            readLength = minOf(readLength.toLong(), remaining).toInt()
        }
        val stream = responseByteStream ?: return C.RESULT_END_OF_INPUT
        val read = try {
            stream.read(buffer, offset, readLength)
        } catch (error: IOException) {
            val cancelled = activeCall?.isCanceled() == true || error is InterruptedIOException
            if (!cancelled) {
                onHostFailure(currentHost, null)
            }
            throw error
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        bytesRead += read
        return read
    }

    fun close() {
        runCatching { activeCall?.cancel() }
        runCatching { responseByteStream?.close() }
        runCatching { response?.close() }
        responseByteStream = null
        response = null
        activeCall = null
    }

    private fun skipFully(bytesToSkip: Long) {
        var remaining = bytesToSkip
        val stream = responseByteStream ?: return
        val skipBuffer = ByteArray(4_096)
        while (remaining > 0L) {
            if (Thread.currentThread().isInterrupted) {
                throw InterruptedIOException()
            }
            val read = stream.read(skipBuffer, 0, minOf(remaining, skipBuffer.size.toLong()).toInt())
            if (read == -1) {
                throw PositionOutOfRangeException()
            }
            remaining -= read
        }
    }

    internal class PositionOutOfRangeException : IOException("Skip position out of range")
}

@OptIn(UnstableApi::class)
internal class OkHttpMediaDataSource private constructor(
    callFactory: Call.Factory,
    private val defaultRequestProperties: HttpDataSource.RequestProperties?,
    onHostSuccess: (host: String, latencyMs: Long) -> Unit,
    onHostFailure: (host: String, statusCode: Int?) -> Unit,
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    class Factory(
        private val callFactory: Call.Factory,
        private val onHostSuccess: (host: String, latencyMs: Long) -> Unit = { _, _ -> },
        private val onHostFailure: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
    ) : HttpDataSource.Factory {
        private val defaultRequestProperties = HttpDataSource.RequestProperties()

        override fun setDefaultRequestProperties(
            defaultRequestProperties: Map<String, String>,
        ): HttpDataSource.Factory {
            this.defaultRequestProperties.clearAndSet(defaultRequestProperties)
            return this
        }

        override fun createDataSource(): HttpDataSource =
            OkHttpMediaDataSource(
                callFactory = callFactory,
                defaultRequestProperties = defaultRequestProperties,
                onHostSuccess = onHostSuccess,
                onHostFailure = onHostFailure,
            )
    }

    private val stream = OkHttpMediaStream(callFactory, onHostSuccess, onHostFailure)
    private val requestProperties = HttpDataSource.RequestProperties()
    private var dataSpec: DataSpec? = null
    private var opened = false

    override fun getUri(): Uri? =
        stream.resolvedUrl?.let(Uri::parse) ?: dataSpec?.uri

    override fun getResponseCode(): Int = stream.responseCode

    override fun getResponseHeaders(): Map<String, List<String>> = stream.responseHeaders

    override fun setRequestProperty(name: String, value: String) {
        requestProperties.set(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        transferInitializing(dataSpec)

        val mergedHeaders = LinkedHashMap<String, String>()
        defaultRequestProperties?.snapshot?.let(mergedHeaders::putAll)
        mergedHeaders.putAll(requestProperties.snapshot)
        mergedHeaders.putAll(dataSpec.httpRequestHeaders)

        val requestSpec = MediaHttpRequestSpec(
            url = dataSpec.uri.toString(),
            position = dataSpec.position,
            length = dataSpec.length,
            method = dataSpec.httpMethodString,
            body = dataSpec.httpBody,
            allowGzip = dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP),
            headers = mergedHeaders,
        )

        val outcome = try {
            stream.open(requestSpec)
        } catch (error: OkHttpMediaStream.PositionOutOfRangeException) {
            throw HttpDataSource.HttpDataSourceException(
                dataSpec,
                PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }

        return when (outcome) {
            MediaHttpOpenResult.InvalidUrl -> throw HttpDataSource.HttpDataSourceException(
                "Malformed URL",
                dataSpec,
                PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
            is MediaHttpOpenResult.HttpError -> {
                val cause = if (outcome.code == 416) {
                    DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
                } else {
                    null
                }
                throw HttpDataSource.InvalidResponseCodeException(
                    outcome.code,
                    outcome.message,
                    cause,
                    outcome.headers,
                    dataSpec,
                    outcome.errorBody,
                )
            }
            is MediaHttpOpenResult.Opened -> {
                opened = true
                transferStarted(dataSpec)
                outcome.bytesToRead
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = try {
            stream.read(buffer, offset, length)
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                checkNotNull(dataSpec),
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
        if (read > 0) bytesTransferred(read)
        return read
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        stream.close()
        dataSpec = null
    }
}
