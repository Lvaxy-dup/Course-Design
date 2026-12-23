package com.dshaness.coursetable.net

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableData
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionTask
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.appendData
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(ExperimentalForeignApi::class)
actual fun createJwHttpTransport(): JwHttpTransport = NsUrlSessionTransport()

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class NsUrlSessionTransport : JwHttpTransport {
    override suspend fun execute(
        method: String,
        url: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        maxBytes: Int,
    ): JwHttpResponse = suspendCancellableCoroutine { continuation ->
        val nsUrl = NSURL(string = url)
        val configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration()
        // Cookie 由 common 的 JwCookieJar 管；关掉系统罐，避免两套状态互相打架。
        configuration.HTTPShouldSetCookies = false
        configuration.HTTPCookieStorage = null
        configuration.timeoutIntervalForRequest = 20.0
        configuration.timeoutIntervalForResource = 20.0
        val delegate = Delegate(continuation, url, maxBytes)
        val session = NSURLSession.sessionWithConfiguration(configuration, delegate, null)
        delegate.session = session
        val request = NSMutableURLRequest.requestWithURL(nsUrl)
        request.setHTTPMethod(method)
        headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
        if (body != null && body.isNotEmpty()) {
            body.usePinned { pinned ->
                request.setHTTPBody(NSData.create(bytes = pinned.addressOf(0), length = body.size.toULong()))
            }
        }
        val task = session.dataTaskWithRequest(request)
        delegate.task = task
        continuation.invokeOnCancellation {
            task.cancel()
            session.invalidateAndCancel()
        }
        task.resume()
    }
}

@OptIn(ExperimentalForeignApi::class)
private class Delegate(
    private val continuation: kotlinx.coroutines.CancellableContinuation<JwHttpResponse>,
    private val requestUrl: String,
    private val maxBytes: Int,
) : NSObject(), NSURLSessionDataDelegateProtocol {

    private var response: NSHTTPURLResponse? = null
    private val data = NSMutableData()
    var session: NSURLSession? = null
    var task: NSURLSessionTask? = null
    private var completed = false

    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveResponse: NSURLResponse,
        completionHandler: (platform.Foundation.NSURLSessionResponseDisposition) -> Unit,
    ) {
        response = didReceiveResponse as? NSHTTPURLResponse
        completionHandler(NSURLSessionResponseAllow)
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
        data.appendData(didReceiveData)
    }

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit,
    ) {
        // 不跟跳转：把 3xx 原样交回 common 层，由那里做同源检查并带上 Cookie。
        completionHandler(null)
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: platform.Foundation.NSError?) {
        if (completed) return
        completed = true
        if (didCompleteWithError != null) {
            continuation.resumeWithException(
                JwHttpException("网络不可用：" + (didCompleteWithError.localizedDescription ?: "未知错误"))
            )
            session.finishTasksAndInvalidate()
            return
        }
        val http = response
        if (http == null) {
            continuation.resumeWithException(JwHttpException("教务没有返回有效响应"))
            session.finishTasksAndInvalidate()
            return
        }
        if (data.length > maxBytes.toULong()) {
            continuation.resumeWithException(JwHttpException("教务返回的数据过大，已停止读取"))
            session.finishTasksAndInvalidate()
            return
        }
        val bytes = data.bytes?.readBytes(data.length.toInt()) ?: ByteArray(0)
        val headerList = mutableListOf<Pair<String, String>>()
        http.allHeaderFields.forEach { (key, value) ->
            val name = key as? String ?: return@forEach
            when (value) {
                is String -> headerList += name to value
                is List<*> -> value.forEach { item -> if (item is String) headerList += name to item }
                else -> headerList += name to value.toString()
            }
        }
        continuation.resume(
            JwHttpResponse(
                url = http.URL?.absoluteString ?: requestUrl,
                status = http.statusCode.toInt(),
                headers = headerList,
                body = bytes,
            )
        )
        session.finishTasksAndInvalidate()
    }
}
