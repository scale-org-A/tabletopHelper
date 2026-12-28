package com.tabletophelper.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Caps every API request body at {@link #MAX_BODY_BYTES} (D221). Tomcat's maxPostSize and Spring's multipart limits
 * don't cover a JSON body, and the largest the app takes (a character's notes and inventory) is far smaller. A body
 * whose Content-Length is over the cap is a 413 before anything reads it; one sent without a length (chunked) is cut
 * off at the cap, which the JSON reader answers as an unreadable body, a 400. Caddy caps bodies at the edge too.
 * An image upload, POST {@value #IMAGE_UPLOAD_PATH}, may be up to {@link #MAX_IMAGE_UPLOAD_BYTES}: a 15 MB image and
 * its multipart wrapping (D246). No other path or method gets the larger cap.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestSizeFilter extends OncePerRequestFilter {

    static final long MAX_BODY_BYTES = 1024 * 1024;
    static final long MAX_IMAGE_UPLOAD_BYTES = 16L * 1024 * 1024;
    static final String IMAGE_UPLOAD_PATH = "/api/images";

    private static final UrlPathHelper PATHS = new UrlPathHelper();

    // The path is the one Spring matches handlers against, decoded and cleaned of path parameters and doubled
    // slashes, as AuthRateLimitFilter reads it: the raw URI let /%61pi/... or /;x/api/... past the cap to a controller
    // (D234, amending D221)
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = PATHS.getPathWithinApplication(request);
        return !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        long cap = capFor(request);
        if (request.getContentLengthLong() > cap) {
            log.warn("A body of {} bytes at {} from {}; refused", request.getContentLengthLong(),
                    request.getRequestURI(), request.getRemoteAddr());
            response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"error\":\"The request is too large\"}");
            return;
        }
        filterChain.doFilter(request.getContentLengthLong() < 0 ? new CappedRequest(request, cap) : request, response);
    }

    static long capFor(HttpServletRequest request) {
        boolean imageUpload = "POST".equals(request.getMethod())
                && IMAGE_UPLOAD_PATH.equals(PATHS.getPathWithinApplication(request));
        return imageUpload ? MAX_IMAGE_UPLOAD_BYTES : MAX_BODY_BYTES;
    }

    /** A request whose body, sent without a length, stops with an IOException once past the cap. */
    static final class CappedRequest extends HttpServletRequestWrapper {

        private final long cap;
        private ServletInputStream capped;

        CappedRequest(HttpServletRequest request, long cap) {
            super(request);
            this.cap = cap;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (capped == null) {
                capped = new CappedInputStream(super.getInputStream(), cap);
            }
            return capped;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding != null ? Charset.forName(encoding) : StandardCharsets.UTF_8;
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    private static final class CappedInputStream extends ServletInputStream {

        private final ServletInputStream in;
        private final long cap;
        private long read;

        CappedInputStream(ServletInputStream in, long cap) {
            this.in = in;
            this.cap = cap;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) count(1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) count(n);
            return n;
        }

        private void count(int n) throws IOException {
            read += n;
            if (read > cap) {
                throw new IOException("The request body is over " + cap + " bytes");
            }
        }

        @Override
        public boolean isFinished() {
            return in.isFinished();
        }

        @Override
        public boolean isReady() {
            return in.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }
    }
}
