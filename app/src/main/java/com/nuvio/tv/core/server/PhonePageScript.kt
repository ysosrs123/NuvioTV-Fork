package com.nuvio.tv.core.server

import android.content.Context
import com.nuvio.tv.R

/**
 * Keeps the TV's page open while someone types, and says so on the phone once the TV has closed it. What was typed
 * stays on the phone. A page refused from its very first request has no cookie: the browser blocks them.
 */
internal object PhonePageScript {
    fun html(context: Context?): String {
        fun quoted(text: String) =
            text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("<", "\\u003c")
        val closed = quoted(
            context?.getString(R.string.phone_page_closed)
                ?: "The TV has closed this page. Open it there again and scan the new code. What you typed is still here to copy."
        )
        val noCookies = quoted(
            context?.getString(R.string.phone_page_cookies)
                ?: "This browser blocks cookies, and this page needs one to work. Allow cookies or use another browser, then scan the code on the TV again."
        )
        return """<script>
(function () {
  var send = window.fetch.bind(window), last = Date.now(), busy = false, bar = null, letIn = false;
  function show(lost, refused) {
    if (lost && !bar) {
      bar = document.createElement('div');
      bar.setAttribute('role', 'alert');
      bar.style.cssText = 'position:sticky;bottom:0;z-index:9999;padding:14px 18px;background:#fff;color:#000;font-size:15px;line-height:1.4';
      bar.textContent = refused && !letIn ? "$noCookies" : "$closed";
      document.body.appendChild(bar);
    } else if (!lost && bar) {
      bar.remove();
      bar = null;
    }
  }
  function ping(tries) {
    busy = true;
    last = Date.now();
    send('${PhonePageServer.PING_PATH}', { cache: 'no-store' }).then(function (r) {
      busy = false;
      if (r.ok) letIn = true;
      show(!r.ok, r.status === 403);
    }).catch(function () {
      if (tries > 1) return setTimeout(function () { ping(tries - 1); }, 2000);
      busy = false;
      show(true);
    });
  }
  function check(wait) { if (!busy && Date.now() - last > wait) ping(3); }
  window.fetch = function () {
    return send.apply(null, arguments).then(function (r) {
      if (r.type === 'basic') {
        if (r.status === 403) show(true, true);
        else letIn = true;
      }
      return r;
    }, function (e) {
      check(0);
      throw e;
    });
  };
  document.addEventListener('input', function () { check(20000); }, true);
  document.addEventListener('visibilitychange', function () { if (!document.hidden) check(0); });
})();
</script>"""
    }
}
