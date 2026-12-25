package app.fresence.client

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Arms the RPC faults of the test server binary (built with -tags faults) over its POST and DELETE /_fault route.
class FaultInjector(private val harness: NextHarness) {
    fun arm(procedure: String, kind: String, times: Int = 1, keep: Int? = null) {
        val keepField = keep?.let { ""","keep":$it""" }.orEmpty()
        val body = """{"procedure":"$procedure","kind":"$kind","times":$times$keepField}""".toRequestBody("application/json".toMediaType())
        call(Request.Builder().url("${harness.url}/_fault").post(body).build())
    }

    fun clear() = call(Request.Builder().url("${harness.url}/_fault").delete().build())

    private fun call(request: Request) = harness.http.newCall(request).execute().use {
        check(it.code == 204) { "${request.method} /_fault answered ${it.code}: ${it.body.string()}" }
    }
}
