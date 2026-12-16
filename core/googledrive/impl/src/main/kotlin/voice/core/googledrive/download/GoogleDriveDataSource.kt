package voice.core.googledrive.download

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import voice.core.googledrive.GoogleDriveIds
import voice.core.googledrive.account.GoogleDriveAccountStore
import voice.core.googledrive.http.GoogleDriveHttp
import voice.core.logging.api.Logger

internal class GoogleDriveDataSourceFactory(
  private val http: GoogleDriveHttp,
  private val accountStore: GoogleDriveAccountStore,
  private val errorTracker: GoogleDriveErrorTracker,
  private val chunkSizeBytes: Long = DEFAULT_STREAM_CHUNK_SIZE_BYTES,
) : DataSource.Factory {

  private val upstreamFactory = OkHttpDataSource.Factory(http.authenticatedClient)

  override fun createDataSource(): DataSource {
    return GoogleDriveDataSource(
      upstream = upstreamFactory.createDataSource(),
      http = http,
      accountStore = accountStore,
      errorTracker = errorTracker,
      chunkSizeBytes = chunkSizeBytes,
    )
  }

  internal companion object {
    const val DEFAULT_STREAM_CHUNK_SIZE_BYTES: Long = 8L * 1024L * 1024L
    const val CONTINUOUS_CHUNK_SIZE_BYTES: Long = C.LENGTH_UNSET.toLong()
  }
}

