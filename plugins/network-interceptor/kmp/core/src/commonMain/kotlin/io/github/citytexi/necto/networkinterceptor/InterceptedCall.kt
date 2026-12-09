package io.github.citytexi.necto.networkinterceptor

/** One report of a call a rule changed. Only the core creates these. */
public class InterceptedCall internal constructor(
    id: String,
    state: State,
    request: InterceptedRequest,
    response: InterceptedResponse?,
    durationMilliseconds: Long?,
    errorSummary: String?,
) {
    public val id: String = id
    public val state: State = state
    public val method: String = request.method
    public val url: String = request.url
    public val startedAtMilliseconds: Long = request.startedAtMilliseconds
    public val requestHeaders: List<Header> = request.headers
    public val requestBody: CapturedBody? = request.body
    public val status: Int? = response?.status
    public val responseHeaders: List<Header> = response?.headers ?: emptyList()
    public val responseBody: CapturedBody? = response?.body
    public val durationMilliseconds: Long? = durationMilliseconds
    public val errorSummary: String? = errorSummary

    public enum class State { STARTED, COMPLETED, FAILED }
}
