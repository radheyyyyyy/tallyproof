package com.tallyproof.web.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

/** Moving pages from the old free address to the site's own domain, without ever sending anyone somewhere else. */
class GuardTest {
    static MockHttpServletRequest get(String host, String path, String query) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", path);
        r.addHeader("Host", host); r.setQueryString(query);
        return r;
    }

    @Test void oldAddressMovesWithItsPath() {
        assertEquals("https://tickfig.in/p/abc123", Guard.movedTo(get("tallyproof-f3kk.onrender.com", "/p/abc123", null), "https://tickfig.in"));
        assertEquals("https://tickfig.in/?x=1", Guard.movedTo(get("tallyproof-f3kk.onrender.com:443", "/", "x=1"), "https://tickfig.in/"));
    }

    @Test void nothingMovesWithoutAnOwnDomain() {
        assertNull(Guard.movedTo(get("tallyproof-f3kk.onrender.com", "/", null), "https://tallyproof-f3kk.onrender.com"));
        assertNull(Guard.movedTo(get("tallyproof-f3kk.onrender.com", "/", null), "http://tickfig.in"));
        assertNull(Guard.movedTo(get("tallyproof-f3kk.onrender.com", "/", null), null));
        assertNull(Guard.movedTo(get("localhost:8080", "/", null), "https://tickfig.in"));
        assertNull(Guard.movedTo(get("tickfig.in", "/", null), "https://tickfig.in"));
    }

    @Test void onlyPageVisitsMove() {
        MockHttpServletRequest post = new MockHttpServletRequest("POST", "/");
        post.addHeader("Host", "tallyproof-f3kk.onrender.com");
        assertNull(Guard.movedTo(post, "https://tickfig.in"));
    }

    @Test void aPathCantSendYouToAnotherSite() {
        assertEquals("https://tickfig.in/", Guard.movedTo(get("x.onrender.com", "//evil.example/x", null), "https://tickfig.in"));
    }
}
