package com.tabletophelper.config;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/** The 1 MB cap on API request bodies (D221). */
class RequestSizeFilterTest {

    private final RequestSizeFilter filter = new RequestSizeFilter();

    @Test
    @DisplayName("An API body whose Content-Length is over 1 MB is a 413 that never reaches the controller")
    void overTheCapByLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/characters/x/inventory");
        request.setContent(new byte[(int) RequestSizeFilter.MAX_BODY_BYTES + 1]);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertEquals("{\"error\":\"The request is too large\"}", response.getContentAsString());
        assertNull(chain.getRequest());
    }

    @Test
    @DisplayName("A body of 1 MB passes, and paths outside /api are left alone")
    void atTheCapAndOutsideApi() throws Exception {
        MockHttpServletRequest atCap = new MockHttpServletRequest("PUT", "/api/characters/x/inventory");
        atCap.setContent(new byte[(int) RequestSizeFilter.MAX_BODY_BYTES]);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(atCap, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());

        MockHttpServletRequest other = new MockHttpServletRequest("POST", "/ws/info");
        other.setContent(new byte[(int) RequestSizeFilter.MAX_BODY_BYTES + 1]);
        MockFilterChain otherChain = new MockFilterChain();
        filter.doFilter(other, new MockHttpServletResponse(), otherChain);
        assertSame(other, otherChain.getRequest());
    }

    @Test
    @DisplayName("A path that reaches /api only once decoded or cleaned, such as /%61pi/..., is capped too (D234)")
    void encodedApiPathIsCapped() throws Exception {
        for (String uri : new String[]{"/%61pi/characters/x/inventory", "//api/campaigns", "/api;x=1/campaigns",
                "/%61%70%69/campaigns"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("PUT", uri);
            request.setContent(new byte[(int) RequestSizeFilter.MAX_BODY_BYTES + 1]);
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            assertEquals(413, response.getStatus(), uri);
            assertNull(chain.getRequest(), uri);
        }
    }

    @Test
    @DisplayName("A body sent without a length stops with an IOException once past 1 MB")
    void overTheCapWithoutLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/campaigns") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(new byte[(int) RequestSizeFilter.MAX_BODY_BYTES + 10]);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        HttpServletRequest passed = (HttpServletRequest) chain.getRequest();
        assertThrows(IOException.class, () -> passed.getInputStream().readAllBytes());
    }

    // ── The image upload's own cap (D246) ────────────────────────

    @Test
    @DisplayName("An image upload, POST /api/images, may be up to 16 MB: a 15 MB image and its multipart wrapping")
    void imageUploadHasItsOwnCap() throws Exception {
        MockHttpServletRequest atCap = new MockHttpServletRequest("POST", "/api/images");
        atCap.setContent(new byte[(int) RequestSizeFilter.MAX_IMAGE_UPLOAD_BYTES]);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(atCap, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());

        MockHttpServletRequest over = new MockHttpServletRequest("POST", "/api/images");
        over.setContent(new byte[(int) RequestSizeFilter.MAX_IMAGE_UPLOAD_BYTES + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(over, response, new MockFilterChain());
        assertEquals(413, response.getStatus());
    }

    @Test
    @DisplayName("Only POST to /api/images itself gets the larger cap; another method or a path below it keeps 1 MB")
    void largerCapIsOnThatPathOnly() {
        assertEquals(RequestSizeFilter.MAX_IMAGE_UPLOAD_BYTES,
                RequestSizeFilter.capFor(new MockHttpServletRequest("POST", "/api/images")));
        for (String[] request : new String[][]{{"PUT", "/api/images"}, {"POST", "/api/images/x"},
                {"POST", "/api/images/"}, {"POST", "/api/imagesx"}, {"POST", "/api/campaigns"}}) {
            assertEquals(RequestSizeFilter.MAX_BODY_BYTES,
                    RequestSizeFilter.capFor(new MockHttpServletRequest(request[0], request[1])), request[1]);
        }
    }

    @Test
    @DisplayName("An image upload sent without a length stops once past 16 MB, not 1 MB")
    void imageUploadWithoutLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/images") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(new byte[(int) RequestSizeFilter.MAX_IMAGE_UPLOAD_BYTES + 10]);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        HttpServletRequest passed = (HttpServletRequest) chain.getRequest();
        byte[] buffer = new byte[8192];
        long read = 0;
        IOException stopped = null;
        try {
            for (int n; (n = passed.getInputStream().read(buffer)) > 0; ) {
                read += n;
            }
        } catch (IOException e) {
            stopped = e;
        }
        assertNotNull(stopped);
        assertTrue(read > RequestSizeFilter.MAX_BODY_BYTES);
        assertTrue(read <= RequestSizeFilter.MAX_IMAGE_UPLOAD_BYTES);
    }
}