internal class GoogleDriveDataSource(
  private val upstream: DataSource,
  private val http: GoogleDriveHttp,
  private val accountStore: GoogleDriveAccountStore,
  private val errorTracker: GoogleDriveErrorTracker,
  private val chunkSizeBytes: Long = GoogleDriveDataSourceFactory.DEFAULT_STREAM_CHUNK_SIZE_BYTES,
) : DataSource {

  private var directPassthrough = false
  private var opened = false
  private var chunkOpen = false
  private var templateSpec: DataSpec? = null
  private var originalUri: Uri? = null
  private var resolvedUri: Uri? = null
  private var openStartPosition = 0L
  private var currentPosition = 0L
  private var requestedLength = C.LENGTH_UNSET.toLong()
  private var totalEndPosition = C.LENGTH_UNSET.toLong()
  private var chunkTargetLength = 0L
  private var chunkBytesRead = 0L
  private var serverSupportsRange = true

  override fun addTransferListener(transferListener: TransferListener) {
    upstream.addTransferListener(transferListener)
  }

  override fun open(dataSpec: DataSpec): Long {
    close()
    val fileId =
      GoogleDriveIds.fileId(dataSpec.uri.toString()) ?: dataSpec.key?.let(GoogleDriveIds::fileId)
    if (fileId == null) {
      directPassthrough = true
      opened = true
      return try {
        upstream.open(dataSpec)
      } catch (e: Throwable) {
        opened = false
        directPassthrough = false
        throw e
      }
    }

    val _ =
      runBlocking { accountStore.data.first() }
        ?: throw IOException("Not signed in to Google Drive")

    val sourceUri = GoogleDriveIds.fileUri(fileId)
    val targetUri = http.mediaUrl(fileId).toString().toUri()
    val normalizedSpec =
      dataSpec
        .buildUpon()
        .setUri(targetUri)
        // format: bounded Range requests on compressed streams break byte offsets and total length
        .setFlags(dataSpec.flags and DataSpec.FLAG_ALLOW_GZIP.inv())
        .build()

    templateSpec = normalizedSpec
    originalUri = sourceUri
    resolvedUri = targetUri
    openStartPosition = dataSpec.position
    currentPosition = dataSpec.position
    requestedLength = dataSpec.length
    totalEndPosition =
      if (requestedLength != C.LENGTH_UNSET.toLong()) {
        openStartPosition + requestedLength
      } else {
        C.LENGTH_UNSET.toLong()
      }
    serverSupportsRange = true

    if (requestedLength == 0L) {
      totalEndPosition = openStartPosition
      opened = true
      return 0L
    }

    return try {
      val firstChunkLen = computeChunkLength(currentPosition)
      val sentRangeRequest = openStartPosition > 0L || firstChunkLen != C.LENGTH_UNSET.toLong()
      val _ = openChunk(currentPosition, firstChunkLen)

      val headers = upstream.responseHeaders
      val contentRange = headers.headerIgnoreCase("Content-Range")
      val contentLengthHeader = headers.headerIgnoreCase("Content-Length")

      val resultLength =
        if (contentRange != null) {
          val documentSize = HttpUtil.getDocumentSize(contentRange)
          if (documentSize != C.LENGTH_UNSET.toLong()) {
            if (openStartPosition >= documentSize) {
              closeChunk()
              totalEndPosition = openStartPosition
              0L
            } else {
              totalEndPosition =
                if (requestedLength != C.LENGTH_UNSET.toLong()) {
                  minOf(documentSize, openStartPosition + requestedLength)
                } else {
                  documentSize
                }
              totalEndPosition - openStartPosition
            }
          } else {
            requestedLength
          }
        } else if (!sentRangeRequest) {
          val acceptRanges = headers.headerIgnoreCase("Accept-Ranges")
          serverSupportsRange =
            acceptRanges == null || acceptRanges.equals("bytes", ignoreCase = true)
          val contentLength = HttpUtil.getContentLength(contentLengthHeader, null)
          if (contentLength != C.LENGTH_UNSET.toLong()) {
            totalEndPosition = openStartPosition + contentLength
            contentLength
          } else {
            C.LENGTH_UNSET.toLong()
          }
        } else {
          serverSupportsRange = false
          val contentLength = HttpUtil.getContentLength(contentLengthHeader, null)
          val remainingTotal =
            if (contentLength != C.LENGTH_UNSET.toLong()) {
              (contentLength - openStartPosition).coerceAtLeast(0L)
            } else {
              C.LENGTH_UNSET.toLong()
            }
          if (requestedLength == C.LENGTH_UNSET.toLong()) {
            if (remainingTotal == C.LENGTH_UNSET.toLong() || remainingTotal > chunkTargetLength) {
              closeChunk()
              if (remainingTotal != C.LENGTH_UNSET.toLong()) {
                totalEndPosition = openStartPosition + remainingTotal
              }
              openChunk(openStartPosition, C.LENGTH_UNSET.toLong())
            } else {
              totalEndPosition = openStartPosition + remainingTotal
              remainingTotal
            }
          } else if (
            requestedLength > chunkTargetLength &&
              (remainingTotal == C.LENGTH_UNSET.toLong() || remainingTotal > chunkTargetLength)
          ) {
            closeChunk()
            val bounded =
              if (remainingTotal != C.LENGTH_UNSET.toLong()) {
                minOf(requestedLength, remainingTotal)
              } else {
                requestedLength
              }
            if (bounded != C.LENGTH_UNSET.toLong()) {
              totalEndPosition = openStartPosition + bounded
            }
            val _ = openChunk(openStartPosition, bounded)
            bounded
          } else if (remainingTotal != C.LENGTH_UNSET.toLong()) {
            val bounded = minOf(requestedLength, remainingTotal)
            totalEndPosition = openStartPosition + bounded
            bounded
          } else {
            requestedLength
          }
        }
      opened = true
      resultLength
    } catch (e: Throwable) {
      closeQuietly()
      throw e
    }
  }

  override fun read(
    buffer: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    if (directPassthrough) {
      return upstream.read(buffer, offset, length)
    }
    if (!opened) {
      throw IOException("DataSource is not open")
    }
    if (length == 0) return 0
    if (totalEndPosition != C.LENGTH_UNSET.toLong() && currentPosition >= totalEndPosition) {
      return C.RESULT_END_OF_INPUT
    }

    var reconnectAttempt = 0
    while (true) {
      if (!chunkOpen) {
        val nextLength = computeChunkLength(currentPosition)
        if (nextLength <= 0L && nextLength != C.LENGTH_UNSET.toLong()) {
          return C.RESULT_END_OF_INPUT
        }
        val _ = openChunk(currentPosition, nextLength)
      }

      val maxToRead =
        if (totalEndPosition != C.LENGTH_UNSET.toLong()) {
          minOf(length.toLong(), totalEndPosition - currentPosition).toInt()
        } else {
          length
        }
      if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

      try {
        val read = upstream.read(buffer, offset, maxToRead)
        if (read > 0) {
          currentPosition += read
          chunkBytesRead += read
          reconnectAttempt = 0
          errorTracker.clear()
          return read
        }
        val readInChunk = chunkBytesRead
        val expectedInChunk = chunkTargetLength
        closeChunk()
        if (!serverSupportsRange) return C.RESULT_END_OF_INPUT
        if (totalEndPosition != C.LENGTH_UNSET.toLong()) {
          if (currentPosition >= totalEndPosition) return C.RESULT_END_OF_INPUT
          if (readInChunk > 0L) continue
          if (reconnectAttempt < RECONNECT_BACKOFFS_MS.size) {
            sleepWithInterrupt(RECONNECT_BACKOFFS_MS[reconnectAttempt++])
            continue
          }
          throw EOFException("Google Drive stream ended before content end")
        }
        if (
          expectedInChunk == C.LENGTH_UNSET.toLong() ||
            readInChunk == 0L ||
            readInChunk < expectedInChunk
        ) {
          return C.RESULT_END_OF_INPUT
        }
      } catch (e: IOException) {
        if (e.isCancellation()) throw e
        if (serverSupportsRange && reconnectAttempt < RECONNECT_BACKOFFS_MS.size) {
          closeChunkQuietly()
          sleepWithInterrupt(RECONNECT_BACKOFFS_MS[reconnectAttempt++])
          continue
        }
        val summary = nonPiiExceptionSummary(e)
        errorTracker.record(summary)
        Logger.w(e, "Google Drive media read failed: $summary")
        val _ = Log.w(LOG_TAG, "Google Drive media read failed: $summary")
        throw e
      }
    }
  }

  // compat: returning the resolved HTTPS URL lets CacheDataSource store exo_redir and bypass auth
  override fun getUri(): Uri? = if (directPassthrough) upstream.uri else originalUri ?: resolvedUri

  override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

  override fun close() {
    if (directPassthrough) {
      directPassthrough = false
      opened = false
      upstream.close()
      return
    }
    try {
      closeChunk()
    } finally {
      resetState()
    }
  }

  private fun computeChunkLength(position: Long): Long {
    if (chunkSizeBytes == C.LENGTH_UNSET.toLong()) {
      return if (totalEndPosition != C.LENGTH_UNSET.toLong()) {
        (totalEndPosition - position).coerceAtLeast(0L)
      } else {
        C.LENGTH_UNSET.toLong()
      }
    }
    if (totalEndPosition != C.LENGTH_UNSET.toLong()) {
      val remaining = (totalEndPosition - position).coerceAtLeast(0L)
      return minOf(chunkSizeBytes, remaining)
    }
    return chunkSizeBytes
  }

  private fun openChunk(
    position: Long,
    length: Long,
  ): Long {
    val base = templateSpec ?: throw IOException("DataSource is not open")
    val chunkSpec = base.buildUpon().setPosition(position).setLength(length).build()
    var attempt = 0
    while (true) {
      try {
        val openedLen = upstream.open(chunkSpec)
        chunkOpen = true
        chunkTargetLength = length
        chunkBytesRead = 0L
        return openedLen
      } catch (e: IOException) {
        if (e.isCancellation()) throw e
        if (attempt < RETRY_BACKOFFS_MS.size && isTransientDriveError(e)) {
          sleepWithInterrupt(RETRY_BACKOFFS_MS[attempt++])
          continue
        }
        val summary = nonPiiExceptionSummary(e)
        errorTracker.record(summary)
        Logger.w(e, "Google Drive media request failed: $summary")
        val _ = Log.w(LOG_TAG, "Google Drive media request failed: $summary")
        throw e
      }
    }
  }

  private fun sleepWithInterrupt(ms: Long) {
    if (ms <= 0L) return
    try {
      Thread.sleep(ms)
    } catch (ie: InterruptedException) {
      Thread.currentThread().interrupt()
      throw InterruptedIOException().apply { initCause(ie) }
    }
  }

  private fun IOException.isCancellation(): Boolean {
    if (Thread.currentThread().isInterrupted) return true
    return generateSequence<Throwable>(this) { it.cause }
      .take(6)
      .any { it is InterruptedIOException && it !is SocketTimeoutException }
  }

  private fun isTransientDriveError(e: IOException): Boolean {
    val httpError =
      generateSequence<Throwable>(e) { it.cause }
        .take(6)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull() ?: return false
    if (httpError.responseCode == 429 || httpError.responseCode in 500..504) return true
    if (httpError.responseCode == 403) {
      val reason = extractGoogleDriveErrorReason(httpError.responseBody)
      return reason in TRANSIENT_RATE_LIMIT_REASONS
    }
    return false
  }

  private fun closeChunk() {
    if (!chunkOpen) return
    chunkOpen = false
    chunkTargetLength = 0L
    chunkBytesRead = 0L
    upstream.close()
  }

  private fun closeChunkQuietly() {
    try {
      closeChunk()
    } catch (_: IOException) {}
  }

  private fun closeQuietly() {
    try {
      closeChunk()
    } catch (_: IOException) {} finally {
      resetState()
    }
  }

  private fun resetState() {
    directPassthrough = false
    opened = false
    chunkOpen = false
    templateSpec = null
    originalUri = null
    resolvedUri = null
    openStartPosition = 0L
    currentPosition = 0L
    requestedLength = C.LENGTH_UNSET.toLong()
    totalEndPosition = C.LENGTH_UNSET.toLong()
    chunkTargetLength = 0L
    chunkBytesRead = 0L
    serverSupportsRange = true
  }

  private companion object {
    const val LOG_TAG = "VoiceGoogleDrive"
    val RETRY_BACKOFFS_MS = longArrayOf(500L, 1_500L)
    val RECONNECT_BACKOFFS_MS = longArrayOf(0L, 500L, 1_500L)
    val TRANSIENT_RATE_LIMIT_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded")
  }
}

private fun Map<String, List<String>>.headerIgnoreCase(name: String): String? {
  return entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}
