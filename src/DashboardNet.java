package ca.qp.afterimage;

import java.io.*;
import java.net.*;
import org.json.*;

/** Size-bounded public feeds. Reject redirects and changes of origin. */
final class DashboardNet {
  static final class Failure extends IOException {
    final int status;
    final long retry;

    Failure(int status, long retry) {
      this.status = status;
      this.retry = retry;
    }
  }

  static byte[] request(String origin, String path, int limit) throws IOException {
    URL url = new URL(origin + path);
    if (!"https".equals(url.getProtocol())
        || !url.getAuthority().equals(origin.substring(8))
        || url.getUserInfo() != null
        || !path.startsWith("/")) throw new IOException();
    HttpURLConnection c = (HttpURLConnection) url.openConnection();
    c.setConnectTimeout(5000);
    c.setReadTimeout(9000);
    c.setInstanceFollowRedirects(false);
    c.setUseCaches(false);
    try {
      int code = c.getResponseCode();
      if (code < 200 || code >= 300)
        throw new Failure(code, Math.min(3600, Math.max(60, c.getHeaderFieldInt("Retry-After", 60))));
      if (c.getContentLength() > limit) throw new IOException();
      try (InputStream input = c.getInputStream();
          ByteArrayOutputStream data = new ByteArrayOutputStream()) {
        byte[] block = new byte[16384];
        for (int n; (n = input.read(block)) != -1; ) {
          if ((limit -= n) < 0) throw new IOException();
          data.write(block, 0, n);
        }
        return data.toByteArray();
      }
    } finally {
      c.disconnect();
    }
  }

  static JSONObject json(String origin, String path) throws IOException, JSONException {
    byte[] raw = request(origin, path, 1048576);
    return raw.length == 0 ? new JSONObject() : new JSONObject(new String(raw, "UTF-8"));
  }
}
