package rs.tvplejer;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Mreža za NewPipe Extractor, preko običnog HttpURLConnection. */
public class HttpDownloader extends Downloader {
    public static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        HttpURLConnection c = (HttpURLConnection) new URL(request.url()).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestMethod(request.httpMethod());
        c.setRequestProperty("User-Agent", BROWSER_UA);
        c.setRequestProperty("Accept-Encoding", "gzip");

        for (Map.Entry<String, List<String>> h : request.headers().entrySet()) {
            if (h.getValue() == null) continue;
            StringBuilder v = new StringBuilder();
            for (String s : h.getValue()) {
                if (v.length() > 0) v.append(", ");
                v.append(s);
            }
            c.setRequestProperty(h.getKey(), v.toString());
        }

        byte[] body = request.dataToSend();
        if (body != null) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body);
            os.close();
        }

        int code = c.getResponseCode();
        if (code == 429) {
            c.disconnect();
            throw new ReCaptchaException("YouTube traži proveru (reCaptcha)", request.url());
        }

        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = null;
        if (in != null) {
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
            text = bos.toString("UTF-8");
        }

        Map<String, List<String>> headers = new HashMap<>();
        for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
            if (h.getKey() != null) headers.put(h.getKey(), h.getValue());
        }
        String finalUrl = c.getURL().toString();
        String msg = c.getResponseMessage();
        c.disconnect();
        return new Response(code, msg, headers, text, finalUrl);
    }
}
