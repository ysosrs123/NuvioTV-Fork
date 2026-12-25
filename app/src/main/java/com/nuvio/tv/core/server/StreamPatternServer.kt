package com.nuvio.tv.core.server

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.ExpertPatterns
import java.nio.charset.StandardCharsets

/** Serves the phone page for expert patterns: a Prefer box and a Never box, one regex per line. */
class StreamPatternServer(
    private val current: () -> Map<String, Choice>,
    private val onChange: (Map<String, Choice>) -> Unit,
    private val context: Context,
    port: Int
) : PhonePageServer(port, context) {
    private val gson = Gson()

    override fun answer(session: IHTTPSession): Response = when {
        session.method == Method.GET && session.uri == "/" ->
            newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", StreamPatternWebPage.html(context))
        session.method == Method.GET && session.uri == "/api/patterns" -> json(Response.Status.OK, patternsJson())
        session.method == Method.POST && session.uri == "/api/patterns" -> save(session)
        else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
    }

    private fun patternsJson(): String {
        val patterns = current()
        return gson.toJson(mapOf(
            "prefer" to ExpertPatterns.of(patterns, Choice.PREFER).joinToString("\n"),
            "never" to ExpertPatterns.of(patterns, Choice.NEVER).joinToString("\n")
        ))
    }

    private fun save(session: IHTTPSession): Response {
        val body = readBody(session)
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            ?: return error(context.getString(R.string.formats_expert_web_invalid, ""))
        val prefer = ExpertPatterns.lines(root.get("prefer")?.asString.orEmpty())
        val never = ExpertPatterns.lines(root.get("never")?.asString.orEmpty())
        ExpertPatterns.firstInvalid(prefer + never)?.let { return error(context.getString(R.string.formats_expert_web_invalid, it)) }
        if (prefer.size + never.size > ExpertPatterns.MAX_PATTERNS) {
            return error(context.getString(R.string.formats_expert_web_too_many, ExpertPatterns.MAX_PATTERNS))
        }
        onChange(ExpertPatterns.combine(prefer, never))
        return json(Response.Status.OK, gson.toJson(mapOf("status" to "saved")))
    }

    private fun json(status: Response.Status, text: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", text)

    private fun error(message: String): Response = json(Response.Status.BAD_REQUEST, gson.toJson(mapOf("error" to message)))

    private fun readBody(session: IHTTPSession): String {
        val length = session.headers["content-length"]?.toIntOrNull() ?: return ""
        if (length <= 0 || length > MAX_BODY) return ""
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = session.inputStream.read(buffer, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return String(buffer, 0, offset, StandardCharsets.UTF_8)
    }

    companion object {
        private const val MAX_BODY = 64 * 1024

        fun startOnAvailablePort(
            current: () -> Map<String, Choice>,
            onChange: (Map<String, Choice>) -> Unit,
            context: Context,
            startPort: Int = 8110,
            maxAttempts: Int = 10
        ): StreamPatternServer? {
            for (port in startPort until startPort + maxAttempts) {
                val server = StreamPatternServer(current, onChange, context, port)
                if (runCatching { server.start(SOCKET_READ_TIMEOUT, false) }.isSuccess) return server
            }
            return null
        }
    }
}

internal object StreamPatternWebPage {
    fun html(context: Context): String {
        fun s(id: Int) = context.getString(id).html()
        return """
<!DOCTYPE html>
<html ${WebPageDirection.htmlAttributes(context)}>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>${s(R.string.formats_expert)}</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background: #000; color: #fff; line-height: 1.5; }
  .page { max-width: 600px; margin: 0 auto; padding: 2rem 1.25rem 5rem; }
  h1 { font-size: 1.25rem; font-weight: 650; margin-bottom: .4rem; }
  p { color: rgba(255,255,255,.6); font-size: .875rem; margin-bottom: 1.25rem; }
  label { display: block; font-weight: 600; margin: 1.25rem 0 .4rem; }
  textarea { width: 100%; min-height: 160px; padding: .8rem; border: 1px solid #333; border-radius: 12px; background: #0b0b0b; color: #eee; font: .9rem/1.6 ui-monospace, monospace; resize: vertical; }
  button { margin-top: 1.25rem; width: 100%; padding: .9rem; border: 0; border-radius: 12px; background: #fff; color: #000; font: inherit; font-weight: 650; }
  #status { min-height: 1.4rem; margin-top: .8rem; font-size: .875rem; color: rgba(255,255,255,.7); }
  #status.error { color: #ff8a80; }
</style>
</head>
<body>
<div class="page">
  <h1>${s(R.string.formats_expert)}</h1>
  <p>${s(R.string.formats_expert_web_intro)}</p>
  <label for="prefer">${s(R.string.formats_expert_web_prefer)}</label>
  <textarea id="prefer" spellcheck="false" autocapitalize="off" autocomplete="off"></textarea>
  <label for="never">${s(R.string.formats_expert_web_never)}</label>
  <textarea id="never" spellcheck="false" autocapitalize="off" autocomplete="off"></textarea>
  <button type="button" id="save">${s(R.string.action_save)}</button>
  <div id="status" role="status" aria-live="polite"></div>
</div>
${WebPageDirection.AUTO_DIRECTION_SCRIPT}
${PhonePageScript.html(context)}
<script>
  const status = document.getElementById('status');
  fetch('/api/patterns').then(r => r.json()).then(d => {
    document.getElementById('prefer').value = d.prefer || '';
    document.getElementById('never').value = d.never || '';
  });
  document.getElementById('save').addEventListener('click', () => {
    const body = JSON.stringify({ prefer: document.getElementById('prefer').value, never: document.getElementById('never').value });
    fetch('/api/patterns', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body })
      .then(r => r.json().then(d => ({ ok: r.ok, d })))
      .then(({ ok, d }) => {
        status.className = ok ? '' : 'error';
        status.textContent = ok ? '${context.getString(R.string.formats_expert_web_saved).js()}' : (d.error || '');
      })
      .catch(() => { status.className = 'error'; status.textContent = '${context.getString(R.string.formats_expert_web_failed).js()}'; });
  });
</script>
</body>
</html>
""".trimIndent()
    }

    private fun String.html(): String = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun String.js(): String = replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("<", "\\u003c")
}
